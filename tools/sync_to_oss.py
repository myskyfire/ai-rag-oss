#!/usr/bin/env python3
"""ai-rag -> ai-rag-oss 单向同步闸门。

设计原则（与用户约定一致）：
1. 只同步 HEAD 中已提交的内容，不同步工作区脏文件 —— 避免把其他 AI 的未提交改动带过去。
   导出用一次 git archive HEAD（内存 tar），不逐文件 git show，避免上千次进程启动。
2. 白名单准入 + 目录/文件黑名单二次过滤 + 凭据内容扫描，三道都是 fail-closed。
3. 目标仓库内容完全镜像白名单；源端删除的文件，同步时在目标端一并删除。
4. 凭据扫描命中（且未豁免）立即中止，pre-push 钩子返回非 0，内部 push 也会被打断。

用法：
    python sync_to_oss.py check         # 只审计，不写任何文件
    python sync_to_oss.py sync          # 执行同步 + commit + push
    python sync_to_oss.py install-hook  # 在源仓库安装 pre-push 钩子
    python sync_to_oss.py uninstall-hook
"""

from __future__ import annotations

import fnmatch
import io
import json
import math
import re
import subprocess
import sys
import tarfile
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
OSS_ROOT = HERE.parent
CONFIG_PATH = HERE / "sync_config.json"
MANIFEST = HERE / ".synced_files"

# ----------------------------- 凭据扫描规则 -----------------------------
# 强特征规则：在所有文本文件中检测，命中即阻断（测试假数据走显式豁免）。
STRONG_RULES: list[tuple[str, re.Pattern[str]]] = [
    ("private_key", re.compile(r"-----BEGIN\s+(?:RSA\s+|EC\s+|OPENSSH\s+|DSA\s+|PGP\s+)?PRIVATE KEY-----")),
    ("jwt", re.compile(r"\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b")),
    ("aws_akid", re.compile(r"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b")),
    ("github_token", re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b")),
    ("openai_key", re.compile(r"\bsk-(?:proj-)?[A-Za-z0-9_-]{20,}\b")),
    ("slack_token", re.compile(r"\bxox[baprs]-[A-Za-z0-9-]{10,}\b")),
]

# 配置文件专用规则：只在 .properties / .env* / .yml / .yaml / .json / .toml / .ini 中查。
# 代码里的 `apiKey = resolveApiKey(model)` 是变量赋值，不是凭据，交给代码规则会造成大量误报。
CONFIG_ASSIGN = re.compile(
    r"(?:secret[_-]?(?:access[_-]?)?key|access[_-]?key(?:[_-]?id)?|api[_-]?key|token|password)\s*[:=]\s*"
    r"[\"']?([^\s\"'#]+)[\"']?",
    re.IGNORECASE,
)
CONFIG_SUFFIXES = {".properties", ".yml", ".yaml", ".json", ".toml", ".ini", ".cfg"}

PLACEHOLDER_PAT = re.compile(
    r"^(?:\$\{.*\}|your[-_.]?.*|change[-_]?me.*|example.*|sample.*|dummy.*|fake.*|test.*|"
    r"xxx+|<.*>|todo|none|null|true|false|\d{1,8}|[a-z][a-z0-9_-]{0,20})$",
    re.IGNORECASE,
)

TEXT_SUFFIXES = {
    ".java", ".py", ".js", ".ts", ".vue", ".md", ".txt", ".json", ".yml", ".yaml",
    ".xml", ".sql", ".properties", ".sh", ".toml", ".cfg", ".ini", ".env", ".example",
    ".gitignore", ".editorconfig", ".gitattributes", ".rtf", ".tsv", ".csv", ".html",
}


def eprint(*args: object) -> None:
    print(*args, file=sys.stderr)


def git(repo: Path, *args: str, text: bool = True) -> subprocess.CompletedProcess:
    return subprocess.run(
        ["git", "-C", str(repo), *args],
        capture_output=True,
        text=text,
        check=False,
    )


def load_config() -> dict:
    with CONFIG_PATH.open("r", encoding="utf-8") as f:
        return json.load(f)


def resolve_source(cfg: dict) -> Path:
    raw = Path(cfg["source_repo"])
    return (OSS_ROOT / raw).resolve() if not raw.is_absolute() else raw.resolve()


def is_whitelisted(rel: str, whitelist: list[str]) -> bool:
    return any(rel == item or rel.startswith(item + "/") for item in whitelist)


def is_denied(rel: str, cfg: dict) -> str | None:
    parts = rel.split("/")
    name = parts[:-1]
    for d in cfg["deny_dirs"]:
        # 根级专用目录（如 /test 装本地大文件）只匹配第一段，避免误伤 src/test/java
        if d.startswith("/"):
            if parts and fnmatch.fnmatch(parts[0], d.lstrip("/")):
                return f"黑名单目录 {d}"
        elif any(fnmatch.fnmatch(p, d) for p in name):
            return f"黑名单目录 {d}"
    for f in cfg["deny_files"]:
        if fnmatch.fnmatch(parts[-1], f):
            return f"黑名单文件 {f}"
    return None


def parse_allowlist(cfg: dict) -> set[tuple[str, str]]:
    out: set[tuple[str, str]] = set()
    for line in cfg.get("scan_allowlist", []):
        bits = line.split("|")
        if len(bits) >= 2:
            out.add((bits[0].strip(), bits[1].strip()))
    return out


def shannon_entropy(s: str) -> float:
    if not s:
        return 0.0
    counts = Counter(s)
    n = len(s)
    return -sum((c / n) * math.log2(c / n) for c in counts.values())


def looks_like_secret(value: str) -> bool:
    """配置赋值里的值是否像真实密钥。"""
    # 含 ${...} 环境变量引用 = 部署期注入，不是硬编码密钥（含 URL 内嵌形式）
    if "${" in value:
        return False
    if PLACEHOLDER_PAT.match(value):
        return False
    # 驼峰/小写单词（变量名、枚举、路径）不是密钥
    if re.fullmatch(r"[A-Za-z][A-Za-z0-9_./:,-]*", value):
        return False
    # 高熵长串才算（真实随机密钥熵通常 > 3.5）
    if len(value) >= 20 and shannon_entropy(value) >= 3.6:
        return True
    return False


def scan_text(rel: str, content: str, allowlist: set[tuple[str, str]]) -> list[tuple[str, int]]:
    hits: list[tuple[str, int]] = []
    is_config = Path(rel).suffix.lower() in CONFIG_SUFFIXES or fnmatch.fnmatch(Path(rel).name, ".env*")
    for lineno, line in enumerate(content.splitlines(), start=1):
        for kind, pattern in STRONG_RULES:
            if pattern.search(line) and (rel, kind) not in allowlist:
                hits.append((kind, lineno))
        if is_config:
            for m in CONFIG_ASSIGN.finditer(line):
                if looks_like_secret(m.group(1)) and (rel, "config_secret") not in allowlist:
                    hits.append(("config_secret", lineno))
    return hits


def export_head(source: Path, ref: str, whitelist: list[str]) -> dict[str, bytes]:
    """一次 git archive 导出白名单路径，返回 rel -> bytes。"""
    cp = subprocess.run(
        ["git", "-C", str(source), "archive", "--format=tar", ref, *whitelist],
        capture_output=True,
        check=False,
    )
    if cp.returncode != 0:
        eprint(f"[git archive 失败] {cp.stderr.decode('utf-8', errors='ignore')}")
        raise SystemExit(2)
    out: dict[str, bytes] = {}
    with tarfile.open(fileobj=io.BytesIO(cp.stdout), mode="r:") as tf:
        for member in tf.getmembers():
            if not member.isfile():
                continue
            f = tf.extractfile(member)
            if f is not None:
                out[member.name] = f.read()
    return out


def plan(cfg: dict) -> tuple[dict[str, bytes], list[tuple[str, str, int]], list[tuple[str, str]]]:
    source = resolve_source(cfg)
    if not (source / ".git").exists():
        raise SystemExit(f"源仓库不存在或不是 git 仓库: {source}")

    blobs = export_head(source, cfg["source_ref"], cfg["whitelist"])
    included: dict[str, bytes] = {}
    excluded: list[tuple[str, str]] = []
    for rel, data in blobs.items():
        reason = is_denied(rel, cfg)
        if reason:
            excluded.append((rel, reason))
            continue
        included[rel] = data

    allowlist = parse_allowlist(cfg)
    findings: list[tuple[str, str, int]] = []
    for rel, data in included.items():
        suffix = Path(rel).suffix.lower()
        if suffix and suffix not in TEXT_SUFFIXES and not fnmatch.fnmatch(Path(rel).name, ".env*"):
            continue
        try:
            text = data.decode("utf-8")
        except UnicodeDecodeError:
            continue
        for kind, lineno in scan_text(rel, text, allowlist):
            findings.append((rel, kind, lineno))

    return included, findings, excluded


def cmd_check(cfg: dict) -> int:
    included, findings, excluded = plan(cfg)
    print(f"源仓库: {resolve_source(cfg)}")
    print(f"准入文件: {len(included)}")
    print(f"拦截文件: {len(excluded)}")
    print(f"凭据扫描命中: {len(findings)}")
    print("\n--- 被拦截的重点路径（前 20 条）---")
    shown = 0
    for rel, reason in sorted(excluded):
        if reason != "不在白名单" or rel.startswith(("career-material", "ai-rag-doc", "test/", "ai-rag-oss")) or rel.endswith((".zip", ".pdf", ".docx", ".xlsx", ".pptx")):
            print(f"  [拦截] {rel}  <- {reason}")
            shown += 1
            if shown >= 20:
                break
    if findings:
        print("\n--- 凭据扫描命中（阻断同步）---")
        for rel, kind, lineno in findings[:50]:
            print(f"  [命中] {rel}:{lineno} 类型={kind}")
    else:
        print("\n凭据扫描: 无命中")
    return 1 if findings else 0


def load_manifest() -> list[str]:
    if not MANIFEST.exists():
        return []
    return [line for line in MANIFEST.read_text(encoding="utf-8").splitlines() if line]


def ensure_oss_repo() -> None:
    if not (OSS_ROOT / ".git").exists():
        cp = git(OSS_ROOT, "init", "-b", "main")
        if cp.returncode != 0:
            raise SystemExit("初始化开源仓库失败")
        print(f"已初始化开源仓库: {OSS_ROOT}")


def cmd_sync(cfg: dict) -> int:
    included, findings, _ = plan(cfg)
    if findings:
        eprint("[中止] 凭据扫描命中，拒绝同步；源仓库 push 一并阻断。")
        for rel, kind, lineno in findings[:50]:
            eprint(f"  [命中] {rel}:{lineno} 类型={kind}")
        return 2

    ensure_oss_repo()
    old = set(load_manifest())
    new = set(included)

    removed = 0
    for rel in sorted(old - new):
        target = OSS_ROOT / rel
        if target.is_file():
            target.unlink()
            removed += 1

    written = 0
    for rel, blob in included.items():
        target = OSS_ROOT / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        if target.is_file() and target.read_bytes() == blob:
            continue
        target.write_bytes(blob)
        written += 1

    MANIFEST.write_text("\n".join(sorted(new)) + "\n", encoding="utf-8")
    print(f"同步完成: 新增/更新 {written}，删除 {removed}，共 {len(new)} 个文件")

    git(OSS_ROOT, "add", "-A")
    status = git(OSS_ROOT, "status", "--porcelain")
    if status.stdout.strip():
        source = resolve_source(cfg)
        head = git(source, "rev-parse", "--short", cfg["source_ref"]).stdout.strip()
        msg = f"chore(sync): mirror ai-rag@{head} into open-source tree"
        cp = git(OSS_ROOT, "commit", "-m", msg)
        if cp.returncode != 0:
            eprint(cp.stderr)
            return cp.returncode
        print(f"已提交: {msg}")
    else:
        print("无内容变化，跳过 commit")

    remote_url = cfg.get("oss_remote_url", "").strip()
    if not remote_url:
        print("[提示] oss_remote_url 未配置，本次未推送到开源远端（占位状态符合预期）")
        return 0

    remote_name = cfg["oss_remote_name"]
    remotes = git(OSS_ROOT, "remote").stdout.split()
    if remote_name in remotes:
        git(OSS_ROOT, "remote", "set-url", remote_name, remote_url)
    else:
        git(OSS_ROOT, "remote", "add", remote_name, remote_url)

    cp = git(OSS_ROOT, "push", "-u", remote_name, cfg["oss_branch"])
    if cp.returncode != 0:
        eprint("[失败] 推送开源远端失败，源仓库 push 一并阻断。")
        eprint(cp.stderr)
        return cp.returncode
    print(f"已推送到 {remote_name} / {cfg['oss_branch']}")
    return 0


HOOK_MARKER = "# ai-rag-oss pre-push sync hook (managed by sync_to_oss.py)"


def hook_body() -> str:
    return (
        "#!/bin/sh\n"
        f"{HOOK_MARKER}\n"
        "python \"" + str(HERE / "sync_to_oss.py") + "\" sync\n"
        "exit $?\n"
    )


def cmd_install_hook(cfg: dict, uninstall: bool = False) -> int:
    source = resolve_source(cfg)
    hooks_dir = source / ".git" / "hooks"
    hooks_dir.mkdir(parents=True, exist_ok=True)
    hook_path = hooks_dir / "pre-push"

    if uninstall:
        if hook_path.exists() and HOOK_MARKER in hook_path.read_text(encoding="utf-8", errors="ignore"):
            hook_path.unlink()
            print("已卸载 pre-push 同步钩子")
        else:
            print("未发现由本工具管理的钩子，无需卸载")
        return 0

    if hook_path.exists():
        content = hook_path.read_text(encoding="utf-8", errors="ignore")
        if HOOK_MARKER in content:
            print("钩子已安装，跳过")
            return 0
        backup = hook_path.with_name("pre-push.bak.ai-rag-oss")
        backup.write_text(content, encoding="utf-8")
        eprint(f"[警告] 检测到已有 pre-push 钩子，已备份为 {backup.name}")
        eprint("[中止] 为避免破坏现有钩子，未自动覆盖。请把以下内容合并进现有钩子后重试：")
        eprint(hook_body())
        return 3

    hook_path.write_text(hook_body(), encoding="utf-8")
    try:
        hook_path.chmod(0o755)
    except OSError:
        pass
    print(f"已安装 pre-push 钩子: {hook_path}")
    print("之后每次 git push 都会先执行 check + sync，任一失败都会阻断 push。")
    return 0


def main() -> int:
    if len(sys.argv) < 2:
        eprint(__doc__)
        return 64
    cmd = sys.argv[1]
    cfg = load_config()
    if cmd == "check":
        return cmd_check(cfg)
    if cmd == "sync":
        rc = cmd_check(cfg)
        if rc != 0:
            eprint("[中止] 审计未通过，拒绝同步。")
            return rc
        return cmd_sync(cfg)
    if cmd == "install-hook":
        return cmd_install_hook(cfg)
    if cmd == "uninstall-hook":
        return cmd_install_hook(cfg, uninstall=True)
    eprint(f"未知命令: {cmd}")
    return 64


if __name__ == "__main__":
    raise SystemExit(main())

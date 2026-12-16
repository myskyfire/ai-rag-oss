"""
Query 侧纯增强模块（不碰索引）。

设计依据：
- 问句归一化：去掉"请问"/"如何"/"吗"/"呢"等疑问语气词，转为陈述句核心语义
- 同义词扩展：领域词典驱动的查询扩展，不修改索引
- 查询纠错：常见领域术语的拼写/拼音纠错
- 领域词典：缩写展开、产品名标准化、错误码归一化

这四个增强器在 RewriteWorker 之后、Embedding 之前运行，
仅增强查询表达，不修改任何索引数据。

使用方式::

    enhancer = QueryEnhancer()
    enhanced = enhancer.enhance(query)  # 返回增强后的查询字符串
    # 或分步调用:
    normalized = enhancer.normalize_question(query)
    corrected = enhancer.correct(normalized)
    expanded = enhancer.expand_synonyms(corrected)
    normalized_terms = enhancer.normalize_domain_terms(expanded)
"""

import logging
import re
from typing import Optional

logger = logging.getLogger(__name__)


class QueryEnhancer:
    """查询增强器：问句归一化 + 查询纠错 + 领域词典 + 同义词扩展。

    四个增强按顺序执行：
    1. 问句归一化 → 去掉"请问"/"如何"/"吗"/"呢"等疑问语气词，转为陈述句核心语义
    2. 纠错 → 修正明显的拼写/拼音错误
    3. 领域词典 → 展开缩写、标准化术语
    4. 同义词扩展 → 为关键词添加同义词以扩大召回

    设计原则：
    - 仅增强查询表达，不改索引
    - 问句归一化是保守的规则型转换，只去掉疑问语气词，保留核心查询内容
    - 纠错是保守的（只纠正高置信度的领域术语）
    - 同义词扩展附加在查询末尾，不影响原始查询语义
    - 所有词典均可通过 add_* 方法动态扩展
    """

    # ── 查询纠错词典 ──────────────────────────────────────────
    # 常见领域术语的拼写/拼音纠错映射
    # key: 错误写法, value: 正确写法
    _CORRECTIONS: dict[str, str] = {
        # 网络/IT 领域常见纠错
        "配饰": "配置",
        "升极": "升级",
        "固件": "固件",  # 正确的保持不变
        "陆游": "路由",
        "路由气": "路由器",
        "交换鸡": "交换机",
        "防火强": "防火墙",
        "负载均衡器": "负载均衡",
        "网管": "网关",
        "域控": "域控制器",
        "认证书": "证书",
        "密匙": "密钥",
        "密匙对": "密钥对",
        "签权": "鉴权",
        "授劝": "授权",
        "令排": "令牌",
        "断口": "端口",
        "协议栈": "协议栈",
        # 运维领域
        "告敬": "告警",
        "日字": "日志",
        "监控宝": "监控",
        "探针": "探针",
        "拨测": "拨测",
        "巡检": "巡检",
        "部暑": "部署",
        "发版": "发版",
        "回滚": "回滚",
        "热修复": "热修复",
        "容栽": "容灾",
        "栽备": "灾备",
        "快赵": "快照",
        "镜相": "镜像",
        "容器话": "容器化",
        "虚拟话": "虚拟化",
        # 数据库领域
        "索引": "索引",
        "分库分标": "分库分表",
        "读写分离": "读写分离",
        "主丛": "主从",
        # 编程领域
        "接品": "接口",
        "依耐": "依赖",
        "住入": "注入",
        "返汇": "返回",
    }

    # ── 领域词典（缩写展开 + 术语标准化）──────────────────────
    # key: 缩写/简称, value: 完整术语
    _DOMAIN_TERMS: dict[str, str] = {
        # 网络设备
        "AC": "AC 接入控制器 AccessController",
        "AP": "AP 无线接入点 AccessPoint",
        "WAC": "WAC 无线控制器",
        "WLAN": "WLAN 无线局域网",
        "SSID": "SSID 服务集标识符",
        "PoE": "PoE 以太网供电",
        "NAT": "NAT 网络地址转换",
        "DHCP": "DHCP 动态主机配置协议",
        "DNS": "DNS 域名系统",
        "VPN": "VPN 虚拟专用网络",
        "VLAN": "VLAN 虚拟局域网",
        "QoS": "QoS 服务质量",
        "SNMP": "SNMP 简单网络管理协议",
        "BGP": "BGP 边界网关协议",
        "OSPF": "OSPF 开放最短路径优先",
        # 安全
        "WAF": "WAF Web应用防火墙",
        "IPS": "IPS 入侵防御系统",
        "IDS": "IDS 入侵检测系统",
        "DDoS": "DDoS 分布式拒绝服务",
        "SSL": "SSL/TLS 安全套接层",
        "TLS": "SSL/TLS 传输层安全",
        "AAA": "AAA 认证授权审计",
        "RADIUS": "RADIUS 远程认证拨号用户服务",
        "802.1X": "802.1X 端口认证",
        # 运维/DevOps
        "K8s": "Kubernetes K8s 容器编排",
        "CI/CD": "CI/CD 持续集成持续部署",
        "SLA": "SLA 服务等级协议",
        "MTTR": "MTTR 平均修复时间",
        "MTBF": "MTBF 平均故障间隔",
        "RTO": "RTO 恢复时间目标",
        "RPO": "RPO 恢复点目标",
        # 网络设备通用
        "AP": "AP 无线接入点",
        "AC": "AC 无线控制器",
        "PoE": "PoE 以太网供电",
        "VLAN": "VLAN 虚拟局域网",
        "SDN": "SDN 软件定义网络",
        # 通用
        "API": "API 应用程序接口",
        "SDK": "SDK 软件开发工具包",
        "MCP": "MCP 模型上下文协议",
        "RAG": "RAG 检索增强生成",
        "LLM": "LLM 大语言模型",
        "GPU": "GPU 图形处理器",
        "CPU": "CPU 中央处理器",
        "RAM": "RAM 内存",
        "SSD": "SSD 固态硬盘",
        "HDD": "HDD 机械硬盘",
        "OS": "OS 操作系统",
        "DB": "DB 数据库",
    }

    # ── 同义词词典 ────────────────────────────────────────────
    # key: 核心词, value: 同义词列表
    # 查询时，如果 query 包含 key，则在查询末尾追加同义词以扩大召回
    _SYNONYMS: dict[str, list[str]] = {
        "升级": ["更新", "upgrade", "update", "版本升级"],
        "配置": ["设置", "config", "configuration", "参数配置"],
        "故障": ["错误", "异常", "报错", "error", "fault", "failure", "troubleshoot"],
        "安装": ["部署", "install", "deploy", "setup"],
        "卸载": ["删除", "移除", "uninstall", "remove"],
        "重启": ["重新启动", "reboot", "restart", "复位"],
        "日志": ["log", "日志文件", "logging", "syslog"],
        "监控": ["monitor", "监控告警", "observability"],
        "性能": ["performance", "优化", "性能调优"],
        "安全": ["security", "漏洞", "防护", "安全策略"],
        "认证": ["authentication", "鉴权", "auth", "登录认证"],
        "授权": ["authorization", "permission", "权限"],
        "网络": ["network", "组网", "拓扑", "连通"],
        "无线": ["wifi", "wireless", "射频", "信号"],
        "路由": ["route", "routing", "转发", "寻址"],
        "交换": ["switch", "switching", "二层转发"],
        "防火墙": ["firewall", "安全策略", "ACL"],
        "VPN": ["虚拟专用网", "隧道", "加密传输"],
        "数据库": ["database", "DB", "数据存储"],
        "备份": ["backup", "还原", "恢复", "restore", "快照"],
        "容灾": ["灾备", "高可用", "HA", "disaster recovery"],
        "负载均衡": ["load balancer", "LB", "流量分发"],
        "容器": ["container", "docker", "K8s", "Kubernetes"],
        "镜像": ["image", "模板", "快照"],
        "证书": ["certificate", "SSL证书", "TLS证书"],
        "加密": ["encrypt", "encryption", "加解密"],
        "端口": ["port", "接口", "网口"],
        "协议": ["protocol", "通信协议"],
        "告警": ["alarm", "alert", "预警", "通知"],
        "探针": ["probe", "检测", "探测"],
        "巡检": ["inspection", "检查", "健康检查"],
        "API": ["接口", "REST", "HTTP接口"],
        "高可用": ["HA", "冗余", "主备", "集群"],
        "限流": ["rate limit", "流量控制", "速率限制"],
        "熔断": ["circuit breaker", "断路", "降级"],
        "注册": ["register", "登记", "录入"],
        "发现": ["discover", "discovery", "查找", "搜索"],
        "同步": ["sync", "synchronization", "数据同步"],
    }

    # ── 不需要扩展的停用词（避免扩展无意义的通用词）───────────
    _EXPANSION_STOP_WORDS: frozenset[str] = frozenset({
        "的", "了", "是", "在", "有", "和", "与", "或", "也", "就",
        "都", "而", "及", "等", "吗", "呢", "吧", "啊", "哦", "嗯",
        "怎么", "如何", "什么", "为什么", "哪个", "哪里", "多少",
        "请问", "帮我", "查询", "搜索", "找一下", "查一下",
    })

    # ── 问句归一化 ────────────────────────────────────────────
    # 问句前缀 → 去掉（把疑问句转为陈述句核心语义）
    _QUESTION_PREFIXES: list[str] = [
        "请问一下", "请问下", "请问",
        "请告诉我", "请帮我查一下", "请帮我查查", "请帮我查",
        "请帮我搜索", "请帮我找", "请帮我",
        "帮我查一下", "帮我查查", "帮我查", "帮我看一下", "帮我看",
        "我想知道", "我想了解", "我想查", "我想问",
        "想知道", "想了解",
        "如何", "怎么", "怎样", "怎么样",
        "什么是", "什么叫", "什么叫做",
        "有没有", "是否有", "是不是", "能不能", "可否",
        "哪里", "哪个", "哪种", "多少", "多久",
    ]

    # 问句后缀 → 去掉
    _QUESTION_SUFFIXES: list[str] = [
        "吗", "呢", "吧", "啊", "哦", "呀",
        "？", "?", "！", "!",
        "怎么做", "怎么办", "如何处理", "如何解决", "如何操作", "如何配置",
        "是什么意思", "是什么",
        "怎么操作", "怎么处理", "怎么解决", "怎么配置",
        "有啥", "有什么", "有什么用",
    ]

    def __init__(self):
        """初始化增强器。可通过 add_* 方法动态扩展词典。"""
        self._corrections = dict(self._CORRECTIONS)
        self._domain_terms = dict(self._DOMAIN_TERMS)
        self._synonyms = {k: list(v) for k, v in self._SYNONYMS.items()}

    # ── 公开 API ──────────────────────────────────────────────

    def enhance(self, query: str, *,
                enable_correction: bool = True,
                enable_domain_dict: bool = True,
                enable_synonym_expansion: bool = True,
                enable_question_normalize: bool = True,
                max_synonyms: int = 5) -> str:
        """一站式查询增强：问句归一化 → 纠错 → 领域词典 → 同义词扩展。

        Args:
            query: 原始查询字符串。
            enable_correction: 是否启用查询纠错。
            enable_domain_dict: 是否启用领域词典展开。
            enable_synonym_expansion: 是否启用同义词扩展。
            enable_question_normalize: 是否启用问句归一化。
            max_synonyms: 最多扩展几个同义词组。

        Returns:
            增强后的查询字符串。
        """
        if not query or not query.strip():
            return query

        enhanced = query.strip()

        if enable_question_normalize:
            enhanced = self.normalize_question(enhanced)

        if enable_correction:
            enhanced = self.correct(enhanced)

        if enable_domain_dict:
            enhanced = self.normalize_domain_terms(enhanced)

        if enable_synonym_expansion:
            enhanced = self.expand_synonyms(enhanced, max_synonyms=max_synonyms)

        if enhanced != query.strip():
            logger.debug("Query enhanced: %s → %s", query[:80], enhanced[:200])

        # 汇总增强效果
        applied: list[str] = []
        if enable_question_normalize:
            applied.append("问句归一化")
        if enable_correction:
            applied.append("纠错")
        if enable_domain_dict:
            applied.append("领域词典")
        if enable_synonym_expansion:
            applied.append("同义词扩展")
        logger.info(
            "【查询增强】完成 | 增强项=%s | 原始=%.60s | 增强后=%.120s",
            ",".join(applied) if applied else "无", query.strip()[:60], enhanced[:120],
        )

        return enhanced

    def correct(self, query: str) -> str:
        """查询纠错：修正常见领域术语的拼写/拼音错误。

        保守策略：只纠正词典中明确列出的错误写法，
        不进行模糊匹配（避免误纠）。
        """
        if not query:
            return query

        result = query
        for wrong, correct in self._corrections.items():
            if wrong in result and wrong != correct:  # 跳过 identity mapping
                result = result.replace(wrong, correct)
                logger.debug("Query correction: %s → %s", wrong, correct)

        return result

    def normalize_domain_terms(self, query: str) -> str:
        """领域词典：展开缩写、标准化术语。

        将查询中的缩写/简称替换为带完整术语的版本。
        例如 "AC配置" → "AC接入控制器AccessController配置"
        这样 embedding 时可以匹配包含完整术语的文档。
        """
        if not query:
            return query

        result = query
        # 按 key 长度降序排列，优先匹配长术语（如 RG-AP 优先于 AP）
        sorted_terms = sorted(self._domain_terms.keys(), key=len, reverse=True)

        for term in sorted_terms:
            if term in result:
                expansion = self._domain_terms[term]
                # 仅在查询中出现该术语时展开
                # 使用词边界检查（对包含特殊字符如 . / 的术语放宽）
                if re.search(r'(?<![a-zA-Z0-9一-鿿])' + re.escape(term) + r'(?![a-zA-Z0-9一-鿿])',
                             result):
                    # 展开为 "term (expansion)" 保留原词同时增加上下文
                    result = re.sub(
                        r'(?<![a-zA-Z0-9一-鿿])' + re.escape(term) + r'(?![a-zA-Z0-9一-鿿])',
                        expansion,
                        result,
                        count=1,  # 只替换第一个出现
                    )
                    logger.debug("Domain term expanded: %s → %s", term, expansion)

        return result

    def expand_synonyms(self, query: str, max_synonyms: int = 5) -> str:
        """同义词扩展：为查询中的关键词添加同义词以扩大召回。

        策略：
        1. 找到查询中包含的核心词
        2. 选择其同义词
        3. 将同义词追加到查询末尾（用空格分隔）
        4. 最多扩展 max_synonyms 个核心词组

        注意：同义词追加在查询末尾（而非替换），保留原始查询语义。
        embedding 模型对追加的同义词也会编码，从而扩大召回范围。
        """
        if not query:
            return query

        expanded_terms: list[str] = []
        matched_cores: set[str] = set()

        # 按 key 长度降序排列，优先匹配长词组
        sorted_keys = sorted(self._synonyms.keys(), key=len, reverse=True)

        for core_word in sorted_keys:
            if len(matched_cores) >= max_synonyms:
                break
            if core_word in query and core_word not in matched_cores:
                matched_cores.add(core_word)
                synonyms = self._synonyms[core_word]
                # 取 2-3 个同义词，避免过度扩展
                selected = synonyms[:3]
                expanded_terms.extend(selected)
                logger.debug("Synonym expansion: %s → %s", core_word, selected)

        if expanded_terms:
            # 去重并按原顺序保留
            seen: set[str] = set()
            unique_terms: list[str] = []
            for t in expanded_terms:
                tl = t.lower()
                if tl not in seen and t not in query:
                    seen.add(tl)
                    unique_terms.append(t)
            if unique_terms:
                return query + " " + " ".join(unique_terms)

        return query

    def normalize_question(self, query: str) -> str:
        """问句归一化：将疑问句转为陈述句核心语义。

        策略：
        1. 去掉常见的问句前缀（"请问"/"帮我查一下"/"如何"/"什么是"等）
        2. 去掉常见的问句后缀（"吗"/"呢"/"怎么办"/"是什么意思"等）
        3. 清理多余空格

        注意：这是保守的规则型归一化，不会改变检索主干语义。
        只去掉疑问语气词，保留核心查询内容。

        例如：
        - "请问如何配置AP上线？" → "配置AP上线"
        - "有没有防火墙的配置教程啊" → "防火墙的配置教程"
        - "什么是802.1X认证？" → "802.1X认证"
        """
        if not query:
            return query

        result = query.strip()

        # 去掉问句前缀
        for prefix in self._QUESTION_PREFIXES:
            if result.startswith(prefix):
                result = result[len(prefix):]
                break  # 只去掉第一个匹配的前缀

        # 去掉问句后缀
        for suffix in self._QUESTION_SUFFIXES:
            if result.endswith(suffix):
                result = result[:-len(suffix)]
                break  # 只去掉第一个匹配的后缀

        # 清理多余空格和残留标点
        result = result.strip()
        # 去掉开头和结尾的标点
        result = result.strip("，。；：、？！,.;:?!")
        result = result.strip()

        if result and result != query.strip():
            logger.debug("Question normalized: %s → %s", query[:80], result[:200])

        return result if result else query.strip()

    # ── 动态扩展 API ──────────────────────────────────────────

    def add_correction(self, wrong: str, correct: str) -> None:
        """添加一条纠错规则。"""
        self._corrections[wrong] = correct

    def add_domain_term(self, abbreviation: str, full_term: str) -> None:
        """添加一条领域术语映射。"""
        self._domain_terms[abbreviation] = full_term

    def add_synonyms(self, core_word: str, synonyms: list[str]) -> None:
        """为一个核心词添加同义词。"""
        if core_word in self._synonyms:
            existing = set(self._synonyms[core_word])
            existing.update(synonyms)
            self._synonyms[core_word] = list(existing)
        else:
            self._synonyms[core_word] = list(synonyms)

    def remove_synonym_group(self, core_word: str) -> None:
        """移除一个同义词组。"""
        self._synonyms.pop(core_word, None)


# 模块级单例，供多处复用
_default_enhancer: Optional[QueryEnhancer] = None


def get_query_enhancer() -> QueryEnhancer:
    """获取模块级 QueryEnhancer 单例。"""
    global _default_enhancer
    if _default_enhancer is None:
        _default_enhancer = QueryEnhancer()
    return _default_enhancer

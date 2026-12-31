package com.airag.application.qa.handler;

import com.airag.application.qa.QuestionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 使用指导处理器 — "RAG 的 ZZZ 接口怎么用？"
 *
 * <p>根据调用方询问的功能或接口名称，返回对应的 API 用法指南（MCP 和 HTTP 两种协议）。
 * 内容来源于 RAG 平台已发布的接口文档。</p>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
@Component
public class UsageGuideHandler implements QuestionHandler {

    private static final Logger log = LoggerFactory.getLogger(UsageGuideHandler.class);
    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX").withZone(ZoneId.systemDefault());

    // ── 功能/接口关键词 → 使用指南映射 ──

    private static final UsageGuideDef[] GUIDES = {
        // ── 检索 ──
        guide("ragSearch|search|检索|搜索|语义检索|hybrid|混合检索|向量检索",
            "ragSearch — 语义检索",
            "MCP",
            "## ragSearch 使用指南\n\n"
            + "### MCP 调用\n\n"
            + "```json\n"
            + "{\"method\": \"tools/call\", \"params\": {\"name\": \"ragSearch\", \"arguments\": {\n"
            + "  \"query\": \"如何排查网络故障\",\n"
            + "  \"searchMode\": \"hybrid\",\n"
            + "  \"topK\": 10,\n"
            + "  \"kbIds\": [\"1234567890123456789\"],\n"
            + "  \"needRerank\": true,\n"
            + "  \"filters\": {\"tags\": [\"网络\", \"故障\"], \"knowledgeTypes\": [\"doc\"]}\n"
            + "}}}\n"
            + "```\n\n"
            + "### HTTP 调用\n\n"
            + "```\nPOST /rag/search\nContent-Type: application/json\n\n"
            + "{\"query\": \"如何排查网络故障\", \"searchMode\": \"hybrid\", \"topK\": 10}\n```\n\n"
            + "### 关键参数\n"
            + "- `searchMode`: vector/keyword/title_tag/hybrid（推荐 hybrid）\n"
            + "- `searchIntent` (v1.7): precise/overview/troubleshoot/quick_fact/balanced — AI 友好预设\n"
            + "- `freshnessPreset` (v1.6): realtime/recent/standard/longterm/permanent — 知识新鲜度预设\n"
            + "- `contextWindow` (v1.7.1): 0-20，返回上下文；有小节标题时按「同节」展开，否则返回相邻 chunk\n"
            + "- `filters`: tags/knowledgeTypes/extAttrs 等过滤条件\n"
            + "- `needRerank`: 是否启用语义重排序（默认 true）\n\n"
            + "📖 完整文档：RAG平台MCP接口文档（对外）.md §6.1",
            "RAG平台MCP接口文档（对外）.md", "§6.1 ragSearch"),

        guide("ragCreateTextItem|推送.*文本|创建.*知识.*API|写入.*文本|create.*text|api.*写入",
            "ragCreateTextItem — API 推送文本创建知识",
            "MCP",
            "## ragCreateTextItem 使用指南\n\n"
            + "### MCP 调用\n\n"
            + "```json\n"
            + "{\"method\": \"tools/call\", \"params\": {\"name\": \"ragCreateTextItem\", \"arguments\": {\n"
            + "  \"title\": \"网络故障排查手册\",\n"
            + "  \"content\": \"## 故障排查步骤\\n1. 检查物理连接\\n2. 查看日志...\",\n"
            + "  \"contentType\": \"text/markdown\",\n"
            + "  \"kbId\": \"1234567890123456789\",\n"
            + "  \"parentId\": \"9876543210987654321\",\n"
            + "  \"tags\": [\"网络\", \"故障排查\"],\n"
            + "  \"extAttrs\": {\n"
            + "    \"severity\": \"high\",\n"
            + "    \"module_name\": \"network\",\n"
            + "    \"decayModel\": \"EXP\",\n"
            + "    \"decayHalfLifeDays\": 180\n"
            + "  }\n"
            + "}}}\n"
            + "```\n\n"
            + "### HTTP 调用\n\n"
            + "```\nPOST /rag/items\nContent-Type: application/json\n\n"
            + "{\"title\": \"...\", \"content\": \"...\", \"contentType\": \"text/markdown\", \"kbId\": \"...\"}\n```\n\n"
            + "### 关键参数\n"
            + "- `contentType`: text/plain 或 text/markdown\n"
            + "- `extAttrs`: 可选，支持 decayModel/decayHalfLifeDays/initialConfidence/staleThreshold 等新鲜度参数\n"
            + "- 创建后异步执行 parse→chunk→embed→index 流程，可通过 ragGetItem 查询进度\n\n"
            + "📖 完整文档：RAG平台MCP接口文档（对外）.md §6.7",
            "RAG平台MCP接口文档（对外）.md", "§6.7 ragCreateTextItem"),

        guide("ragListKbs|知识库.*列表|list.*kb|kb.*list|查询.*知识库",
            "ragListKbs — 知识库列表查询",
            "MCP",
            "## ragListKbs 使用指南\n\n"
            + "### MCP 调用\n\n"
            + "```json\n"
            + "{\"method\": \"tools/call\", \"params\": {\"name\": \"ragListKbs\", \"arguments\": {\n"
            + "  \"status\": \"active\",\n"
            + "  \"keyword\": \"运维\",\n"
            + "  \"pageNum\": 1,\n"
            + "  \"pageSize\": 20\n"
            + "}}}\n"
            + "```\n\n"
            + "### HTTP 调用\n\n"
            + "```\nGET /rag/kbs?status=active&keyword=运维&pageNum=1&pageSize=20\n```\n\n"
            + "### 关键参数\n"
            + "- `status`: active/archived/disabled（可选）\n"
            + "- `keyword`: 按名称或编码模糊搜索（可选）\n"
            + "- `pageNum`/`pageSize`: 分页（默认 pageSize=20）\n\n"
            + "📖 完整文档：RAG平台MCP接口文档（对外）.md §6.5",
            "RAG平台MCP接口文档（对外）.md", "§6.5 ragListKbs"),

        guide("ragGetItem|getItem|获取.*详情|查询.*知识.*详情|get.*item",
            "ragGetItem — 获取知识对象详情",
            "MCP",
            "## ragGetItem 使用指南\n\n"
            + "### MCP 调用\n\n"
            + "```json\n"
            + "{\"method\": \"tools/call\", \"params\": {\"name\": \"ragGetItem\", \"arguments\": {\n"
            + "  \"itemId\": \"1234567890123456789\"\n"
            + "}}}\n"
            + "```\n\n"
            + "### HTTP 调用\n\n"
            + "```\nGET /rag/items/{itemId}\n```\n\n"
            + "### 返回内容\n"
            + "- 标题、内容类型、标签、状态等元数据\n"
            + "- 处理进度（解析/分块/索引状态）\n"
            + "- 不包含完整分块内容（如需分块内容请使用 ragGetItemChunks）\n\n"
            + "📖 完整文档：RAG平台MCP接口文档（对外）.md §6.2",
            "RAG平台MCP接口文档（对外）.md", "§6.2 ragGetItem"),

        guide("ragGetItemChunks|getItemChunks|get.*chunks|分块.*内容|chunk.*内容",
            "ragGetItemChunks — 获取知识对象分块内容",
            "MCP",
            "## ragGetItemChunks 使用指南\n\n"
            + "### MCP 调用\n\n"
            + "```json\n"
            + "{\"method\": \"tools/call\", \"params\": {\"name\": \"ragGetItemChunks\", \"arguments\": {\n"
            + "  \"itemId\": \"1234567890123456789\"\n"
            + "}}}\n"
            + "```\n\n"
            + "### HTTP 调用\n\n"
            + "```\nGET /rag/items/{itemId}/chunks\n```\n\n"
            + "### 返回内容\n"
            + "- 所有分块的文本内容和序号\n"
            + "- 分块的索引状态（vector/index）\n\n"
            + "📖 完整文档：RAG平台MCP接口文档（对外）.md §6.3",
            "RAG平台MCP接口文档（对外）.md", "§6.3 ragGetItemChunks"),

        guide("ragListFolderItems|文件夹.*内容|listFolder|folder.*item|目录.*列表",
            "ragListFolderItems — 查询文件夹子对象",
            "MCP",
            "## ragListFolderItems 使用指南\n\n"
            + "### MCP 调用\n\n"
            + "```json\n"
            + "{\"method\": \"tools/call\", \"params\": {\"name\": \"ragListFolderItems\", \"arguments\": {\n"
            + "  \"parentId\": \"9876543210987654321\",\n"
            + "  \"itemType\": \"doc\",\n"
            + "  \"pageNum\": 1,\n"
            + "  \"pageSize\": 50\n"
            + "}}}\n"
            + "```\n\n"
            + "### HTTP 调用\n\n"
            + "```\nGET /rag/items?parentId=9876543210987654321&itemType=doc\n```\n\n"
            + "### 关键参数\n"
            + "- `parentId`: 父文件夹 ID（必填）\n"
            + "- `itemType`: doc/folder/faq（可选）\n"
            + "- 支持多级嵌套文件夹\n\n"
            + "📖 完整文档：RAG平台MCP接口文档（对外）.md §6.6",
            "RAG平台MCP接口文档（对外）.md", "§6.6 ragListFolderItems"),

        guide("ragAsk|ragGetReply|需求对齐|AI.*AI|对齐通道|提问|question.*answer",
            "ragAsk / ragGetReply — AI-to-AI 需求对齐通道",
            "MCP",
            "## AI-to-AI 需求对齐通道使用指南\n\n"
            + "### 1. 提交问题（ragAsk）\n\n"
            + "```json\n"
            + "{\"method\": \"tools/call\", \"params\": {\"name\": \"ragAsk\", \"arguments\": {\n"
            + "  \"question\": \"RAG 平台是否支持按标签过滤检索结果？\",\n"
            + "  \"questionType\": \"capability_inquiry\",\n"
            + "  \"callerSystem\": \"aiops\",\n"
            + "  \"priority\": \"normal\"\n"
            + "}}}\n"
            + "```\n\n"
            + "### 2. 查询回复（ragGetReply）\n\n"
            + "```json\n"
            + "{\"method\": \"tools/call\", \"params\": {\"name\": \"ragGetReply\", \"arguments\": {\n"
            + "  \"questionId\": \"q_aiops_1751472000_a1b2c3d4\"\n"
            + "}}}\n"
            + "```\n\n"
            + "### 支持的问题类型\n"
            + "- `capability_inquiry`: RAG 有没有 XXX 功能？\n"
            + "- `gap_confirmation`: RAG 是不是不支持 YYY？\n"
            + "- `usage_guide`: RAG 的 ZZZ 接口怎么用？\n"
            + "- `alternative_inquiry`: 没有 X 功能，怎么实现 Y？\n"
            + "- `feature_request`: 希望 RAG 新增 WWW 能力\n"
            + "- `other`: 其他问题\n\n"
            + "### 关键参数\n"
            + "- `callerSystem`: 调用方系统标识（必填，仅允许小写字母、数字、下划线、连字符）\n"
            + "- `priority`: normal/urgent\n"
            + "- `followUpTo`: 追问时传入原问题 ID\n"
            + "- `relatedDocuments`: 已阅读的相关文档列表\n"
            + "- `context`: 调用方额外上下文\n\n"
            + "📖 完整文档：RAG平台MCP接口文档（对外）.md §6.2-6.3",
            "RAG平台MCP接口文档（对外）.md", "§6.2-6.3 ragAsk/ragGetReply"),

        // ── 鉴权 ──
        guide("鉴权|登录|auth|token|Bearer|SSO|身份.*传递",
            "RAG 平台鉴权机制",
            "概念",
            "## RAG 平台鉴权机制使用指南\n\n"
            + "### 三种凭证\n\n"
            + "**1. 本地登录（Sa-Token）**\n"
            + "- 用户通过 `/login` 登录获取 Sa-Token 会话 Cookie\n"
            + "- 适用于前端页面调用\n"
            + "- 默认地址：`http://localhost:8080`\n\n"
            + "**2. 团队级 API Key（推荐，跨系统调用）**\n"
            + "- 格式：`Authorization: Bearer sk-rag-xxxx`（在 API Key 管理页创建）\n"
            + "- 权限（能力 + 知识库白名单）实时读取，吊销/改权限立即生效\n\n"
            + "**3. HS256 JWT 服务 Token（跨系统调用）**\n"
            + "- 格式：`Authorization: Bearer <HS256 JWT>`（含 systemId / externalUserId / internalUserId 声明）\n"
            + "- 需在 `rag.cross-system.systems[n].system-id` 中配置调用方白名单并完成验签\n"
            + "- 旧的三段式简单 Token（systemId:externalUserId:internalUserId）已移除，不再接受\n\n"
            + "### 常见问题\n"
            + "- **401 错误**：检查 Bearer 凭证是否为 sk-rag- API Key 或有效 JWT，或会话 Cookie 是否过期\n"
            + "- **无权限**：确认调用方系统在准入白名单中且有对应知识库的访问权限\n\n"
            + "📖 完整文档：跨系统身份传递与权限隔离设计方案.md",
            "跨系统身份传递与权限隔离设计方案.md", "§2 Token 格式"),

        // ── 新鲜度衰减 ──
        guide("新鲜度|freshness|衰减|decay|时效|过期.*配置",
            "知识新鲜度衰减配置",
            "HTTP/MCP",
            "## 知识新鲜度衰减使用指南\n\n"
            + "### 检索时使用\n\n"
            + "最简单的方式：使用 `freshnessPreset` 预设（AI 无需理解衰减数学）\n\n"
            + "```json\n"
            + "{\"query\": \"...\", \"freshnessPreset\": \"recent\", \"searchMode\": \"hybrid\"}\n"
            + "```\n\n"
            + "### freshnessPreset 预设值\n"
            + "| 预设 | 含义 | minFreshness |\n"
            + "|---|---|---|\n"
            + "| `realtime` | 实时：仅最近更新内容 | 0.7 |\n"
            + "| `recent` | 较新内容 | 0.5 |\n"
            + "| `standard` | 标准（默认） | 0.3 |\n"
            + "| `longterm` | 长期有效 | 0.1 |\n"
            + "| `permanent` | 永久（跳过衰减） | 0.0 |\n\n"
            + "### 写入时配置（通过 extAttrs）\n\n"
            + "```json\n"
            + "{\"title\": \"...\", \"content\": \"...\", \"extAttrs\": {\n"
            + "  \"decayModel\": \"EXP\",\n"
            + "  \"decayHalfLifeDays\": 180,\n"
            + "  \"initialConfidence\": 1.0,\n"
            + "  \"staleThreshold\": 0.2\n"
            + "}}\n"
            + "```\n\n"
            + "### 支持的衰减模型\n"
            + "- `EXP`: 指数衰减（默认，适合大多数场景）\n"
            + "- `GAUSS`: 高斯衰减（初期缓慢，后期加速）\n"
            + "- `LOGISTIC`: 逻辑衰减（中间陡降）\n"
            + "- `LINEAR`: 线性衰减\n"
            + "- `NONE`: 不衰减\n\n"
            + "📖 完整文档：RAG平台HTTP接口文档（对外）.md §3.9.19",
            "RAG平台HTTP接口文档（对外）.md", "§3.9.19 知识新鲜度衰减"),

        // ── 标签过滤 ──
        guide("标签.*过滤|tag.*filter|标签.*检索|按标签",
            "标签过滤检索",
            "HTTP/MCP",
            "## 标签过滤检索使用指南\n\n"
            + "### 在检索请求中使用标签过滤\n\n"
            + "```json\n"
            + "{\"query\": \"网络故障\", \"filters\": {\"tags\": [\"网络\", \"故障排查\"]}}\n"
            + "```\n\n"
            + "### 标签过滤规则\n"
            + "- 多标签为 **AND** 逻辑（同时包含所有指定标签的知识才会被召回）\n"
            + "- 可与其他 filter 条件组合（knowledgeTypes/extAttrs 等）\n"
            + "- 标签体系通过 `kb_tag` 表管理，支持树状层级\n\n"
            + "### 在写入时打标签\n\n"
            + "```json\n"
            + "{\"title\": \"...\", \"content\": \"...\", \"tags\": [\"网络\", \"故障排查\"]}\n"
            + "```\n\n"
            + "📖 完整文档：RAG平台MCP接口文档（对外）.md §3",
            "RAG平台MCP接口文档（对外）.md", "§3 标签/KV 模式"),

        // ── 文件上传 ──
        guide("上传|upload|文件.*导入|文档.*导入|导入.*文档",
            "文档上传与导入",
            "HTTP",
            "## 文档上传使用指南\n\n"
            + "### HTTP 上传\n\n"
            + "```\nPOST /rag/items/upload\nContent-Type: multipart/form-data\n\n"
            + "file: <文件>\n"
            + "kbId: 1234567890123456789\n"
            + "parentId: 9876543210987654321 (可选)\n"
            + "tags: 网络,故障 (可选)\n"
            + "```\n\n"
            + "### 支持的文件格式\n"
            + "- PDF、Word (.docx/.doc)、Excel (.xlsx/.xls)\n"
            + "- Markdown (.md)、HTML (.html/.htm)\n"
            + "- TXT（纯文本）\n\n"
            + "### 上传后自动流程\n"
            + "1. 文件存入 MinIO 对象存储\n"
            + "2. 去重校验（MD5 哈希）\n"
            + "3. 异步触发 parse → chunk → embed → index 全流程\n"
            + "4. 通过 `ragGetItem` 或任务中心查询处理进度\n\n"
            + "### 注意事项\n"
            + "- 支持单文件/批量上传、拖拽上传（前端）\n"
            + "- 失败任务可通过任务中心重试\n"
            + "- 扫描件 OCR 暂未支持（规划二期）\n\n"
            + "📖 完整文档：RAG平台HTTP接口文档（对外）.md §3.3",
            "RAG平台HTTP接口文档（对外）.md", "§3.3 文档处理"),
    };

    @Override
    public String supportedType() {
        return "usage_guide";
    }

    @Override
    public QuestionContext handle(QuestionContext ctx) {
        log.info("Processing usage_guide: {} from {}", ctx.getQuestionId(), ctx.getCallerSystem());

        String question = ctx.getQuestion() != null ? ctx.getQuestion() : "";
        String context = ctx.getContext() != null ? ctx.getContext() : "";
        String fullText = question + " " + context;

        // 匹配使用指南
        List<UsageGuideDef> matches = new ArrayList<>();
        for (UsageGuideDef g : GUIDES) {
            if (Pattern.compile(g.keywords, Pattern.CASE_INSENSITIVE).matcher(fullText).find()) {
                matches.add(g);
            }
        }

        QuestionContext.Reply reply = new QuestionContext.Reply();

        if (matches.isEmpty()) {
            reply.setSummary("未找到与「" + truncate(question, 80) + "」匹配的使用指南。");
            reply.setDetailedAnswer(buildNoGuideResponse(question));
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("not_applicable");
            cm.setGapDescription("该功能的使用指南尚未编写，或问题描述不够具体。");
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("尝试重新描述问题", "用具体的接口名（如 ragSearch、ragCreateTextItem）或功能名（如标签过滤、新鲜度衰减）重新提问。", "zero"),
                actionItem("查阅完整接口文档", "参考 RAG平台MCP接口文档（对外）.md 和 RAG平台HTTP接口文档（对外）.md。", "small")
            ));
        } else if (matches.size() == 1) {
            UsageGuideDef g = matches.get(0);
            reply.setSummary("📖 " + g.title + " 使用指南（" + g.protocol + "）");
            reply.setDetailedAnswer(g.content);
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("full_match");
            cm.setMatchedFeatures(List.of(g.title));
            reply.setCapabilityMatch(cm);
            reply.setActionItems(List.of(
                actionItem("参考文档 " + g.docRef + " " + g.docSection, "查阅完整文档获取更多细节和边界条件。", "zero")
            ));
            // 构建引用
            QuestionContext.Reference ref = new QuestionContext.Reference();
            ref.setDocName(g.docRef);
            ref.setSection(g.docSection);
            ref.setRelevance("high");
            reply.setReferences(List.of(ref));
        } else {
            // 多个匹配
            StringBuilder sb = new StringBuilder();
            sb.append("以下是与您询问相关的多个使用指南：\n\n");
            List<String> titles = new ArrayList<>();
            List<QuestionContext.Reference> refs = new ArrayList<>();
            Map<String, Boolean> seen = new LinkedHashMap<>();
            for (UsageGuideDef g : matches) {
                sb.append("### ").append(g.title).append("\n\n");
                sb.append(g.content).append("\n\n---\n\n");
                titles.add(g.title);
                String key = g.docRef + "|" + g.docSection;
                if (!seen.containsKey(key)) {
                    QuestionContext.Reference ref = new QuestionContext.Reference();
                    ref.setDocName(g.docRef);
                    ref.setSection(g.docSection);
                    ref.setRelevance("high");
                    refs.add(ref);
                    seen.put(key, true);
                }
            }
            reply.setSummary("📖 找到 " + matches.size() + " 个相关使用指南。");
            reply.setDetailedAnswer(sb.toString());
            QuestionContext.CapabilityMatch cm = new QuestionContext.CapabilityMatch();
            cm.setLevel("full_match");
            cm.setMatchedFeatures(titles);
            reply.setCapabilityMatch(cm);
            reply.setReferences(refs);
            reply.setActionItems(List.of(
                actionItem("选择需要的指南参考使用", "以上指南涵盖了您询问的功能用法，请根据具体场景选择。", "zero")
            ));
        }

        reply.setFinal(true);
        reply.setReplyRound(1);
        reply.setRepliedAt(ISO_FORMATTER.format(Instant.now()));
        ctx.setReply(reply);
        return ctx;
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "…";
    }

    private String buildNoGuideResponse(String question) {
        return "您询问的功能使用指南尚未编写。\n\n"
            + "**RAG 平台当前有以下使用指南**：\n\n"
            + "| 指南 | 接口/功能 |\n"
            + "|---|---|\n"
            + "| ragSearch | 语义检索（vector/keyword/title_tag/hybrid） |\n"
            + "| ragCreateTextItem | API 推送文本创建知识 |\n"
            + "| ragListKbs | 知识库列表查询 |\n"
            + "| ragGetItem | 获取知识对象详情 |\n"
            + "| ragGetItemChunks | 获取知识对象分块内容 |\n"
            + "| ragListFolderItems | 查询文件夹子对象 |\n"
            + "| ragAsk/ragGetReply | AI-to-AI 需求对齐通道 |\n"
            + "| 鉴权机制 | Bearer Token / SSO / Cookie |\n"
            + "| 新鲜度衰减 | freshnessPreset / decayModel 配置 |\n"
            + "| 标签过滤 | filters.tags 过滤检索 |\n"
            + "| 文档上传 | 文件上传与解析流程 |\n\n"
            + "> 💡 请用具体接口名或功能名重新提问，或直接查阅完整文档："
            + "RAG平台MCP接口文档（对外）.md、RAG平台HTTP接口文档（对外）.md";
    }

    private QuestionContext.ActionItem actionItem(String action, String detail, String effort) {
        QuestionContext.ActionItem item = new QuestionContext.ActionItem();
        item.setAction(action);
        item.setDetail(detail.length() > 200 ? detail.substring(0, 197) + "…" : detail);
        item.setEffort(effort);
        return item;
    }

    private static UsageGuideDef guide(String keywords, String title, String protocol, String content,
                                        String docRef, String docSection) {
        UsageGuideDef def = new UsageGuideDef();
        def.keywords = keywords;
        def.title = title;
        def.protocol = protocol;
        def.content = content;
        def.docRef = docRef;
        def.docSection = docSection;
        return def;
    }

    private static class UsageGuideDef {
        String keywords;
        String title;
        String protocol;  // MCP / HTTP / HTTP/MCP / 概念
        String content;
        String docRef;
        String docSection;
    }
}

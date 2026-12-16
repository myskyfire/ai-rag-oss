package com.airag.application.qa.handler;

import com.airag.application.qa.QuestionContext;

/**
 * 问题处理器接口 — Agent 扩展机制的核心。
 *
 * <p>每种 questionType 对应一个实现类。新增问题类型只需实现此接口并注册为 Spring Bean，
 * RagAgent 通过 Map 注入自动发现，无需修改框架代码。</p>
 *
 * <p>实现规范（详见设计文档 §5.4）：</p>
 * <ul>
 *   <li>读取真相源文档 — 根据文档索引 §1.1 找到问题领域的唯一真相源</li>
 *   <li>搜索源代码 — grep Controller/Service/Mapper 确认实际实现</li>
 *   <li>引用 Skill 定义 — 如 rag-integration Skill 中已有覆盖</li>
 *   <li>引用已有反馈 — feedback/ 目录中类似问题的分析结论</li>
 *   <li>标注不确定性 — 无法 100% 确定时标注置信度</li>
 *   <li>给出可操作的 actionItems — 接口名、参数、调用链示例</li>
 * </ul>
 *
 * @author RAG Team
 * @since 2026-07-26
 */
public interface QuestionHandler {

    /**
     * 该 Handler 处理的问题类型。
     * 返回值应与 MCP ragAsk 的 questionType 枚举值一一对应。
     *
     * @return 问题类型枚举值（如 "capability_inquiry"）
     */
    String supportedType();

    /**
     * 处理问题，生成结构化回复。
     *
     * <p>注意：当前阶段（Phase 1-2），Handler 的实现由外部 Claude Agent 驱动。
     * Java 侧的 Handler 主要用于：</p>
     * <ul>
     *   <li>定义问题类型 → 处理策略的映射</li>
     *   <li>提供问题分类和预处理逻辑</li>
     *   <li>为未来 Java 内嵌 Agent 预留扩展点</li>
     * </ul>
     *
     * @param ctx 问题上下文（含问题正文、类型、调用方信息等）
     * @return 同一个 QuestionContext，其中 reply 字段已填充
     */
    QuestionContext handle(QuestionContext ctx);
}

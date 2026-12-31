package com.airag.domain.kb.vo;

/**
 * 知识库配置视图对象。
 *
 * <p>设计依据：{@code RAG参数架构重构设计方案.md}</p>
 * <p>KB 级只保留基础设施模型配置，文档级参数（chunk/clean/search/answer）全部通过上传时的预设模版管理。</p>
 *
 * @author Copilot
 * @since 2026-06-23
 */
public class KbConfigVO {

    // ==================== KB 级模型配置 ====================

    /** Embedding 模型名称 */
    private String embeddingModel;

    /** Embedding 向量维度 */
    private Integer embeddingDimension;

    /** Reranker 模型名称 */
    private String rerankerModel;

    /** 文件处理模型名称（用于语义分块） */
    private String fileProcessingModel;

    /**
     * 是否启用语义分块（KB 级开关，需同时配置 fileProcessingModel）。
     * 开启后导入时可选「语义分块」策略；关闭或模型未配置时自动降级为段落分块。默认 false。
     */
    private Boolean enableSemanticChunk;

    /**
     * PDF/PPT 内嵌图片是否启用 VLM 描述 / OCR 增强（KB 级开关，需同时配置多模态模型）。
     * 默认 false；未开启时只生成图注占位，不调用视觉模型。
     */
    private Boolean enableEmbeddedImageVlm;

    /** 内嵌图片增强模式：describe（语义描述）/ ocr（文字提取），默认 describe。 */
    private String embeddedImageVlmMode;

    /** 单文档最多调用视觉模型的内嵌图片数，默认 20，范围 0~100。 */
    private Integer embeddedImageVlmMaxImages;

    /**
     * 是否启用图片向量化（KB 级开关，需配置多模态 Embedding 模型）。
     * 默认 false；开启后图片与文本映射到同一向量空间，由文本 query 直接召回图片。
     */
    private Boolean enableImageEmbedding;

    /** ASR 语音转写模型名称（用于音频入库） */
    private String asrModel;

    /**
     * 是否启用音频 ASR 转写（KB 级开关，需同时配置 asrModel）。
     * 默认 false；开启后 mp3/wav/m4a/flac/ogg/aac 经所选 ASR 模型转写为文本入库。
     */
    private Boolean enableAsr;

    /** LLM 问答模型名称 */
    private String llmModel;

    /** 多模态模型名称（用于图片 OCR 后的语义描述增强） */
    private String multimodalModel;

    /** 多模态 Embedding 模型名称（用于图片向量化） */
    private String multimodalEmbeddingModel;

    /** 图谱配置（JSON 字符串，包含 entityTypes/relationTypes/impactRules/extractionPromptExtra） */
    private String graphConfig;

    /**
     * 是否启用知识图谱（KB 级开关）。
     *
     * <p>关闭时不抽取实体、不写 Neo4j、查询时不做图谱召回/多跳，
     * 但历史图谱数据保留，重新开启即可恢复。与部署级 NEO4J_ENABLED 取 AND。
     * 默认 false。</p>
     */
    private Boolean enableGraph;

    /**
     * FAQ 优先阈值：FAQ 命中分数 ≥ 该值时直接用标准答案回答（跳过 LLM）。
     * 匹配分：标准问精确=10、标准问包含=7、相似问精确=6、相似问包含=5。
     * 默认 9.0（仅标准问精确匹配触发直接回答）；范围 6~10。
     */
    private Double faqPriorityThreshold;

    /**
     * LLM 思考模式（v2.1，页面开关）：富化场景（摘要/问题生成/图谱抽取）是否开启深度思考。
     * 默认 false（关闭更快）；null 表示未配置、沿用默认。问答场景由 llmThinkingQa 控制。
     */
    private Boolean llmThinkingEnrichment;

    /** LLM 思考模式：问答场景是否开启深度思考。默认 true；null 表示未配置、沿用默认。 */
    private Boolean llmThinkingQa;

    /**
     * 自定义元数据 schema（v2.2，KB 级配置，JSON 数组字符串）。
     *
     * <p>定义本知识库允许的结构化元数据字段，供文档详情/列表展示编辑与精确过滤使用。
     * 每个字段形如：</p>
     * <pre>
     * {"name":"project","label":"所属项目","type":"string|number|enum|date|boolean",
     *  "options":["A","B"],"required":false,"filterable":true,"description":"..."}
     * </pre>
     * <p>与标签（封闭集合、分类检索）分工：元数据是开放 schema，用于精确过滤与生命周期。
     * 存 KB ext_attrs 的 metadataSchema 键，null 表示未配置/不修改。默认 null。</p>
     */
    private String metadataSchema;

    /**
     * chunk 问题生成（v2.3，KB 级开关）：索引期为 chunk 自动生成候选问句，供 FAQ-first 召回。
     * 默认 false（有 LLM 成本，避免全库无差别消耗）；null 表示未配置、沿用默认。
     */
    private Boolean enableFaqGeneration;

    /** 每个 chunk 最多生成的候选问句数（1-5），默认 3；null 表示未配置。 */
    private Integer faqMaxQuestions;

    /**
     * 多路融合策略（KB 级默认）：weighted（默认，归一化加权）/ rrf（按排名融合）。
     * null 表示未配置、沿用系统默认加权。单次检索可用 SearchRequest.fusionStrategy 覆盖。
     */
    private String fusionStrategy;

    // ==================== 配置版本 ====================

    /** 配置版本标识 */
    private String configVersion;

    // ==================== getters/setters ====================

    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }

    public Integer getEmbeddingDimension() { return embeddingDimension; }
    public void setEmbeddingDimension(Integer embeddingDimension) { this.embeddingDimension = embeddingDimension; }

    public String getRerankerModel() { return rerankerModel; }
    public void setRerankerModel(String rerankerModel) { this.rerankerModel = rerankerModel; }

    public String getFileProcessingModel() { return fileProcessingModel; }
    public void setFileProcessingModel(String fileProcessingModel) { this.fileProcessingModel = fileProcessingModel; }

    public Boolean getEnableSemanticChunk() { return enableSemanticChunk; }
    public void setEnableSemanticChunk(Boolean enableSemanticChunk) { this.enableSemanticChunk = enableSemanticChunk; }

    public Boolean getEnableEmbeddedImageVlm() { return enableEmbeddedImageVlm; }
    public void setEnableEmbeddedImageVlm(Boolean enableEmbeddedImageVlm) { this.enableEmbeddedImageVlm = enableEmbeddedImageVlm; }

    public String getEmbeddedImageVlmMode() { return embeddedImageVlmMode; }
    public void setEmbeddedImageVlmMode(String embeddedImageVlmMode) { this.embeddedImageVlmMode = embeddedImageVlmMode; }

    public Integer getEmbeddedImageVlmMaxImages() { return embeddedImageVlmMaxImages; }
    public void setEmbeddedImageVlmMaxImages(Integer embeddedImageVlmMaxImages) { this.embeddedImageVlmMaxImages = embeddedImageVlmMaxImages; }

    public Boolean getEnableImageEmbedding() { return enableImageEmbedding; }
    public void setEnableImageEmbedding(Boolean enableImageEmbedding) { this.enableImageEmbedding = enableImageEmbedding; }

    public String getAsrModel() { return asrModel; }
    public void setAsrModel(String asrModel) { this.asrModel = asrModel; }

    public Boolean getEnableAsr() { return enableAsr; }
    public void setEnableAsr(Boolean enableAsr) { this.enableAsr = enableAsr; }

    public String getLlmModel() { return llmModel; }
    public void setLlmModel(String llmModel) { this.llmModel = llmModel; }

    public String getMultimodalModel() { return multimodalModel; }
    public void setMultimodalModel(String multimodalModel) { this.multimodalModel = multimodalModel; }

    public String getMultimodalEmbeddingModel() { return multimodalEmbeddingModel; }
    public void setMultimodalEmbeddingModel(String multimodalEmbeddingModel) { this.multimodalEmbeddingModel = multimodalEmbeddingModel; }

    public String getGraphConfig() { return graphConfig; }
    public void setGraphConfig(String graphConfig) { this.graphConfig = graphConfig; }

    public Boolean getEnableGraph() { return enableGraph; }
    public void setEnableGraph(Boolean enableGraph) { this.enableGraph = enableGraph; }

    public Double getFaqPriorityThreshold() { return faqPriorityThreshold; }
    public void setFaqPriorityThreshold(Double faqPriorityThreshold) { this.faqPriorityThreshold = faqPriorityThreshold; }

    public Boolean getLlmThinkingEnrichment() { return llmThinkingEnrichment; }
    public void setLlmThinkingEnrichment(Boolean llmThinkingEnrichment) { this.llmThinkingEnrichment = llmThinkingEnrichment; }

    public Boolean getLlmThinkingQa() { return llmThinkingQa; }
    public void setLlmThinkingQa(Boolean llmThinkingQa) { this.llmThinkingQa = llmThinkingQa; }

    public String getMetadataSchema() { return metadataSchema; }
    public void setMetadataSchema(String metadataSchema) { this.metadataSchema = metadataSchema; }

    public Boolean getEnableFaqGeneration() { return enableFaqGeneration; }
    public void setEnableFaqGeneration(Boolean enableFaqGeneration) { this.enableFaqGeneration = enableFaqGeneration; }

    public Integer getFaqMaxQuestions() { return faqMaxQuestions; }
    public void setFaqMaxQuestions(Integer faqMaxQuestions) { this.faqMaxQuestions = faqMaxQuestions; }

    public String getFusionStrategy() { return fusionStrategy; }
    public void setFusionStrategy(String fusionStrategy) { this.fusionStrategy = fusionStrategy; }

    public String getConfigVersion() { return configVersion; }
    public void setConfigVersion(String configVersion) { this.configVersion = configVersion; }
}

package com.airag.domain.system.vo;

import java.util.List;

/**
 * 模型注册表 VO，供前端下拉框渲染。
 */
public class ModelRegistryVO {

    private List<ModelOption> embedding;
    private List<ModelOption> reranker;
    /** 文件处理模型列表（语义分块等） */
    private List<ModelOption> fileProcessing;
    /** LLM 模型列表 */
    private List<ModelOption> llm;
    /** 多模态模型列表（用于图片语义描述） */
    private List<ModelOption> multimodal;
    /** 多模态 Embedding 模型列表（用于图片向量化） */
    private List<ModelOption> multimodalEmbedding;
    /** ASR 语音转写模型列表（用于音频入库） */
    private List<ModelOption> asr;

    public List<ModelOption> getEmbedding() { return embedding; }
    public void setEmbedding(List<ModelOption> embedding) { this.embedding = embedding; }
    public List<ModelOption> getReranker() { return reranker; }
    public void setReranker(List<ModelOption> reranker) { this.reranker = reranker; }
    public List<ModelOption> getFileProcessing() { return fileProcessing; }
    public void setFileProcessing(List<ModelOption> fileProcessing) { this.fileProcessing = fileProcessing; }
    public List<ModelOption> getLlm() { return llm; }
    public void setLlm(List<ModelOption> llm) { this.llm = llm; }
    public List<ModelOption> getMultimodal() { return multimodal; }
    public void setMultimodal(List<ModelOption> multimodal) { this.multimodal = multimodal; }
    public List<ModelOption> getMultimodalEmbedding() { return multimodalEmbedding; }
    public void setMultimodalEmbedding(List<ModelOption> multimodalEmbedding) { this.multimodalEmbedding = multimodalEmbedding; }
    public List<ModelOption> getAsr() { return asr; }
    public void setAsr(List<ModelOption> asr) { this.asr = asr; }

    public static class ModelOption {
        private String value;
        private String label;
        /** Embedding 类模型的向量维度（来自 kb_model.default_dimension），供 KB 配置页只读展示 */
        private Integer defaultDimension;

        public ModelOption() {}
        public ModelOption(String value, String label) {
            this.value = value;
            this.label = label;
        }
        public ModelOption(String value, String label, Integer defaultDimension) {
            this.value = value;
            this.label = label;
            this.defaultDimension = defaultDimension;
        }

        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public Integer getDefaultDimension() { return defaultDimension; }
        public void setDefaultDimension(Integer defaultDimension) { this.defaultDimension = defaultDimension; }
    }
}

package com.airag.domain.search.port;

import com.airag.domain.search.vo.SearchHitVO;
import java.util.List;
import java.util.Map;

/**
 * 向量库端口（domain 层定义的依赖倒置端口）。
 *
 * <p>检索领域通过该端口做向量召回，不感知具体向量库实现（Qdrant / Milvus / pgvector）。
 * 具体实现位于 infrastructure 层，由 Spring 按唯一实现自动注入。</p>
 *
 * <p>参数语义为<b>中立的业务过滤条件</b>：{@code filters} / {@code exclude} 的 key 是
 * 过滤白名单中的业务字段（knowledgeTypes / tags / status / parentId / extAttrs），
 * 由实现类内部翻译成各自后端的 DSL（如 Qdrant 的 must/must_not、Milvus 的表达式）。</p>
 */
public interface VectorStore {

    /**
     * 向量语义检索。
     *
     * @param query          查询文本（或 HyDE 假设文档）
     * @param kbIds          限定知识库 ID 列表（可为 null）
     * @param itemIds        限定知识对象 ID 列表（可为 null）
     * @param topK           最大返回数
     * @param filters        正向过滤条件（业务白名单字段，可为 null）
     * @param exclude        排除过滤条件（业务白名单字段，可为 null）
     * @param embeddingModel 知识库级 embedding 模型（优先使用，为 null 时回退全局配置）
     * @return 向量召回结果
     */
    List<SearchHitVO> vectorSearch(String query, List<Long> kbIds, List<String> itemIds, int topK,
                                   Map<String, Object> filters, Map<String, Object> exclude,
                                   String embeddingModel);
}

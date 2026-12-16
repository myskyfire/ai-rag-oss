package com.airag.domain.search.port;

import com.airag.domain.search.dto.SearchRequest;
import com.airag.domain.search.vo.SearchHitVO;
import java.util.List;
import java.util.Map;

/**
 * 词法检索端口（domain 层定义的依赖倒置端口，与 {@link VectorStore} 对称）。
 *
 * <p>检索领域通过该端口做关键词类召回，不感知具体后端实现（OpenSearch / Elasticsearch / Doris ...）。
 * 当前唯一实现为 infrastructure 层的 {@code OpenSearchGateway}；后续如需新增词法后端，
 * 只需实现本接口，无需改动检索领域代码。</p>
 *
 * <p>与 {@link VectorStore} 的职责边界：</p>
 * <ul>
 *   <li>{@link VectorStore}：向量语义召回（embedding + 向量库）</li>
 *   <li>本接口：词法召回（BM25 / 标题 / 标签等倒排索引能力）</li>
 * </ul>
 *
 * <p>参数语义与 {@link VectorStore} 一致：{@code filters} 为业务过滤条件，
 * 由实现类内部翻译成各自后端的 DSL。</p>
 */
public interface LexicalStore {

    /**
     * 关键词检索（keyword 单一快速路径）：按请求 + 改写查询词检索。
     *
     * @param request      检索请求（提供 limit / kbIds / itemIds）
     * @param rewriteQuery 改写后的查询词
     * @return 词法召回结果
     */
    List<SearchHitVO> searchByQuery(SearchRequest request, String rewriteQuery);

    /**
     * BM25 正文召回（多路召回内部使用）。
     *
     * @param query   查询词
     * @param kbIds   限定知识库 ID 列表（可为 null）
     * @param itemIds 限定知识对象 ID 列表（可为 null）
     * @param limit   最大返回数
     * @param filters 业务过滤条件（可为 null）
     * @return BM25 召回结果
     */
    List<SearchHitVO> searchByQuery(String query, List<Long> kbIds, List<String> itemIds, int limit,
                                    Map<String, Object> filters);

    /**
     * 标题召回。
     *
     * @param query   查询词
     * @param kbIds   限定知识库 ID 列表（可为 null）
     * @param itemIds 限定知识对象 ID 列表（可为 null）
     * @param limit   最大返回数
     * @param filters 业务过滤条件（可为 null）
     * @return 标题召回结果
     */
    List<SearchHitVO> searchByTitle(String query, List<Long> kbIds, List<String> itemIds, int limit,
                                    Map<String, Object> filters);

    /**
     * 标签召回。
     *
     * @param query   查询词
     * @param kbIds   限定知识库 ID 列表（可为 null）
     * @param itemIds 限定知识对象 ID 列表（可为 null）
     * @param limit   最大返回数
     * @param filters 业务过滤条件（可为 null）
     * @return 标签召回结果
     */
    List<SearchHitVO> searchByTags(String query, List<Long> kbIds, List<String> itemIds, int limit,
                                   Map<String, Object> filters);
}

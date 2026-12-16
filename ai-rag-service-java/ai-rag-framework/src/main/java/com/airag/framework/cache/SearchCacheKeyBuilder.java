package com.airag.framework.cache;

import cn.hutool.crypto.digest.DigestUtil;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 检索缓存键计算器。
 *
 * <p>设计依据：{@code RAG企业级能力补齐实施方案拆解.md} 能力 1「缓存键设计」。</p>
 *
 * <p>键结构：</p>
 * <pre>
 * rag:search:v1:{kbScopeHash}:{queryHash}:{paramsHash}:{aclVersion}
 * </pre>
 *
 * <p>为什么权限维度用 <b>aclVersion</b> 而不是 userId：</p>
 * <ul>
 *   <li>用 userId 做键的一部分，权限回收后无法批量失效——只能等 TTL 自然过期，
 *       期间被回收的用户仍能命中旧缓存，属于越权。</li>
 *   <li>用版本号，权限变更时把版本号 +1，所有旧键自然失效，无需 SCAN+DEL。
 *       这也与项目已有的 alias 切换 / effective_version 一致性思路同源。</li>
 * </ul>
 *
 * <p><b>参与哈希的维度必须覆盖所有"会改变结果集"的输入</b>。少算一个维度 = 返回错误结果，
 * 比缓存不生效严重得多。新增检索参数时务必同步 {@link #paramsSignature}。</p>
 */
@Component
public class SearchCacheKeyBuilder {

    /** 哈希截断长度：16 位十六进制 = 64 bit，碰撞概率在缓存规模下可忽略，同时控制键长度。 */
    private static final int HASH_LEN = 16;

    /**
     * 计算完整缓存键。
     *
     * @param kbIds          归一化（排序去重后）的知识库 ID 列表，可为 null 表示不限库
     * @param rawQuery       原始 query（内部会做归一化：去首尾空白、折叠连续空白）
     * @param params         影响结果集的检索参数快照
     * @param aclVersion     该用户在该库范围内的权限版本号
     * @param contentVersion 该库范围内的内容版本号
     * @return 完整 Redis 键
     */
    public String buildKey(List<Long> kbIds, String rawQuery, Map<String, Object> params,
                           long aclVersion, long contentVersion) {
        String kbScope = hash(normalizeKbScope(kbIds));
        String query = hash(normalizeQuery(rawQuery));
        String paramsHash = hash(paramsSignature(params));
        return SearchCacheGateway.KEY_PREFIX + kbScope + ":" + query + ":" + paramsHash
                + ":" + aclVersion + ":" + contentVersion;
    }

    /**
     * 知识库范围归一化：排序 + 去重，保证同一范围的不同顺序得到同一个键。
     *
     * @return 形如 {@code "1,2,3"} 的稳定字符串；空集合返回 {@code "*"} 表示"全部库"
     */
    public String normalizeKbScope(Collection<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return "*";
        }
        List<Long> sorted = new ArrayList<>(kbIds);
        sorted.removeIf(java.util.Objects::isNull);
        if (sorted.isEmpty()) {
            return "*";
        }
        Collections.sort(sorted);
        // 去重
        StringBuilder sb = new StringBuilder();
        Long prev = null;
        for (Long id : sorted) {
            if (prev != null && prev.equals(id)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
            prev = id;
        }
        return sb.toString();
    }

    /**
     * query 归一化：只做不改变语义的整形（去首尾空白、折叠连续空白、统一小写）。
     *
     * <p>注意<b>不要</b>做同义词改写或去停用词——那会让"苹果 手机"和"苹果手机"共用缓存，
     * 属于语义等价判断，应由 query rewrite 层负责，不能在缓存键里隐式做。</p>
     */
    public String normalizeQuery(String rawQuery) {
        if (rawQuery == null) {
            return "";
        }
        return rawQuery.strip().replaceAll("\\s+", " ").toLowerCase();
    }

    /**
     * 检索参数签名：把所有影响结果集的参数拼成稳定字符串。
     *
     * <p>参数顺序固定（{@link LinkedHashMap} 由调用方保证），缺失值统一写 {@code -}，
     * 避免 null 与"未传"产生不同键。</p>
     */
    public String paramsSignature(Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Object> entry : new LinkedHashMap<>(params).entrySet()) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(entry.getKey()).append('=');
            Object value = entry.getValue();
            sb.append(value == null ? "-" : String.valueOf(value));
        }
        return sb.toString();
    }

    private static String hash(String input) {
        String hex = DigestUtil.sha256Hex(input.getBytes(StandardCharsets.UTF_8));
        return hex.substring(0, HASH_LEN);
    }

    /** 供调用方构造参数快照时使用的固定顺序键名，防止各处参数顺序不一致导致缓存永不命中。 */
    public static List<String> paramKeyOrder() {
        return List.of(
                "searchMode", "searchIntent", "limit", "needRerank",
                "vectorTopK", "bm25TopK", "titleTopK", "entityTopK", "tagTopK", "rerankTopN",
                "vectorWeight", "bm25Weight", "titleWeight", "entityWeight", "tagWeight",
                "scoreThreshold", "resultView", "returnFields", "contextWindow",
                "freshnessPreset", "minFreshness", "itemIds", "relationshipExpansion");
    }
}

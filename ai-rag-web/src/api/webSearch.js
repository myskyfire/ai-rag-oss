import API from "@/api/request/platform";

// ============ 联网搜索 Provider 配置 ============

/** 列出当前用户的搜索引擎实例 */
export const listWebSearchProviders = () => API.get("/rag/web-search/providers");

/** 可用引擎类型（动态表单） */
export const listWebSearchProviderTypes = () => API.get("/rag/web-search/provider-types");

/** 新增实例 */
export const createWebSearchProvider = (data) =>
  API.post("/rag/web-search/providers", data);

/** 更新实例（apiKey 留空表示不修改） */
export const updateWebSearchProvider = (providerId, data) =>
  API.put(`/rag/web-search/providers/${providerId}`, data);

/** 删除实例 */
export const deleteWebSearchProvider = (providerId) =>
  API.delete(`/rag/web-search/providers/${providerId}`);

/** 设为默认 */
export const setDefaultWebSearchProvider = (providerId) =>
  API.post(`/rag/web-search/providers/${providerId}/default`);

/** 测试已保存实例连通性 */
export const testWebSearchProvider = (providerId) =>
  API.post(`/rag/web-search/providers/${providerId}/test`);

/** 测试未保存的原始参数连通性 */
export const testWebSearchRaw = (data) =>
  API.post("/rag/web-search/test", data);

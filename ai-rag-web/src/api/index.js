import API from "./request/platform";

// ============ 团队管理 ============

/** 创建团队（创建者自动成为 owner） */
export const createTeam = (data) => API.post("/rag/teams", data);

/** 凭邀请码加入团队 */
export const joinTeamByInvite = (inviteCode) =>
  API.post("/rag/teams/join-by-invite", { inviteCode });

/** 退出团队 */
export const leaveTeam = (teamId) => API.post(`/rag/teams/${teamId}/leave`);

/** 我加入的团队（创建知识库时的团队选择器数据源） */
export const getMyTeams = () => API.get("/rag/teams/mine");

/** 当前登录用户（含当前工作空间 teamId、memberships），用于展示建库归属 */
export const getUserInfo = () => API.get("/rag/auth/userinfo");

/** 团队详情（仅成员） */
export const getTeam = (teamId) => API.get(`/rag/teams/${teamId}`);

/** 团队成员（仅成员） */
export const getTeamMembers = (teamId) => API.get(`/rag/teams/${teamId}/members`);

/** 生成团队邀请码 */
export const createTeamInvite = (teamId, data = {}) =>
  API.post(`/rag/teams/${teamId}/invites`, data);

/** 团队邀请码列表 */
export const getTeamInvites = (teamId) =>
  API.get(`/rag/teams/${teamId}/invites`);

/** 停用团队邀请码 */
export const disableTeamInvite = (teamId, inviteId) =>
  API.post(`/rag/teams/${teamId}/invites/${inviteId}/disable`);

/** 团队审批开关：是否需要审批（缺省/未配置时为 true，默认开） */
export const getTeamReviewRequired = (teamId) =>
  API.get(`/rag/teams/${teamId}/settings/review`);

/** 团队审批开关：设置是否需要审批（仅团队 ADMIN+） */
export const setTeamReviewRequired = (teamId, required) =>
  API.put(`/rag/teams/${teamId}/settings/review`, null, { params: { required: !!required } });

/** 团队级 S3 存储后端配置（仅团队 ADMIN+） */
export const getTeamStorageBackend = (teamId) =>
  API.get(`/rag/teams/${teamId}/settings/storage-backend`);
export const saveTeamStorageBackend = (teamId, data) =>
  API.put(`/rag/teams/${teamId}/settings/storage-backend`, data);
export const deleteTeamStorageBackend = (teamId) =>
  API.delete(`/rag/teams/${teamId}/settings/storage-backend`);
export const testTeamStorageBackend = (teamId, data) =>
  API.post(`/rag/teams/${teamId}/settings/storage-backend/test`, data);

/** 修改成员角色（ADMIN+，防提权）：memberRole = owner/admin/member/readonly */
export const updateMemberRole = (teamId, userId, memberRole) =>
  API.put(`/rag/teams/${teamId}/members/${userId}/role`, { memberRole });
/** 移除成员（ADMIN+，不能移除 owner） */
export const removeTeamMember = (teamId, userId) =>
  API.delete(`/rag/teams/${teamId}/members/${userId}`);
/** 任命管理员（仅 owner） */
export const appointAdmin = (teamId, userId) =>
  API.post(`/rag/teams/${teamId}/admins/${userId}`);
/** 撤销管理员（仅 owner） */
export const revokeAdmin = (teamId, userId) =>
  API.delete(`/rag/teams/${teamId}/admins/${userId}`);
/** 转让所有权（仅 owner，需确认） */
export const transferTeamOwner = (teamId, newOwnerId, confirm = true) =>
  API.post(`/rag/teams/${teamId}/transfer`, { newOwnerId, confirm });

// ============ 文档审批流 ============

/** 待审条目列表（分页，可按团队/知识库筛选）——需后端提供，见交接清单 */
export const listPendingReviews = (params) =>
  API.get("/rag/review/pending", { params });

/** 提交审批（draft → in_review） */
export const submitReview = (itemId) =>
  API.post(`/rag/review/${itemId}/submit`);

/** 审批通过（in_review → published） */
export const approveReview = (itemId, comment) =>
  API.post(`/rag/review/${itemId}/approve`, { comment: comment || "" });

/** 审批驳回（in_review → draft） */
export const rejectReview = (itemId, comment) =>
  API.post(`/rag/review/${itemId}/reject`, { comment: comment || "" });

/** 审批历史 */
export const getReviewHistory = (itemId) =>
  API.get(`/rag/review/${itemId}/history`);

/** 查询预审扫描报告（方案乙确认卡 / 审批弹窗展示） */
export const getScanReport = (itemId) =>
  API.get(`/rag/review/${itemId}/scan-report`);

/** 上传者确认扫描结果：action=continue（坚持上传）/ cancel（取消并回退） */
export const confirmScan = (itemId, action) =>
  API.post(`/rag/review/${itemId}/confirm-scan`, { action });

// ============ 删除审批流 ============
/** 待删除审批列表 */
export const listPendingDelete = (params) =>
  API.get("/rag/review/pending-delete", { params });
/** 批准删除（真正删除条目） */
export const approveDelete = (itemId, comment) =>
  API.post(`/rag/review/${itemId}/approve-delete`, { comment: comment || "" });
/** 驳回删除申请（恢复已发布） */
export const cancelDelete = (itemId, comment) =>
  API.post(`/rag/review/${itemId}/cancel-delete`, { comment: comment || "" });

// ============ FAQ 审批流 ============

/** 待审 FAQ 列表（分页，可按团队/知识库筛选） */
export const listPendingFaqReviews = (params) =>
  API.get("/rag/faq-review/pending", { params });

/** FAQ 审批通过（in_review → published） */
export const approveFaqReview = (faqId, comment) =>
  API.post(`/rag/faq-review/${faqId}/approve`, { comment: comment || "" });

/** FAQ 审批驳回（in_review → draft） */
export const rejectFaqReview = (faqId, comment) =>
  API.post(`/rag/faq-review/${faqId}/reject`, { comment: comment || "" });

/** FAQ 审批历史 */
export const getFaqReviewHistory = (faqId) =>
  API.get(`/rag/faq-review/${faqId}/history`);

// ============ 知识库管理 ============

/** 查询知识库列表 */
export const getKbList = (params) =>
  API.get("/rag/kbs", { params });

/** 查询知识库详情 */
export const getKbDetail = (kbId) =>
  API.get(`/rag/kbs/${kbId}`);

/** 新增知识库 */
export const createKb = (data) =>
  API.post("/rag/kbs", data);

/** 更新知识库 */
export const updateKb = (kbId, data) =>
  API.put(`/rag/kbs/${kbId}`, data);

/** 删除知识库 */
export const deleteKb = (kbId) =>
  API.delete(`/rag/kbs/${kbId}`);

/** 获取知识库全量图谱数据（节点+边）；默认仅自动抽取图，可显式选择声明式来源。 */
export const getGraphData = (kbId, params) =>
  API.get(`/rag/kbs/${kbId}/graph`, { params });

/** 通用图谱分析查询；仅调用 Java 控制面公开接口。 */
export const graphQuery = (data) =>
  API.post("/rag/graph-query", data);

export const getGraphEntityNames = (kbId, keyword = "") =>
  API.get("/rag/graph-query/entities", { params: { kbId, keyword } });

/** 预校验当前知识库的声明式关系 manifest，不写入图数据库。 */
export const validateRelationshipSource = (kbId, manifest) =>
  API.post(`/rag/kbs/${kbId}/relationship-sources/validate`, manifest);

/** 同步当前知识库的声明式关系 manifest；dryRun=true 时不写入图数据库。 */
export const syncRelationshipSource = (kbId, manifest, dryRun = false) =>
  API.post(`/rag/kbs/${kbId}/relationship-sources/sync`, manifest, { params: { dryRun } });

/** 查询已登记的关系来源与同步历史；同步历史不是异步任务。 */
export const getRelationshipSources = (kbId, params) =>
  API.get(`/rag/kbs/${kbId}/relationship-sources`, { params });

/** 使用服务端保存的受控 manifest 重放关系来源；不接受浏览器自定义 manifest。 */
export const rerunRelationshipSource = (kbId, sourceId, dryRun = false) =>
  API.post(`/rag/kbs/${kbId}/relationship-sources/${sourceId}/rerun`, null, { params: { dryRun } });

/** 查询知识库配置 */
export const getKbConfig = (kbId) =>
  API.get(`/rag/kbs/${kbId}/config`);

/** 更新知识库配置 */
export const updateKbConfig = (kbId, data) =>
  API.put(`/rag/kbs/${kbId}/config`, data);

// ============ 知识库成员管理 ============

/** 查询知识库成员列表 */
export const getKbMembers = (kbId) =>
  API.get(`/rag/kbs/${kbId}/members`);

/** 添加知识库成员 */
export const addKbMember = (kbId, data) =>
  API.post(`/rag/kbs/${kbId}/members`, data);

/** 移除知识库成员 */
export const removeKbMember = (kbId, userId) =>
  API.delete(`/rag/kbs/${kbId}/members/${userId}`);

/** 分块预览 */
export const previewChunks = (kbId, data) =>
  API.post(`/rag/kbs/${kbId}/preview-chunks`, data);

// ============ 系统 ============

/** 获取可用模型注册表 */
export const getModelRegistry = () =>
  API.get("/rag/system/models");

/** 获取 RAG 参数预设模版列表 */
export const getPresets = () =>
  API.get("/rag/system/presets");

/** 获取图谱配置预设模版列表 */
export const getGraphConfigPresets = () =>
  API.get("/rag/system/graph-config-presets");

/** 问答能力开关：查看多模态等开关的当前生效值与配置默认值 */
export const getQaSettings = () =>
  API.get("/rag/system/qa-settings");

/** 问答能力开关：设置一个开关（仅管理员），key 见后端白名单 */
export const setQaSetting = (key, value) =>
  API.post("/rag/system/qa-settings", null, { params: { key, value } });

// ============ 模型管理 (Admin) ============

/** 查询模型列表（可选按类型过滤） */
export const getModelList = (params) =>
  API.get("/rag/models", { params });

/** 查询单个模型 */
export const getModelDetail = (id) =>
  API.get(`/rag/models/${id}`);

/** 创建模型 */
export const createModel = (data) =>
  API.post("/rag/models", data);

/** 更新模型 */
export const updateModel = (id, data) =>
  API.put(`/rag/models/${id}`, data);

/** 禁用模型 */
export const deleteModel = (id) =>
  API.delete(`/rag/models/${id}`);

/** 设为默认模型 */
export const setModelDefault = (id) =>
  API.put(`/rag/models/${id}/default`);

/** 取消默认模型 */
export const cancelModelDefault = (id) =>
  API.delete(`/rag/models/${id}/default`);

/** 测试模型连通性（已保存的模型） */
export const testModelConnection = (id) =>
  API.post(`/rag/models/${id}/test`);

/** 保存前用临时参数测试模型连通性（不落库，明文 key 仅本次使用） */
export const testModelConnectionDraft = (data) =>
  API.post("/rag/models/test", data);

/** 拉取远程可用模型列表（baseUrl + apiKey） */
export const discoverModels = (data) =>
  API.post("/rag/models/discover", data);

// ============ 资源级 ACL 规则 ============

/** 查询某资源的 ACL 规则 */
export const getAclRules = (resourceType, resourceId) =>
  API.get("/rag/acl-rules", { params: { resourceType, resourceId } });

/** 创建 ACL 规则 */
export const createAclRule = (data) =>
  API.post("/rag/acl-rules", data);

/** 删除 ACL 规则 */
export const deleteAclRule = (ruleId) =>
  API.delete(`/rag/acl-rules/${ruleId}`);

// ============ 知识对象管理 ============

/** 查询知识对象列表 */
export const getItemList = (params) =>
  API.get("/rag/items", { params });

/** 查询知识对象详情 */
export const getItemDetail = (itemId) =>
  API.get(`/rag/items/${itemId}`);

/** 新增知识对象 */
export const createItem = (data) =>
  API.post("/rag/items", data);

/** 人工录入（JSON body） */
export const createManualItem = (data) =>
  API.post("/rag/items", data, {
    headers: { "Content-Type": "application/json" },
  });

/** 更新知识对象 */
export const updateItem = (itemId, data) =>
  API.put(`/rag/items/${itemId}`, data);

/** 逻辑删除知识对象 */
export const deleteItem = (itemId) =>
  API.delete(`/rag/items/${itemId}`);

/** 查询知识对象分片 */
export const getItemChunks = (itemId, params) =>
  API.get(`/rag/items/${itemId}/chunks`, { params });

/** 更新切片内容 */
export const updateChunk = (itemId, chunkId, data) =>
  API.put(`/rag/items/${itemId}/chunks/${chunkId}`, data);

/** 删除切片 */
export const deleteChunk = (itemId, chunkId) =>
  API.delete(`/rag/items/${itemId}/chunks/${chunkId}`);

/** 查询切片历史修订快照 */
export const getChunkRevisions = (itemId, chunkId) =>
  API.get(`/rag/items/${itemId}/chunks/${chunkId}/revisions`);

/** 回滚切片到指定快照 */
export const rollbackChunk = (itemId, chunkId, revisionId) =>
  API.post(`/rag/items/${itemId}/chunks/${chunkId}/rollback/${revisionId}`);

/** 批量重解析知识库 */
export const reparseKnowledgeItems = (data) =>
  API.post("/rag/items/reparse", data);

/** 获取源文件文本内容（页面内预览） */
export const getRawContent = (itemId) =>
  API.get(`/rag/items/${itemId}/raw-content`);

/** 创建文件夹 */
export const createFolder = (data) =>
  API.post("/rag/items/folders", data);

/** 获取文件夹层级路径（面包屑） */
export const getPathChain = (itemId) =>
  API.get(`/rag/items/${itemId}/paths`);

/** 创建知识库文件夹 */
export const createKbFolder = (data) =>
  API.post("/rag/kbs/folders", data);

/** 获取知识库文件夹层级路径（面包屑） */
export const getKbPaths = (kbId) =>
  API.get(`/rag/kbs/${kbId}/paths`);

/** 查询知识对象版本 */
export const getItemVersions = (itemId) =>
  API.get(`/rag/items/${itemId}/versions`);

/** 回滚知识对象到历史版本 */
export const rollbackItem = (itemId, data) =>
  API.post(`/rag/items/${itemId}/rollback`, data);

/** 取消尚未到点的版本定时生效排期（作者/管理员） */
export const cancelSchedule = (itemId, versionNo) =>
  API.post(`/rag/items/${itemId}/versions/${versionNo}/cancel-schedule`);

/** 文件上传（创建知识对象） */
export const uploadFile = (formData, onProgress) =>
  API.post("/rag/items", formData, {
    headers: { "Content-Type": "multipart/form-data" },
    onUploadProgress: onProgress,
  });

/** 上传前重复预检（方案乙前置硬卡）：只传 kbId + MD5，不传文件 */
export const checkDuplicate = (kbId, md5) =>
  API.post("/rag/items/check-duplicate", null, { params: { kbId, md5 } });

/** 导入单个公开 URL（服务端执行安全抓取） */
export const importUrlItem = (data) =>
  API.post("/rag/items/import-url", data);

// ============ 导入预览 ============

/** 文件上传真实解析预览 */
export const previewFile = (formData) =>
  API.post("/rag/import-previews/file", formData, {
    headers: { "Content-Type": "multipart/form-data" },
  });

/** 文本真实解析预览 */
export const previewText = (data) =>
  API.post("/rag/import-previews/text", data);

/** URL 真实解析预览（服务端受控抓取） */
export const previewUrl = (data) =>
  API.post("/rag/import-previews/url", data);

/** 查询预览结果 */
export const getImportPreview = (previewId) =>
  API.get(`/rag/import-previews/${previewId}`);

/** 确认导入 */
export const commitImportPreview = (previewId, data) =>
  API.post(`/rag/import-previews/${previewId}/commit`, data);

/** 替换文件（更新知识对象内容） */
export const replaceFile = (itemId, formData, onProgress) =>
  API.put(`/rag/items/${itemId}`, formData, {
    headers: { "Content-Type": "multipart/form-data" },
    onUploadProgress: onProgress,
  });

/** 获取指定版本的原始文本内容（用于 diff 对比） */
export const getVersionRawContent = (itemId, versionNo) =>
  API.get(`/rag/items/${itemId}/versions/${versionNo}/raw-content`);

// ==================== 标签集合（KB 级） ====================

/** 查询知识库标签集合（含文档数），可按名称关键字过滤 */
export const listKbTags = (kbId, keyword) =>
  API.get(`/rag/kbs/${kbId}/tags`, { params: keyword ? { keyword } : {} });

/** 创建标签 */
export const createKbTag = (kbId, data) =>
  API.post(`/rag/kbs/${kbId}/tags`, data);

/** 修改标签 */
export const updateKbTag = (kbId, tagId, data) =>
  API.put(`/rag/kbs/${kbId}/tags/${tagId}`, data);

/** 删除标签（仅删字典项） */
export const deleteKbTag = (kbId, tagId) =>
  API.delete(`/rag/kbs/${kbId}/tags/${tagId}`);

/** 移动知识对象到目标文件夹 */
export const moveItem = (itemId, data) =>
  API.put(`/rag/items/${itemId}/move`, data);

/** 重命名知识对象 */
export const renameItem = (itemId, data) =>
  API.put(`/rag/items/${itemId}/rename`, data);

/** 触发知识对象重建索引 */
export const reindexItem = (itemId) =>
  API.post(`/rag/items/${itemId}/reindex`);

// ============ 检索 ============

/** 检索接口 */
export const searchData = (data) =>
  API.post("/rag/search", data);

/** 问答接口（检索+LLM） */
export const askData = (data) =>
  API.post("/rag/ask", data);

/** 把浏览器 File 转成 { base64, mime }（data URI 前缀保留，服务端会解析）。 */
export const fileToImageInput = (file) =>
  new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve({ base64: reader.result, mime: file.type || "image/png" });
    reader.onerror = reject;
    reader.readAsDataURL(file);
  });

// ============ 任务中心 ============

/** 查询任务列表 */
// 结构化导出（后端 JSON/CSV，带 KB 权限过滤）
export const exportKnowledge = (params) =>
  API.get("/rag/export", { params, responseType: "blob" });

export const getTaskList = (params) =>
  API.get("/rag/tasks", { params });

/** 查询任务状态聚合统计 */
export const getTaskSummary = () =>
  API.get("/rag/tasks/summary");

/** 查询任务详情 */
export const getTaskDetail = (taskId) =>
  API.get(`/rag/tasks/${taskId}`);

/** 重试任务 */
export const retryTask = (taskId) =>
  API.post(`/rag/tasks/${taskId}/retry`);

/** 取消任务 */
export const cancelTask = (taskId) =>
  API.post(`/rag/tasks/${taskId}/cancel`);

/** 忽略失败任务（不再自动重试、不计入失败告警） */
export const ignoreTask = (taskId) =>
  API.post(`/rag/tasks/${taskId}/ignore`);

/** 查询单个文档的入库进度（含阶段时间线，用户可见） */
export const getDocumentProgress = (itemId) =>
  API.get(`/rag/tasks/documents/${itemId}/progress`);

/** 批量查询文档进度（上传任务面板用） */
export const getDocumentProgressBatch = (itemIds) =>
  API.post("/rag/tasks/documents/progress-batch", itemIds);

/** 管理员查询任务阶段时间线 */
export const getTaskStages = (taskCode) =>
  API.get(`/rag/tasks/${taskCode}/stages`);

/** 管理员查询死信队列（重试耗尽/永久失败任务），支持按 kbId 过滤 */
export const getDeadLetters = (params) =>
  API.get("/rag/tasks/dead-letters", { params });

// ============ 反馈 ============

/** 提交反馈 */
export const submitFeedback = (data) =>
  API.post("/rag/feedback", data);

/** 查询反馈列表 */
export const getFeedbackList = (params) =>
  API.get("/rag/feedback", { params });

/** 查询反馈 triage 队列（管理员） */
export const getFeedbackQueue = (params) =>
  API.get("/rag/feedback/queue", { params });

/** 待处理反馈数量（管理员） */
export const getFeedbackQueueCount = (params) =>
  API.get("/rag/feedback/queue/count", { params });

/** 查询反馈详情（含受控 query log 证据，管理员） */
export const getFeedbackDetail = (id) =>
  API.get(`/rag/feedback/${id}`);

/** 批量 triage（管理员） */
export const batchTriageFeedback = (data) =>
  API.post("/rag/feedback/batch-triage", data);

/** 转评测用例（管理员） */
export const convertFeedbackToEval = (id, data) =>
  API.post(`/rag/feedback/${id}/convert-to-eval`, data);

// ============ 文档摘要 ============

/** 查询知识对象当前摘要 */
export const getItemSummary = (itemId) =>
  API.get(`/rag/items/${itemId}/summary`);

/** 管理员确认摘要（人工确认优先） */
export const confirmSummary = (summaryId, data) =>
  API.post(`/rag/items/summary/${summaryId}/confirm`, data);

/** 请求重新生成摘要 */
export const regenerateSummary = (summaryId) =>
  API.post(`/rag/items/summary/${summaryId}/regenerate`);

// ============ FAQ 管理 ============

/** 查询 FAQ 列表 */
export const getFaqList = (params) =>
  API.get("/rag/faqs", { params });

/** 查询 FAQ 详情 */
export const getFaqDetail = (faqId) =>
  API.get(`/rag/faqs/${faqId}`);

/** 新增 FAQ */
export const createFaq = (data) =>
  API.post("/rag/faqs", data);

/** 更新 FAQ */
export const updateFaq = (faqId, data) =>
  API.put(`/rag/faqs/${faqId}`, data);

/** 删除 FAQ */
export const deleteFaq = (faqId) =>
  API.delete(`/rag/faqs/${faqId}`);

/** 批量导入 FAQ */
export const batchImportFaqs = (data) =>
  API.post("/rag/faqs/batch-import", data);

/** AI 生成反例问候选 */
export const suggestFaqNegatives = (data) =>
  API.post("/rag/faqs/suggest-negatives", data);

/** AI 生成相似问候选 */
export const suggestFaqAliases = (data) =>
  API.post("/rag/faqs/suggest-aliases", data);

// ============ 数据源管理 ============

/** 查询数据源连接器类型与配置表单 Schema（动态下拉，新增源前端零改） */
export const getDataSourceConnectors = () =>
  API.get("/rag/data-sources/connectors");

/** 外部身份映射核对（P3）：列表 / 保存 / 删除 */
export const getIdentityMappings = (params) =>
  API.get("/rag/identity-mappings", { params });
export const saveIdentityMapping = (data) =>
  API.post("/rag/identity-mappings", data);
export const deleteIdentityMapping = (id) =>
  API.delete(`/rag/identity-mappings/${id}`);

/** 查询数据源列表 */
export const getDataSourceList = (params) =>
  API.get("/rag/data-sources", { params });

/** 创建数据源 */
export const createDataSource = (data) =>
  API.post("/rag/data-sources", data);

/** 更新数据源 */
export const updateDataSource = (id, data) =>
  API.put(`/rag/data-sources/${id}`, data);

/** 删除数据源 */
export const deleteDataSource = (id) =>
  API.delete(`/rag/data-sources/${id}`);

/** 手动触发数据源同步 */
export const triggerDataSourceSync = (id) =>
  API.post(`/rag/data-sources/${id}/sync`);

/** 查询数据源同步批次 */
export const getDataSourceSyncRuns = (id, params) =>
  API.get(`/rag/data-sources/${id}/sync-runs`, { params });

/** 查询数据源同步批次详情 */
export const getDataSourceSyncRunDetail = (sourceId, runId) =>
  API.get(`/rag/data-sources/${sourceId}/sync-runs/${runId}`);

/** 生成受控同步变更预览（仅完整 inventory 可产生删除候选） */
export const createDataSourceSyncPreview = (sourceId, data) =>
  API.post(`/rag/data-sources/${sourceId}/sync-preview`, data);
export const getDataSourceSyncPreview = (sourceId, previewId) =>
  API.get(`/rag/data-sources/${sourceId}/sync-previews/${previewId}`);
export const approveDataSourceDeletions = (sourceId, previewId, data) =>
  API.post(`/rag/data-sources/${sourceId}/sync-previews/${previewId}/approve-deletions`, data);


/** 查询数据集列表 */
export const getEvalDatasetList = (params) =>
  API.get("/rag/eval/datasets", { params });

/** 查询数据集详情 */
export const getEvalDatasetDetail = (id) =>
  API.get(`/rag/eval/datasets/${id}`);

/** 创建数据集 */
export const createEvalDataset = (data) =>
  API.post("/rag/eval/datasets", data);

/** 删除数据集 */
export const deleteEvalDataset = (id) =>
  API.delete(`/rag/eval/datasets/${id}`);

/** 从查询日志导入评测用例 */
export const importEvalFromLogs = (data) =>
  API.post("/rag/eval/datasets/import-from-logs", data);

/** 一键导入官方基准集（gold-portable，语义锚点模式）
 *  依赖后端新增端点 POST /rag/eval/datasets/import-gold
 *  契约见 ai-rag-doc/RAG评测体系激活改造方案.md §4.2
 */
export const importGoldEvalDataset = (data) =>
  API.post("/rag/eval/datasets/import-gold", data);

/** 查询数据集用例列表 */
export const getEvalCaseList = (datasetId, params) =>
  API.get(`/rag/eval/datasets/${datasetId}/cases`, { params });

/** 新增评测用例 */
export const addEvalCase = (datasetId, data) =>
  API.post(`/rag/eval/datasets/${datasetId}/cases`, data);

/** 添加用例标签 */
export const addEvalCaseLabel = (caseId, data) =>
  API.post(`/rag/eval/cases/${caseId}/labels`, data);

/** 创建评测任务 */
export const createEvalTask = (data) =>
  API.post("/rag/eval/tasks", data);

/** 查询评测任务列表 */
export const getEvalTaskList = (params) =>
  API.get("/rag/eval/tasks", { params });

/** 查询评测任务详情 */
export const getEvalTaskDetail = (id) =>
  API.get(`/rag/eval/tasks/${id}`);

/** 查询评测任务结果 */
export const getEvalTaskResults = (id, params) =>
  API.get(`/rag/eval/tasks/${id}/results`, { params });

/** 取消评测任务 */
export const cancelEvalTask = (id) =>
  API.post(`/rag/eval/tasks/${id}/cancel`);

/** 授权用户 promote 基线 */
export const promoteEvalBaseline = (id, params) =>
  API.post(`/rag/eval/tasks/${id}/promote-baseline`, null, { params });

/** 与基线比较（report-only） */
export const compareEvalBaseline = (id, params) =>
  API.get(`/rag/eval/tasks/${id}/compare-baseline`, { params });

/** 查询评测任务的门禁判定（供 UI 展示，后端端点已存在） */
export const getEvalGateVerdict = (id) =>
  API.get(`/rag/eval/tasks/${id}/gate-verdict`);

// ============ 结构化来源授权（管理员） ============

/** 查询结构化来源发布授权列表 */
export const getStructuredSourceGrants = () =>
  API.get("/rag/upstream/grants");

/** 新增结构化来源发布授权 */
export const createStructuredSourceGrant = (data) =>
  API.post("/rag/upstream/grants", data);

/** 启用/停用结构化来源发布授权 */
export const setStructuredSourceGrantEnabled = (id, enabled) =>
  API.post(`/rag/upstream/grants/${id}/enabled`, { enabled });

/** 撤销结构化来源发布授权 */
export const deleteStructuredSourceGrant = (id) =>
  API.delete(`/rag/upstream/grants/${id}`);

// ============ 操作审计日志（管理员） ============

/** 分页查询操作审计日志（管理员） */
export const getAuditLogs = (params) =>
  API.get("/rag/audit-logs", { params });

/** 导出操作审计日志（管理员）：JSON/CSV，返回 blob */
export const exportAuditLogs = (params) =>
  API.get("/rag/audit-logs/export", { params, responseType: "blob" });

// ============ 评测候选池（管理员） ============
export const getEvalCandidates = (params) => API.get("/rag/eval/candidates", { params });
export const createEvalCandidateFromQueryLog = (queryLogId, params) => API.post(`/rag/eval/candidates/from-query-log/${queryLogId}`, null, { params });
export const triageEvalCandidate = (id, data) => API.post(`/rag/eval/candidates/${id}/triage`, data);
export const convertEvalCandidate = (id, data) => API.post(`/rag/eval/candidates/${id}/convert`, data);

// ============ 外部 MCP Server（团队级，Chat 外部工具） ============

/** 当前团队的外部 MCP Server 列表 */
export const listMcpServers = () => API.get("/rag/mcp-client/servers");
/** 新增外部 MCP Server */
export const createMcpServer = (data) => API.post("/rag/mcp-client/servers", data);
/** 更新外部 MCP Server */
export const updateMcpServer = (serverId, data) => API.put(`/rag/mcp-client/servers/${serverId}`, data);
/** 删除外部 MCP Server */
export const deleteMcpServer = (serverId) => API.delete(`/rag/mcp-client/servers/${serverId}`);
/** 测试单台 server 连通性 */
export const testMcpServer = (serverId) => API.post(`/rag/mcp-client/servers/${serverId}/test`);
/** 重连并重建本团队工具缓存 */
export const refreshMcpServers = () => API.post("/rag/mcp-client/refresh");
/** 当前团队连接状态快照 */
export const getMcpStatus = () => API.get("/rag/mcp-client/status");

// ============ 出站 Webhook 订阅（团队级） ============

/** 订阅列表 + 全局启用状态 */
export const listWebhookSubscriptions = () => API.get("/rag/webhook/subscriptions");
/** 新建订阅 */
export const createWebhookSubscription = (data) => API.post("/rag/webhook/subscriptions", data);
/** 更新订阅 */
export const updateWebhookSubscription = (id, data) => API.put(`/rag/webhook/subscriptions/${id}`, data);
/** 删除订阅 */
export const deleteWebhookSubscription = (id) => API.delete(`/rag/webhook/subscriptions/${id}`);
/** 发送一条测试事件 */
export const testWebhookSubscription = (id) => API.post(`/rag/webhook/subscriptions/${id}/test`);
/** 支持的事件类型下拉 */
export const getWebhookEventTypes = () => API.get("/rag/webhook/event-types");
/** 投递死信列表 */
export const getWebhookDeadLetters = (size = 50) => API.get("/rag/webhook/dead-letters", { params: { size } });

// ============ 问答 Prompt 模板（知识库级，配置入口在知识库详情） ============

/** 模板列表（平台 admin 看全部，团队管理员看本团队） */
export const listPromptTemplates = () => API.get("/rag/prompts");
/** 模板详情 */
export const getPromptTemplate = (id) => API.get(`/rag/prompts/${id}`);
/** 新建模板 */
export const createPromptTemplate = (data) => API.post("/rag/prompts", data);
/** 模板版本列表 */
export const listPromptVersions = (id) => API.get(`/rag/prompts/${id}/versions`);
/** 新增版本 */
export const createPromptVersion = (id, data) => API.post(`/rag/prompts/${id}/versions`, data);
/** 激活版本到知识库（id 为版本 ID） */
export const activatePromptVersion = (versionId, kbId) => API.post(`/rag/prompts/${versionId}/activate`, { kbId });

// ============ ACL 变更审批 / 复核 / 可见范围（并入内容审批，P1） ============

/** ACL 变更待审批列表 */
export const listAclApprovals = () => API.get("/rag/acl-approvals/pending");
/** 通过 ACL 变更（需 checksum 防篡改） */
export const approveAclChange = (id, checksum) => API.post(`/rag/acl-approvals/${id}/approve`, { checksum });
/** 驳回 ACL 变更 */
export const rejectAclChange = (id) => API.post(`/rag/acl-approvals/${id}/reject`);
/** ACL 定期复核清单导出 */
export const exportAclReview = () => API.get("/rag/acl-review/export");
/** 权限可视化：谁能看该资源 */
export const listAclGrantees = (resourceType, resourceId) =>
  API.get("/rag/acl-visibility/grantees", { params: { resourceType, resourceId } });

// ============ 答案人工审核（并入内容审批，P1） ============

/** 答案审核队列 */
export const listAnswerReviews = (params) => API.get("/rag/answer-review/queue", { params });
/** 通过答案 */
export const approveAnswer = (id, comment) => API.post(`/rag/answer-review/${id}/approve`, null, { params: { comment } });
/** 驳回答案 */
export const rejectAnswer = (id, comment) => API.post(`/rag/answer-review/${id}/reject`, null, { params: { comment } });

// ============ 平台管理员操作审计（并入操作审计，P1） ============

/** 平台超级管理员操作审计（仅平台超管） */
export const getPlatformAdminAuditLogs = (params) => API.get("/rag/audit-logs/platform-admin", { params });

// ============ 平台运维面板（平台级，P2） ============

/** 检索质量指标（from/to 为 yyyy-MM-dd，kbId 可空表示全部） */
export const getSearchQuality = (params) => API.get("/rag/system/search-quality", { params });
/** 平台管理员：列出所有团队的存储额度与已用 */
export const getTeamStorageQuotas = () => API.get("/rag/system/team-storage-quotas");
/** 平台管理员：调整某团队存储额度（付费扩容入口，改动即时生效） */
export const updateTeamStorageQuota = (data) => API.put("/rag/system/team-storage-quota", data);

// ---- 团队额度扩容申请（轻量留痕，非审批流） ----
/** 团队成员：提交扩容申请 */
export const submitQuotaRequest = (data) => API.post("/rag/system/quota-request", data);
/** 团队成员：查看自己团队的申请历史 */
export const getMyQuotaRequests = (teamId) => API.get("/rag/system/quota-request/my", { params: { teamId } });
/** 平台管理员：扩容申请列表（status 可空） */
export const listQuotaRequests = (status) => API.get("/rag/system/quota-requests", { params: status ? { status } : {} });
/** 平台管理员：批准扩容申请 */
export const approveQuotaRequest = (id, data) => API.post(`/rag/system/quota-request/${id}/approve`, data || {});
/** 平台管理员：驳回扩容申请 */
export const rejectQuotaRequest = (id, data) => API.post(`/rag/system/quota-request/${id}/reject`, data || {});
/** 全量重建索引（危险操作，confirm=true 才执行） */
export const reindexAllItems = (params) => API.post("/rag/system/reindex-all", null, { params });
/** 保留期与归档策略 */
export const getRetentionPolicy = () => API.get("/rag/system/retention-policy");
/** 手动触发一轮保留期策略 */
export const runRetentionOnce = () => API.post("/rag/system/retention-run");
/** 动态配置快照 */
export const getDynamicConfig = () => API.get("/rag/system/dynamic-config");
/** 更新一个动态配置并广播 */
export const setDynamicConfig = (key, value) => API.post("/rag/system/dynamic-config", null, { params: { key, value } });
/** 可动态配置项目录：列出所有支持页面热改的配置项及其元数据 */
export const getConfigItems = () => API.get("/rag/system/config-items");
/** 修改一个可动态配置项（按类型/范围校验，即时生效） */
export const setConfigItem = (key, value) => API.put("/rag/system/config-items", null, { params: { key, value } });
/** 按 traceId 查询统一可观测视图 */
export const getTraceView = (traceId, limit = 20) => API.get("/rag/ops/observability/by-trace", { params: { traceId, limit } });

// ============ 评测门禁 / 候选详情（平台级，P2） ============

/** 候选详情（含问题、证据、建议等完整字段） */
export const getEvalCandidate = (id) => API.get(`/rag/eval/candidates/${id}`);
/** 查询知识库门禁配置 */
export const getEvalGate = (kbId) => API.get("/rag/eval/gates", { params: { kbId } });
/** 配置知识库门禁（policyJson + reportOnly） */
export const configureEvalGate = (data) => API.post("/rag/eval/gates", data);

// ============ 参数微调实验（平台级，P2） ============

export const getTuningTasks = (params) => API.get("/rag/tuning", { params });
export const createTuningTask = (data) => API.post("/rag/tuning", data);
export const getTuningTask = (id) => API.get(`/rag/tuning/${id}`);

// ============ 个人级收藏 / 分享 / 试用明细（P2） ============

export const toggleFavorite = (itemId) => API.post(`/rag/social/favorite/${itemId}/toggle`);
export const isFavorited = (itemId) => API.get(`/rag/social/favorite/${itemId}`);
export const listFavorites = (params) => API.get("/rag/social/favorites", { params });
export const createShare = (itemId, data) => API.post(`/rag/social/share/${itemId}`, data);
export const listShares = (itemId) => API.get(`/rag/social/share/item/${itemId}`);
export const revokeShare = (shareId) => API.post(`/rag/social/share/${shareId}/revoke`);
export const resolveShare = (token) => API.get("/rag/social/share/resolve", { params: { token } });
/** 试用模型个人/团队用量明细（按当前登录团队） */
export const getTrialUsageDetail = (limit = 100) => API.get("/rag/trial/my-usage/detail", { params: { limit } });

// ============ 知识维护工单（查询懒触发 / 用户反馈） ============
export const getMaintenanceTickets = (params) => API.get("/rag/maintenance-tickets", { params });
export const closeMaintenanceTicket = (id) => API.post(`/rag/maintenance-tickets/${id}/close`);
export const deprecateMaintenanceTicket = (id) => API.post(`/rag/maintenance-tickets/${id}/deprecate`);

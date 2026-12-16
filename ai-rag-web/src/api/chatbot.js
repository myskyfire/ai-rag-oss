import API from "@/api/request/platform";

// ============ 聊天机器人 Chatbot ============

/** 创建会话 */
export const createChatSession = (title) =>
  API.post("/rag/chatbot/sessions", null, { params: { title } });

/** 查询会话列表 */
export const listChatSessions = () =>
  API.get("/rag/chatbot/sessions");

/** 查询会话消息历史 */
export const getChatMessages = (sessionId) =>
  API.get(`/rag/chatbot/sessions/${sessionId}/messages`);

/** 删除会话 */
export const deleteChatSession = (sessionId) =>
  API.delete(`/rag/chatbot/sessions/${sessionId}`);

/** 重命名会话 */
export const renameChatSession = (sessionId, title) =>
  API.put(`/rag/chatbot/sessions/${sessionId}`, null, { params: { title } });

// ============ 长期记忆 ============

/** 查询当前用户的长期记忆 */
export const listMemories = () => API.get("/rag/chatbot/memories");

/** 手动添加一条长期记忆 */
export const addMemory = (content) =>
  API.post("/rag/chatbot/memories", null, { params: { content } });

/** 删除一条长期记忆 */
export const deleteMemory = (memoryId) =>
  API.delete(`/rag/chatbot/memories/${memoryId}`);

/** 清空当前用户的长期记忆 */
export const clearMemories = () => API.delete("/rag/chatbot/memories");

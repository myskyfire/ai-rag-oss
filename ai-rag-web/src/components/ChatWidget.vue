<!--
  ⚠️ DEPRECATED / 已废弃（2026-12-18 核实）
  本组件与 ChatFloatingBtn.vue 组成的「右下角浮窗 + 抽屉面板」方案已不再使用：
  全项目源码中 ChatFloatingBtn 零引用，未挂载到 App.vue / layout/main.vue / workbench.vue，
  其监听的 open-chat 事件也无任何发送方。当前在用入口为 /chat 路由的 views/chat/index.vue
  （侧边栏「会话」菜单，全页聊天，调用同一套 /rag/chatbot API）。
  本文件仅为历史留档保留，请勿在其上新增功能；新需求一律改 views/chat/index.vue。
-->
<template>
  <div class="chat-widget">
    <!-- 左侧会话列表 -->
    <div class="chat-sidebar" :class="{ collapsed: sidebarCollapsed }">
      <div class="sidebar-header">
        <span v-if="!sidebarCollapsed">对话历史</span>
        <a-button
          type="text"
          size="small"
          @click="sidebarCollapsed = !sidebarCollapsed"
        >
          <right-outlined v-if="sidebarCollapsed" />
          <left-outlined v-else />
        </a-button>
      </div>
      <div v-if="!sidebarCollapsed" class="sidebar-body">
        <a-button type="primary" block @click="createSession" :loading="creatingSession">
          新建对话
        </a-button>
        <div class="session-list">
          <div
            v-for="s in sessions"
            :key="s.sessionId"
            class="session-item"
            :class="{ active: s.sessionId === currentSessionId }"
            @click="switchSession(s.sessionId)"
          >
            <span
              v-if="renamingId !== s.sessionId"
              class="session-title"
              @dblclick.stop="startRename(s)"
            >{{ s.title || '新对话' }}</span>
            <a-input
              v-else
              v-model:value="renameText"
              size="small"
              @blur="confirmRename(s)"
              @keydown.enter="confirmRename(s)"
              @keydown.esc="cancelRename"
              @click.stop
              :ref="el => { if (el) el.focus() }"
            />
            <a-popconfirm
              title="确定删除该对话？"
              ok-text="确定"
              cancel-text="取消"
              @confirm="deleteSession(s.sessionId, $event)"
            >
              <a-button type="text" size="small" class="delete-btn" @click.stop><delete-outlined /></a-button>
            </a-popconfirm>
          </div>
          <a-empty v-if="sessions.length === 0 && !loadingSessions" description="暂无对话" />
        </div>
      </div>
    </div>

    <!-- 右侧聊天区 -->
    <div class="chat-main">
      <!-- 顶部标题栏 -->
      <div class="chat-header">
        <span class="chat-title">{{ currentTitle }}</span>
        <div class="chat-header-right">
          <a-select
            v-model:value="selectedModel"
            placeholder="选择模型（默认）"
            size="small"
            style="width: 200px"
            :loading="loadingModels"
            allow-clear
          >
            <a-select-option value="">使用默认模型</a-select-option>
            <a-select-option
              v-for="m in llmModels"
              :key="m.modelCode"
              :value="m.modelCode"
            >
              {{ m.modelName }}
            </a-select-option>
          </a-select>
        </div>
      </div>

      <!-- 消息列表 -->
      <div class="chat-messages" ref="messagesContainer">
        <a-spin v-if="loadingMessages" size="small" style="display:block;text-align:center;padding: 20px" />
        <div v-if="messages.length === 0 && !loadingMessages" class="welcome-area">
          <h2>知识问答</h2>
          <p>基于知识库内容回答你的问题，并附上来源。</p>
          <p class="welcome-hint">在下方输入问题开始检索</p>
        </div>
        <div
          v-for="msg in messages"
          :key="msg.messageId"
          class="message-item"
          :class="msg.role"
        >
          <div class="message-avatar">
            <user-outlined v-if="msg.role === 'user'" />
            <book-outlined v-else />
          </div>
          <div class="message-content">
            <div class="message-text" v-html="renderMarkdown(msg.content)" />
            <div v-if="msg.references && msg.references.length > 0" class="message-refs">
              <div class="refs-title">来源文档</div>
              <div v-for="(ref, i) in msg.references" :key="i" class="ref-item">
                <span class="ref-index">[{{ i + 1 }}]</span>
                <a :href="ref.sourceUrl" target="_blank" class="ref-link">{{ ref.title }}</a>
                <span class="ref-score">相关度: {{ ((ref.score || 0) * 100).toFixed(0) }}%</span>
              </div>
            </div>
          </div>
        </div>
        <!-- 流式输出中的临时消息 -->
        <div v-if="streaming" class="message-item assistant">
          <div class="message-avatar"><book-outlined /></div>
          <div class="message-content">
            <div class="message-text" v-html="renderMarkdown(streamingText)" />
            <span class="streaming-cursor">▍</span>
          </div>
        </div>
        <div v-if="thinking" class="thinking-hint">
          <a-spin size="small" /> {{ thinkingText }}
        </div>
        <!-- 工具调用状态提示 -->
        <div v-if="toolStatus" class="tool-status-hint">
          <ellipsis-outlined /> {{ toolStatus }}
        </div>
      </div>

      <!-- 输入区 -->
      <div class="chat-input-area">
        <a-textarea
          v-model:value="inputText"
          :rows="3"
          placeholder="输入你的问题，Enter 发送，Shift+Enter 换行"
          @keydown="onKeyDown"
          :disabled="sending || !currentSessionId"
        />
        <a-button
          type="primary"
          :loading="sending"
          :disabled="!inputText.trim() || !currentSessionId"
          @click="sendMessage"
          style="margin-top: 8px"
        >
          发送
        </a-button>
        <span v-if="!currentSessionId" style="margin-left:12px;color:#999;font-size:12px">
          请先新建或选择一个对话
        </span>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, nextTick, onMounted, onBeforeUnmount, watch } from "vue";
import { message } from "ant-design-vue";
import { renderMarkdown } from "@/utils/markdown";
import {
  createChatSession,
  listChatSessions,
  getChatMessages,
  deleteChatSession,
  renameChatSession,
} from "@/api/chatbot";
import { getModelList } from "@/api/index";

const props = defineProps({
  /** 是否在浮窗模式（浮窗模式下首次打开才加载会话列表） */
  lazy: {
    type: Boolean,
    default: false,
  },
});

const emit = defineEmits(["titleChange"]);

// ── 状态 ──

const sidebarCollapsed = ref(false);
const currentSessionId = ref(null);
const currentTitle = ref("知识问答");
const sessions = ref([]);
const messages = ref([]);
const inputText = ref("");
const sending = ref(false);
const streaming = ref(false);
const streamingText = ref("");
const thinking = ref(false);
const thinkingText = ref("检索中…");
const loadingSessions = ref(false);
const loadingMessages = ref(false);
const creatingSession = ref(false);
const streamingRefs = ref([]);
const toolStatus = ref("");

// 模型选择
const llmModels = ref([]);
const selectedModel = ref("");
const loadingModels = ref(false);

// 重命名
const renamingId = ref(null);
const renameText = ref("");

const messagesContainer = ref(null);
let abortController = null;
let initialized = false;

// ── 公开方法：供浮窗模式在打开时触发初始化 ──

function initIfNeeded() {
  if (!initialized) {
    initialized = true;
    loadSessions();
    loadModels();
  }
}

// ── 生命周期 ──

onMounted(() => {
  if (!props.lazy) {
    initIfNeeded();
  }
});

onBeforeUnmount(() => {
  if (abortController) {
    abortController.abort();
  }
});

// ── 会话管理 ──

async function loadSessions() {
  loadingSessions.value = true;
  try {
    const resp = await listChatSessions();
    if (resp.data && resp.data.code === "200") {
      sessions.value = resp.data.data || [];
    }
  } catch (e) {
    console.error("Failed to load sessions", e);
  } finally {
    loadingSessions.value = false;
  }
}

async function createSession() {
  creatingSession.value = true;
  try {
    const resp = await createChatSession("新对话");
    if (resp.data && resp.data.code === "200") {
      const session = resp.data.data;
      sessions.value.unshift(session);
      currentSessionId.value = session.sessionId;
      currentTitle.value = session.title || "新对话";
      messages.value = [];
      emit("titleChange", currentTitle.value);
    }
  } catch (e) {
    message.error("创建会话失败");
  } finally {
    creatingSession.value = false;
  }
}

async function switchSession(sessionId) {
  if (sessionId === currentSessionId.value) return;
  // 取消当前流式
  if (abortController) {
    abortController.abort();
    abortController = null;
  }
  streaming.value = false;
  streamingText.value = "";
  thinking.value = false;

  currentSessionId.value = sessionId;
  const session = sessions.value.find(s => s.sessionId === sessionId);
  currentTitle.value = session ? (session.title || "新对话") : "知识问答";
  emit("titleChange", currentTitle.value);

  await loadMessages(sessionId);
}

async function loadMessages(sessionId) {
  loadingMessages.value = true;
  try {
    const resp = await getChatMessages(sessionId);
    if (resp.data && resp.data.code === "200") {
      messages.value = (resp.data.data || []).map(m => ({
        ...m,
        references: parseReferences(m.referencesJson),
      }));
    }
  } catch (e) {
    console.error("Failed to load messages", e);
  } finally {
    loadingMessages.value = false;
  }
  await nextTick();
  scrollToBottom();
}

async function deleteSession(sessionId, e) {
  try {
    await deleteChatSession(sessionId);
    sessions.value = sessions.value.filter(s => s.sessionId !== sessionId);
    if (currentSessionId.value === sessionId) {
      currentSessionId.value = null;
      currentTitle.value = "知识问答";
      messages.value = [];
      emit("titleChange", currentTitle.value);
    }
    message.success("已删除");
  } catch (err) {
    message.error("删除失败");
  }
}

// ── 重命名 ──

function startRename(session) {
  renamingId.value = session.sessionId;
  renameText.value = session.title || "新对话";
}

async function confirmRename(session) {
  const newTitle = renameText.value.trim();
  if (!newTitle || newTitle === (session.title || "新对话")) {
    cancelRename();
    return;
  }
  try {
    await renameChatSession(session.sessionId, newTitle);
    session.title = newTitle;
    if (currentSessionId.value === session.sessionId) {
      currentTitle.value = newTitle;
      emit("titleChange", currentTitle.value);
    }
    message.success("已重命名");
  } catch (err) {
    message.error("重命名失败");
  } finally {
    cancelRename();
  }
}

function cancelRename() {
  renamingId.value = null;
  renameText.value = "";
}

// ── 模型加载 ──

async function loadModels() {
  loadingModels.value = true;
  try {
    const resp = await getModelList({ modelType: "llm" });
    if (resp.data && resp.data.code === "200") {
      llmModels.value = resp.data.data || [];
    }
  } catch (e) {
    console.error("Failed to load LLM models", e);
  } finally {
    loadingModels.value = false;
  }
}

// ── SSE 流式对话 ──

function sendMessage() {
  const text = inputText.value.trim();
  if (!text || !currentSessionId.value) return;

  if (abortController) {
    abortController.abort();
  }

  const userMsg = {
    messageId: "local-" + Date.now(),
    sessionId: currentSessionId.value,
    role: "user",
    content: text,
    references: null,
    seq: messages.value.length + 1,
  };
  messages.value.push(userMsg);
  inputText.value = "";
  sending.value = true;
  streaming.value = true;
  streamingText.value = "";
  thinking.value = true;

  scrollToBottom();

  const baseUrl = window._env_ && window._env_.BASE_API ? window._env_.BASE_API : "";
  let url = `${baseUrl}rag/chatbot/stream?sessionId=${encodeURIComponent(
    currentSessionId.value
  )}&message=${encodeURIComponent(text)}`;
  if (selectedModel.value) {
    url += `&modelCode=${encodeURIComponent(selectedModel.value)}`;
  }

  abortController = new AbortController();
  streamFinished = false;

  fetch(url, {
    headers: {
      "X-Requested-With": "XMLHttpRequest",
    },
    signal: abortController.signal,
    credentials: "include",
  })
    .then((response) => {
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = "";

      function processChunk() {
        reader
          .read()
          .then(({ done, value }) => {
            if (done) {
              console.log("[SSE] stream ended (reader done=true), calling finishStream");
              finishStream();
              return;
            }

            buffer += decoder.decode(value, { stream: true });
            const lines = buffer.split("\n");
            buffer = lines.pop() || "";

            let eventType = "";
            for (const line of lines) {
              if (line.startsWith("event:")) {
                eventType = line.slice(6).trim();
              } else if (line.startsWith("data:")) {
                const dataStr = line.slice(5).trim();
                handleSseEvent(eventType, dataStr);
                eventType = "";
              }
            }

            processChunk();
          })
          .catch((err) => {
            if (err.name !== "AbortError") {
              console.error("SSE read error", err);
              finishStream();
            }
          });
      }

      processChunk();
    })
    .catch((err) => {
      if (err.name !== "AbortError") {
        console.error("SSE fetch error", err);
        message.error("连接失败: " + (err.message || "未知错误"));
      }
      stopStreaming();
    });
}

function handleSseEvent(eventType, dataStr) {
  console.log("[SSE]", eventType, dataStr);
  try {
    const data = JSON.parse(dataStr);
    switch (eventType) {
      case "thinking":
        thinking.value = true;
        thinkingText.value = getThinkingText(data.stage);
        break;
      case "tool_start":
        toolStatus.value = getToolLabel(data.toolName);
        break;
      case "tool_end":
        toolStatus.value = "";
        break;
      case "text":
        thinking.value = false;
        streamingText.value += data.delta || "";
        scrollToBottom();
        break;
      case "references":
        streamingRefs.value = data.hits || [];
        break;
      case "error":
        message.error(data.message || "服务错误");
        stopStreaming();
        break;
      case "done":
        finishStream();
        break;
    }
  } catch (e) {
    console.warn("Failed to parse SSE event data", dataStr);
  }
}

let streamFinished = false;

function finishStream() {
  if (streamFinished) {
    console.log("[SSE] finishStream skipped (already finished)");
    return;
  }
  streamFinished = true;
  console.log("[SSE] finishStream called, finalText.length=" + (streamingText.value || "").length);
  const finalText = streamingText.value;
  const refs = streamingRefs.value;

  // 不要添加空消息
  if (!finalText) {
    stopStreaming();
    return;
  }

  const assistantMsg = {
    messageId: "local-" + Date.now(),
    sessionId: currentSessionId.value,
    role: "assistant",
    content: finalText,
    references: refs || [],
    seq: messages.value.length + 1,
  };
  messages.value.push(assistantMsg);

  const session = sessions.value.find(s => s.sessionId === currentSessionId.value);
  if (session) {
    session.messageCount = (session.messageCount || 0) + 2;
    if (session.title === "新对话" && messages.value.length <= 2) {
      const firstWords = finalText.slice(0, 20).replace(/\n/g, " ");
      if (firstWords) {
        session.title = firstWords + "...";
        currentTitle.value = session.title;
        emit("titleChange", currentTitle.value);
      }
    }
  }

  stopStreaming();
  scrollToBottom();
}

function stopStreaming() {
  sending.value = false;
  streaming.value = false;
  streamingText.value = "";
  thinking.value = false;
  thinkingText.value = "检索中…";
  toolStatus.value = "";
  streamingRefs.value = [];
}

// ── SSE 事件 → UI 文本映射 ──

function getThinkingText(stage) {
  const map = {
    analyzing: "正在分析问题...",
    planning: "正在规划工具调用...",
    searching: "正在搜索知识库...",
    answering: "正在整理回答...",
  };
  return map[stage] || "检索中…";
}

function getToolLabel(toolName) {
  const map = {
    searchKnowledgeBase: "正在搜索知识库...",
    getHelpDocument: "正在检索帮助文档...",
    narrowSearchScope: "正在更新搜索范围...",
  };
  return map[toolName] || "正在执行: " + (toolName || "工具调用");
}

function onKeyDown(e) {
  if (e.key === "Enter" && !e.shiftKey) {
    e.preventDefault();
    sendMessage();
  }
}

// ── 滚动 ──

function scrollToBottom() {
  nextTick(() => {
    const el = messagesContainer.value;
    if (el) {
      el.scrollTop = el.scrollHeight;
    }
  });
}

function parseReferences(refsJson) {
  if (!refsJson) return null;
  try {
    return JSON.parse(refsJson);
  } catch {
    return null;
  }
}

defineExpose({ initIfNeeded });
</script>

<style lang="less" scoped>
.chat-widget {
  display: flex;
  height: 100%;
  background: #fff;
  overflow: hidden;
}

// 左侧会话列表
.chat-sidebar {
  width: 260px;
  min-width: 260px;
  border-right: 1px solid #f0f0f0;
  display: flex;
  flex-direction: column;
  background: #fafafa;
  transition: width 0.2s, min-width 0.2s;

  &.collapsed {
    width: 48px;
    min-width: 48px;
  }
}

.sidebar-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px;
  font-weight: bold;
  font-size: 14px;
  border-bottom: 1px solid #f0f0f0;
}

.sidebar-body {
  flex: 1;
  display: flex;
  flex-direction: column;
  padding: 12px;
  overflow: hidden;
}

.session-list {
  flex: 1;
  overflow-y: auto;
  margin-top: 12px;
}

.session-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 10px;
  margin-bottom: 4px;
  border-radius: 6px;
  cursor: pointer;
  transition: background 0.2s;

  &:hover {
    background: #eef2f7;
  }

  &.active {
    background: #dce6f0;
  }

  .session-title {
    flex: 1;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-size: 13px;
  }

  .delete-btn {
    opacity: 0;
    transition: opacity 0.2s;
  }

  &:hover .delete-btn {
    opacity: 1;
  }
}

// 右侧聊天区
.chat-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.chat-header {
  padding: 12px 20px;
  border-bottom: 1px solid #f0f0f0;
  font-weight: bold;
  font-size: 15px;
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.chat-header-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 16px 20px;
  background: #fafafa;
}

.welcome-area {
  text-align: center;
  padding: 60px 20px;
  color: #666;

  h2 {
    font-size: 24px;
    margin-bottom: 16px;
    color: #333;
  }

  ul {
    display: inline-block;
    text-align: left;
    margin: 12px 0;
    padding-left: 24px;

    li {
      margin: 6px 0;
      line-height: 1.6;
    }
  }

  .welcome-hint {
    margin-top: 20px;
    color: #999;
    font-size: 13px;
  }
}

.message-item {
  display: flex;
  margin-bottom: 16px;
  gap: 10px;

  &.user {
    flex-direction: row-reverse;

    .message-content {
      background: #2f5c8f;
      color: #fff;
    }

    .message-avatar {
      background: #eaf0f6;
    }
  }

  &.assistant {
    .message-content {
      background: #fff;
      border: 1px solid #e8e8e8;
    }
  }
}

.message-avatar {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  flex-shrink: 0;
  background: #f0f0f0;
}

.message-content {
  max-width: 70%;
  padding: 10px 14px;
  border-radius: 12px;
  font-size: 14px;
  line-height: 1.6;
  word-break: break-word;

  :deep(pre) {
    background: rgba(0, 0, 0, 0.06);
    padding: 10px 14px;
    border-radius: 6px;
    overflow-x: auto;
    margin: 8px 0;
    font-size: 13px;
    line-height: 1.5;
  }

  :deep(code) {
    font-family: "Consolas", "Menlo", monospace;
    font-size: 13px;
    background: rgba(0, 0, 0, 0.06);
    padding: 1px 4px;
    border-radius: 3px;
  }

  :deep(pre code) {
    background: transparent;
    padding: 0;
  }

  :deep(a) {
    color: #2f5c8f;
    text-decoration: none;

    &:hover {
      text-decoration: underline;
    }
  }

  :deep(h1), :deep(h2), :deep(h3), :deep(h4), :deep(h5), :deep(h6) {
    margin: 10px 0 6px;
    font-weight: 600;
    line-height: 1.4;
  }
  :deep(h1) { font-size: 1.5em; }
  :deep(h2) { font-size: 1.3em; }
  :deep(h3) { font-size: 1.15em; }

  :deep(p) {
    margin: 6px 0;
  }

  :deep(ul), :deep(ol) {
    margin: 6px 0;
    padding-left: 22px;
  }
  :deep(li) {
    margin: 2px 0;
  }

  :deep(blockquote) {
    margin: 8px 0;
    padding: 4px 12px;
    border-left: 3px solid rgba(0, 0, 0, 0.2);
    background: rgba(0, 0, 0, 0.03);
    color: rgba(0, 0, 0, 0.65);
  }

  :deep(hr) {
    border: none;
    border-top: 1px solid rgba(0, 0, 0, 0.1);
    margin: 12px 0;
  }

  :deep(table) {
    border-collapse: collapse;
    margin: 10px 0;
    font-size: 13px;
    max-width: 100%;
    display: block;
    overflow-x: auto;
  }
  :deep(th), :deep(td) {
    border: 1px solid rgba(0, 0, 0, 0.12);
    padding: 6px 10px;
    text-align: left;
  }
  :deep(th) {
    background: rgba(0, 0, 0, 0.04);
    font-weight: 600;
  }
}

.user .message-content :deep(code) {
  background: rgba(255, 255, 255, 0.2);
}

.message-refs {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid rgba(0, 0, 0, 0.08);
  font-size: 12px;
}

.refs-title {
  font-weight: bold;
  margin-bottom: 6px;
  color: #555;
}

.ref-item {
  margin: 4px 0;
  display: flex;
  align-items: center;
  gap: 6px;
}

.ref-index {
  color: #999;
}

.ref-link {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ref-score {
  color: #999;
  font-size: 11px;
}

.streaming-cursor {
  display: inline-block;
  animation: blink 1s step-end infinite;
  color: #2f5c8f;
  font-weight: bold;
}

@keyframes blink {
  50% {
    opacity: 0;
  }
}

.thinking-hint {
  padding: 4px 16px;
  color: #999;
  font-size: 12px;
}

.tool-status-hint {
  padding: 4px 16px;
  color: #2f5c8f;
  font-size: 12px;
  animation: pulse 1.5s ease-in-out infinite;
}

@keyframes pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.5; }
}

// 输入区
.chat-input-area {
  padding: 12px 20px;
  border-top: 1px solid #f0f0f0;
  background: #fff;

  :deep(textarea) {
    resize: none;
  }
}
</style>

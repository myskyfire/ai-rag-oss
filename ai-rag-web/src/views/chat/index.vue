<template>
  <div class="chat-container">
    <!-- 聊天区 -->
    <div class="chat-main">
      <div class="chat-messages" ref="messagesContainer">
        <a-spin v-if="loadingMessages" size="small" style="display:block;text-align:center;padding: 20px" />
        <div v-if="messages.length === 0 && !loadingMessages" class="welcome-area">
          <div class="welcome-mark">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 6.3C9.6 4.9 6.6 4.6 3.5 5.2v11.3c3.1-.6 6.1-.3 8.5 1.2 2.4-1.5 5.4-1.8 8.5-1.2V5.2c-3.1-.6-6.1-.3-8.5 1.1z"/>
              <path d="M12 6.3v11.4"/>
            </svg>
          </div>
          <h2>想问什么，直接问</h2>
          <p>查业务知识、问平台用法、看实时信息，按问题性质自动选工具，并附上来源出处。</p>
          <div class="welcome-suggest">
            <button
              v-for="s in quickQuestions"
              :key="s"
              type="button"
              @click="inputText = s"
            >{{ s }}</button>
          </div>
          <p class="welcome-hint">点击示例或直接输入问题，Enter 发送（Shift+Enter 换行）</p>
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
            <div v-if="msg.conflictWarning" class="message-conflict-warning">
              ⚠️ 检测到证据冲突：答案已标注相互矛盾的来源，请点开来源文档人工核对。
              <span v-if="msg.evidenceConflicts && msg.evidenceConflicts.length" class="conflict-markers">
                {{ msg.evidenceConflicts.flatMap(c => c.markers || []).join(' ') }}
              </span>
            </div>
            <div v-if="msg.graphEvidence && msg.graphEvidence.relations && msg.graphEvidence.relations.length > 0" class="message-graph-evidence">
              <div class="refs-title">关系依据 <span class="graph-evidence-hint">自动抽取图参考线索，可点回原文核对</span></div>
              <div v-for="(rel, i) in msg.graphEvidence.relations.slice(0, 5)" :key="i" class="graph-evidence-rel">
                <span class="graph-evidence-node">{{ rel.source }}</span>
                <span class="graph-evidence-edge">—[{{ rel.relation || "关联" }}]→</span>
                <span class="graph-evidence-node">{{ rel.target }}</span>
              </div>
              <div v-if="msg.graphEvidence.hits && msg.graphEvidence.hits.length > 0" class="graph-evidence-hits">
                <span v-for="(hit, i) in msg.graphEvidence.hits.slice(0, 3)" :key="i">
                  <a v-if="hit.sourceUrl" :href="hit.sourceUrl" target="_blank" rel="noopener">{{ hit.itemTitle || hit.title || "原文" }}</a>
                  <span v-else>{{ hit.itemTitle || hit.title || "原文" }}</span>
                  <span v-if="i < Math.min(msg.graphEvidence.hits.length, 3) - 1"> · </span>
                </span>
              </div>
            </div>
            <div v-if="msg.references && msg.references.length > 0" class="message-refs">
              <div class="refs-title">来源文档</div>
              <div v-for="(ref, i) in msg.references" :key="i" class="ref-item">
                <span class="ref-index">[{{ i + 1 }}]</span>
                <a :href="ref.sourceUrl" target="_blank" class="ref-link">{{ ref.itemTitle || ref.title }}</a>
                <span v-if="ref.sourcePage" class="ref-score">第{{ ref.sourcePage }}页</span>
                <span class="ref-score">相关度: {{ ((ref.score || 0) * 100).toFixed(0) }}%</span>
                <a v-if="ref.imageUrl" :href="ref.imageUrl" target="_blank" class="ref-image-link">
                  <img :src="ref.imageUrl" :alt="ref.title || '命中图片'" class="ref-thumb" />
                </a>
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
        <div class="input-toolbar">
          <div class="tool-left">
            <button class="tool-btn" @click="createSession" :disabled="creatingSession" title="新建对话">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 5v14M5 12h14"/></svg>
              新建对话
            </button>
            <button class="tool-btn" @click="openHistory" title="历史对话">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M3 12a9 9 0 1 0 3-6.7L3 8"/><path d="M3 3v5h5"/><path d="M12 7v5l3 2"/></svg>
              历史
              <span v-if="sessions.length" class="hist-count">{{ sessions.length }}</span>
            </button>
          </div>
          <span class="tool-title">{{ currentTitle }}</span>
          <div class="tool-right">
            <button
              class="tool-btn"
              :class="{ 'tool-btn-active': imageQaMode }"
              @click="toggleImageQaMode"
              title="图文问答：上传图片提问（走知识问答能力，不进入当前助手会话历史）"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="3" y="3" width="18" height="18" rx="2"/><circle cx="8.5" cy="8.5" r="1.5"/><path d="M21 15l-5-5L5 21"/></svg>
              图文问答
            </button>
            <button
              v-if="isQaAdmin"
              class="tool-btn"
              :class="{ 'tool-btn-active': qaSettingsOpen }"
              @click="qaSettingsOpen = !qaSettingsOpen"
              title="问答能力设置：多模态开关（管理员）"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .34 1.87l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.7 1.7 0 0 0-1.87-.34 1.7 1.7 0 0 0-1.03 1.56V21a2 2 0 1 1-4 0v-.09A1.7 1.7 0 0 0 9 19.4a1.7 1.7 0 0 0-1.87.34l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06A1.7 1.7 0 0 0 4.6 15a1.7 1.7 0 0 0-1.56-1.03H3a2 2 0 1 1 0-4h.09A1.7 1.7 0 0 0 4.6 9a1.7 1.7 0 0 0-.34-1.87l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06A1.7 1.7 0 0 0 9 4.6a1.7 1.7 0 0 0 1.03-1.56V3a2 2 0 1 1 4 0v.09A1.7 1.7 0 0 0 15 4.6a1.7 1.7 0 0 0 1.87-.34l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06A1.7 1.7 0 0 0 19.4 9v.03A1.7 1.7 0 0 0 20.96 10H21a2 2 0 1 1 0 4h-.09A1.7 1.7 0 0 0 19.4 15z"/></svg>
              问答设置
            </button>
            <button
              class="tool-btn"
              :class="{ 'tool-btn-active': relationshipPanelOpen }"
              @click="relationshipPanelOpen = !relationshipPanelOpen"
              title="高级检索：关系扩展开关（默认关闭）"
            >
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="6" cy="12" r="2.5"/><circle cx="18" cy="6" r="2.5"/><circle cx="18" cy="18" r="2.5"/><path d="M8.3 11l7.4-4M8.3 13l7.4 4"/></svg>
              高级检索
            </button>
            <button class="tool-btn" @click="openMemoryPanel">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 2a7 7 0 0 0-4 12.7V17h8v-2.3A7 7 0 0 0 12 2z"/><path d="M9 21h6"/></svg>
              长期记忆
            </button>
            <a-select
              v-model:value="selectedModel"
              placeholder="默认模型"
              size="small"
              class="model-select"
              :loading="loadingModels"
              allow-clear
            >
              <a-select-option value="">使用默认模型</a-select-option>
              <a-select-option v-for="m in llmModels" :key="m.modelCode" :value="m.modelCode">
                {{ m.modelName }}
              </a-select-option>
            </a-select>
          </div>
        </div>

        <!-- 问答能力设置（管理员）：开关写在 Redis，配置文件为默认值 -->
        <div class="qa-settings-bar" v-if="qaSettingsOpen && isQaAdmin">
          <div class="qa-settings-title">
            问答能力设置
            <span class="qa-settings-sub">打开后支持上传图片进行问答</span>
          </div>
          <div class="qa-settings-row" v-if="qaSettings">
            <a-switch
              :checked="qaSettings.enabled"
              :loading="qaSettingSaving"
              checked-children="已启用"
              un-checked-children="已关闭"
              @change="(v) => toggleQaSetting('rag.ask.multimodal-enabled', v)"
            />
            <span class="qa-settings-label">多模态图文问答</span>
          </div>
          <div class="qa-settings-row" v-if="qaSettings">
            <span class="qa-settings-label">单轮图片上限</span>
            <a-input-number
              :value="qaSettings.maxImages"
              :min="1" :max="20" size="small"
              :disabled="qaSettingSaving"
              @change="(v) => v && toggleQaSetting('rag.ask.multimodal-max-images', v)"
            />
            <span class="qa-settings-label">张</span>
          </div>
          <div class="qa-settings-hint" v-if="qaSettings && !qaSettings.available">
            后端开关服务不可用，当前展示的是配置文件默认值。
          </div>
        </div>

        <!-- 高级检索：关系扩展（生产问答/图文问答均可选，默认关闭） -->
        <div class="qa-settings-bar" v-if="relationshipPanelOpen" style="flex-wrap: wrap">
          <div class="qa-settings-title" style="width: 100%">
            高级检索 · 关系扩展
            <span class="qa-settings-sub">默认关闭；开启后检索会额外召回关系候选并做基线去重，存在额外图查询开销，失败自动降级返回基线结果</span>
          </div>
          <div class="qa-settings-row" style="flex-wrap: wrap">
            <a-switch v-model:checked="relationshipEnabled" checked-children="已启用" un-checked-children="已关闭" />
            <span class="qa-settings-label">启用关系扩展</span>
            <a-input
              v-model:value="relationshipNamespace"
              :disabled="!relationshipEnabled"
              placeholder="来源命名空间，如 points-prd"
              size="small"
              style="width: 180px"
            />
            <a-input
              v-model:value="relationshipAnchors"
              :disabled="!relationshipEnabled"
              placeholder="锚点实体 ID，逗号分隔"
              size="small"
              style="width: 220px"
            />
          </div>
          <div class="qa-settings-row" style="flex-wrap: wrap">
            <span class="qa-settings-label">最大跳数</span>
            <a-input-number v-model:value="relationshipMaxHops" :min="1" :max="2" :disabled="!relationshipEnabled" size="small" style="width: 70px" />
            <span class="qa-settings-label">邻居上限</span>
            <a-input-number v-model:value="relationshipNeighborLimit" :min="1" :max="200" :disabled="!relationshipEnabled" size="small" style="width: 80px" />
            <span class="qa-settings-label">正文候选上限</span>
            <a-input-number v-model:value="relationshipChunkLimit" :min="1" :max="200" :disabled="!relationshipEnabled" size="small" style="width: 80px" />
            <a-input
              v-model:value="relationshipRelations"
              :disabled="!relationshipEnabled"
              placeholder="关系白名单，逗号分隔（可选）"
              size="small"
              style="width: 220px"
            />
          </div>
          <div class="qa-settings-hint" style="width: 100%">
            与「知识图谱」页面 ragGraphQuery 不同：关系扩展只做检索结果的关系召回补充与去重，不做图谱分析/多跳推理。
          </div>
        </div>

        <!-- 图文问答：图片上传与模式选择 -->
        <div class="image-qa-bar" v-if="imageQaMode">
          <a-upload
            list-type="picture-card"
            :file-list="imageFiles"
            :before-upload="beforeImageUpload"
            @remove="removeImage"
            :show-upload-list="true"
          >
            <div><span>+</span><div style="margin-top:4px">图片</div></div>
          </a-upload>
          <div class="image-qa-modes">
            <a-radio-group v-model:value="imageMode" size="small">
              <a-radio-button value="ocr_rag">OCR + 知识库检索</a-radio-button>
              <a-radio-button value="image_only">只看图 · 不查库</a-radio-button>
            </a-radio-group>
            <span class="image-qa-hint" v-if="imageMode === 'image_only'">答案不会检索知识库，请注意核对</span>
          </div>
        </div>

        <a-textarea
          v-model:value="inputText"
          :rows="3"
          :placeholder="imageQaMode ? '描述你想问的问题（可留空，仅凭图片提问）' : '输入你的问题，Enter 发送，Shift+Enter 换行'"
          @keydown="onKeyDown"
          :disabled="sending || (!imageQaMode && !currentSessionId)"
        />
        <a-button
          type="primary"
          :loading="sending"
          :disabled="imageQaMode ? (!inputText.trim() && !imageInputs.length) : (!inputText.trim() || !currentSessionId)"
          @click="sendMessage"
          style="margin-top: 8px"
        >
          发送
        </a-button>
        <span v-if="!imageQaMode && !currentSessionId" style="margin-left:12px;color:#999;font-size:12px">
          请先新建或选择一个对话
        </span>
        <span v-if="imageQaMode" style="margin-left:12px;color:#999;font-size:12px">
          图文问答为独立知识问答，不写入当前助手会话历史
        </span>
      </div>
    </div>

    <!-- 历史会话抽屉（按需展开，不常驻占列） -->
    <a-drawer v-model:open="historyOpen" title="历史会话" placement="left" :width="320" class="history-drawer">
      <button class="new-session-btn" @click="createSession(true)" :disabled="creatingSession">
        <plus-outlined /> 新建对话
      </button>
      <div class="session-list">
        <div
          v-for="s in sessions"
          :key="s.sessionId"
          class="session-item"
          :class="{ active: s.sessionId === currentSessionId }"
          @click="switchSession(s.sessionId)"
        >
          <span v-if="renamingId !== s.sessionId" class="session-title" @dblclick.stop="startRename(s)">{{ s.title || '新对话' }}</span>
          <a-input
            v-else v-model:value="renameText" size="small"
            @blur="confirmRename(s)" @keydown.enter="confirmRename(s)" @keydown.esc="cancelRename"
            @click.stop :ref="el => { if (el) el.focus() }"
          />
          <a-popconfirm title="确定删除该对话？" ok-text="确定" cancel-text="取消" @confirm="deleteSession(s.sessionId, $event)">
            <a-button type="text" size="small" class="delete-btn" @click.stop><delete-outlined /></a-button>
          </a-popconfirm>
        </div>
        <a-empty v-if="sessions.length === 0 && !loadingSessions" description="暂无对话" />
      </div>
    </a-drawer>

    <!-- 长期记忆管理 -->
    <a-modal
      v-model:open="memoryPanelVisible"
      title="长期记忆"
      :footer="null"
      width="560px"
    >
      <p style="color:#888;font-size:12px;margin-top:0">
        助手会从对话中自动抽取稳定事实并跨会话记住；也可以在这里手动添加或删除。
      </p>
      <div style="display:flex;gap:8px;margin-bottom:12px">
        <a-input
          v-model:value="newMemoryText"
          placeholder="例如：我偏好 Java 后端开发"
          @pressEnter="addOneMemory"
        />
        <a-button type="primary" :loading="addingMemory" @click="addOneMemory">添加</a-button>
      </div>
      <a-spin :spinning="loadingMemories">
        <div v-if="memories.length === 0" style="color:#999;text-align:center;padding:20px">
          暂无长期记忆
        </div>
        <div v-for="m in memories" :key="m.memoryId" class="memory-item">
          <span>{{ m.content }}</span>
          <a-button type="link" size="small" danger @click="removeOneMemory(m.memoryId)">删除</a-button>
        </div>
      </a-spin>
      <div style="margin-top:12px;text-align:right">
        <a-popconfirm title="确定清空全部长期记忆？" ok-text="确定" cancel-text="取消" @confirm="clearAllMemories">
          <a-button danger size="small" :disabled="memories.length === 0">清空全部</a-button>
        </a-popconfirm>
      </div>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, nextTick, onMounted, watch, onBeforeUnmount } from "vue";
import { useRoute, useRouter } from "vue-router";
import { message } from "ant-design-vue";
import { renderMarkdown } from "@/utils/markdown";
import {
  createChatSession,
  listChatSessions,
  getChatMessages,
  deleteChatSession,
  renameChatSession,
  listMemories,
  addMemory,
  deleteMemory,
  clearMemories,
} from "@/api/chatbot";
import {
  getModelList,
  fileToImageInput,
  getUserInfo,
  getQaSettings,
  setQaSetting,
} from "@/api/index";

// ── 状态 ──

const currentSessionId = ref(null);
const currentTitle = ref("知识问答");
const sessions = ref([]);
const messages = ref([]);
const inputText = ref("");

// ── 图文问答（走 /rag/ask POST 流式，独立于 chatbot 会话）──
const imageQaMode = ref(false);
const imageMode = ref("ocr_rag");
const imageFiles = ref([]);
const imageInputs = ref([]);

// ── 问答能力开关（页面可配，配置文件为默认值）──
const qaSettings = ref(null);       // { enabled, maxImages, maxBytes }
const isQaAdmin = ref(false);       // 与后端 PermissionHelper.isTeamAdmin() 口径一致
const qaSettingsOpen = ref(false);
const qaSettingSaving = ref(false);

// ── 生产问答高级检索：关系扩展（默认关闭；不落库，仅本次请求生效）──
const relationshipPanelOpen = ref(false);
const relationshipEnabled = ref(false);
const relationshipNamespace = ref("");
const relationshipAnchors = ref("");
const relationshipMaxHops = ref(1);
const relationshipNeighborLimit = ref(50);
const relationshipChunkLimit = ref(50);
const relationshipRelations = ref("");

const sending = ref(false);
const streaming = ref(false);
const streamingText = ref("");
const thinking = ref(false);
const thinkingText = ref("检索中…");
const loadingSessions = ref(false);
const loadingMessages = ref(false);
const creatingSession = ref(false);
const streamingRefs = ref([]);
const streamingGraphEvidence = ref(null);
const toolStatus = ref("");    // 当前工具调用状态文本

// 模型选择
const llmModels = ref([]);        // LLM 模型列表
const selectedModel = ref("");    // 当前选中的 modelCode（空字符串 = 使用默认）
const loadingModels = ref(false);

// 重命名
const renamingId = ref(null);
const renameText = ref("");

// 历史会话抽屉
const historyOpen = ref(false);
function openHistory() {
  historyOpen.value = true;
  loadSessions();
}

// 长期记忆
const memoryPanelVisible = ref(false);
const memories = ref([]);
const newMemoryText = ref("");
const loadingMemories = ref(false);
const addingMemory = ref(false);

const messagesContainer = ref(null);
let abortController = null;

const route = useRoute();
const router = useRouter();

// 快捷提问：覆盖知识库 / 平台用法 / 实时信息三类任务，点击填入输入框，由用户确认再发送
const quickQuestions = [
  '团队有哪些知识库？',
  '帮我总结最近的制度更新',
  '这个功能怎么使用？',
  '今天有什么最新的行业动态？',
];

// ── 生命周期 ──

onMounted(async () => {
  await loadSessions();
  loadModels();
  loadQaSettings();
  refreshQaAdmin();

  // 从门户等页面带问题跳转而来：首问直接带入并发送
  const q = (route.query.q || "").toString().trim();
  if (q) {
    if (!currentSessionId.value) await createSession();
    inputText.value = q;
    await nextTick();
    sendMessage();
    // 用完即清，避免刷新重复发送
    router.replace({ path: "/chat", query: {} });
    return;
  }

  // 默认进入会话页时，自动选中最近更新的会话并加载其消息，
  // 避免显示空白会话；列表已按 updatedAt 倒序，第一个即最近一次会话。
  if (sessions.value.length > 0) {
    await switchSession(sessions.value[0].sessionId);
  }
});

onBeforeUnmount(() => {
  if (abortController) {
    abortController.abort();
  }
});

// ── 长期记忆管理 ──

async function loadMemories() {
  loadingMemories.value = true;
  try {
    const resp = await listMemories();
    if (resp.data && resp.data.code === "200") {
      memories.value = resp.data.data || [];
    }
  } catch (e) {
    console.error("Failed to load memories", e);
  } finally {
    loadingMemories.value = false;
  }
}

async function openMemoryPanel() {
  memoryPanelVisible.value = true;
  await loadMemories();
}

async function addOneMemory() {
  const content = (newMemoryText.value || "").trim();
  if (!content) return;
  addingMemory.value = true;
  try {
    const resp = await addMemory(content);
    if (resp.data && resp.data.code === "200") {
      newMemoryText.value = "";
      message.success("已记住");
      await loadMemories();
    } else {
      message.error(resp.data?.message || "添加失败");
    }
  } catch (e) {
    message.error("添加失败");
  } finally {
    addingMemory.value = false;
  }
}

async function removeOneMemory(memoryId) {
  try {
    const resp = await deleteMemory(memoryId);
    if (resp.data && resp.data.code === "200") {
      memories.value = memories.value.filter((m) => m.memoryId !== memoryId);
      message.success("已删除");
    }
  } catch (e) {
    message.error("删除失败");
  }
}

async function clearAllMemories() {
  try {
    const resp = await clearMemories();
    if (resp.data && resp.data.code === "200") {
      memories.value = [];
      message.success("已清空");
    }
  } catch (e) {
    message.error("清空失败");
  }
}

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

async function createSession(closeDrawer = false) {
  creatingSession.value = true;
  try {
    const resp = await createChatSession("新对话");
    if (resp.data && resp.data.code === "200") {
      const session = resp.data.data;
      sessions.value.unshift(session);
      currentSessionId.value = session.sessionId;
      currentTitle.value = session.title || "新对话";
      messages.value = [];
      if (closeDrawer) historyOpen.value = false;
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

  await loadMessages(sessionId);
  historyOpen.value = false;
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
      if (sessions.value.length > 0) {
        // 删除当前会话后自动切到最近的一个，避免停留在空会话
        const next = sessions.value[0];
        currentSessionId.value = next.sessionId;
        currentTitle.value = next.title || "新对话";
        await loadMessages(next.sessionId);
      } else {
        currentSessionId.value = null;
        currentTitle.value = "知识问答";
        messages.value = [];
      }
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

// ── 问答能力开关（页面可配，配置文件为默认值）──

async function loadQaSettings() {
  try {
    const resp = await getQaSettings();
    const data = resp.data?.data || {};
    const sw = data.switches || {};
    const boolOf = (key) => sw[key]?.value === "true";
    const intOf = (key, fallback) => {
      const n = Number(sw[key]?.value);
      return Number.isFinite(n) ? n : fallback;
    };
    qaSettings.value = {
      available: data.available !== false,
      enabled: boolOf("rag.ask.multimodal-enabled"),
      maxImages: intOf("rag.ask.multimodal-max-images", 9),
      maxBytes: intOf("rag.ask.multimodal-max-bytes", 20971520),
    };
  } catch (e) {
    console.error("Failed to load QA settings", e);
    qaSettings.value = null;
  }
}

async function refreshQaAdmin() {
  try {
    const resp = await getUserInfo();
    const u = resp.data?.data || {};
    const tr = String(u.teamRole || "").toLowerCase();
    const platform = u.role === "admin" || u.role === "super_admin" || u.platformAdmin === true;
    isQaAdmin.value = platform || tr === "owner" || tr === "admin";
  } catch (e) {
    isQaAdmin.value = false;
  }
}

async function toggleQaSetting(key, value) {
  qaSettingSaving.value = true;
  try {
    await setQaSetting(key, String(value));
    message.success("已更新，后续问答立即生效");
    await loadQaSettings();
  } catch (e) {
    message.error("更新失败：" + (e?.response?.data?.message || e?.message || "未知错误"));
    await loadQaSettings();
  } finally {
    qaSettingSaving.value = false;
  }
}

function parseRelationshipExpansionForChat() {
  if (!relationshipEnabled.value) return null;
  const sourceNamespace = (relationshipNamespace.value || "").trim();
  const anchorEntityIds = (relationshipAnchors.value || "").split(",").map(v => v.trim()).filter(Boolean);
  const allowedRelations = (relationshipRelations.value || "").split(",").map(v => v.trim()).filter(Boolean);
  if (!sourceNamespace || !anchorEntityIds.length) {
    message.warning("启用关系扩展时必须填写来源命名空间和至少一个锚点实体 ID");
    return undefined;
  }
  return {
    enabled: true,
    sourceNamespace,
    anchorEntityIds,
    maxHops: relationshipMaxHops.value,
    neighborLimit: relationshipNeighborLimit.value,
    chunkLimit: relationshipChunkLimit.value,
    ...(allowedRelations.length ? { allowedRelations } : {}),
  };
}

// ── 图文问答（/rag/ask POST 流式）──

function toggleImageQaMode() {
  imageQaMode.value = !imageQaMode.value;
  if (!imageQaMode.value) {
    imageFiles.value = [];
    imageInputs.value = [];
  }
}

async function beforeImageUpload(file) {
  const isImage = file.type && file.type.startsWith("image/");
  if (!isImage) {
    message.error("仅支持图片文件");
    return false;
  }
  if (file.size > 20 * 1024 * 1024) {
    message.error("单张图片不能超过 20MB");
    return false;
  }
  if (imageInputs.value.length >= 9) {
    message.error("最多上传 9 张图片");
    return false;
  }
  try {
    const input = await fileToImageInput(file);
    imageInputs.value.push(input);
    return false; // 手动管理 file-list，阻止 a-upload 自动上传
  } catch (e) {
    message.error("图片读取失败");
    return false;
  }
}

function removeImage(file) {
  const uid = file.uid;
  const idx = imageFiles.value.findIndex((f) => f.uid === uid);
  if (idx >= 0) {
    imageFiles.value.splice(idx, 1);
    imageInputs.value.splice(idx, 1);
  }
}

function sendImageQaMessage() {
  const text = (inputText.value || "").trim();
  if (!text && !imageInputs.value.length) {
    return;
  }
  const relationshipExpansion = parseRelationshipExpansionForChat();
  if (relationshipExpansion === undefined) return;
  if (abortController) abortController.abort();
  const userMsg = {
    messageId: "local-" + Date.now(),
    sessionId: currentSessionId.value,
    role: "user",
    content: text || "[图片提问]",
    references: null,
    seq: messages.value.length + 1,
  };
  messages.value.push(userMsg);
  inputText.value = "";
  const snapshotImages = imageInputs.value.slice();
  imageFiles.value = [];
  imageInputs.value = [];
  sending.value = true;
  streaming.value = true;
  streamingText.value = "";
  thinking.value = true;
  streamingRefs.value = [];
  streamingGraphEvidence.value = null;
  scrollToBottom();

  const baseUrl = window._env_ && window._env_.BASE_API ? window._env_.BASE_API : "";
  const url = `${baseUrl}rag/ask/stream`;
  abortController = new AbortController();
  streamFinished = false;

  fetch(url, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Requested-With": "XMLHttpRequest",
    },
    body: JSON.stringify({
      query: text,
      images: snapshotImages,
      imageMode: imageMode.value,
      ocrEnabled: true,
      conversationId: currentSessionId.value || undefined,
      needReferences: true,
      ...(relationshipExpansion ? { searchOverrides: { relationshipExpansion } } : {}),
    }),
    signal: abortController.signal,
    credentials: "include",
  })
    .then((response) => {
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = "";
      // eventType 跨 read 分片保持，避免 event/data 被 TCP 拆开后事件类型丢失、text 被静默忽略
      let eventType = "";
      function processChunk() {
        reader.read().then(({ done, value }) => {
          if (done) { finishStream(); return; }
          buffer += decoder.decode(value, { stream: true });
          const lines = buffer.split("\n");
          buffer = lines.pop() || "";
          for (const line of lines) {
            const clean = line.endsWith("\r") ? line.slice(0, -1) : line;
            if (clean.startsWith("event:")) eventType = clean.slice(6).trim();
            else if (clean.startsWith("data:")) {
              handleSseEvent(eventType, clean.slice(5).trim());
              eventType = "";
            }
          }
          processChunk();
        }).catch((err) => {
          if (err.name !== "AbortError") { console.error("SSE read error", err); finishStream(); }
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

// ── SSR 流式对话 ──

function sendMessage() {
  if (imageQaMode.value) {
    sendImageQaMessage();
    return;
  }
  const text = inputText.value.trim();
  if (!text || !currentSessionId.value) return;
  const relationshipExpansion = parseRelationshipExpansionForChat();
  if (relationshipExpansion === undefined) return;

  // 取消之前的流式
  if (abortController) {
    abortController.abort();
  }

  // 添加用户消息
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

  // 构建 SSE URL
  const baseUrl = window._env_ && window._env_.BASE_API ? window._env_.BASE_API : "";
  let url = `${baseUrl}rag/chatbot/stream?sessionId=${encodeURIComponent(
    currentSessionId.value
  )}&message=${encodeURIComponent(text)}`;
  // 如果用户选择了模型，附带 modelCode 参数
  if (selectedModel.value) {
    url += `&modelCode=${encodeURIComponent(selectedModel.value)}`;
  }
  if (relationshipExpansion) {
    url += `&relationshipExpansion=${encodeURIComponent(JSON.stringify(relationshipExpansion))}`;
  }

  abortController = new AbortController();
  streamFinished = false;

  // 使用 fetch 进行 SSE 连接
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
      // eventType 必须跨 read 分片保持：Spring SseEmitter 的 "event:xxx" 与 "data:{...}"
      // 可能被 TCP 拆到两个 chunk，若放在 read 回调内部，data 到来时事件类型已丢失，
      // handleSseEvent 收到空类型会被 switch 静默忽略 —— 表现为后台不断出数据、前台不出字。
      let eventType = "";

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
            // 解析 SSE 事件：按行切分，最后一行可能不完整，留在 buffer 下次续接。
            // 行尾可能是 \n 或 \r\n，统一去掉 \r。
            const lines = buffer.split("\n");
            buffer = lines.pop() || "";

            for (const line of lines) {
              const clean = line.endsWith("\r") ? line.slice(0, -1) : line;
              if (clean.startsWith("event:")) {
                eventType = clean.slice(6).trim();
              } else if (clean.startsWith("data:")) {
                const dataStr = clean.slice(5).trim();
                handleSseEvent(eventType, dataStr);
                eventType = "";
              }
              // 空行是一个事件的结束；若 event/data 已配对，eventType 上面已清空。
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
    let data = JSON.parse(dataStr);
    // 兼容后端 SseEmitter 的 String 双重序列化：
    // 后端若先把对象 writeValueAsString 成字符串再交给 .data(String)，
    // 线上实际发出的 data 是 "{\"delta\":\"xxx\"}"（外层多一层引号/转义），
    // 这里 JSON.parse 得到的是字符串而非对象，需再解一层，否则 data.delta/stage 全为 undefined —— 表现为
    // 后台有数据、前台只闪图标不输出文字、最后空白。正确的根治在后端发对象，此处仅做兼容兜底。
    if (typeof data === "string") {
      try {
        data = JSON.parse(data);
      } catch {
        // 确实是非 JSON 的纯字符串，保持原样
      }
    }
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
      case "graph_evidence":
        streamingGraphEvidence.value = data;
        break;
      case "title":
        applySessionTitle(data.title);
        break;
      case "error":
        message.error(data.message || "服务错误");
        stopStreaming();
        break;
      case "done":
        finishStream(data);
        break;
    }
  } catch (e) {
    console.warn("Failed to parse SSE event data", dataStr);
  }
}

let streamFinished = false;

function finishStream(doneData) {
  if (streamFinished) {
    console.log("[SSE] finishStream skipped (already finished)");
    return;
  }
  streamFinished = true;
  console.log("[SSE] finishStream called, finalText.length=" + (streamingText.value || "").length);
  let finalText = streamingText.value;
  const refs = streamingRefs.value;

  // 不要添加空消息
  if (!finalText) {
    stopStreaming();
    return;
  }

  // 图文问答 image_only：显著标注答案未检索知识库（治理要求）
  if (imageQaMode.value && imageMode.value === "image_only") {
    finalText = "⚠️ 未检索知识库（只看图模式），请自行核对内容。\n\n" + finalText;
  }

  // 添加助手消息
  const assistantMsg = {
    messageId: "local-" + Date.now(),
    sessionId: currentSessionId.value,
    role: "assistant",
    content: finalText,
    references: imageQaMode.value ? [] : (refs || []),
    graphEvidence: imageQaMode.value ? null : streamingGraphEvidence.value,
    evidenceConflicts: doneData && doneData.evidenceConflicts ? doneData.evidenceConflicts : null,
    conflictWarning: !!(doneData && doneData.conflictWarning),
    seq: messages.value.length + 1,
  };
  messages.value.push(assistantMsg);

  // 图文问答不写入 chatbot 会话历史，不计入会话消息数（标题由后端 title 事件驱动）
  if (!imageQaMode.value) {
    const session = sessions.value.find(s => s.sessionId === currentSessionId.value);
    if (session) {
      session.messageCount = (session.messageCount || 0) + 2;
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
  streamingGraphEvidence.value = null;
}

// 会话标题由后端下发：首句占位（placeholder）-> LLM 改写（generated）
// 若用户已手动改名（editing 或本机改过），不要覆盖用户意图
function applySessionTitle(title) {
  if (!title || !currentSessionId.value) return;
  const session = sessions.value.find(s => s.sessionId === currentSessionId.value);
  if (session) {
    session.title = title;
  }
  currentTitle.value = title;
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
</script>

<style lang="less" scoped>
.memory-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  margin-bottom: 6px;
  background: #fafafa;
  border: 1px solid #f0f0f0;
  border-radius: 4px;
  font-size: 13px;
  line-height: 1.5;
}

.chat-container {
  height: 100%;
  min-height: 560px;
  background: #fff;
  display: flex;
  flex-direction: column;
}

.new-session-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  width: 100%;
  padding: 9px;
  border: 1px solid var(--brand-primary, #2f6b52);
  border-radius: 8px;
  background: #eaf3ee;
  color: var(--brand-primary, #2f6b52);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  font-family: inherit;
  transition: .15s;
  &:hover { background: var(--brand-primary, #2f6b52); color: #fff; }
  &:disabled { opacity: .6; cursor: default; }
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
  padding: 9px 10px;
  margin-bottom: 3px;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.2s;
  color: var(--ink-700, #35424a);

  &:hover {
    background: var(--surface-hover, #f2f6f3);
  }

  &.active {
    background: #eaf3ee;
    color: var(--brand-primary, #2f6b52);
    font-weight: 500;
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
  min-height: 0;
}

.chat-messages {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 24px 28px;
  background: #fff;
}

.welcome-area {
  text-align: center;
  padding: 11vh 20px 40px;
  color: var(--ink-500, #7a8694);

  .welcome-mark {
    width: 56px; height: 56px; border-radius: 15px; margin: 0 auto 18px;
    background: #eaf3ee; color: var(--brand-primary, #2f6b52);
    display: flex; align-items: center; justify-content: center;
    svg { width: 32px; height: 32px; }
  }

  h2 {
    font-size: 21px;
    margin-bottom: 10px;
    color: var(--ink-900, #1f2733);
    font-weight: 600;
  }

  p { font-size: 13px; margin: 0; }

  .welcome-hint {
    margin-top: 16px;
    color: var(--ink-400, #9aa6b2);
    font-size: 12px;
  }

  .welcome-suggest {
    display: flex; flex-wrap: wrap; gap: 10px; justify-content: center; margin-top: 26px;
    button {
      padding: 9px 14px; border: 1px solid var(--line, #e8edf0); border-radius: 18px;
      background: #fff; color: var(--ink-700, #35424a); font-size: 12.5px;
      cursor: pointer; font-family: inherit; transition: .15s;
      &:hover { border-color: var(--brand-primary, #2f6b52); color: var(--brand-primary, #2f6b52); background: #f4f9f6; }
    }
  }
}

.message-item {
  display: flex;
  margin-bottom: 16px;
  gap: 10px;

  &.user {
    flex-direction: row-reverse;

    .message-content {
      background: var(--brand-primary, #2f6b52);
      color: #fff;
    }

    .message-avatar {
      background: #eaf3ee;
      color: var(--brand-primary, #2f6b52);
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
    color: var(--brand-primary, #2f6b52);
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

.message-conflict-warning {
  margin-top: 10px;
  padding: 8px 10px;
  background: rgba(217, 119, 6, 0.08);
  border-left: 3px solid #d97706;
  border-radius: 4px;
  font-size: 12px;
  color: #8a5200;
}

.conflict-markers {
  margin-left: 6px;
  font-weight: 600;
}

.message-graph-evidence {
  margin-top: 10px;
  padding: 8px 10px;
  background: rgba(47, 107, 82, 0.06);
  border-left: 3px solid var(--brand-primary, #2f6b52);
  border-radius: 4px;
  font-size: 12px;
}

.graph-evidence-hint {
  margin-left: 8px;
  font-weight: normal;
  color: #888;
}

.graph-evidence-rel {
  margin: 3px 0;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}

.graph-evidence-node {
  font-weight: 600;
  color: #333;
}

.graph-evidence-edge {
  color: var(--brand-primary, #2f6b52);
}

.graph-evidence-hits {
  margin-top: 6px;
  color: #666;
}

.graph-evidence-hits a {
  color: var(--brand-primary, #2f6b52);
  text-decoration: none;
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

.ref-thumb {
  width: 56px;
  height: 42px;
  object-fit: cover;
  border: 1px solid #e8e8e8;
  border-radius: 4px;
  vertical-align: middle;
}

.ref-image-link {
  flex-shrink: 0;
}

.streaming-cursor {
  display: inline-block;
  animation: blink 1s step-end infinite;
  color: var(--brand-primary, #2f6b52);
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
  color: var(--brand-primary, #2f6b52);
  font-size: 12px;
  animation: pulse 1.5s ease-in-out infinite;
}

@keyframes pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.5; }
}

// 输入区
.chat-input-area {
  padding: 10px 20px 16px;
  border-top: 1px solid var(--line, #eef1f3);
  background: #fff;

  :deep(textarea) {
    resize: none;
  }
}

.input-toolbar {
  display: flex; align-items: center; justify-content: space-between;
  margin-bottom: 10px;
  .tool-left { display: flex; align-items: center; gap: 4px; }
  .tool-title { font-size: 13px; font-weight: 500; color: var(--ink-500, #7a8694); }
  .tool-right { display: flex; align-items: center; gap: 8px; }
  .hist-count {
    display: inline-flex; align-items: center; justify-content: center;
    min-width: 16px; height: 16px; padding: 0 4px; margin-left: 2px;
    background: #eaf3ee; color: var(--brand-primary, #2f6b52);
    border-radius: 8px; font-size: 10px;
  }
  .tool-btn {
    display: flex; align-items: center; gap: 5px;
    border: none; background: transparent; cursor: pointer;
    font-size: 12px; color: var(--ink-500, #7a8694); font-family: inherit;
    padding: 5px 7px; border-radius: 6px;
    svg { width: 15px; height: 15px; }
    &:hover { background: var(--surface-hover, #f2f6f3); color: var(--brand-primary, #2f6b52); }
    &.tool-btn-active { background: var(--brand-primary, #2f6b52); color: #fff; }
  }
  .model-select { width: 150px; }
}
.image-qa-bar {
  display: flex; align-items: flex-start; gap: 16px;
  margin-bottom: 10px; padding: 10px 12px;
  background: var(--surface-hover, #f7faf8); border-radius: 8px;
  .image-qa-modes {
    display: flex; flex-direction: column; gap: 6px; padding-top: 4px;
  }
  .image-qa-hint { font-size: 11px; color: #d48806; }
}
.qa-settings-bar {
  display: flex; flex-direction: column; gap: 8px;
  margin-bottom: 10px; padding: 10px 12px;
  background: #fffbe6; border: 1px solid #ffe58f; border-radius: 8px;
  .qa-settings-title { font-size: 12px; font-weight: 600; color: #ad6800; }
  .qa-settings-sub { font-size: 11px; font-weight: 400; color: #b58900; margin-left: 8px; }
  .qa-settings-row { display: flex; align-items: center; gap: 8px; }
  .qa-settings-label { font-size: 12px; color: #595959; }
  .qa-settings-hint { font-size: 11px; color: #bfbfbf; }
}
</style>

<style lang="less">
/* 会话页：只有中间历史消息区滚动，整页不滚。
   .wb-shell / .content 属于父布局组件，需全局样式覆盖。
   关键点：
   1) workbench 的 .wb-shell 只有 min-height:100vh、.content 是 flex:1 + overflow-y:auto，
      整条链没有确定高度，导致 chat-container 的 height:100% 与 chat-messages 的 flex 滚动
      失去参照，退化成整页滚动。故这里把布局链钉成确定的视口高度。
   2) .content 的 overflow:hidden 必须加 !important —— workbench 是 scoped 样式，
      编译后 .content[data-v] 与本规则同优先级且后加载，会反过来盖掉本规则。 */
.wb-shell:has(> .main > .content > .chat-container) {
  height: 100vh;
  min-height: 0;
  overflow: hidden;
}
.wb-shell:has(> .main > .content > .chat-container) > .main {
  min-height: 0;
  overflow: hidden;
}
.content:has(> .chat-container) {
  padding: 0;
  height: 100%;
  min-height: 0;
  overflow: hidden !important;
}
/* 覆盖 chat-container scoped 里的 min-height:560px，避免矮屏撑破视口、把输入区挤出屏幕 */
.content:has(> .chat-container) > .chat-container {
  min-height: 0;
}

/* 历史会话抽屉渲染在 body 下，用全局样式 */
.history-drawer {
  .ant-drawer-body { padding: 16px; }
  .new-session-btn {
    display: flex; align-items: center; justify-content: center; gap: 7px;
    width: 100%; padding: 10px; margin-bottom: 14px;
    border: 1px solid #2f6b52; border-radius: 8px;
    background: #eaf3ee; color: #2f6b52;
    font-size: 13px; font-weight: 500; cursor: pointer; font-family: inherit;
    &:hover { background: #2f6b52; color: #fff; }
  }
  .session-item {
    display: flex; justify-content: space-between; align-items: center;
    padding: 10px; margin-bottom: 3px; border-radius: 8px; cursor: pointer; color: #35424a;
    &:hover { background: #f2f6f3; }
    &.active { background: #eaf3ee; color: #2f6b52; font-weight: 500; }
    .session-title { flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; }
    .delete-btn { opacity: 0; }
    &:hover .delete-btn { opacity: 1; }
  }
}
</style>

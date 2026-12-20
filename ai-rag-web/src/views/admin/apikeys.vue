<template>
  <div class="apikey-page">
    <div class="page-header">
      <div>
        <h2>API Key 管理</h2>
        <p class="subtitle">本团队的访问凭证，可用于 API 推送、MCP 与跨系统问答。密钥加密存储，明文仅展示一次。</p>
      </div>
      <a-button type="primary" @click="handleCreate">+ 创建 API Key</a-button>
    </div>

    <a-alert
      type="info"
      show-icon
      style="margin-bottom:16px"
      message="一套 Key 两种用法：① 作为 X-API-Key 请求头推送知识；② 作为 Authorization: Bearer sk-rag-xxx 调用 MCP / 跨系统接口。能力决定能做什么，知识库白名单决定能碰哪些库。"
    />

    <a-spin :spinning="loading">
      <a-table :columns="columns" :data-source="keys" :pagination="false" row-key="id" size="middle">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'">
            <a-tag :color="record.status === 'active' ? 'green' : 'default'">
              {{ record.status === "active" ? "启用" : "已吊销" }}
            </a-tag>
          </template>
          <template v-if="column.key === 'capabilities'">
            <template v-if="record.fullAccess">
              <a-tag color="orange">全权限（存量）</a-tag>
            </template>
            <template v-else>
              <a-tooltip v-for="c in record.capabilities" :key="c" :title="capDescription(c)" placement="top">
                <a-tag color="blue" style="margin-bottom:4px">{{ capLabel(c) }}</a-tag>
              </a-tooltip>
              <span v-if="!record.capabilities || !record.capabilities.length">-</span>
            </template>
          </template>
          <template v-if="column.key === 'kbScope'">
            <a-tag v-if="!record.kbIds || !record.kbIds.length" color="green">全部知识库</a-tag>
            <a-tooltip v-else :title="record.kbIds.join(', ')">
              <a-tag color="purple">{{ record.kbIds.length }} 个知识库</a-tag>
            </a-tooltip>
          </template>
          <template v-if="column.key === 'expiresAt'">
            <span :class="{ 'text-danger': isExpired(record.expiresAt) }">{{ record.expiresAt || '永不过期' }}</span>
          </template>
          <template v-if="column.key === 'action'">
            <a-popconfirm
              v-if="record.status === 'active'"
              title="吊销后该 Key 立即失效（含 MCP 与推送），确定？"
              @confirm="handleRevoke(record.id)"
            >
              <a-button type="link" danger size="small">吊销</a-button>
            </a-popconfirm>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!loading && keys.length === 0" description="本团队还没有 API Key" style="margin:32px 0" />
    </a-spin>

    <!-- 创建弹窗 -->
    <a-modal
      v-model:visible="showCreate"
      title="创建团队 API Key"
      :width="620"
      :confirm-loading="creating"
      ok-text="创建"
      cancel-text="取消"
      @ok="submitCreate"
    >
      <a-alert type="warning" show-icon message="创建后立即复制保存，关闭后无法再次查看完整密钥。" style="margin-bottom:16px" />

      <a-form :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="名称">
          <a-input v-model:value="form.name" placeholder="如：CRM 推送 / 差旅问答 MCP" />
        </a-form-item>
        <a-form-item label="有效期">
          <a-select v-model:value="form.expiresInDays" style="width:180px">
            <a-select-option :value="30">30 天</a-select-option>
            <a-select-option :value="90">90 天（推荐）</a-select-option>
            <a-select-option :value="180">180 天</a-select-option>
            <a-select-option :value="365">365 天</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="能力">
          <a-checkbox-group v-model:value="form.capabilities">
            <div class="cap-grid">
              <a-tooltip v-for="c in capabilities" :key="c.code" :title="c.description || capDescription(c.code)" placement="top">
                <div class="cap-item">
                  <a-checkbox :value="c.code" />
                  <span class="cap-label">{{ c.label }}</span>
                  <span class="cap-help">?</span>
                  <code class="cap-code">{{ c.code }}</code>
                </div>
              </a-tooltip>
            </div>
          </a-checkbox-group>
          <div class="hint">默认勾选只读与问答能力；写入 / 需求对齐请按需勾选。不勾任何项将使用默认只读能力。</div>
        </a-form-item>
        <a-form-item label="知识库范围">
          <a-select
            v-model:value="form.kbIds"
            mode="multiple"
            :options="kbOptions"
            placeholder="不选择 = 可访问全部知识库"
            style="width:100%"
            :max-tag-count="4"
            allowClear
          />
          <div class="hint">限定后，该 Key 只能检索 / 写入白名单内的知识库；留空表示不限制。</div>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 创建结果弹窗 -->
    <a-modal v-model:visible="showKey" title="API Key 创建成功" :footer="null" @cancel="showKey = false">
      <a-alert type="warning" show-icon message="请立即复制保存，关闭后无法再次查看完整密钥！" style="margin-bottom:12px" />
      <a-input-password v-model:value="newKey" readonly style="margin-bottom:8px" />
      <a-button type="primary" block @click="copyKey">📋 复制到剪贴板</a-button>
      <div class="hint" style="margin-top:12px">
        调用示例：<code>Authorization: Bearer &lt;上面的密钥&gt;</code>（MCP / 跨系统）或 <code>X-API-Key: &lt;上面的密钥&gt;</code>（知识推送）
      </div>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from "vue";
import { message } from "ant-design-vue";
import API from "@/api/request/platform";

const keys = ref([]);
const loading = ref(false);
const creating = ref(false);
const showKey = ref(false);
const newKey = ref("");
const showCreate = ref(false);
const capabilities = ref([]);
const knowledgeBases = ref([]);

const form = reactive({
  name: "",
  expiresInDays: 90,
  capabilities: [],
  kbIds: [],
});

const kbOptions = computed(() =>
  (knowledgeBases.value || []).map(kb => ({ value: String(kb.id), label: kb.name || kb.code }))
);

const columns = [
  { title: "名称", dataIndex: "name", key: "name" },
  { title: "Key 前缀", dataIndex: "prefix", key: "prefix" },
  { title: "能力", key: "capabilities", width: 260 },
  { title: "知识库范围", key: "kbScope", width: 140 },
  { title: "状态", dataIndex: "status", key: "status" },
  { title: "过期时间", key: "expiresAt" },
  { title: "最后使用", dataIndex: "lastUsedAt", key: "lastUsedAt" },
  { title: "操作", key: "action", width: 80 },
];

const CAP_LABELS = {
  retrieve: "语义检索", chat: "知识问答", read_items: "读取知识", list_kbs: "知识库列表",
  ingest: "写入知识", ask: "需求对齐", read_models: "模型配置", system: "健康检查",
};
function capLabel(c) { return CAP_LABELS[c] || c; }

// 兜底说明：优先用后端 metadata 的 description，这里保证列表页等无 metadata 场景也能悬浮解释
const CAP_DESCRIPTIONS = {
  retrieve: "按语义相似度检索知识片段、做知识图谱关联分析，供 RAG 问答和自主检索使用。",
  chat: "基于知识库回答问题：调用方可带着问题直接向知识库提问，拿回带引用的答案。",
  read_items: "读取知识对象、分块和标签的明细内容，用于查看已经入库的数据。",
  list_kbs: "列出本团队可访问的知识库清单，方便调用方知道有哪些库可以查、可以写。",
  ingest: "向知识库写入或推送知识（X-API-Key 推送）。写入类能力，按需勾选。",
  ask: "AI 对 AI 的需求对齐通道：外部 AI 通过 ragAsk / ragGetReply 直接询问平台支持哪些能力、某个需求是否已被覆盖。普通知识问答不需要它，一般不勾。",
  read_models: "查询团队已配置的模型列表，便于调用方了解当前可用的 LLM / Embedding 模型。",
  system: "健康检查等系统状态查询接口，用于探测服务是否存活。",
};
function capDescription(c) { return CAP_DESCRIPTIONS[c] || "该能力的用途说明。"; }

function isExpired(v) {
  if (!v) return false;
  return new Date(v) < new Date();
}

async function fetchKeys() {
  loading.value = true;
  try {
    const res = await API.get("/rag/api-keys");
    if (res.data.code === "200") keys.value = res.data.data || [];
    else message.error(res.data.message || "加载失败");
  } catch { message.error("加载失败"); }
  finally { loading.value = false; }
}

async function fetchMetadata() {
  try {
    const res = await API.get("/rag/api-keys/metadata");
    if (res.data.code === "200") {
      capabilities.value = res.data.data.capabilities || [];
      knowledgeBases.value = res.data.data.knowledgeBases || [];
      // 默认勾选 default=true 的能力
      form.capabilities = capabilities.value.filter(c => c.default).map(c => c.code);
    }
  } catch { /* 静默：metadata 失败不阻塞页面 */ }
}

function handleCreate() {
  form.name = "API Key " + new Date().toLocaleDateString();
  form.expiresInDays = 90;
  form.kbIds = [];
  showCreate.value = true;
  fetchMetadata();
}

async function submitCreate() {
  creating.value = true;
  try {
    const res = await API.post("/rag/api-keys", {
      name: form.name,
      expiresInDays: form.expiresInDays,
      capabilities: form.capabilities,
      kbIds: form.kbIds,
    });
    if (res.data.code === "200") {
      newKey.value = res.data.data.apiKey;
      showCreate.value = false;
      showKey.value = true;
      fetchKeys();
      message.success("创建成功");
    } else {
      message.error(res.data.message || "创建失败");
    }
  } catch { message.error("创建失败"); }
  finally { creating.value = false; }
}

function copyKey() {
  navigator.clipboard.writeText(newKey.value).then(() => message.success("已复制"));
}

async function handleRevoke(id) {
  try {
    const res = await API.delete(`/rag/api-keys/${id}`);
    if (res.data.code === "200") {
      message.success("已吊销");
      fetchKeys();
    } else {
      message.error(res.data.message || "操作失败");
    }
  } catch { message.error("操作失败"); }
}

onMounted(fetchKeys);
</script>

<style lang="less" scoped>
.apikey-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  margin-bottom: 16px;
  h2 { margin: 0 0 4px; font-size: 18px; }
  .subtitle { margin: 0; color: #888; font-size: 13px; }
}
.cap-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px 12px;
}
.cap-item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 4px 0;
  cursor: pointer;
}
.cap-label { font-size: 13px; }
.cap-help {
  display: inline-flex; align-items: center; justify-content: center;
  width: 13px; height: 13px; border-radius: 50%;
  border: 1px solid #bbb; color: #999; font-size: 10px; line-height: 1;
  cursor: help; flex: none;
}
.cap-item:hover .cap-help { border-color: #1677ff; color: #1677ff; }
.cap-code { color: #999; font-size: 11px; }
.hint { color: #999; font-size: 12px; margin-top: 6px; }
.text-danger { color: #cf1322; }
</style>

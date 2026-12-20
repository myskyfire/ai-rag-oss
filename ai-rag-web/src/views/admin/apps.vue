<template>
  <div class="apps-page">
    <div class="page-header">
      <div>
        <h2>接入应用管理</h2>
        <p class="subtitle">注册外部系统 / 数字员工的接入主体，配置凭据、绑定 Key、声明可访问的知识库范围。</p>
      </div>
      <a-button type="primary" @click="handleCreate">+ 新建接入应用</a-button>
    </div>

    <a-alert
      type="info"
      show-icon
      style="margin-bottom:16px"
      message="接入应用 = 谁在调用；API Key = 用什么凭证；两者一对一关联。actor 决定「谁在操作」，subject 决定「为谁服务」。"
    />

    <a-spin :spinning="loading">
      <a-table :columns="columns" :data-source="apps" :pagination="false" row-key="id" size="middle">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'">
            <a-tag :color="record.status === 'active' ? 'green' : 'default'">
              {{ record.status === "active" ? "启用" : "已停用" }}
            </a-tag>
          </template>
          <template v-if="column.key === 'apiKey'">
            <span v-if="record.apiKeyId">{{ keyName(record.apiKeyId) }}</span>
            <a-tag v-else color="default">未绑定</a-tag>
          </template>
          <template v-if="column.key === 'kbScope'">
            <a-tag v-if="!record.kbIds || !record.kbIds.length" color="green">全部知识库</a-tag>
            <a-tooltip v-else :title="record.kbIds.join(', ')">
              <a-tag color="purple">{{ record.kbIds.length }} 个</a-tag>
            </a-tooltip>
          </template>
          <template v-if="column.key === 'action'">
            <a-button type="link" size="small" @click="handleEdit(record)">编辑</a-button>
            <a-popconfirm
              v-if="record.status === 'active'"
              title="停用后该应用的 token 换取与验签立即失效，确定？"
              @confirm="handleDisable(record.id)"
            >
              <a-button type="link" size="small">停用</a-button>
            </a-popconfirm>
            <a-popconfirm title="删除应用会一并删除其主体与身份映射，确定？" @confirm="handleDelete(record.id)">
              <a-button type="link" danger size="small">删除</a-button>
            </a-popconfirm>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!loading && apps.length === 0" description="本团队还没有接入应用" style="margin:32px 0" />
    </a-spin>

    <!-- 创建结果弹窗：clientSecret 仅此一次 -->
    <a-modal v-model:visible="showSecret" title="应用创建成功" :footer="null" @cancel="showSecret = false">
      <a-alert type="warning" show-icon message="请立即复制保存 clientSecret，关闭后无法再次查看！" style="margin-bottom:12px" />
      <div class="secret-row"><span>clientId：</span><a-input :value="created.clientId" readonly /></div>
      <div class="secret-row"><span>clientSecret：</span><a-input-password :value="created.clientSecret" readonly /></div>
      <a-button type="primary" block @click="copySecret">📋 复制凭据</a-button>
      <div class="hint" style="margin-top:12px">
        换取 token：<code>POST /rag/auth/service-token/exchange</code>，入参 clientId / clientSecret / externalUserId。
      </div>
    </a-modal>

    <!-- 轮换密钥结果 -->
    <a-modal v-model:visible="showRotated" title="clientSecret 已轮换" :footer="null">
      <a-alert type="warning" show-icon message="旧值立即失效，新值仅展示一次。" style="margin-bottom:12px" />
      <a-input-password :value="rotatedSecret" readonly />
    </a-modal>

    <!-- 编辑抽屉：三 Tab -->
    <a-drawer
      v-model:visible="showEdit"
      :title="editing.id ? '编辑接入应用' : '新建接入应用'"
      width="720"
      :footer="null"
      @close="onDrawerClose"
    >
      <a-tabs v-model:activeKey="activeTab">
        <!-- Tab 1 基本信息 -->
        <a-tab-pane key="basic" tab="基本信息">
          <a-form :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
            <a-form-item label="应用名称">
              <a-input v-model:value="form.systemName" placeholder="如：智能运维平台" />
            </a-form-item>
            <a-form-item label="systemId">
              <a-input v-model:value="form.systemId" :disabled="!!editing.id" placeholder="如：aiops（全局唯一）" />
            </a-form-item>
            <a-form-item label="用途说明">
              <a-textarea v-model:value="form.description" :rows="2" placeholder="这个应用接入来做什么" />
            </a-form-item>
            <a-form-item label="绑定 API Key">
              <a-select v-model:value="form.apiKeyId" :options="keyOptions" placeholder="选择本团队的 Key" allowClear style="width:100%" />
              <div class="hint">一个应用绑一把 Key；撤销该 Key 会同时切断本应用接入。</div>
            </a-form-item>
            <a-form-item label="知识库范围">
              <a-select v-model:value="form.kbIds" mode="multiple" :options="kbOptions" placeholder="不选择 = 全部知识库" style="width:100%" :max-tag-count="4" allowClear />
            </a-form-item>
            <a-form-item label="验签密钥引用">
              <a-input v-model:value="form.jwtSecretRef" placeholder="密钥环 keyId，留空回退全局配置" />
              <div class="hint">指向密钥管理的 keyId，不存明文；留空则用平台全局 jwt-secret。</div>
            </a-form-item>
            <a-form-item v-if="editing.id" label="clientId">
              <a-input :value="editing.clientId" readonly />
              <a-button type="link" size="small" style="padding-left:0" @click="handleRotate">轮换 clientSecret</a-button>
            </a-form-item>
          </a-form>
          <div class="drawer-footer">
            <a-button type="primary" :loading="saving" @click="submitBasic">保存基本信息</a-button>
          </div>
        </a-tab-pane>

        <!-- Tab 2 行为主体 -->
        <a-tab-pane key="actors" tab="行为主体" :disabled="!editing.id">
          <a-alert type="info" show-icon message="actor 由平台权威声明，调用方换取 token 时无法传入，杜绝伪造数字员工身份。" style="margin-bottom:12px" />
          <a-button type="dashed" block @click="openActorModal" style="margin-bottom:12px">+ 新增主体</a-button>
          <a-table :columns="actorColumns" :data-source="actors" :pagination="false" row-key="id" size="small">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'actorType'">
                <a-tooltip :title="actorTypeDesc(record.actorType)">
                  <a-tag color="blue">{{ actorTypeLabel(record.actorType) }} <span class="q">?</span></a-tag>
                </a-tooltip>
              </template>
              <template v-if="column.key === 'delegationMode'">
                <a-tooltip :title="delegationDesc(record.delegationMode)">
                  <span>{{ delegationLabel(record.delegationMode) }} <span class="q">?</span></span>
                </a-tooltip>
              </template>
              <template v-if="column.key === 'status'">
                <a-tag :color="record.status === 'active' ? 'green' : 'default'">{{ record.status === 'active' ? '启用' : '停用' }}</a-tag>
              </template>
              <template v-if="column.key === 'action'">
                <a-popconfirm title="删除该主体？" @confirm="handleDeleteActor(record.id)">
                  <a-button type="link" danger size="small">删除</a-button>
                </a-popconfirm>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <!-- Tab 3 身份映射 -->
        <a-tab-pane key="identities" tab="身份映射" :disabled="!editing.id">
          <a-alert type="info" show-icon message="外部用户 → 平台内部用户，由平台权威声明、调用方不可自报。数据权限按映射的内部用户计算。" style="margin-bottom:12px" />
          <a-button type="dashed" block @click="openIdentityModal" style="margin-bottom:12px">+ 新增映射</a-button>
          <a-table :columns="identityColumns" :data-source="identities" :pagination="false" row-key="id" size="small">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'internalUserId'">
                {{ userName(record.internalUserId) }}
              </template>
              <template v-if="column.key === 'action'">
                <a-popconfirm title="删除该映射？" @confirm="handleDeleteIdentity(record.id)">
                  <a-button type="link" danger size="small">删除</a-button>
                </a-popconfirm>
              </template>
            </template>
          </a-table>
        </a-tab-pane>
      </a-tabs>
    </a-drawer>

    <!-- 新增主体弹窗 -->
    <a-modal v-model:visible="showActor" title="新增行为主体" @ok="submitActor" :confirm-loading="savingActor">
      <a-form :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="类型">
          <a-select v-model:value="actorForm.actorType" :options="actorTypeOptions" placeholder="选择类型" style="width:100%" />
        </a-form-item>
        <a-form-item label="actorId" v-if="actorForm.actorType !== 'human'">
          <a-input v-model:value="actorForm.actorId" placeholder="如：agent-cs-01" />
        </a-form-item>
        <a-form-item label="显示名">
          <a-input v-model:value="actorForm.displayName" placeholder="如：客服助手A" />
        </a-form-item>
        <a-form-item label="委托模式">
          <a-select v-model:value="actorForm.delegationMode" :options="delegationOptions" style="width:100%" />
        </a-form-item>
        <a-form-item v-if="actorForm.delegationMode === 'autonomous'" label="归属服务账号">
          <a-select v-model:value="actorForm.ownerUserId" :options="userOptions" placeholder="autonomous 模式的数据权限归属用户" show-search option-filter-prop="label" style="width:100%" />
          <div class="hint">无真人 subject 时，数据权限按此账号计算，不受 Key 创建人变动影响。</div>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 新增映射弹窗 -->
    <a-modal v-model:visible="showIdentity" title="新增身份映射" @ok="submitIdentity" :confirm-loading="savingIdentity" width="560">
      <a-form :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="外部用户 ID">
          <a-input v-model:value="identityForm.externalUserId" placeholder="外部系统里的用户标识" />
        </a-form-item>
        <a-form-item label="平台内部用户">
          <a-select v-model:value="identityForm.internalUserId" :options="userOptions" placeholder="搜索并选择" show-search option-filter-prop="label" style="width:100%" />
        </a-form-item>
        <a-form-item label="默认 actor">
          <a-select v-model:value="identityForm.actorType" :options="actorTypeOptions" allowClear placeholder="留空 = 真人直连" style="width:100%" />
        </a-form-item>
        <a-form-item label="actorId" v-if="identityForm.actorType && identityForm.actorType !== 'human'">
          <a-input v-model:value="identityForm.actorId" placeholder="对应行为主体的 actorId" />
        </a-form-item>
        <a-form-item label="委托模式">
          <a-select v-model:value="identityForm.delegationMode" :options="delegationOptions" allowClear placeholder="默认 direct" style="width:100%" />
        </a-form-item>
        <a-form-item label="知识库范围">
          <a-select v-model:value="identityForm.scopes" mode="multiple" :options="kbOptions" placeholder="不选择 = 不额外收窄" style="width:100%" :max-tag-count="4" allowClear />
          <div class="hint">映射级的 kb 收窄，会与 Key / 用户自身权限求交。</div>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from "vue";
import { message } from "ant-design-vue";
import API from "@/api/request/platform";

const apps = ref([]);
const loading = ref(false);
const saving = ref(false);
const showEdit = ref(false);
const activeTab = ref("basic");
const editing = ref({});

const apiKeys = ref([]);
const knowledgeBases = ref([]);
const users = ref([]);

const showSecret = ref(false);
const created = reactive({ clientId: "", clientSecret: "" });
const showRotated = ref(false);
const rotatedSecret = ref("");

const form = reactive({ systemId: "", systemName: "", description: "", apiKeyId: undefined, kbIds: [], jwtSecretRef: "" });

const columns = [
  { title: "应用名称", dataIndex: "systemName", key: "systemName" },
  { title: "systemId", dataIndex: "systemId", key: "systemId" },
  { title: "绑定 Key", key: "apiKey" },
  { title: "主体数", key: "actorCount", dataIndex: "actorCount" },
  { title: "知识库范围", key: "kbScope" },
  { title: "状态", key: "status" },
  { title: "操作", key: "action", width: 180 },
];
const actorColumns = [
  { title: "类型", key: "actorType" },
  { title: "actorId", dataIndex: "actorId", key: "actorId" },
  { title: "显示名", dataIndex: "displayName", key: "displayName" },
  { title: "委托模式", key: "delegationMode" },
  { title: "状态", key: "status" },
  { title: "操作", key: "action" },
];
const identityColumns = [
  { title: "外部用户", dataIndex: "externalUserId", key: "externalUserId" },
  { title: "平台用户", key: "internalUserId" },
  { title: "默认 actor", dataIndex: "actorType", key: "actorType" },
  { title: "委托模式", dataIndex: "delegationMode", key: "delegationMode" },
  { title: "操作", key: "action" },
];

// tooltip 解释（延续 apikeys.vue 的 ACTOR_DESCRIPTIONS 思路，后端 metadata 也返回 description）
const ACTOR_TYPES = {
  human: { label: "真人", desc: "真人直接调用，数据权限归属该用户本人。" },
  service: { label: "服务账号", desc: "系统 / 服务账号自主调用，actorId 为系统标识。" },
  agent: { label: "数字员工", desc: "数字员工调用，可设委托模式，由平台权威声明、调用方无法伪造。" },
};
const DELEGATIONS = {
  direct: { label: "直连", desc: "真人直接调用，数据权限归属本人。" },
  delegated: { label: "委托", desc: "真人委托给数字员工，数据权限仍按委托人计算。" },
  autonomous: { label: "自主", desc: "数字员工自主调用，无真人 subject；数据权限归属该 actor 上显式配置的服务账号。" },
};
function actorTypeLabel(c) { return (ACTOR_TYPES[c] || {}).label || c || "-"; }
function actorTypeDesc(c) { return (ACTOR_TYPES[c] || {}).desc || "该主体的用途说明。"; }
function delegationLabel(c) { return (DELEGATIONS[c] || {}).label || c || "-"; }
function delegationDesc(c) { return (DELEGATIONS[c] || {}).desc || "该委托模式的说明。"; }

const actorTypeOptions = Object.entries(ACTOR_TYPES).map(([value, v]) => ({ value, label: v.label }));
const delegationOptions = Object.entries(DELEGATIONS).map(([value, v]) => ({ value, label: v.label }));

const keyOptions = computed(() => (apiKeys.value || []).map(k => ({ value: k.id, label: k.name || k.prefix })));
const kbOptions = computed(() => (knowledgeBases.value || []).map(kb => ({ value: String(kb.id), label: kb.name || kb.code })));
const userOptions = computed(() => (users.value || []).map(u => ({ value: u.id, label: `${u.displayName || u.userName}（${u.userName}）` })));
function keyName(id) { return (apiKeys.value || []).find(k => k.id === id)?.name || ("Key #" + id); }
function userName(id) { return (users.value || []).find(u => u.id === id)?.displayName || ("用户 " + id); }

// 主体 / 映射弹窗
const actors = ref([]);
const identities = ref([]);
const showActor = ref(false);
const savingActor = ref(false);
const showIdentity = ref(false);
const savingIdentity = ref(false);
const actorForm = reactive({ actorType: "agent", actorId: "", displayName: "", delegationMode: "delegated", ownerUserId: undefined });
const identityForm = reactive({ externalUserId: "", internalUserId: undefined, actorType: undefined, actorId: "", delegationMode: undefined, scopes: [] });

async function fetchList() {
  loading.value = true;
  try {
    const res = await API.get("/rag/apps");
    if (res.data.code === "200") apps.value = res.data.data || [];
    else message.error(res.data.message || "加载失败");
  } catch { message.error("加载失败"); }
  finally { loading.value = false; }
}

async function fetchMetadata() {
  try {
    const res = await API.get("/rag/apps/metadata");
    if (res.data.code === "200") {
      const d = res.data.data || {};
      apiKeys.value = d.apiKeys || [];
      knowledgeBases.value = d.knowledgeBases || [];
      users.value = d.users || [];
    }
  } catch { /* 静默 */ }
}

function resetForm() {
  form.systemId = ""; form.systemName = ""; form.description = "";
  form.apiKeyId = undefined; form.kbIds = []; form.jwtSecretRef = "";
}
function handleCreate() {
  resetForm();
  editing.value = {};
  activeTab.value = "basic";
  showEdit.value = true;
  fetchMetadata();
}
async function handleEdit(record) {
  editing.value = { ...record };
  form.systemId = record.systemId; form.systemName = record.systemName;
  form.description = record.description || ""; form.apiKeyId = record.apiKeyId || undefined;
  form.kbIds = record.kbIds || []; form.jwtSecretRef = record.jwtSecretRef || "";
  activeTab.value = "basic";
  showEdit.value = true;
  await fetchMetadata();
  await loadChildren(record.id);
}
function onDrawerClose() { editing.value = {}; }

async function loadChildren(id) {
  try {
    const [a, i] = await Promise.all([
      API.get(`/rag/apps/${id}/actors`),
      API.get(`/rag/apps/${id}/identities`),
    ]);
    if (a.data.code === "200") actors.value = a.data.data || [];
    if (i.data.code === "200") identities.value = i.data.data || [];
  } catch { /* 静默 */ }
}

async function submitBasic() {
  saving.value = true;
  try {
    const payload = {
      systemId: form.systemId, systemName: form.systemName, description: form.description,
      apiKeyId: form.apiKeyId || null, kbIds: form.kbIds, jwtSecretRef: form.jwtSecretRef || null,
    };
    const url = editing.value.id ? `/rag/apps/${editing.value.id}` : "/rag/apps";
    const res = editing.value.id ? await API.put(url, payload) : await API.post(url, payload);
    if (res.data.code === "200") {
      message.success(editing.value.id ? "已保存" : "创建成功");
      if (!editing.value.id) {
        created.clientId = res.data.data.clientId;
        created.clientSecret = res.data.data.clientSecret;
        editing.value = { ...res.data.data };
        showSecret.value = false; showEdit.value = false;
        showSecret.value = true;
      }
      await fetchList();
    } else message.error(res.data.message || "保存失败");
  } catch { message.error("保存失败"); }
  finally { saving.value = false; }
}

async function handleDisable(id) {
  try {
    const res = await API.post(`/rag/apps/${id}/disable`);
    if (res.data.code === "200") { message.success("已停用"); fetchList(); }
    else message.error(res.data.message || "操作失败");
  } catch { message.error("操作失败"); }
}
async function handleDelete(id) {
  try {
    const res = await API.delete(`/rag/apps/${id}`);
    if (res.data.code === "200") { message.success("已删除"); showEdit.value = false; fetchList(); }
    else message.error(res.data.message || "操作失败");
  } catch { message.error("操作失败"); }
}
async function handleRotate() {
  try {
    const res = await API.post(`/rag/apps/${editing.value.id}/rotate-secret`);
    if (res.data.code === "200") { rotatedSecret.value = res.data.data.clientSecret; showRotated.value = true; }
    else message.error(res.data.message || "轮换失败");
  } catch { message.error("轮换失败"); }
}
function copySecret() {
  navigator.clipboard.writeText(`clientId=${created.clientId}\nclientSecret=${created.clientSecret}`).then(() => message.success("已复制"));
}

// 主体
function openActorModal() {
  actorForm.actorType = "agent"; actorForm.actorId = ""; actorForm.displayName = "";
  actorForm.delegationMode = "delegated"; actorForm.ownerUserId = undefined;
  showActor.value = true;
}
async function submitActor() {
  savingActor.value = true;
  try {
    const res = await API.post(`/rag/apps/${editing.value.id}/actors`, { ...actorForm });
    if (res.data.code === "200") { message.success("已新增"); showActor.value = false; loadChildren(editing.value.id); }
    else message.error(res.data.message || "新增失败");
  } catch { message.error("新增失败"); }
  finally { savingActor.value = false; }
}
async function handleDeleteActor(id) {
  try {
    const res = await API.delete(`/rag/apps/actors/${id}`);
    if (res.data.code === "200") { message.success("已删除"); loadChildren(editing.value.id); }
    else message.error(res.data.message || "删除失败");
  } catch { message.error("删除失败"); }
}

// 映射
function openIdentityModal() {
  identityForm.externalUserId = ""; identityForm.internalUserId = undefined;
  identityForm.actorType = undefined; identityForm.actorId = "";
  identityForm.delegationMode = undefined; identityForm.scopes = [];
  showIdentity.value = true;
}
async function submitIdentity() {
  savingIdentity.value = true;
  try {
    const res = await API.post(`/rag/apps/${editing.value.id}/identities`, { ...identityForm });
    if (res.data.code === "200") { message.success("已新增"); showIdentity.value = false; loadChildren(editing.value.id); }
    else message.error(res.data.message || "新增失败");
  } catch { message.error("新增失败"); }
  finally { savingIdentity.value = false; }
}
async function handleDeleteIdentity(id) {
  try {
    const res = await API.delete(`/rag/apps/identities/${id}`);
    if (res.data.code === "200") { message.success("已删除"); loadChildren(editing.value.id); }
    else message.error(res.data.message || "删除失败");
  } catch { message.error("删除失败"); }
}

onMounted(fetchList);
</script>

<style lang="less" scoped>
.apps-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}
.page-header {
  display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 16px;
  h2 { margin: 0 0 4px; font-size: 18px; }
  .subtitle { margin: 0; color: #888; font-size: 13px; }
}
.hint { color: #999; font-size: 12px; margin-top: 6px; }
.secret-row { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; span { flex: none; width: 96px; } }
.q {
  display: inline-flex; align-items: center; justify-content: center;
  width: 12px; height: 12px; border-radius: 50%; border: 1px solid currentColor; font-size: 9px; line-height: 1;
}
.drawer-footer { margin-top: 20px; text-align: right; border-top: 1px solid #f0f0f0; padding-top: 16px; }
</style>

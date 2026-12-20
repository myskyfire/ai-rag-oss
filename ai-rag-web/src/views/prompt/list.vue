<template>
  <div class="prompt-page">
    <a-alert
      :message="embedded
        ? '当前知识库的问答 Prompt：变量只能使用平台允许的占位符（query/contexts/graph_context/citation_instructions/locale），含凭据的内容会被服务端拒绝。新增版本后需激活才会生效。'
        : 'Prompt 模板管理受控：变量只能使用平台允许的占位符（query/contexts/graph_context/citation_instructions/locale），含凭据的内容会被服务端拒绝。创建版本后需激活到知识库才会生效。'"
      type="info" show-icon closable style="margin-bottom: 16px" />

    <div class="page-header" v-if="!embedded">
      <div>
        <h2>Prompt 模板</h2>
        <span class="page-desc">管理问答 Prompt 的模板与版本，将校验通过的版本激活到知识库。</span>
      </div>
      <div class="header-actions">
        <a-button @click="load" :loading="loading">刷新</a-button>
        <a-button type="primary" @click="showCreate">+ 新建模板</a-button>
      </div>
    </div>
    <div v-else class="embedded-toolbar">
      <a-button @click="load" :loading="loading">刷新</a-button>
      <a-button type="primary" @click="showCreate">+ 新建模板</a-button>
    </div>

    <a-table :columns="columns" :data-source="list" :loading="loading" row-key="id"
      size="middle" :pagination="false">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'promptKey'">
          <span style="font-weight: 500">{{ record.promptKey }}</span>
          <div class="cell-sub">{{ record.purpose || 'ask_answer' }}</div>
        </template>
        <template v-if="column.key === 'status'">
          <a-tag :color="record.status === 'active' ? 'green' : 'default'">{{ statusLabel(record.status) }}</a-tag>
        </template>
        <template v-if="column.key === 'kbId'">
          {{ kbNameOf(record.kbId) }}
        </template>
        <template v-if="column.key === 'active'">
          <a-tag :color="record.active ? 'green' : 'orange'">{{ record.active ? '已激活' : '未激活' }}</a-tag>
        </template>
        <template v-if="column.key === 'action'">
          <a-space>
            <a @click="openVersions(record)">版本</a>
            <a-popconfirm title="激活将把所选版本应用到该知识库，确定进入版本管理？"
              ok-text="去激活" cancel-text="取消" @confirm="openVersions(record, true)">
              <a>激活</a>
            </a-popconfirm>
          </a-space>
        </template>
      </template>
      <template #emptyText><a-empty description="暂无 Prompt 模板" /></template>
    </a-table>

    <!-- 新建模板 -->
    <a-modal v-model:visible="createVisible" title="新建 Prompt 模板" @ok="handleCreate"
      :confirm-loading="creating" ok-text="创建" cancel-text="取消" width="520px">
      <a-form :label-col="{ span: 5 }" :wrapper-col="{ span: 19 }" style="margin-top:16px">
        <a-form-item label="模板 Key" required>
          <a-input v-model:value="createForm.promptKey" placeholder="如 ask_answer_custom（小写字母/数字/下划线，3-64位）" />
        </a-form-item>
        <a-form-item v-if="!embedded" label="绑定知识库" required>
          <a-select v-model:value="createForm.kbId" placeholder="选择知识库" show-search
            :filter-option="(input, option) => (option.label || '').toLowerCase().includes(input.toLowerCase())">
            <a-select-option v-for="k in kbs" :key="k.id" :value="k.id" :label="k.kbName">{{ k.kbName }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-else label="绑定知识库">
          <span class="embedded-kb-name">{{ embeddedKbName }}</span>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 版本管理抽屉 -->
    <a-drawer v-model:open="versionDrawer" :title="`版本管理 · ${current?.promptKey || ''}`"
      width="720" placement="right">
      <div class="drawer-toolbar">
        <a-button type="primary" @click="showAddVersion">+ 新增版本</a-button>
      </div>
      <a-list :data-source="versions" :loading="versionLoading" bordered size="small">
        <template #renderItem="{ item }">
          <a-list-item>
            <a-list-item-meta>
              <template #title>
                <span>版本 v{{ item.versionNo }}</span>
                <a-tag v-if="current && current.activeVersionId === item.id" color="green" style="margin-left:8px">当前激活</a-tag>
              </template>
              <template #description>
                <div class="cell-sub">{{ item.changeReason || '无变更说明' }} · {{ formatTime(item.createdAt) }}</div>
              </template>
            </a-list-item-meta>
            <template #actions>
              <a @click="viewVersion(item)">查看</a>
              <a-popconfirm title="激活此版本到该知识库？" ok-text="激活" cancel-text="取消" @confirm="handleActivate(item)">
                <a>激活</a>
              </a-popconfirm>
            </template>
          </a-list-item>
        </template>
      </a-list>
      <a-empty v-if="!versionLoading && versions.length === 0" description="暂无版本" />
    </a-drawer>

    <!-- 新增版本 -->
    <a-modal v-model:visible="versionVisible" title="新增 Prompt 版本" @ok="handleAddVersion"
      :confirm-loading="savingVersion" ok-text="保存" cancel-text="取消" width="720px">
      <a-form :label-col="{ span: 3 }" :wrapper-col="{ span: 21 }" style="margin-top:16px">
        <a-form-item label="变更说明">
          <a-input v-model:value="versionForm.changeReason" placeholder="本次修改说明（可选）" />
        </a-form-item>
        <a-form-item label="内容" required>
          <a-textarea v-model:value="versionForm.content" :rows="12" placeholder="输入 Prompt 模板内容，使用 {{query}} 等允许的占位符" />
          <div class="field-hint">允许变量：{{ allowedVars }}</div>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 查看版本内容 -->
    <a-modal v-model:visible="viewVisible" :title="`版本 v${viewing?.versionNo || ''} 内容`" :footer="null" width="720px">
      <pre class="version-content">{{ viewing?.content || '' }}</pre>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, watch } from 'vue';
import { message } from 'ant-design-vue';
import {
  listPromptTemplates, getPromptTemplate, createPromptTemplate,
  listPromptVersions, createPromptVersion, activatePromptVersion, getKbList,
} from '@/api';

// 内嵌模式：传入 kbId 时，页面只管理该知识库的 Prompt（作为 KB 配置的一个 tab）
const props = defineProps({ kbId: { type: [String, Number], default: null } });
const embedded = computed(() => props.kbId !== null && props.kbId !== undefined && props.kbId !== '');
const embeddedKbName = computed(() => kbNameOf(props.kbId));

const loading = ref(false);
const list = ref([]);
const kbs = ref([]);
const kbNameOf = (id) => kbs.value.find(k => String(k.id) === String(id))?.kbName || `#${id}`;

const columns = [
  { title: '模板 Key', key: 'promptKey', width: 220 },
  { title: '状态', key: 'status', width: 100 },
  { title: '知识库', key: 'kbId', width: 180 },
  { title: '版本数', dataIndex: 'versionCount', key: 'versionCount', width: 90 },
  { title: '激活状态', key: 'active', width: 110 },
  { title: '操作', key: 'action', width: 140 },
];
function statusLabel(s) { return ({ draft: '草稿', active: '启用' })[s] || s || '-'; }
function formatTime(v) { return v ? String(v).replace('T', ' ').slice(0, 19) : '-'; }
const allowedVars = 'query, contexts, graph_context, citation_instructions, locale';

async function load() {
  loading.value = true;
  try {
    const [tplRes, kbRes] = await Promise.all([listPromptTemplates(), getKbList({ pageSize: 500 })]);
    const all = tplRes.data?.data || [];
    list.value = embedded.value ? all.filter(t => String(t.kbId) === String(props.kbId)) : all;
    kbs.value = kbRes.data?.data?.list || kbRes.data?.data || [];
  } catch (e) {
    message.error('加载模板失败：' + (e.response?.data?.message || e.message));
  } finally {
    loading.value = false;
  }
}

// 新建模板
const createVisible = ref(false);
const creating = ref(false);
const createForm = ref({ promptKey: '', kbId: undefined });
function showCreate() { createForm.value = { promptKey: '', kbId: embedded.value ? props.kbId : undefined }; createVisible.value = true; }
async function handleCreate() {
  if (!createForm.value.promptKey?.trim() || !createForm.value.kbId) {
    message.warning(embedded.value ? '请填写模板 Key' : '请填写模板 Key 并选择知识库'); return;
  }
  creating.value = true;
  try {
    await createPromptTemplate({ promptKey: createForm.value.promptKey.trim(), kbId: createForm.value.kbId });
    message.success('模板已创建');
    createVisible.value = false;
    await load();
  } catch (e) {
    message.error('创建失败：' + (e.response?.data?.message || e.message));
  } finally { creating.value = false; }
}

// 版本管理
const versionDrawer = ref(false);
const versionLoading = ref(false);
const versions = ref([]);
const current = ref(null);
async function openVersions(record) {
  current.value = record;
  versionDrawer.value = true;
  await loadVersions(record.id);
}
async function loadVersions(id) {
  versionLoading.value = true;
  try {
    const res = await listPromptVersions(id);
    versions.value = res.data?.data || [];
  } catch (e) {
    message.error('加载版本失败：' + (e.response?.data?.message || e.message));
    versions.value = [];
  } finally { versionLoading.value = false; }
}

// 新增版本
const versionVisible = ref(false);
const savingVersion = ref(false);
const versionForm = ref({ content: '', changeReason: '' });
function showAddVersion() { versionForm.value = { content: '', changeReason: '' }; versionVisible.value = true; }
async function handleAddVersion() {
  if (!versionForm.value.content?.trim()) { message.warning('请填写 Prompt 内容'); return; }
  savingVersion.value = true;
  try {
    await createPromptVersion(current.value.id, {
      content: versionForm.value.content,
      changeReason: versionForm.value.changeReason,
    });
    message.success('版本已保存');
    versionVisible.value = false;
    await loadVersions(current.value.id);
    await load();
  } catch (e) {
    message.error('保存版本失败：' + (e.response?.data?.message || e.message));
  } finally { savingVersion.value = false; }
}

async function handleActivate(item) {
  if (!current.value) return;
  try {
    await activatePromptVersion(item.id, current.value.kbId);
    message.success(`版本 v${item.versionNo} 已激活`);
    await loadVersions(current.value.id);
    await load();
  } catch (e) {
    message.error('激活失败：' + (e.response?.data?.message || e.message));
  }
}

// 查看版本
const viewVisible = ref(false);
const viewing = ref(null);
function viewVersion(item) { viewing.value = item; viewVisible.value = true; }

watch(() => props.kbId, () => { load(); });
onMounted(load);
</script>

<style scoped>
.prompt-page { max-width: 1200px; }
.embedded-toolbar { display: flex; gap: 8px; margin-bottom: 16px; }
.embedded-kb-name { font-weight: 500; }
.page-header { display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 16px; }
.page-header h2 { margin: 0 0 4px 0; font-size: 20px; }
.page-desc { color: #999; font-size: 13px; }
.header-actions { display: flex; gap: 8px; }
.cell-sub { color: #999; font-size: 12px; margin-top: 2px; }
.field-hint { color: #999; font-size: 12px; margin-top: 4px; }
.drawer-toolbar { margin-bottom: 12px; }
.version-content { background: #fafafa; border: 1px solid #f0f0f0; border-radius: 4px; padding: 12px; white-space: pre-wrap; word-break: break-all; max-height: 60vh; overflow: auto; }
</style>

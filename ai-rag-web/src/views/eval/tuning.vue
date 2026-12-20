<template>
  <div class="tuning-page">
    <div class="page-header">
      <div class="page-desc">参数微调实验：选定评测数据集与检索参数搜索空间，由后台自动搜索最优参数并回写结果。</div>
      <a-button type="primary" @click="openCreate">新建微调任务</a-button>
    </div>

    <a-table :columns="columns" :data-source="records" :loading="loading"
             :pagination="pagination" row-key="id" @change="onChange">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'status'">
          <a-tag :color="statusColor(record.taskStatus)">{{ record.taskStatus || '—' }}</a-tag>
        </template>
        <template v-else-if="column.key === 'progress'">
          {{ record.completedTrials ?? 0 }} / {{ record.nTrials ?? '—' }}
        </template>
        <template v-else-if="column.key === 'bestParams'">
          <span :title="record.bestParams || ''">{{ short(record.bestParams) }}</span>
        </template>
        <template v-else-if="column.key === 'action'">
          <a @click="openDetail(record.id)">详情</a>
        </template>
      </template>
    </a-table>

    <a-modal v-model:visible="createVisible" title="新建微调任务" :confirm-loading="saving" @ok="create">
      <a-form layout="vertical">
        <a-form-item label="评测数据集" required>
          <a-select v-model:value="form.datasetId" show-search placeholder="选择数据集" style="width:100%">
            <a-select-option v-for="ds in datasets" :key="ds.id" :value="ds.id">{{ ds.datasetName }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="知识库（可选）">
          <a-select v-model:value="form.kbId" allow-clear show-search placeholder="全部知识库" style="width:100%">
            <a-select-option v-for="kb in kbs" :key="kb.id" :value="kb.id">{{ kb.name || kb.kbName || ('KB ' + kb.id) }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="试验次数 nTrials">
          <a-input-number v-model:value="form.nTrials" :min="1" :max="100" style="width:100%" />
          <div class="field-note">试验次数范围 1–100，默认 10。</div>
        </a-form-item>
        <a-form-item label="搜索空间 JSON" required>
          <a-textarea v-model:value="form.searchSpace" :rows="10" />
          <div class="field-note">
            示例：<code>{"top_k":{"type":"int","low":5,"high":30},"search_mode":{"type":"categorical","choices":["hybrid","vector","keyword"]}}</code>
          </div>
        </a-form-item>
      </a-form>
    </a-modal>

    <a-drawer v-model:visible="detailVisible" title="微调任务详情" width="640" :destroy-on-close="true">
      <a-spin :spinning="detailLoading">
        <pre class="detail-json">{{ detailText }}</pre>
      </a-spin>
    </a-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import { getTuningTasks, createTuningTask, getTuningTask, getEvalDatasetList, getKbList } from '@/api';

const DEFAULT_SPACE = `{
  "top_k": {"type": "int", "low": 5, "high": 30},
  "search_mode": {"type": "categorical", "choices": ["hybrid", "vector", "keyword"]}
}`;

const records = ref([]);
const loading = ref(false);
const pagination = reactive({ current: 1, pageSize: 20, total: 0, showSizeChanger: true, showTotal: (t) => `共 ${t} 条` });

const columns = [
  { title: '任务编号', dataIndex: 'taskCode', key: 'taskCode' },
  { title: '数据集 ID', dataIndex: 'datasetId', key: 'datasetId', width: 100 },
  { title: '知识库 ID', dataIndex: 'kbId', key: 'kbId', width: 100 },
  { title: '状态', key: 'status', width: 110 },
  { title: '最优得分', dataIndex: 'bestScore', key: 'bestScore', width: 100 },
  { title: '进度', key: 'progress', width: 100 },
  { title: '最优参数', key: 'bestParams' },
  { title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: 170 },
  { title: '操作', key: 'action', width: 70 },
];

function short(v) {
  if (!v) return '—';
  const s = String(v);
  return s.length > 60 ? s.slice(0, 60) + '…' : s;
}
function statusColor(s) {
  return ({ completed: 'green', running: 'blue', failed: 'red', pending: 'orange' })[s] || 'default';
}

async function load() {
  loading.value = true;
  try {
    const res = await getTuningTasks({ pageNo: pagination.current, pageSize: pagination.pageSize });
    if (res.data?.code === '200') {
      const d = res.data.data || {};
      records.value = d.records || [];
      pagination.total = Number(d.total) || 0;
    }
  } catch { /* 静默 */ } finally { loading.value = false; }
}
function onChange(p) {
  pagination.current = p.current;
  pagination.pageSize = p.pageSize;
  load();
}

const datasets = ref([]);
const kbs = ref([]);
const createVisible = ref(false);
const saving = ref(false);
const form = reactive({ datasetId: null, kbId: null, nTrials: 10, searchSpace: DEFAULT_SPACE });

async function loadOptions() {
  try {
    const [ds, kb] = await Promise.all([
      getEvalDatasetList({ pageNo: 1, pageSize: 200 }),
      getKbList({ pageNo: 1, pageSize: 200 }),
    ]);
    if (ds.data?.code === '200') datasets.value = ds.data.data?.list || ds.data.data?.records || [];
    if (kb.data?.code === '200') {
      const d = kb.data.data || {};
      kbs.value = Array.isArray(d) ? d : (d.list || d.records || []);
    }
  } catch { /* 静默 */ }
}

function openCreate() {
  Object.assign(form, { datasetId: null, kbId: null, nTrials: 10, searchSpace: DEFAULT_SPACE });
  createVisible.value = true;
}

async function create() {
  if (!form.datasetId) { message.warning('请选择评测数据集'); return; }
  try {
    JSON.parse(form.searchSpace);
  } catch {
    message.warning('搜索空间必须是合法 JSON');
    return;
  }
  saving.value = true;
  try {
    const payload = {
      datasetId: form.datasetId,
      nTrials: form.nTrials,
      searchSpace: form.searchSpace,
    };
    if (form.kbId) payload.kbId = form.kbId;
    const res = await createTuningTask(payload);
    if (res.data?.code === '200') {
      message.success('微调任务已创建');
      createVisible.value = false;
      await load();
    } else {
      message.error(res.data?.msg || '创建失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '创建失败');
  } finally { saving.value = false; }
}

const detailVisible = ref(false);
const detailLoading = ref(false);
const detailText = ref('');
async function openDetail(id) {
  detailVisible.value = true;
  detailLoading.value = true;
  detailText.value = '';
  try {
    const res = await getTuningTask(id);
    detailText.value = res.data?.code === '200'
      ? JSON.stringify(res.data.data || {}, null, 2)
      : (res.data?.msg || '读取失败');
  } catch (e) {
    detailText.value = e?.response?.data?.message || '读取失败';
  } finally { detailLoading.value = false; }
}

onMounted(() => { load(); loadOptions(); });
</script>

<style lang="less" scoped>
.tuning-page { background: #fff; border-radius: 8px; padding: 20px; }
.page-header { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 16px; }
.page-desc { font-size: 13px; color: var(--ink-500); line-height: 1.6; }
.field-note { font-size: 11px; color: var(--ink-500); margin-top: 6px; line-height: 1.5; code { color: var(--brand-primary); } }
.detail-json { background: #f6f8fa; border: 1px solid var(--line); border-radius: 6px; padding: 12px; font-size: 11.5px; line-height: 1.6; min-height: 240px; max-height: 70vh; overflow: auto; margin: 0; white-space: pre-wrap; word-break: break-all; }
</style>

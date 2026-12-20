<template>
  <div class="candidate-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>评测候选池</a-breadcrumb-item>
    </a-breadcrumb>
    <div class="page-header">
      <h2>评测候选池</h2>
      <a-space>
        <a-select
          v-model:value="status"
          allow-clear
          placeholder="审核状态"
          style="width: 140px"
          @change="reload"
        >
          <a-select-option value="new">待审核</a-select-option>
          <a-select-option value="reviewing">审核中</a-select-option>
          <a-select-option value="accepted">已接受</a-select-option>
          <a-select-option value="rejected">已拒绝</a-select-option>
          <a-select-option value="converted">已转用例</a-select-option>
        </a-select>
        <a-select
          v-model:value="typeFilter"
          allow-clear
          placeholder="候选类型"
          style="width: 160px"
        >
          <a-select-option v-for="t in candidateTypes" :key="t" :value="t">{{ t }}</a-select-option>
        </a-select>
        <a-button @click="reload">刷新</a-button>
      </a-space>
    </div>
    <a-table
      :data-source="filteredList"
      :columns="columns"
      :loading="loading"
      :pagination="pagination"
      row-key="id"
      @change="change"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'status'">
          <a-tag :color="statusColor(record.triageStatus)">{{ record.triageStatus }}</a-tag>
        </template>
        <template v-else-if="column.key === 'actions'">
          <a-space>
            <a @click="openDetail(record)">详情</a>
            <a
              v-if="record.triageStatus === 'new' || record.triageStatus === 'reviewing'"
              @click="triage(record, 'accepted')"
            >
              接受
            </a>
            <a
              v-if="record.triageStatus === 'new' || record.triageStatus === 'reviewing'"
              @click="triage(record, 'rejected')"
            >
              拒绝
            </a>
            <a v-if="record.triageStatus === 'accepted'" @click="openConvert(record)">转评测</a>
          </a-space>
        </template>
      </template>
    </a-table>
    <a-modal
      v-model:visible="convertVisible"
      title="转正式评测用例"
      :confirm-loading="saving"
      @ok="convert"
    >
      <a-form layout="vertical">
        <a-form-item label="目标数据集" required>
          <a-select
            v-model:value="form.datasetId"
            placeholder="请选择数据集"
            show-search
            :filter-option="filterDatasetOption"
            style="width: 100%"
          >
            <a-select-option v-for="ds in datasetList" :key="ds.id" :value="ds.id">
              {{ ds.datasetName }}（{{ ds.caseCount || 0 }} 条）
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="问题" required>
          <a-textarea v-model:value="form.question" :rows="2" />
        </a-form-item>
        <a-form-item label="期望答案（或填写期望证据）">
          <a-textarea v-model:value="form.expectedAnswer" :rows="3" />
        </a-form-item>
        <a-form-item label="期望 Chunk IDs（JSON 数组）">
          <a-textarea v-model:value="form.expectedChunkIds" :rows="2" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 候选详情：完整字段由 GET /rag/eval/candidates/{id} 返回 -->
    <a-modal v-model:visible="detailVisible" title="候选详情" :footer="null" width="720px" :destroy-on-close="true">
      <a-spin :spinning="detailLoading">
        <pre class="detail-json">{{ detailText }}</pre>
      </a-spin>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import { getEvalCandidates, getEvalCandidate, triageEvalCandidate, convertEvalCandidate, getEvalDatasetList } from '@/api';

const list = ref([]);
const loading = ref(false);
const status = ref();
const typeFilter = ref();
// 候选类型从已加载数据动态提取（当前后端主要写入 query_log，未来扩展无需改前端）
const candidateTypes = computed(() => {
  const set = new Set();
  (list.value || []).forEach((r) => { if (r.candidateType) set.add(r.candidateType); });
  return Array.from(set).sort();
});
const filteredList = computed(() => {
  if (!typeFilter.value) return list.value;
  return (list.value || []).filter((r) => r.candidateType === typeFilter.value);
});
const datasetList = ref([]);

function filterDatasetOption(input, option) {
  return option.children?.toLowerCase?.().includes(input.toLowerCase()) ?? false;
}

async function loadDatasets() {
  try {
    const r = await getEvalDatasetList({ pageNo: 1, pageSize: 200 });
    if (r.data.code === '200') {
      datasetList.value = r.data.data.list || [];
    }
  } catch {
    // ignore
  }
}
const convertVisible = ref(false);
const saving = ref(false);
const target = ref();
const pagination = reactive({
  current: 1,
  pageSize: 20,
  total: 0,
  showSizeChanger: true,
  showTotal: (t) => `共 ${t} 条`,
});
const form = reactive({
  datasetId: null,
  question: '',
  expectedAnswer: '',
  expectedChunkIds: '',
});
const columns = [
  { title: '类型', dataIndex: 'candidateType', width: 110 },
  { title: '原因', dataIndex: 'reasonCode', width: 150 },
  { title: 'KB', dataIndex: 'kbId', width: 100 },
  { title: '出现次数', dataIndex: 'occurrenceCount', width: 100 },
  { title: '状态', key: 'status', width: 120 },
  { title: '创建时间', dataIndex: 'createdAt', width: 180 },
  { title: '操作', key: 'actions' },
];

async function reload() {
  loading.value = true;
  try {
    const r = await getEvalCandidates({
      status: status.value,
      pageNo: pagination.current,
      pageSize: pagination.pageSize,
    });
    if (r.data.code === '200') {
      list.value = r.data.data.list || [];
      pagination.total = Number(r.data.data.total) || 0;
    }
  } finally {
    loading.value = false;
  }
}

function change(p) {
  pagination.current = p.current;
  pagination.pageSize = p.pageSize;
  reload();
}

function statusColor(v) {
  return (
    { new: 'blue', reviewing: 'orange', accepted: 'green', rejected: 'red', converted: 'purple' }[
      v
    ] || 'default'
  );
}

const detailVisible = ref(false);
const detailLoading = ref(false);
const detailText = ref('');
async function openDetail(r) {
  detailText.value = '';
  detailVisible.value = true;
  detailLoading.value = true;
  try {
    const res = await getEvalCandidate(r.id);
    detailText.value = res.data?.code === '200'
      ? JSON.stringify(res.data.data || {}, null, 2)
      : (res.data?.msg || '读取失败');
  } catch (e) {
    detailText.value = e?.response?.data?.message || '读取失败';
  } finally {
    detailLoading.value = false;
  }
}

async function triage(r, s) {
  try {
    await triageEvalCandidate(r.id, { status: s });
    message.success('审核状态已更新');
    reload();
  } catch {
    message.error('操作失败');
  }
}

function openConvert(r) {
  target.value = r;
  Object.assign(form, {
    datasetId: null,
    question: '',
    expectedAnswer: '',
    expectedChunkIds: r.suggestedChunkIds || '',
  });
  convertVisible.value = true;
}

async function convert() {
  if (!form.datasetId || !form.question || (!form.expectedAnswer && !form.expectedChunkIds)) {
    message.warning('请填写数据集、问题，以及期望答案或期望证据');
    return;
  }
  saving.value = true;
  try {
    await convertEvalCandidate(target.value.id, form);
    message.success('已转正式评测用例');
    convertVisible.value = false;
    reload();
  } catch {
    message.error('转换失败');
  } finally {
    saving.value = false;
  }
}

onMounted(() => {
  reload();
  loadDatasets();
});
</script>

<style lang="less" scoped>
.candidate-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
h2 {
  margin: 0;
  font-size: 20px;
}
.detail-json {
  background: #f6f8fa;
  border: 1px solid var(--line);
  border-radius: 6px;
  padding: 12px;
  font-size: 11.5px;
  line-height: 1.6;
  max-height: 60vh;
  overflow: auto;
  margin: 0;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>

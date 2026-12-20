<template>
  <div class="answer-review">
    <div class="sub-toolbar">
      <a-select v-model:value="status" size="small" style="width: 130px" allow-clear placeholder="全部状态" @change="reload">
        <a-select-option value="pending">待审核</a-select-option>
        <a-select-option value="approved">已通过</a-select-option>
        <a-select-option value="rejected">已驳回</a-select-option>
      </a-select>
      <span class="sub-hint">对质量存疑的问答答案做人工复核，通过后可供后续参考。</span>
      <a-button size="small" @click="reload" :loading="loading">刷新</a-button>
    </div>
    <a-table :columns="columns" :data-source="list" :loading="loading" row-key="id" size="small"
      :pagination="pagination" @change="onTableChange">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'question'">
          <span>{{ record.question || '—' }}</span>
          <div class="cell-sub">trace: {{ record.traceId || '—' }}</div>
        </template>
        <template v-if="column.key === 'answer'">
          <span class="answer-text">{{ record.answer || '—' }}</span>
        </template>
        <template v-if="column.key === 'status'">
          <a-tag :color="statusColor(record.status)">{{ statusLabel(record.status) }}</a-tag>
        </template>
        <template v-if="column.key === 'createdAt'">{{ formatTime(record.createdAt) }}</template>
        <template v-if="column.key === 'op'">
          <a-space v-if="record.status === 'pending'">
            <a @click="openDecision(record, true)">通过</a>
            <a style="color:#ff4d4f" @click="openDecision(record, false)">驳回</a>
          </a-space>
          <span v-else class="cell-sub">—</span>
        </template>
      </template>
      <template #emptyText><a-empty description="暂无待复核的答案" /></template>
    </a-table>

    <a-modal v-model:visible="decisionVisible" :title="approving ? '通过答案' : '驳回答案'"
      @ok="submitDecision" :confirm-loading="submitting" ok-text="确认" cancel-text="取消">
      <a-form :label-col="{ span: 4 }" :wrapper-col="{ span: 20 }" style="margin-top:12px">
        <a-form-item label="审核意见">
          <a-textarea v-model:value="comment" :rows="3" :maxlength="512" show-count placeholder="可选，复核说明" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import { listAnswerReviews, approveAnswer, rejectAnswer } from '@/api';

const loading = ref(false);
const list = ref([]);
const status = ref('pending');
const pagination = reactive({ current: 1, pageSize: 20, total: 0, showSizeChanger: true });
const columns = [
  { title: '问题', key: 'question', width: 240 },
  { title: '答案', key: 'answer' },
  { title: '状态', key: 'status', width: 90 },
  { title: '生成时间', key: 'createdAt', width: 160 },
  { title: '操作', key: 'op', width: 110 },
];
function statusLabel(s) { return ({ pending: '待审核', approved: '已通过', rejected: '已驳回' })[s] || s || '—'; }
function statusColor(s) { return s === 'approved' ? 'green' : s === 'rejected' ? 'red' : 'orange'; }
function formatTime(v) { return v ? String(v).replace('T', ' ').slice(0, 19) : '-'; }

async function load() {
  loading.value = true;
  try {
    const params = { pageNo: pagination.current, pageSize: pagination.pageSize };
    if (status.value) params.status = status.value;
    const res = await listAnswerReviews(params);
    const data = res.data?.data || {};
    list.value = data.list || [];
    pagination.total = Number(data.total) || 0;
  } catch (e) {
    message.error('加载答案审核队列失败：' + (e.response?.data?.message || e.message));
    list.value = [];
  } finally { loading.value = false; }
}
function reload() { pagination.current = 1; load(); }
function onTableChange(pag) { pagination.current = pag.current; pagination.pageSize = pag.pageSize; load(); }

const decisionVisible = ref(false);
const approving = ref(true);
const comment = ref('');
const submitting = ref(false);
const current = ref(null);
function openDecision(record, approve) {
  current.value = record; approving.value = approve; comment.value = ''; decisionVisible.value = true;
}
async function submitDecision() {
  if (!current.value) return;
  submitting.value = true;
  try {
    const fn = approving.value ? approveAnswer : rejectAnswer;
    await fn(current.value.id, comment.value || undefined);
    message.success(approving.value ? '答案已通过' : '答案已驳回');
    decisionVisible.value = false;
    await load();
  } catch (e) {
    message.error('操作失败：' + (e.response?.data?.message || e.message));
  } finally { submitting.value = false; }
}
onMounted(load);
</script>

<style scoped>
.sub-toolbar { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; }
.sub-hint { color: #999; font-size: 12px; margin-right: auto; }
.cell-sub { color: #999; font-size: 12px; }
.answer-text { display: inline-block; max-width: 420px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>

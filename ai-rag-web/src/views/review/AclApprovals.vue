<template>
  <div class="acl-approval">
    <div class="sub-toolbar">
      <span class="sub-hint">成员提交的知识库授权变更需审批后才生效；通过时校验 checksum 防止篡改。</span>
      <a-button size="small" @click="load" :loading="loading">刷新</a-button>
    </div>
    <a-table :columns="columns" :data-source="list" :loading="loading" row-key="id" size="small"
      :pagination="{ pageSize: 20 }">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'action'">
          <a-tag color="blue">{{ actionLabel(record.action) }}</a-tag>
        </template>
        <template v-if="column.key === 'payload'">
          <span class="cell-sub">{{ payloadText(record.payloadJson) }}</span>
        </template>
        <template v-if="column.key === 'requestedBy'">
          {{ record.requestedBy || '—' }}
        </template>
        <template v-if="column.key === 'createdAt'">
          {{ formatTime(record.createdAt) }}
        </template>
        <template v-if="column.key === 'op'">
          <a-space v-if="record.status === 'pending'">
            <a-popconfirm title="通过该授权变更？" ok-text="通过" cancel-text="取消" @confirm="handleApprove(record)">
              <a>通过</a>
            </a-popconfirm>
            <a-popconfirm title="驳回该授权变更？" ok-text="驳回" cancel-text="取消" @confirm="handleReject(record)">
              <a style="color:#ff4d4f">驳回</a>
            </a-popconfirm>
          </a-space>
          <a-tag v-else :color="record.status === 'approved' ? 'green' : 'default'">{{ statusLabel(record.status) }}</a-tag>
        </template>
      </template>
      <template #emptyText><a-empty description="暂无待审批的授权变更" /></template>
    </a-table>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import { listAclApprovals, approveAclChange, rejectAclChange } from '@/api';

const loading = ref(false);
const list = ref([]);
const columns = [
  { title: '变更动作', key: 'action', width: 120 },
  { title: '变更内容', key: 'payload' },
  { title: '申请人', key: 'requestedBy', width: 110 },
  { title: '提交时间', key: 'createdAt', width: 160 },
  { title: '操作', key: 'op', width: 130 },
];
const ACTION_LABELS = {
  grant: '授权', revoke: '回收', add_rule: '新增规则', remove_rule: '删除规则', update_rule: '修改规则',
};
function actionLabel(a) { return ACTION_LABELS[a] || a || '—'; }
function statusLabel(s) { return ({ pending: '待审批', approved: '已通过', rejected: '已驳回' })[s] || s || '—'; }
function payloadText(raw) {
  if (!raw) return '—';
  try { const o = typeof raw === 'string' ? JSON.parse(raw) : raw; return JSON.stringify(o); }
  catch { return String(raw); }
}
function formatTime(v) { return v ? String(v).replace('T', ' ').slice(0, 19) : '-'; }

async function load() {
  loading.value = true;
  try {
    const res = await listAclApprovals();
    list.value = res.data?.data || [];
  } catch (e) {
    message.error('加载 ACL 待审批失败：' + (e.response?.data?.message || e.message));
    list.value = [];
  } finally { loading.value = false; }
}
async function handleApprove(record) {
  try {
    await approveAclChange(record.id, record.checksum);
    message.success('已通过授权变更');
    await load();
  } catch (e) {
    message.error('通过失败：' + (e.response?.data?.message || e.message));
  }
}
async function handleReject(record) {
  try {
    await rejectAclChange(record.id);
    message.success('已驳回授权变更');
    await load();
  } catch (e) {
    message.error('驳回失败：' + (e.response?.data?.message || e.message));
  }
}
onMounted(load);
</script>

<style scoped>
.sub-toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.sub-hint { color: #999; font-size: 12px; }
.cell-sub { color: #595959; font-size: 12px; word-break: break-all; }
</style>

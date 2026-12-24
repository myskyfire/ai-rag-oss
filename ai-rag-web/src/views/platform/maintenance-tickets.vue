<template>
  <div class="ticket-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>知识治理</a-breadcrumb-item>
      <a-breadcrumb-item>知识维护工单</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <h2>知识维护工单</h2>
      <div class="header-actions">
        <a-select v-model:value="filterStatus" placeholder="状态" style="width: 120px" allow-clear @change="reload">
          <a-select-option value="open">待处理</a-select-option>
          <a-select-option value="closed">已处理</a-select-option>
        </a-select>
        <a-select v-model:value="filterSource" placeholder="来源" style="width: 140px" allow-clear @change="reload">
          <a-select-option value="query_lazy">查询懒触发</a-select-option>
          <a-select-option value="user_feedback">用户反馈</a-select-option>
        </a-select>
        <a-select v-model:value="filterIssueType" placeholder="问题类型" style="width: 150px" allow-clear @change="reload">
          <a-select-option v-for="t in issueTypes" :key="t.code" :value="t.code">{{ t.label }}</a-select-option>
        </a-select>
        <a-button @click="reload" :loading="loading">刷新</a-button>
      </div>
    </div>

    <a-table
      :columns="columns"
      :data-source="list"
      :loading="loading"
      :pagination="pagination"
      row-key="id"
      @change="onTableChange"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'issueType'">
          <a-tag :color="issueMap[record.issueType]?.color">{{ issueMap[record.issueType]?.label || record.issueType }}</a-tag>
        </template>
        <template v-if="column.key === 'source'">
          <a-tag>{{ sourceMap[record.source] || record.source || '查询懒触发' }}</a-tag>
        </template>
        <template v-if="column.key === 'itemId'">
          <a @click="goItem(record)">{{ record.itemId }}</a>
        </template>
        <template v-if="column.key === 'status'">
          <a-tag :color="record.status === 'open' ? 'orange' : 'green'">
            {{ record.status === 'open' ? '待处理' : '已处理' }}
          </a-tag>
        </template>
        <template v-if="column.key === 'action'">
          <a-space v-if="record.status === 'open'">
            <a-popconfirm title="确认标记已处理？" @confirm="handleClose(record)">
              <a-button type="link" size="small">关闭</a-button>
            </a-popconfirm>
            <a-popconfirm
              title="将文档标记为弃用（退出检索、可恢复），后续修订/删除请在审批工作台处理。确认继续？"
              @confirm="handleDeprecate(record)"
            >
              <a-button type="link" size="small" danger>弃用并转入审批</a-button>
            </a-popconfirm>
          </a-space>
          <span v-else>-</span>
        </template>
      </template>
    </a-table>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { message } from "ant-design-vue";
import {
  getMaintenanceTickets,
  closeMaintenanceTicket,
  deprecateMaintenanceTicket,
} from "@/api";

const router = useRouter();
const list = ref([]);
const loading = ref(false);
const pageNo = ref(1);
const pageSize = ref(20);
const total = ref(0);
const filterStatus = ref(undefined);
const filterSource = ref(undefined);
const filterIssueType = ref(undefined);

const issueTypes = [
  { code: "knowledge_stale", label: "知识已过期", color: "orange" },
  { code: "knowledge_aging", label: "知识待更新", color: "gold" },
  { code: "knowledge_conflict", label: "内容冲突", color: "purple" },
  { code: "knowledge_incorrect", label: "知识错误", color: "red" },
  { code: "knowledge_unsafe", label: "不安全内容", color: "volcano" },
];
const issueMap = Object.fromEntries(issueTypes.map((t) => [t.code, t]));
const sourceMap = { query_lazy: "查询懒触发", user_feedback: "用户反馈" };

const columns = [
  { title: "问题类型", key: "issueType", dataIndex: "issueType", width: 140 },
  { title: "来源", key: "source", dataIndex: "source", width: 130 },
  { title: "文档 ID", key: "itemId", dataIndex: "itemId", width: 110 },
  { title: "触发原因", key: "reason", dataIndex: "reason", ellipsis: true },
  { title: "反馈人", key: "reportedBy", dataIndex: "reportedBy", width: 100 },
  { title: "状态", key: "status", dataIndex: "status", width: 100 },
  { title: "创建时间", key: "createdAt", dataIndex: "createdAt", width: 170 },
  { title: "操作", key: "action", width: 200 },
];

const pagination = computed(() => ({
  current: pageNo.value,
  pageSize: pageSize.value,
  total: total.value,
  showSizeChanger: true,
  showTotal: (t) => `共 ${t} 条`,
}));

function formatTime(value) {
  if (!value) return "";
  return String(value).replace("T", " ").slice(0, 19);
}

async function load() {
  loading.value = true;
  try {
    const res = await getMaintenanceTickets({
      pageNo: pageNo.value,
      pageSize: pageSize.value,
      status: filterStatus.value,
      source: filterSource.value,
      issueType: filterIssueType.value,
    });
    const data = res?.data || {};
    list.value = (data.list || []).map((row) => ({
      ...row,
      createdAt: formatTime(row.createdAt),
    }));
    total.value = data.total || 0;
  } catch (e) {
    message.error("加载工单失败");
  } finally {
    loading.value = false;
  }
}

function reload() {
  pageNo.value = 1;
  load();
}

function onTableChange(pager) {
  pageNo.value = pager.current || 1;
  pageSize.value = pager.pageSize || 20;
  load();
}

function goItem(record) {
  if (record.kbId) {
    router.push(`/kb/${record.kbId}/items`);
  } else {
    router.push("/kb");
  }
}

async function handleClose(record) {
  try {
    await closeMaintenanceTicket(record.id);
    message.success("工单已关闭");
    load();
  } catch (e) {
    message.error("关闭失败");
  }
}

async function handleDeprecate(record) {
  try {
    await deprecateMaintenanceTicket(record.id);
    message.success("已标记弃用并转入审批");
    load();
  } catch (e) {
    message.error(e?.response?.data?.message || "转入审批失败");
  }
}

onMounted(load);
</script>

<style scoped>
.ticket-page { padding: 8px 0; }
.page-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px; }
.page-header h2 { margin: 0; font-size: 20px; font-weight: 600; }
.header-actions { display: flex; gap: 8px; flex-wrap: wrap; }
</style>

<template>
  <div class="audit-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>操作审计</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <h2>操作审计日志</h2>
      <div class="header-actions">
        <a-select
          v-model:value="filterResourceType"
          placeholder="资源类型"
          style="width: 150px"
          allow-clear
          @change="onFilterChange"
        >
          <a-select-option v-for="t in resourceTypes" :key="t.code" :value="t.code">
            {{ t.label }}
          </a-select-option>
        </a-select>
        <a-input
          v-model:value="filterAction"
          placeholder="动作（如 kb.update）"
          style="width: 180px"
          allow-clear
          @pressEnter="onFilterChange"
        />
        <a-input-number
          v-model:value="filterKbId"
          placeholder="目标 KB ID"
          style="width: 150px"
          :controls="false"
          @pressEnter="onFilterChange"
        />
        <a-button @click="onFilterChange">查询</a-button>
        <a-button @click="resetFilters">重置</a-button>
        <a-button @click="fetchList" :loading="loading">刷新</a-button>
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
        <template v-if="column.key === 'success'">
          <a-tag :color="record.success ? 'green' : 'red'">{{ record.success ? '成功' : '失败' }}</a-tag>
        </template>
        <template v-if="column.key === 'action'">
          <a-tag color="blue">{{ record.action }}</a-tag>
        </template>
        <template v-if="column.key === 'resourceType'">
          <a-tag>{{ resourceTypeLabel(record.resourceType) }}</a-tag>
        </template>
        <template v-if="column.key === 'actor'">
          <span>{{ record.actorUserId != null ? record.actorUserId : '-' }}</span>
          <span v-if="record.actorRole" style="color: #999; margin-left: 4px">({{ record.actorRole }})</span>
        </template>
        <template v-if="column.key === 'method'">
          <a-tag :color="methodColor(record.method)">{{ record.method }}</a-tag>
        </template>
        <template v-if="column.key === 'createdAt'">
          {{ formatTime(record.createdAt) }}
        </template>
      </template>
    </a-table>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from "vue";
import { getAuditLogs } from "@/api";

const resourceTypes = [
  { code: "kb", label: "知识库" },
  { code: "kb_member", label: "知识库成员" },
  { code: "item", label: "知识对象" },
  { code: "chunk", label: "切片" },
  { code: "api_key", label: "API Key" },
  { code: "model", label: "模型" },
  { code: "datasource", label: "数据源" },
  { code: "feedback", label: "反馈" },
  { code: "eval", label: "评测" },
  { code: "faq", label: "FAQ" },
  { code: "upstream", label: "结构化来源" },
];

const columns = [
  { title: "时间", key: "createdAt", width: 170 },
  { title: "操作者", key: "actor", width: 120 },
  { title: "动作", key: "action", width: 150 },
  { title: "资源", key: "resourceType", width: 120 },
  { title: "资源ID", dataIndex: "resourceId", key: "resourceId", width: 120 },
  { title: "目标KB", dataIndex: "targetKbId", key: "targetKbId", width: 90 },
  { title: "方法", key: "method", width: 80 },
  { title: "状态码", dataIndex: "statusCode", key: "statusCode", width: 80 },
  { title: "结果", key: "success", width: 80 },
  { title: "耗时(ms)", dataIndex: "latencyMs", key: "latencyMs", width: 90 },
  { title: "IP", dataIndex: "ip", key: "ip", width: 130 },
  { title: "路径", dataIndex: "path", key: "path", ellipsis: true },
];

const list = ref([]);
const loading = ref(false);
const filterResourceType = ref(undefined);
const filterAction = ref(undefined);
const filterKbId = ref(null);

const pagination = reactive({
  current: 1,
  pageSize: 20,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

function formatTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function resourceTypeLabel(code) {
  return resourceTypes.find((t) => t.code === code)?.label || code || "-";
}

function methodColor(method) {
  const map = { POST: "green", PUT: "orange", PATCH: "orange", DELETE: "red" };
  return map[method] || "default";
}

async function fetchList() {
  loading.value = true;
  try {
    const params = { pageNo: pagination.current, pageSize: pagination.pageSize };
    if (filterResourceType.value) params.resourceType = filterResourceType.value;
    if (filterAction.value) params.action = filterAction.value;
    if (filterKbId.value != null && filterKbId.value !== "") params.kbId = filterKbId.value;
    const res = await getAuditLogs(params);
    if (res && res.data.code === "200") {
      list.value = res.data.data?.list || [];
      pagination.total = Number(res.data.data?.total) || 0;
    }
  } catch {
    // ignore
  } finally {
    loading.value = false;
  }
}

function onTableChange(pag) {
  pagination.current = pag.current;
  pagination.pageSize = pag.pageSize;
  fetchList();
}

function onFilterChange() {
  pagination.current = 1;
  fetchList();
}

function resetFilters() {
  filterResourceType.value = undefined;
  filterAction.value = undefined;
  filterKbId.value = null;
  pagination.current = 1;
  fetchList();
}

onMounted(() => {
  fetchList();
});
</script>

<style lang="less" scoped>
.audit-page {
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

  h2 {
    margin: 0;
    font-size: 20px;
  }

  .header-actions {
    display: flex;
    gap: 12px;
    flex-wrap: wrap;
  }
}
</style>

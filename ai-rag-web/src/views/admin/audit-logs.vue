<template>
  <div class="audit-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>操作审计</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <div>
        <h2>操作审计日志</h2>
        <p class="page-sub">记录谁在什么时候对什么做了什么。展开一行可查看技术细节。</p>
      </div>
    </div>

    <a-tabs v-model:activeKey="auditScope" @change="onScopeChange" style="margin-bottom: 12px">
      <a-tab-pane key="team" tab="团队/全部操作" />
      <a-tab-pane key="platform" tab="平台超管操作" />
    </a-tabs>

    <div v-if="auditScope === 'team'" class="header-actions-wrap">
      <div class="header-actions">
        <a-select
          v-model:value="filterResourceType"
          placeholder="资源类型"
          style="width: 140px"
          allow-clear
          @change="onFilterChange"
        >
          <a-select-option v-for="t in resourceTypes" :key="t.code" :value="t.code">
            {{ t.label }}
          </a-select-option>
        </a-select>
        <a-input
          v-model:value="filterAction"
          placeholder="动作（如 创建、删除）"
          style="width: 170px"
          allow-clear
          @pressEnter="onFilterChange"
        />
        <a-input-number
          v-model:value="filterKbId"
          placeholder="目标 KB ID"
          style="width: 130px"
          :controls="false"
          @pressEnter="onFilterChange"
        />
        <a-range-picker
          v-model:value="filterTimeRange"
          :show-time="{ format: 'HH:mm:ss' }"
          format="YYYY-MM-DD HH:mm:ss"
          style="width: 340px"
          allow-clear
          @change="onFilterChange"
        />
        <a-button @click="onFilterChange">查询</a-button>
        <a-button @click="resetFilters">重置</a-button>
        <a-button @click="fetchList" :loading="loading">刷新</a-button>
      </div>
    </div>

    <a-alert v-if="auditScope === 'platform'" type="info" show-icon style="margin-bottom: 12px"
      message="仅平台超级管理员可查看，记录超管跨团队执行的操作，用于事后追溯。此视图不支持筛选与导出。" />

    <div v-if="auditScope === 'team'" class="export-bar">
      <span class="export-hint">按当前筛选条件与时间窗导出（含完整技术字段，供留档/审计系统使用）</span>
      <a-button @click="onExport('csv')" :loading="exporting === 'csv'">导出 CSV</a-button>
      <a-button @click="onExport('json')" :loading="exporting === 'json'">导出 JSON</a-button>
    </div>

    <a-table
      :columns="columns"
      :data-source="list"
      :loading="loading"
      :pagination="pagination"
      row-key="id"
      :rowClassName="() => 'audit-row'"
      :customRow="rowProps"
      @change="onTableChange"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'createdAt'">
          <span class="cell-time">{{ formatTime(record.createdAt) }}</span>
        </template>
        <template v-if="column.key === 'actor'">
          <div class="cell-actor">
            <span class="actor-avatar">{{ avatarOf(record) }}</span>
            <span class="actor-name">{{ record.actorDisplay || '—' }}</span>
          </div>
        </template>
        <template v-if="column.key === 'action'">
          <a-tag color="blue" class="cell-action">{{ record.actionLabel || record.action || '—' }}</a-tag>
        </template>
        <template v-if="column.key === 'resource'">
          <span class="cell-resource">
            {{ record.resourceLabel || '—' }}
            <span v-if="targetOf(record)" class="cell-target">{{ targetOf(record) }}</span>
          </span>
        </template>
        <template v-if="column.key === 'success'">
          <a-tag :color="record.success ? 'green' : 'red'">{{ record.outcomeLabel || (record.success ? '成功' : '失败') }}</a-tag>
        </template>
        <template v-if="column.key === 'detail'">
          <a-button type="link" size="small" @click="openDetail(record)">详情</a-button>
        </template>
      </template>
    </a-table>

    <a-drawer
      v-model:open="drawerOpen"
      title="审计记录详情"
      :width="460"
      placement="right"
    >
      <template v-if="current">
        <div class="detail-summary">{{ current.summary }}</div>
        <a-descriptions :column="1" size="small" bordered class="detail-desc">
          <a-descriptions-item label="发生时间">{{ formatTime(current.createdAt) }}</a-descriptions-item>
          <a-descriptions-item label="操作者">{{ current.actorDisplay }}</a-descriptions-item>
          <a-descriptions-item label="动作">{{ current.actionLabel }}</a-descriptions-item>
          <a-descriptions-item label="资源">{{ current.resourceLabel }}</a-descriptions-item>
          <a-descriptions-item label="结果">{{ current.outcomeLabel }}</a-descriptions-item>
        </a-descriptions>

        <div class="detail-section-title">技术字段</div>
        <a-descriptions :column="1" size="small" bordered class="detail-desc">
          <a-descriptions-item label="动作码"><code>{{ current.action }}</code></a-descriptions-item>
          <a-descriptions-item label="资源码"><code>{{ current.resourceType }}</code></a-descriptions-item>
          <a-descriptions-item label="资源 ID">{{ current.resourceId || '—' }}</a-descriptions-item>
          <a-descriptions-item label="目标 KB">{{ current.targetKbId || '—' }}</a-descriptions-item>
          <a-descriptions-item label="HTTP 方法">{{ current.method }}</a-descriptions-item>
          <a-descriptions-item label="状态码">{{ current.statusCode }}</a-descriptions-item>
          <a-descriptions-item label="耗时">{{ current.latencyMs != null ? current.latencyMs + ' ms' : '—' }}</a-descriptions-item>
          <a-descriptions-item label="IP">{{ current.ip || '—' }}</a-descriptions-item>
          <a-descriptions-item label="请求路径">{{ current.path || current.routeTemplate || '—' }}</a-descriptions-item>
          <a-descriptions-item label="Trace ID"><code>{{ current.traceId || '—' }}</code></a-descriptions-item>
        </a-descriptions>

        <div class="detail-section-title">身份与归属</div>
        <a-descriptions :column="1" size="small" bordered class="detail-desc">
          <a-descriptions-item label="操作者 ID">{{ current.actorUserId != null ? current.actorUserId : '—' }}</a-descriptions-item>
          <a-descriptions-item label="角色码">{{ current.actorRole || '—' }}</a-descriptions-item>
          <a-descriptions-item label="团队 ID">{{ current.teamId || '—' }}</a-descriptions-item>
          <a-descriptions-item label="结果码">{{ current.outcome || '—' }}</a-descriptions-item>
          <a-descriptions-item v-if="current.systemId" label="调用方应用">{{ current.systemId }}</a-descriptions-item>
          <a-descriptions-item v-if="current.externalUserId" label="应用侧用户">{{ current.externalUserId }}</a-descriptions-item>
        </a-descriptions>
      </template>
    </a-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from "vue";
import { message } from "ant-design-vue";
import dayjs from "dayjs";
import { getAuditLogs, exportAuditLogs, getPlatformAdminAuditLogs } from "@/api";

const resourceTypes = [
  { code: "kb", label: "知识库" },
  { code: "kb_member", label: "知识库成员" },
  { code: "item", label: "文档" },
  { code: "chunk", label: "切片" },
  { code: "api_key", label: "API Key" },
  { code: "model", label: "模型" },
  { code: "trial_model", label: "试用模型" },
  { code: "trial_quota", label: "试用额度" },
  { code: "datasource", label: "数据源" },
  { code: "feedback", label: "反馈" },
  { code: "eval", label: "评测" },
  { code: "faq", label: "FAQ" },
  { code: "upstream", label: "结构化来源" },
];

const columns = [
  { title: "时间", key: "createdAt", width: 165 },
  { title: "操作者", key: "actor", width: 150 },
  { title: "动作", key: "action", width: 150 },
  { title: "资源", key: "resource", width: 200 },
  { title: "结果", key: "success", width: 90 },
  { title: "", key: "detail", width: 70 },
];

const list = ref([]);
const loading = ref(false);
const auditScope = ref("team"); // team | platform
const exporting = ref(null);
const drawerOpen = ref(false);
const current = ref(null);
const filterResourceType = ref(undefined);
const filterAction = ref(undefined);
const filterKbId = ref(null);
const filterTimeRange = ref(undefined);

const pagination = reactive({
  current: 1,
  pageSize: 20,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

function onScopeChange() {
  pagination.current = 1;
  fetchList();
}

function formatTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  if (isNaN(d.getTime())) return String(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

/** 列表"资源"列里附带的对象标识：资源 ID 或目标 KB。 */
function targetOf(record) {
  if (record.resourceId) return record.resourceId;
  if (record.targetKbId != null) return `KB ${record.targetKbId}`;
  return "";
}

/** 操作者头像首字：中文取首字，英文取首字母。 */
function avatarOf(record) {
  const name = record.actorDisplay || "?";
  return name.trim().charAt(0).toUpperCase();
}

function openDetail(record) {
  current.value = record;
  drawerOpen.value = true;
}

/** 点击整行也能打开详情。 */
function rowProps(record) {
  return {
    style: "cursor: pointer",
    onClick: () => openDetail(record),
  };
}

/** 通用筛选条件（查询与导出共用），时间窗按后端 yyyy-MM-ddTHH:mm:ss 口径透传。 */
function buildFilterParams() {
  const params = {};
  if (filterResourceType.value) params.resourceType = filterResourceType.value;
  if (filterAction.value) params.action = filterAction.value;
  if (filterKbId.value != null && filterKbId.value !== "") params.kbId = filterKbId.value;
  if (filterTimeRange.value && filterTimeRange.value.length === 2) {
    const [start, end] = filterTimeRange.value;
    if (start) params.from = dayjs(start).format("YYYY-MM-DDTHH:mm:ss");
    if (end) params.to = dayjs(end).format("YYYY-MM-DDTHH:mm:ss");
  }
  return params;
}

async function fetchList() {
  loading.value = true;
  try {
    const params = { pageNo: pagination.current, pageSize: pagination.pageSize };
    // 平台超管视图无筛选条件，走独立接口；普通审计视图带筛选
    const res = auditScope.value === "platform"
      ? await getPlatformAdminAuditLogs(params)
      : await getAuditLogs({ ...params, ...buildFilterParams() });
    if (res && res.data?.code === "200") {
      list.value = res.data.data?.list || [];
      pagination.total = Number(res.data.data?.total) || 0;
    }
  } catch {
    // ignore
  } finally {
    loading.value = false;
  }
}

async function onExport(format) {
  exporting.value = format;
  try {
    message.loading("正在导出...");
    const res = await exportAuditLogs({ ...buildFilterParams(), format });
    const disposition = res.headers?.["content-disposition"] || "";
    const match = disposition.match(/filename="([^"]+)"/);
    const fileName = match ? match[1] : `audit-logs.${format}`;
    const blob = new Blob([res.data], { type: res.headers?.["content-type"] || "application/octet-stream" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url; a.download = fileName;
    a.click(); URL.revokeObjectURL(url);
    message.success("导出完成");
  } catch {
    message.error("导出失败，请确认有管理员权限");
  } finally {
    exporting.value = null;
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
  filterTimeRange.value = undefined;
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
  align-items: flex-start;
  gap: 16px;
  margin-bottom: 16px;

  h2 {
    margin: 0;
    font-size: 20px;
  }

  .page-sub {
    margin: 6px 0 0;
    color: #8c8c8c;
    font-size: 13px;
  }

  .header-actions {
    display: flex;
    gap: 10px;
    flex-wrap: wrap;
    justify-content: flex-end;
  }
}

.export-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
  padding: 12px 16px;
  background: #fafafa;
  border: 1px solid #f0f0f0;
  border-radius: 4px;

  .export-hint {
    color: #999;
    font-size: 13px;
    margin-right: auto;
  }
}

.cell-time {
  color: #595959;
  font-variant-numeric: tabular-nums;
}

.cell-actor {
  display: flex;
  align-items: center;
  gap: 8px;

  .actor-avatar {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 24px;
    height: 24px;
    border-radius: 50%;
    background: #2f6b52;
    color: #fff;
    font-size: 12px;
    flex: 0 0 auto;
  }

  .actor-name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

.cell-action {
  margin: 0;
}

.cell-resource {
  .cell-target {
    color: #8c8c8c;
    margin-left: 8px;
    font-size: 12px;
  }
}

.detail-summary {
  font-size: 15px;
  font-weight: 600;
  color: #2f6b52;
  padding: 12px 16px;
  background: #f6faf8;
  border-radius: 4px;
  margin-bottom: 16px;
}

.detail-section-title {
  font-size: 13px;
  font-weight: 600;
  color: #595959;
  margin: 20px 0 10px;
}

.detail-desc {
  code {
    font-size: 12px;
    color: #2f6b52;
    word-break: break-all;
  }
}
</style>

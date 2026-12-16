<template>
  <div class="task-center-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>任务中心</a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 任务状态统计：失败数可点击直达失败列表 -->
    <a-card class="summary-card" :bordered="false">
      <a-row :gutter="16">
        <a-col :span="3"><a-statistic title="总任务" :value="summary.total || 0" /></a-col>
        <a-col :span="3"><a-statistic title="待执行" :value="summary.pending || 0" /></a-col>
        <a-col :span="3"><a-statistic title="执行中" :value="summary.processing || 0" /></a-col>
        <a-col :span="3"><a-statistic title="成功" :value="summary.success || 0" :value-style="{ color: '#52c41a' }" /></a-col>
        <a-col :span="3">
          <div class="clickable-stat" @click="filterFailed">
            <a-statistic title="失败" :value="summary.failed || 0" :value-style="{ color: '#ff4d4f' }" />
            <span class="stat-hint">点击查看</span>
          </div>
        </a-col>
        <a-col :span="3"><a-statistic title="已忽略" :value="summary.ignored || 0" :value-style="{ color: '#999' }" /></a-col>
        <a-col :span="3"><a-statistic title="已取消" :value="summary.cancelled || summary.canceled || 0" /></a-col>
      </a-row>
      <a-divider style="margin: 12px 0" />
      <div class="stage-backlog-row">
        <span class="stage-backlog-title">按阶段积压（执行中）：</span>
        <a-tag
          v-for="(cnt, stage) in summary.stageBacklog || {}"
          :key="stage"
          :color="cnt > 0 ? 'orange' : 'default'"
        >{{ stage }} {{ cnt }}</a-tag>
        <span v-if="!summary.stageBacklog" style="color: #bbb">暂无阶段数据</span>
      </div>
    </a-card>

    <!-- 筛选栏 -->
    <div class="filter-bar">
      <a-space wrap>
        <a-button
          type="primary"
          :danger="statusFilter === 'failed'"
          @click="filterFailed"
        >仅看失败</a-button>
        <a-button @click="openDeadLetters">
          死信队列
          <a-badge v-if="deadLetterUnreplayed > 0" :count="deadLetterUnreplayed" :offset="[6, -6]" />
        </a-button>
        <a-select
          v-model:value="statusFilter"
          placeholder="任务状态"
          style="width: 140px"
          allow-clear
          @change="onSearch"
        >
          <a-select-option value="pending">待执行</a-select-option>
          <a-select-option value="processing">执行中</a-select-option>
          <a-select-option value="success">成功</a-select-option>
          <a-select-option value="failed">失败</a-select-option>
          <a-select-option value="ignored">已忽略</a-select-option>
          <a-select-option value="cancelled">已取消</a-select-option>
        </a-select>

        <a-select
          v-model:value="typeFilter"
          placeholder="任务类型"
          style="width: 140px"
          allow-clear
          @change="onSearch"
        >
          <a-select-option value="parse">文档解析</a-select-option>
          <a-select-option value="chunk">文本分块</a-select-option>
          <a-select-option value="embed">向量生成</a-select-option>
          <a-select-option value="index">索引写入</a-select-option>
          <a-select-option value="sync">数据源同步</a-select-option>
          <a-select-option value="delete_index">删除索引</a-select-option>
          <a-select-option value="reindex">重建索引</a-select-option>
          <a-select-option value="cleanup">索引清理</a-select-option>
          <a-select-option value="rollback">版本回滚</a-select-option>
        </a-select>
      </a-space>
    </div>

    <!-- 任务列表 -->
    <a-table
      :columns="columns"
      :data-source="list"
      :loading="loading"
      :pagination="pagination"
      row-key="id"
      @change="onTableChange"
      @row-click="openDetail"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'taskStatus'">
          <a-badge :status="statusBadge[record.taskStatus]" />
          <span style="margin-left: 6px">{{ statusLabel[record.taskStatus] || record.taskStatus }}</span>
          <a-tag v-if="record.stalled" color="red" style="margin-left: 6px" title="超过20分钟无进展">疑似卡住</a-tag>
        </template>

        <template v-if="column.key === 'lastError'">
          <template v-if="['failed', 'ignored'].includes(record.taskStatus)">
            <a-tooltip :title="record.errorMessage || '未提供失败原因'">
              <span class="error-cell">
                <a-tag v-if="record.errorCode" color="red" style="margin-right: 4px">{{ record.errorCode }}</a-tag>
                {{ record.errorMessage || '-' }}
              </span>
            </a-tooltip>
          </template>
          <span v-else style="color: #bbb">-</span>
        </template>

        <template v-if="column.key === 'retryCount'">
          <span :class="{ 'retry-warn': record.retryCount >= record.maxRetryCount }">
            {{ record.retryCount ?? 0 }}/{{ record.maxRetryCount ?? 3 }}
          </span>
        </template>

        <template v-if="column.key === 'taskType'">
          <a-tag>{{ typeLabel[record.taskType] || record.taskType }}</a-tag>
        </template>

        <template v-if="column.key === 'progress'">
          <div v-if="record.taskStatus === 'processing'" class="progress-cell">
            <a-progress :percent="record.progress || 0" size="small" style="width: 100px" />
            <span class="stage-hint">{{ record.currentStageLabel || '' }}</span>
          </div>
          <a-progress
            v-else-if="record.taskStatus === 'success'"
            :percent="100" size="small" style="width: 100px"
          />
          <span v-else style="color: #bbb">-</span>
        </template>

        <template v-if="column.key === 'action'">
          <a-space>
            <a
              v-if="['failed', 'ignored'].includes(record.taskStatus)"
              @click="handleRetry(record.taskCode)"
            >重试</a>
            <a
              v-if="record.taskStatus === 'failed'"
              @click="handleIgnore(record.taskCode)"
              style="color: #faad14"
            >忽略</a>
            <a
              v-if="['pending', 'processing'].includes(record.taskStatus)"
              @click="handleCancel(record.taskCode)"
              style="color: #ff4d4f"
            >取消</a>
            <span v-if="['success', 'cancelled'].includes(record.taskStatus)" style="color: #bbb">-</span>
          </a-space>
        </template>
        <template v-if="column.key === 'createdAt'">
          {{ formatTime(record.createdAt) }}
        </template>
      </template>
    </a-table>
    <a-drawer v-model:open="detailOpen" title="任务详情" width="480">
      <a-descriptions v-if="detail" bordered :column="1" size="small">
        <a-descriptions-item label="任务 ID">{{ detail.taskId ?? detail.id ?? "-" }}</a-descriptions-item>
        <a-descriptions-item label="任务编码">{{ detail.taskCode || "-" }}</a-descriptions-item>
        <a-descriptions-item label="任务类型">{{ typeLabel[detail.taskType] || detail.taskType || "-" }}</a-descriptions-item>
        <a-descriptions-item label="任务状态">{{ statusLabel[detail.taskStatus] || detail.taskStatus || "-" }}</a-descriptions-item>
        <a-descriptions-item label="关联对象">{{ detail.itemTitle || detail.itemId || "-" }}</a-descriptions-item>
        <a-descriptions-item label="文件 ID">{{ detail.fileId || "-" }}</a-descriptions-item>
        <a-descriptions-item label="来源类型">{{ detail.sourceType || "-" }}</a-descriptions-item>
        <a-descriptions-item label="重试次数">{{ detail.retryCount ?? 0 }} / {{ detail.maxRetryCount ?? 3 }}</a-descriptions-item>
        <a-descriptions-item label="创建时间">{{ detail.createdAt || "-" }}</a-descriptions-item>
        <a-descriptions-item label="开始时间">{{ detail.startedAt || "-" }}</a-descriptions-item>
        <a-descriptions-item label="结束时间">{{ detail.finishedAt || "-" }}</a-descriptions-item>
        <a-descriptions-item v-if="detail.nextRetryTime" label="下次重试">{{ detail.nextRetryTime }}</a-descriptions-item>
        <a-descriptions-item v-if="['failed', 'ignored'].includes(detail.taskStatus)" label="错误码">
          <a-tag color="red">{{ detail.errorCode || "unknown" }}</a-tag>
        </a-descriptions-item>
        <a-descriptions-item v-if="['failed', 'ignored'].includes(detail.taskStatus)" label="失败原因">
          <span class="error-cell">{{ detail.errorMessage || "未提供失败原因" }}</span>
        </a-descriptions-item>
      </a-descriptions>
      <div v-if="detail" class="stage-section">
        <div class="stage-section-title">阶段时间线</div>
        <DocumentProgressTimeline :progress="timelineProgress" />
      </div>
      <a-spin v-else />
    </a-drawer>

    <!-- 死信队列下钻：重试耗尽 / 永久失败任务 -->
    <a-drawer v-model:open="deadLetterOpen" title="死信队列" width="760" @open="fetchDeadLetters">
      <div class="dead-letter-filter">
        <a-space wrap>
          <a-input
            v-model:value="deadLetterKbId"
            placeholder="按知识库 ID 过滤（可选）"
            style="width: 240px"
            allow-clear
            @press-enter="fetchDeadLetters"
          />
          <a-button @click="fetchDeadLetters">刷新</a-button>
          <span class="dead-letter-hint">
            未重放 <b>{{ deadLetterUnreplayed }}</b> 条 · 这些任务已重试耗尽或属永久失败，不会自动重试
          </span>
        </a-space>
      </div>
      <a-table
        :columns="deadLetterColumns"
        :data-source="deadLetterList"
        :loading="deadLetterLoading"
        row-key="id"
        size="small"
        :pagination="false"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'failureKind'">
            <a-tag :color="record.failureKind === 'permanent' ? 'red' : 'orange'">
              {{ record.failureKind === 'permanent' ? '永久失败' : '重试耗尽' }}
            </a-tag>
          </template>
          <template v-if="column.key === 'errorCode'">
            <a-tag v-if="record.errorCode" color="red">{{ record.errorCode }}</a-tag>
            <span v-else>-</span>
          </template>
          <template v-if="column.key === 'lastError'">
            <a-tooltip :title="record.lastError || '未提供'">
              <span class="error-cell">{{ record.lastError || '-' }}</span>
            </a-tooltip>
          </template>
          <template v-if="column.key === 'replayed'">
            <a-tag v-if="record.replayed" color="green">已重放</a-tag>
            <a-tag v-else color="default">未重放</a-tag>
          </template>
          <template v-if="column.key === 'payload'">
            <a-tooltip :title="record.payload || ''">
              <a @click="showDeadLetterPayload(record)">查看</a>
            </a-tooltip>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!deadLetterList.length && !deadLetterLoading" description="暂无死信记录" />

      <a-modal v-model:open="payloadOpen" title="任务荷载 (payload)" width="640" :footer="null">
        <pre class="payload-pre">{{ deadLetterPayloadText || '无荷载' }}</pre>
      </a-modal>
    </a-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from "vue";
import { message } from "ant-design-vue";
import { getTaskList, getTaskSummary, getTaskDetail, getTaskStages, retryTask, cancelTask, ignoreTask, getDeadLetters } from "@/api";
import DocumentProgressTimeline from "@/components/DocumentProgressTimeline.vue";

const timelineProgress = ref(null);

const statusLabel = {
  pending: "待执行",
  processing: "执行中",
  success: "成功",
  failed: "失败",
  ignored: "已忽略",
  cancelled: "已取消",
  canceled: "已取消",
};

const statusBadge = {
  pending: "default",
  processing: "processing",
  success: "success",
  failed: "error",
  ignored: "default",
  cancelled: "warning",
  canceled: "warning",
};

const typeLabel = {
  parse: "文档解析",
  chunk: "文本分块",
  embed: "向量生成",
  index: "索引写入",
  sync: "数据源同步",
  delete_index: "删除索引",
  reindex: "重建索引",
  cleanup: "索引清理",
  rollback: "版本回滚",
};

const columns = [
  { title: "ID", dataIndex: "id", key: "id", width: 80 },
  { title: "任务类型", key: "taskType", width: 100 },
  { title: "关联对象", dataIndex: "itemTitle", key: "itemTitle" },
  { title: "状态", key: "taskStatus", width: 140 },
  { title: "进度", key: "progress", width: 150 },
  { title: "失败原因", key: "lastError", width: 260 },
  { title: "重试", key: "retryCount", width: 70 },
  { title: "创建时间", dataIndex: "createdAt", key: "createdAt", width: 170 },
  { title: "操作", key: "action", width: 110 },
];

const list = ref([]);
const loading = ref(false);
const summary = ref({ total: 0, pending: 0, processing: 0, success: 0, failed: 0, ignored: 0, cancelled: 0 });

function formatTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}
const statusFilter = ref(undefined);
const typeFilter = ref(undefined);
const detailOpen = ref(false);
const detail = ref(null);

// 死信队列下钻
const deadLetterOpen = ref(false);
const deadLetterLoading = ref(false);
const deadLetterList = ref([]);
const deadLetterUnreplayed = ref(0);
const deadLetterKbId = ref(undefined);
const payloadOpen = ref(false);
const deadLetterPayloadText = ref("");
const deadLetterColumns = [
  { title: "任务编码", dataIndex: "taskCode", key: "taskCode", width: 130 },
  { title: "类型", dataIndex: "taskType", key: "taskType", width: 80 },
  { title: "分类", key: "failureKind", width: 90 },
  { title: "错误码", key: "errorCode", width: 110 },
  { title: "最近错误", key: "lastError", width: 200 },
  { title: "失败次数", dataIndex: "failCount", key: "failCount", width: 70 },
  { title: "状态", key: "replayed", width: 80 },
  { title: "失败时间", dataIndex: "failedAt", key: "failedAt", width: 150 },
  { title: "荷载", key: "payload", width: 60 },
];

async function fetchDeadLetters() {
  deadLetterLoading.value = true;
  try {
    const params = {};
    if (deadLetterKbId.value) params.kbId = deadLetterKbId.value;
    const res = await getDeadLetters(params);
    if (res.data.code === "200") {
      deadLetterList.value = res.data.data?.list || [];
      deadLetterUnreplayed.value = res.data.data?.unreplayed || 0;
    }
  } catch {
    message.error("加载死信队列失败");
  } finally {
    deadLetterLoading.value = false;
  }
}

function openDeadLetters() {
  deadLetterOpen.value = true;
  fetchDeadLetters();
}

function showDeadLetterPayload(record) {
  let text = record.payload || "";
  try {
    text = JSON.stringify(JSON.parse(text), null, 2);
  } catch {
    // 非 JSON 直接原文展示
  }
  deadLetterPayloadText.value = text;
  payloadOpen.value = true;
}

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

async function fetchList() {
  loading.value = true;
  try {
    const res = await getTaskList({
      taskStatus: statusFilter.value,
      taskType: typeFilter.value,
      pageNo: pagination.current,
      pageSize: pagination.pageSize,
    });
    if (res.data.code === "200") {
      list.value = res.data.data?.list || [];
      pagination.total = Number(res.data.data?.total) || 0;
    }
  } catch {
    message.error("加载任务列表失败");
  } finally {
    loading.value = false;
  }
}

async function fetchSummary() {
  try {
    const res = await getTaskSummary();
    if (res.data.code === "200") {
      summary.value = res.data.data || summary.value;
    }
  } catch {
    // 统计条失败不阻塞主列表
  }
}

function onSearch() {
  pagination.current = 1;
  fetchList();
}

function onTableChange(pag) {
  pagination.current = pag.current;
  pagination.pageSize = pag.pageSize;
  fetchList();
}

async function openDetail(record) {
  detailOpen.value = true;
  detail.value = null;
  timelineProgress.value = null;
  const taskCode = record.taskCode || record.id;
  try {
    const [detailRes, stagesRes] = await Promise.all([
      getTaskDetail(taskCode),
      getTaskStages(taskCode).catch(() => null),
    ]);
    if (detailRes.data.code === "200") detail.value = detailRes.data.data || {};
    else message.error("加载任务详情失败");
    const stages = stagesRes?.data?.code === "200" && Array.isArray(stagesRes.data.data)
      ? stagesRes.data.data : [];
    timelineProgress.value = {
      stages,
      taskStatus: detail.value?.taskStatus,
      progress: stages.reduce((max, s) => Math.max(max, s.overallProgress || 0), 0),
      currentStage: stages.find((s) => s.stageStatus === "running")?.stage,
      currentStageLabel: stages.find((s) => s.stageStatus === "running")?.stageLabel,
      errorMessage: stages.find((s) => s.stageStatus === "failed")?.errorMessage,
    };
  } catch {
    message.error("加载任务详情失败");
  }
}

async function handleRetry(taskId) {
  try {
    await retryTask(taskId);
    message.success("已重新提交任务");
    fetchList();
    fetchSummary();
  } catch {
    message.error("操作失败");
  }
}

async function handleCancel(taskId) {
  try {
    await cancelTask(taskId);
    message.success("任务已取消");
    fetchList();
    fetchSummary();
  } catch {
    message.error("操作失败");
  }
}

async function handleIgnore(taskId) {
  try {
    await ignoreTask(taskId);
    message.success("已忽略，该任务不再自动重试");
    fetchList();
    fetchSummary();
  } catch {
    message.error("操作失败");
  }
}

function filterFailed() {
  statusFilter.value = statusFilter.value === "failed" ? undefined : "failed";
  onSearch();
}

onMounted(() => {
  fetchList();
  fetchSummary();
});
</script>

<style lang="less" scoped>
.task-center-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.summary-card {
  margin-bottom: 16px;
}

.filter-bar {
  margin-bottom: 16px;
}
.stage-section {
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid #f0f0f0;
}
.stage-section-title {
  font-weight: 600;
  margin-bottom: 12px;
}

.clickable-stat {
  cursor: pointer;
  position: relative;
}
.stat-hint {
  font-size: 11px;
  color: #999;
}
.error-cell {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: bottom;
  color: #cf1322;
}
.retry-warn {
  color: #faad14;
  font-weight: 600;
}
.progress-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}
.stage-hint {
  font-size: 12px;
  color: #888;
  white-space: nowrap;
}
.stage-backlog-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}
.stage-backlog-title {
  font-size: 13px;
  color: #666;
  margin-right: 4px;
}
.dead-letter-filter {
  margin-bottom: 16px;
}
.dead-letter-hint {
  color: #888;
  font-size: 13px;
}
.payload-pre {
  background: #f6f8fa;
  border: 1px solid #e8e8e8;
  border-radius: 4px;
  padding: 12px;
  max-height: 420px;
  overflow: auto;
  font-size: 12px;
  word-break: break-all;
  white-space: pre-wrap;
}
</style>

<template>
  <div class="feedback-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>反馈管理</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <h2>
        反馈运营
        <a-badge v-if="newCount > 0" :count="newCount" :overflow-count="999" style="margin-left: 8px" />
      </h2>
      <div class="header-actions">
        <a-select
          v-model:value="filterStatus"
          placeholder="triage 状态"
          style="width: 140px"
          allow-clear
          @change="onFilterChange"
        >
          <a-select-option value="new">待处理</a-select-option>
          <a-select-option value="reviewing">处理中</a-select-option>
          <a-select-option value="resolved">已解决</a-select-option>
          <a-select-option value="ignored">已忽略</a-select-option>
          <a-select-option value="converted">已转评测</a-select-option>
        </a-select>
        <a-select
          v-model:value="filterCategory"
          placeholder="反馈分类"
          style="width: 140px"
          allow-clear
          @change="onFilterChange"
        >
          <a-select-option v-for="c in categories" :key="c.code" :value="c.code">
            {{ c.label }}
          </a-select-option>
        </a-select>
        <a-button @click="fetchList" :loading="loading">刷新</a-button>
        <a-button type="primary" :disabled="!selectedRowKeys.length" @click="openBatch">
          批量处理（{{ selectedRowKeys.length }}）
        </a-button>
      </div>
    </div>

    <a-table
      :columns="columns"
      :data-source="list"
      :loading="loading"
      :pagination="pagination"
      :row-selection="rowSelection"
      row-key="id"
      @change="onTableChange"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'feedbackType'">
          <a-tag :color="typeMap[record.feedbackType]?.color">{{ typeMap[record.feedbackType]?.label || record.feedbackType }}</a-tag>
        </template>
        <template v-if="column.key === 'category'">
          <a-tag>{{ categoryLabel(record.category) }}</a-tag>
        </template>
        <template v-if="column.key === 'triageStatus'">
          <a-badge :status="triageBadge[record.triageStatus]?.badge || 'default'" />
          <span>{{ triageBadge[record.triageStatus]?.label || record.triageStatus }}</span>
          <a-tag v-if="isOverdue(record)" color="red" style="margin-left: 6px">超时</a-tag>
        </template>
        <template v-if="column.key === 'routing'">
          <template v-if="record.assigneeRole && record.assigneeRole !== 'none'">
            <a-tag :color="roleMeta[record.assigneeRole]?.color || 'default'" style="margin: 0 4px 4px 0">
              {{ roleMeta[record.assigneeRole]?.label || record.assigneeRole }}
            </a-tag>
            <a-tooltip :title="record.suggestedAction">
              <span style="font-size: 12px; color: #555">{{ assigneeLabel(record) }}</span>
            </a-tooltip>
          </template>
          <span v-else style="color: #999">无需人工处理</span>
        </template>
        <template v-if="column.key === 'feedbackText'">
          <div style="max-width: 260px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap" :title="record.feedbackText">
            {{ record.feedbackText || '-' }}
          </div>
        </template>
        <template v-if="column.key === 'createdAt'">
          {{ formatTime(record.createdAt) }}
        </template>
        <template v-if="column.key === 'action'">
          <a-space>
            <a @click="openDetail(record)">详情</a>
            <a
              v-if="!record.evalCaseId"
              @click="openConvert(record)"
            >转评测</a>
            <a-tag v-else color="blue" :title="`已转数据集 ${record.evalDatasetId} / 用例 ${record.evalCaseId}`">已转评测</a-tag>
          </a-space>
        </template>
      </template>
    </a-table>

    <!-- 批量 triage 弹窗 -->
    <a-modal
      v-model:visible="batchVisible"
      title="批量处理反馈"
      :confirm-loading="batchLoading"
      @ok="handleBatchTriage"
      @cancel="batchVisible = false"
      ok-text="提交"
      cancel-text="取消"
    >
      <a-form layout="vertical">
        <a-form-item label="处理状态" required>
          <a-select v-model:value="batchForm.triageStatus">
            <a-select-option value="reviewing">处理中</a-select-option>
            <a-select-option value="resolved">已解决</a-select-option>
            <a-select-option value="ignored">已忽略</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="处理原因">
          <a-textarea v-model:value="batchForm.triageReason" :rows="2" />
        </a-form-item>
        <a-form-item label="处理结论">
          <a-textarea v-model:value="batchForm.resolution" :rows="2" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 详情弹窗（含 query log 证据） -->
    <a-modal
      v-model:visible="detailVisible"
      title="反馈详情"
      width="720px"
      :footer="null"
      destroy-on-close
    >
      <a-spin :spinning="detailLoading">
        <template v-if="detail">
          <a-descriptions :column="2" size="small" bordered style="margin-bottom: 16px">
            <a-descriptions-item label="反馈类型">
              <a-tag :color="typeMap[detail.feedbackType]?.color">{{ typeMap[detail.feedbackType]?.label || detail.feedbackType }}</a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="分类">{{ categoryLabel(detail.category) }}</a-descriptions-item>
            <a-descriptions-item label="用户">{{ detail.userId || '-' }}</a-descriptions-item>
            <a-descriptions-item label="triage 状态">{{ triageBadge[detail.triageStatus]?.label || detail.triageStatus }}</a-descriptions-item>
            <a-descriptions-item label="建议处理人">
              <a-tag v-if="detail.assigneeRole && detail.assigneeRole !== 'none'" :color="roleMeta[detail.assigneeRole]?.color || 'default'">
                {{ roleMeta[detail.assigneeRole]?.label || detail.assigneeRole }} · {{ assigneeLabel(detail) }}
              </a-tag>
              <span v-else>无需人工处理</span>
            </a-descriptions-item>
            <a-descriptions-item label="建议动作" :span="2">{{ detail.suggestedAction || '-' }}</a-descriptions-item>
            <a-descriptions-item label="反馈内容" :span="2">{{ detail.feedbackText || '-' }}</a-descriptions-item>
            <a-descriptions-item label="处理原因" :span="2">{{ detail.triageReason || '-' }}</a-descriptions-item>
            <a-descriptions-item label="处理结论" :span="2">{{ detail.resolution || '-' }}</a-descriptions-item>
          </a-descriptions>

          <a-divider style="margin: 12px 0">关联查询日志</a-divider>
          <a-descriptions v-if="queryLog" :column="2" size="small" bordered>
            <a-descriptions-item label="查询" :span="2">{{ queryLog.queryText || '-' }}</a-descriptions-item>
            <a-descriptions-item label="类型">{{ queryLog.queryType || '-' }}</a-descriptions-item>
            <a-descriptions-item label="命中数">{{ queryLog.resultCount ?? '-' }}</a-descriptions-item>
            <a-descriptions-item label="回答" :span="2">
              <div style="max-height: 200px; overflow-y: auto; white-space: pre-wrap">{{ queryLog.answerText || '-' }}</div>
            </a-descriptions-item>
          </a-descriptions>
          <a-empty v-else description="无关联查询日志" />
        </template>
      </a-spin>
    </a-modal>

    <!-- 转评测弹窗 -->
    <a-modal
      v-model:visible="convertVisible"
      title="转评测用例"
      :confirm-loading="convertLoading"
      @ok="handleConvert"
      @cancel="convertVisible = false"
      ok-text="转换"
      cancel-text="取消"
    >
      <a-form layout="vertical">
        <a-form-item label="目标数据集" required>
          <a-select
            v-model:value="convertForm.datasetId"
            placeholder="选择评测数据集"
            show-search
            :filter-option="filterOption"
          >
            <a-select-option v-for="ds in datasetList" :key="ds.id" :value="ds.id">
              {{ ds.datasetName }}（{{ ds.caseCount || 0 }} 条用例）
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-alert
          type="info"
          show-icon
          message="将反馈对应的查询/回答/命中文档转为评测用例，复用平台评测体系（addCase）。"
        />
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from "vue";
import { message } from "ant-design-vue";
import {
  getFeedbackQueue,
  getFeedbackQueueCount,
  getFeedbackDetail,
  batchTriageFeedback,
  convertFeedbackToEval,
  getEvalDatasetList,
} from "@/api";

const categories = [
  { code: "helpful", label: "有帮助" },
  { code: "incorrect", label: "回答错误" },
  { code: "irrelevant", label: "不相关" },
  { code: "missing", label: "信息缺失" },
  { code: "unsafe", label: "不安全内容" },
  { code: "stale", label: "内容过时" },
  { code: "source_issue", label: "来源问题" },
];

const typeMap = {
  like: { color: "green", label: "点赞" },
  dislike: { color: "orange", label: "点踩" },
  report: { color: "red", label: "举报" },
};

const triageBadge = {
  new: { badge: "default", label: "待处理" },
  reviewing: { badge: "processing", label: "处理中" },
  resolved: { badge: "success", label: "已解决" },
  ignored: { badge: "warning", label: "已忽略" },
  converted: { badge: "success", label: "已转评测" },
};

const columns = [
  { title: "状态", key: "triageStatus", width: 110 },
  { title: "分类", key: "category", width: 100 },
  { title: "建议处理", key: "routing", width: 200 },
  { title: "反馈内容", key: "feedbackText" },
  { title: "用户", dataIndex: "userId", key: "userId", width: 110 },
  { title: "时间", key: "createdAt", width: 170 },
  { title: "操作", key: "action", width: 130, fixed: "right" },
];

// 分流路径的中文标签与颜色（与后端 FeedbackRoutingService.resolveRole 对齐）
const roleMeta = {
  content_owner: { label: "内容侧", color: "blue" },
  retrieval_dev: { label: "检索侧", color: "purple" },
  admin: { label: "合规侧", color: "red" },
  none: { label: "统计侧", color: "default" },
};

function assigneeLabel(record) {
  const id = record.suggestedAssignee;
  if (id == null) return "无需处理";
  const n = Number(id);
  if (n === -1 || n === 0) return "管理员"; // -1=兜底管理员，0=owner 未设置
  return `用户 ${id}`;
}

function isOverdue(record) {
  if (record.triageStatus !== "new" || !record.createdAt) return false;
  return Date.now() - new Date(record.createdAt).getTime() > 24 * 3600 * 1000;
}

const list = ref([]);
const loading = ref(false);
const filterStatus = ref(undefined);
const filterCategory = ref(undefined);
const selectedRowKeys = ref([]);

const pagination = reactive({
  current: 1,
  pageSize: 20,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

const rowSelection = {
  selectedRowKeys,
  onChange: (keys) => {
    selectedRowKeys.value = keys;
  },
};

function formatTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function categoryLabel(code) {
  return categories.find((c) => c.code === code)?.label || code || "-";
}

const newCount = ref(0);

async function fetchNewCount() {
  try {
    const params = filterCategory.value ? { category: filterCategory.value } : {};
    const res = await getFeedbackQueueCount(params);
    if (res && res.data.code === "200") {
      newCount.value = Number(res.data.data) || 0;
    }
  } catch {
    // ignore
  }
}

async function fetchList() {
  loading.value = true;
  fetchNewCount();
  try {
    const params = { pageNo: pagination.current, pageSize: pagination.pageSize };
    if (filterStatus.value) params.triageStatus = filterStatus.value;
    if (filterCategory.value) params.category = filterCategory.value;
    const res = await getFeedbackQueue(params);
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

// 批量 triage
const batchVisible = ref(false);
const batchLoading = ref(false);
const batchForm = reactive({
  triageStatus: "resolved",
  triageReason: "",
  resolution: "",
});

function openBatch() {
  if (!selectedRowKeys.value.length) {
    message.warning("请先选择要处理的反馈");
    return;
  }
  Object.assign(batchForm, { triageStatus: "resolved", triageReason: "", resolution: "" });
  batchVisible.value = true;
}

async function handleBatchTriage() {
  batchLoading.value = true;
  try {
    await batchTriageFeedback({
      feedbackIds: selectedRowKeys.value,
      triageStatus: batchForm.triageStatus,
      triageReason: batchForm.triageReason,
      resolution: batchForm.resolution,
    });
    message.success("批量处理完成");
    batchVisible.value = false;
    selectedRowKeys.value = [];
    fetchList();
  } catch {
    message.error("批量处理失败");
  } finally {
    batchLoading.value = false;
  }
}

// 详情
const detailVisible = ref(false);
const detailLoading = ref(false);
const detail = ref(null);
const queryLog = ref(null);

async function openDetail(record) {
  detailVisible.value = true;
  detailLoading.value = true;
  detail.value = null;
  queryLog.value = null;
  try {
    const res = await getFeedbackDetail(record.id);
    if (res && res.data.code === "200") {
      const data = res.data.data || {};
      detail.value = data.feedback;
      queryLog.value = data.queryLog;
    }
  } catch {
    message.error("加载详情失败");
  } finally {
    detailLoading.value = false;
  }
}

// 转评测
const convertVisible = ref(false);
const convertLoading = ref(false);
const convertTarget = ref(null);
const convertForm = reactive({ datasetId: null });
const datasetList = ref([]);

async function loadDatasets() {
  try {
    const res = await getEvalDatasetList({ pageNo: 1, pageSize: 200 });
    if (res && res.data.code === "200") {
      datasetList.value = res.data.data?.list || [];
    }
  } catch {
    // ignore
  }
}

function filterOption(input, option) {
  return option.children?.toLowerCase?.().includes(input.toLowerCase()) ?? false;
}

function openConvert(record) {
  convertTarget.value = record;
  convertForm.datasetId = null;
  convertVisible.value = true;
}

async function handleConvert() {
  if (!convertForm.datasetId) {
    message.warning("请选择目标数据集");
    return;
  }
  convertLoading.value = true;
  try {
    const res = await convertFeedbackToEval(convertTarget.value.id, { datasetId: convertForm.datasetId });
    if (res && res.data.code === "200") {
      message.success("已转为评测用例");
      convertVisible.value = false;
      fetchList();
    }
  } catch {
    message.error("转评测失败");
  } finally {
    convertLoading.value = false;
  }
}

onMounted(() => {
  loadDatasets();
  fetchList();
});
</script>

<style lang="less" scoped>
.feedback-page {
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
  }
}
</style>

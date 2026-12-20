<template>
  <div class="eval-task-page">
    <!-- 面包屑 -->
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/eval/dataset">评测体系</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>评测任务</a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 头部操作栏 -->
    <div class="page-header">
      <h2>评测任务</h2>
      <div class="header-actions">
        <a-select
          v-model:value="filterStatus"
          placeholder="任务状态"
          style="width: 140px"
          allow-clear
          @change="onFilterChange"
        >
          <a-select-option value="pending">待执行</a-select-option>
          <a-select-option value="running">执行中</a-select-option>
          <a-select-option value="completed">已完成</a-select-option>
          <a-select-option value="failed">失败</a-select-option>
          <a-select-option value="cancelled">已取消</a-select-option>
        </a-select>
        <a-button type="primary" @click="showCreateModal">+ 创建任务</a-button>
      </div>
    </div>

    <!-- 数据表格 -->
    <a-table
      :columns="columns"
      :data-source="list"
      :loading="loading"
      :pagination="pagination"
      row-key="id"
      @change="onTableChange"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'taskCode'">
          <a @click="goResult(record.id)">{{ record.taskCode }}</a>
        </template>
        <template v-if="column.key === 'taskStatus'">
          <a-badge :status="statusBadge[record.taskStatus]?.badge || 'default'" />
          <span>{{ statusBadge[record.taskStatus]?.label || record.taskStatus }}</span>
        </template>
        <template v-if="column.key === 'progress'">
          <template v-if="record.taskStatus === 'running' || record.taskStatus === 'completed'">
            <a-progress
              :percent="record.totalCases ? Math.round((record.completedCases || 0) / record.totalCases * 100) : 0"
              :status="record.taskStatus === 'completed' ? 'success' : 'active'"
              size="small"
              style="width: 120px"
            />
            <span style="margin-left: 8px; font-size: 12px; color: #999">
              {{ record.completedCases || 0 }}/{{ record.totalCases || 0 }}
            </span>
          </template>
          <span v-else>-</span>
        </template>
        <template v-if="column.key === 'evalConfig'">
          <a-tag v-if="record.evalConfig" color="blue" style="cursor: pointer" @click="showConfigDetail(record)">
            查看配置
          </a-tag>
          <span v-else style="color: #999">-</span>
        </template>
        <template v-if="column.key === 'metricSummary'">
          <template v-if="record.metricSummary">
            <a-tooltip :title="formatSummaryTooltip(record.metricSummary)">
              <span style="color: #1677ff; cursor: pointer">{{ formatSummaryBrief(record.metricSummary) }}</span>
            </a-tooltip>
          </template>
          <span v-else style="color: #999">-</span>
        </template>
        <template v-if="column.key === 'createdAt'">
          {{ formatTime(record.createdAt) }}
        </template>
        <template v-if="column.key === 'action'">
          <a-space>
            <a @click="goResult(record.id)">结果</a>
            <a-popconfirm
              v-if="record.taskStatus === 'running' || record.taskStatus === 'pending'"
              title="确定取消该任务？"
              ok-text="确定"
              cancel-text="取消"
              @confirm="handleCancel(record.id)"
            >
              <a style="color: #ff4d4f">取消</a>
            </a-popconfirm>
          </a-space>
        </template>
      </template>
    </a-table>

    <!-- 创建任务弹窗 -->
    <a-modal
      v-model:visible="modalVisible"
      title="创建评测任务"
      @ok="handleSubmit"
      @cancel="modalVisible = false"
      :confirm-loading="submitLoading"
      width="560px"
    >
      <a-form
        ref="formRef"
        :model="formState"
        :rules="formRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
      >
        <a-form-item label="数据集" name="datasetId">
          <a-select
            v-model:value="formState.datasetId"
            placeholder="请选择数据集"
            show-search
            :filter-option="filterOption"
          >
            <a-select-option v-for="ds in datasetList" :key="ds.id" :value="ds.id">
              {{ ds.datasetName }}（{{ ds.caseCount || 0 }} 条用例）
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="知识库" name="kbId">
          <a-select
            v-model:value="formState.kbId"
            placeholder="请选择评测知识库"
            show-search
            :filter-option="filterOption"
          >
            <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">
              {{ kb.kbName }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="检索模式" name="searchMode">
          <a-select v-model:value="formState.searchMode" placeholder="请选择检索模式">
            <a-select-option value="hybrid">混合检索</a-select-option>
            <a-select-option value="vector">向量检索</a-select-option>
            <a-select-option value="keyword">关键词检索</a-select-option>
            <a-select-option value="title_tag">标题标签检索</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="Top K" name="topK">
          <a-input-number v-model:value="formState.topK" :min="1" :max="100" style="width: 100%" />
        </a-form-item>
        <a-form-item label="评测模式" name="evalMode">
          <a-select v-model:value="formState.evalMode" placeholder="请选择评测模式">
            <a-select-option value="id">检索质量（确定性）</a-select-option>
            <a-select-option value="answer">答案质量（含 LLM 判官）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="formState.evalMode === 'answer'" label="判官模型" name="judgeModelCode">
          <a-select
            v-model:value="formState.judgeModelCode"
            placeholder="默认复用生成模型（有自评偏差）"
            allowClear
            show-search
            :filter-option="filterOption"
          >
            <a-select-option v-for="m in llmModels" :key="m.modelCode" :value="m.modelCode">
              {{ m.modelName || m.modelCode }}{{ m.isDefault ? '（默认）' : '' }}
            </a-select-option>
          </a-select>
          <div class="field-hint">建议选择与生成模型不同的模型，避免"自己评自己"的自偏好偏差。</div>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 配置详情弹窗 -->
    <a-modal
      v-model:visible="configModalVisible"
      title="评测配置详情"
      @cancel="configModalVisible = false"
      :footer="null"
      width="480px"
    >
      <pre class="config-json">{{ configDetail }}</pre>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from "vue";
import { useRouter } from "vue-router";
import { message } from "ant-design-vue";
import { getEvalTaskList, createEvalTask, cancelEvalTask, getEvalDatasetList } from "@/api";
import { getKbList, getModelList } from "@/api";

const router = useRouter();

// 状态映射
const statusBadge = {
  pending: { badge: "default", label: "待执行", color: "default" },
  running: { badge: "processing", label: "执行中", color: "blue" },
  completed: { badge: "success", label: "已完成", color: "green" },
  failed: { badge: "error", label: "失败", color: "red" },
  cancelled: { badge: "warning", label: "已取消", color: "orange" },
};

// 表格列定义
const columns = [
  { title: "任务编码", dataIndex: "taskCode", key: "taskCode", width: 160 },
  { title: "状态", key: "taskStatus", width: 100 },
  { title: "进度", key: "progress", width: 200 },
  { title: "配置", key: "evalConfig", width: 90 },
  { title: "指标摘要", key: "metricSummary", width: 180 },
  { title: "创建时间", dataIndex: "createdAt", key: "createdAt", width: 170 },
  { title: "操作", key: "action", width: 120, fixed: "right" },
];

// 列表数据
const list = ref([]);
const loading = ref(false);
const filterStatus = ref(undefined);

function formatTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

// 数据集、知识库与判官候选模型列表
const datasetList = ref([]);
const kbList = ref([]);
const llmModels = ref([]);

async function loadOptions() {
  try {
    const [dsRes, kbRes, modelRes] = await Promise.all([
      getEvalDatasetList({ pageNo: 1, pageSize: 200 }),
      getKbList({ pageNo: 1, pageSize: 200 }),
      getModelList({ pageNo: 1, pageSize: 200, modelType: "llm" }),
    ]);
    if (dsRes && dsRes.data.code === "200") {
      datasetList.value = dsRes.data.data?.list || [];
    }
    if (kbRes && kbRes.data.code === "200") {
      kbList.value = (kbRes.data.data?.list || []).filter(k => k.kbType !== "folder");
    }
    if (modelRes && modelRes.data.code === "200") {
      const all = modelRes.data.data?.list ?? modelRes.data.data ?? [];
      llmModels.value = (Array.isArray(all) ? all : []).filter(m => m.modelType === "llm" && m.isEnabled !== 0);
    }
  } catch {
    // ignore
  }
}

function filterOption(input, option) {
  return option.children?.toLowerCase?.().includes(input.toLowerCase()) ?? false;
}

// 加载任务列表
async function fetchList() {
  loading.value = true;
  try {
    const params = {
      pageNo: pagination.current,
      pageSize: pagination.pageSize,
    };
    if (filterStatus.value) {
      params.taskStatus = filterStatus.value;
    }
    const res = await getEvalTaskList(params);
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

// 指标摘要格式化
function formatSummaryBrief(raw) {
  try {
    const obj = typeof raw === "string" ? JSON.parse(raw) : raw;
    const parts = [];
    if (obj.avgRecallAt5 != null) parts.push(`R@5: ${(obj.avgRecallAt5 * 100).toFixed(1)}%`);
    if (obj.avgMRR != null) parts.push(`MRR: ${obj.avgMRR.toFixed(3)}`);
    return parts.join("  ") || "-";
  } catch {
    return "-";
  }
}

function formatSummaryTooltip(raw) {
  try {
    const obj = typeof raw === "string" ? JSON.parse(raw) : raw;
    return JSON.stringify(obj, null, 2);
  } catch {
    return String(raw);
  }
}

// 配置详情弹窗
const configModalVisible = ref(false);
const configDetail = ref("");

function showConfigDetail(record) {
  try {
    const obj = typeof record.evalConfig === "string" ? JSON.parse(record.evalConfig) : record.evalConfig;
    configDetail.value = JSON.stringify(obj, null, 2);
  } catch {
    configDetail.value = String(record.evalConfig || "-");
  }
  configModalVisible.value = true;
}

// 创建任务
const modalVisible = ref(false);
const submitLoading = ref(false);
const formRef = ref(null);

const formState = reactive({
  datasetId: null,
  kbId: null,
  searchMode: "hybrid",
  topK: 20,
  evalMode: "id",
  judgeModelCode: undefined,
});

const formRules = {
  datasetId: [{ required: true, message: "请选择数据集" }],
  kbId: [{ required: true, message: "请选择知识库" }],
};

function showCreateModal() {
  Object.assign(formState, {
    datasetId: null,
    kbId: null,
    searchMode: "hybrid",
    topK: 20,
    evalMode: "id",
    judgeModelCode: undefined,
  });
  modalVisible.value = true;
}

async function handleSubmit() {
  try {
    await formRef.value.validate();
  } catch {
    return;
  }
  submitLoading.value = true;
  try {
    const data = {
      datasetId: formState.datasetId,
      kbId: formState.kbId,
      evalMode: formState.evalMode,
      evalConfig: JSON.stringify({
        searchMode: formState.searchMode,
        topK: formState.topK,
        ...(formState.evalMode === "answer" && formState.judgeModelCode
          ? { judge_model_code: formState.judgeModelCode }
          : {}),
      }),
    };
    const res = await createEvalTask(data);
    if (res && res.data.code === "200") {
      message.success("评测任务创建成功");
      modalVisible.value = false;
      fetchList();
    }
  } catch {
    message.error("创建任务失败");
  } finally {
    submitLoading.value = false;
  }
}

// 取消任务
async function handleCancel(taskId) {
  try {
    await cancelEvalTask(taskId);
    message.success("任务已取消");
    fetchList();
  } catch {
    message.error("取消失败");
  }
}

// 跳转结果页
function goResult(taskId) {
  router.push(`/eval/task/${taskId}`);
}

onMounted(() => {
  loadOptions();
  fetchList();
});
</script>

<style lang="less" scoped>
.eval-task-page {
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

.config-json {
  background: #f5f5f5;
  border-radius: 4px;
  padding: 16px;
  font-size: 13px;
  max-height: 400px;
  overflow-y: auto;
  white-space: pre-wrap;
  word-break: break-all;
}

.field-hint {
  margin-top: 4px;
  font-size: 12px;
  color: #999;
  line-height: 1.4;
}
</style>

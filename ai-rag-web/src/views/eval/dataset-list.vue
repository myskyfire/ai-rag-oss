<template>
  <div class="eval-dataset-page">
    <!-- 头部操作栏 -->
    <div class="page-header">
      <h2>评测数据集</h2>
      <div class="header-actions">
        <a-button @click="showGoldModal">
          导入官方基准集
        </a-button>
        <a-button @click="goCandidates">
          候选池
        </a-button>
        <a-button type="primary" @click="showCreateModal">
          + 新建数据集
        </a-button>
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
        <template v-if="column.key === 'datasetName'">
          <a @click="goDetail(record.id)">{{ record.datasetName }}</a>
        </template>
        <template v-if="column.key === 'sourceType'">
          <a-tag v-if="record.sourceType === 'manual'" color="blue">手动录入</a-tag>
          <a-tag v-else-if="record.sourceType === 'import'" color="orange">日志候选</a-tag>
          <a-tag v-else-if="record.sourceType === 'gold'" color="green">官方基准集</a-tag>
          <span v-else>{{ record.sourceType }}</span>
        </template>
        <template v-if="column.key === 'kbName'">
          {{ record.kbName || '-' }}
        </template>
        <template v-if="column.key === 'caseCount'">
          {{ record.caseCount || 0 }}
        </template>
        <template v-if="column.key === 'createdAt'">
          {{ formatTime(record.createdAt) }}
        </template>
        <template v-if="column.key === 'action'">
          <a-space>
            <a @click="goDetail(record.id)">详情</a>
            <a-popconfirm
              title="确定删除该数据集？关联的用例和结果将一并删除"
              ok-text="确定"
              cancel-text="取消"
              @confirm="handleDelete(record.id)"
            >
              <a style="color: #ff4d4f">删除</a>
            </a-popconfirm>
          </a-space>
        </template>
      </template>
    </a-table>

    <!-- 新建数据集弹窗 -->
    <a-modal
      v-model:visible="modalVisible"
      title="新建数据集"
      @ok="handleSubmit"
      @cancel="modalVisible = false"
      :confirm-loading="submitLoading"
    >
      <a-form
        ref="formRef"
        :model="formState"
        :rules="formRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
      >
        <a-form-item label="数据集名称" name="datasetName">
          <a-input v-model:value="formState.datasetName" placeholder="请输入数据集名称" />
        </a-form-item>
        <a-form-item label="关联知识库" name="kbId">
          <a-select
            v-model:value="formState.kbId"
            placeholder="请选择知识库（可选）"
            allow-clear
            show-search
            :filter-option="filterKbOption"
          >
            <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">
              {{ kb.kbName }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="描述" name="description">
          <a-textarea
            v-model:value="formState.description"
            placeholder="请输入描述"
            :rows="3"
          />
        </a-form-item>
        <a-form-item label="来源方式" name="sourceType">
          <a-radio-group v-model:value="formState.sourceType">
            <a-radio value="manual">手动录入</a-radio>
            <a-radio value="import">从查询日志导入</a-radio>
          </a-radio-group>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 从日志发现候选弹窗（P0-2：日志只进候选池，不直接成为用例） -->
    <a-modal
      v-model:visible="importModalVisible"
      title="从查询日志发现候选"
      @ok="handleImportSubmit"
      @cancel="importModalVisible = false"
      :confirm-loading="importSubmitLoading"
      width="560px"
    >
      <a-form
        ref="importFormRef"
        :model="importFormState"
        :rules="importFormRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
      >
        <a-form-item label="数据集名称" name="datasetName">
          <a-input v-model:value="importFormState.datasetName" placeholder="请输入数据集名称" />
        </a-form-item>
        <a-form-item label="关联知识库" name="kbId">
          <a-select
            v-model:value="importFormState.kbId"
            placeholder="请选择知识库（可选）"
            allow-clear
            show-search
            :filter-option="filterKbOption"
          >
            <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">
              {{ kb.kbName }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="时间范围" name="dateRange">
          <a-range-picker v-model:value="importFormState.dateRange" style="width: 100%" />
        </a-form-item>
        <a-form-item label="发现数量" name="limit">
          <a-input-number v-model:value="importFormState.limit" :min="1" :max="500" style="width: 100%" placeholder="最多发现条数" />
        </a-form-item>
        <a-form-item label="描述" name="description">
          <a-textarea
            v-model:value="importFormState.description"
            placeholder="请输入描述"
            :rows="2"
          />
        </a-form-item>
      </a-form>
      <div class="import-hint">
        日志发现的结果会进入评测候选池，需人工审核填写期望答案后才能成为正式用例，不会直接作为标答。
      </div>
    </a-modal>

    <!-- 导入官方基准集弹窗（P0-1） -->
    <a-modal
      v-model:visible="goldModalVisible"
      title="导入官方基准集"
      @ok="handleGoldSubmit"
      @cancel="goldModalVisible = false"
      :confirm-loading="goldSubmitLoading"
      width="560px"
    >
      <div class="gold-import-info">
        从 eval-kit 的 <code>gold-portable.json</code> 导入 124 条语义锚点用例（系统无关，文档重切后仍有效）。
        导入后可在数据集详情查看，并以 <code>anchor</code> 模式创建任务。
      </div>
      <a-form
        ref="goldFormRef"
        :model="goldFormState"
        :rules="goldFormRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
        style="margin-top: 16px"
      >
        <a-form-item label="数据集名称" name="datasetName">
          <a-input v-model:value="goldFormState.datasetName" placeholder="如：官方基准集 v3" />
        </a-form-item>
        <a-form-item label="关联知识库" name="kbId">
          <a-select
            v-model:value="goldFormState.kbId"
            placeholder="请选择知识库（可选，用于任务默认检索）"
            allow-clear
            show-search
            :filter-option="filterKbOption"
          >
            <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">
              {{ kb.kbName }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="描述" name="description">
          <a-textarea v-model:value="goldFormState.description" placeholder="请输入描述" :rows="2" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from "vue";
import { useRouter } from "vue-router";
import { message } from "ant-design-vue";
import { getEvalDatasetList, createEvalDataset, deleteEvalDataset, importEvalFromLogs, importGoldEvalDataset } from "@/api";
import { getKbList } from "@/api";

const router = useRouter();

// 表格列定义
const columns = [
  { title: "数据集名称", dataIndex: "datasetName", key: "datasetName" },
  { title: "来源", key: "sourceType", width: 100 },
  { title: "关联知识库", key: "kbName", width: 150 },
  { title: "用例数", key: "caseCount", width: 80 },
  { title: "创建时间", dataIndex: "createdAt", key: "createdAt", width: 180 },
  { title: "操作", key: "action", width: 140, fixed: "right" },
];

// 列表数据
const list = ref([]);
const loading = ref(false);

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

// 知识库列表（用于选择器）
const kbList = ref([]);

async function loadKbList() {
  try {
    const res = await getKbList({ pageNo: 1, pageSize: 200 });
    if (res && res.data.code === "200") {
      kbList.value = (res.data.data?.list || []).filter(k => k.kbType !== "folder");
    }
  } catch {
    // ignore
  }
}

function filterKbOption(input, option) {
  return option.children?.toLowerCase?.().includes(input.toLowerCase()) ?? false;
}

// 加载列表
async function fetchList() {
  loading.value = true;
  try {
    const res = await getEvalDatasetList({
      pageNo: pagination.current,
      pageSize: pagination.pageSize,
    });
    if (res && res.data.code === "200") {
      list.value = res.data.data?.list || [];
      pagination.total = Number(res.data.data?.total) || 0;
    }
  } catch {
    // 后端未就绪时静默处理
  } finally {
    loading.value = false;
  }
}

// 表格分页变化
function onTableChange(pag) {
  pagination.current = pag.current;
  pagination.pageSize = pag.pageSize;
  fetchList();
}

// 新建弹窗
const modalVisible = ref(false);
const submitLoading = ref(false);
const formRef = ref(null);

const formState = reactive({
  datasetName: "",
  kbId: null,
  description: "",
  sourceType: "manual",
});

const formRules = {
  datasetName: [{ required: true, message: "请输入数据集名称" }],
};

function showCreateModal() {
  Object.assign(formState, {
    datasetName: "",
    kbId: null,
    description: "",
    sourceType: "manual",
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
      datasetName: formState.datasetName,
      description: formState.description,
      kbId: formState.kbId || undefined,
      sourceType: formState.sourceType,
    };
    const res = await createEvalDataset(data);
    if (res && res.data.code === "200") {
      message.success("创建成功");
      modalVisible.value = false;
      // 如果选择从日志导入，弹出导入窗口
      if (formState.sourceType === "import") {
        const datasetId = res.data.data?.id;
        if (datasetId) {
          showImportModal(datasetId);
        }
      }
      fetchList();
    }
  } catch {
    message.error("创建失败");
  } finally {
    submitLoading.value = false;
  }
}

// 导入弹窗
const importModalVisible = ref(false);
const importSubmitLoading = ref(false);
const importFormRef = ref(null);
const importTargetDatasetId = ref(null);

const importFormState = reactive({
  datasetName: "",
  kbId: null,
  dateRange: null,
  limit: 100,
  description: "",
});

const importFormRules = {
  datasetName: [{ required: true, message: "请输入数据集名称" }],
};

function showImportModal(datasetId) {
  importTargetDatasetId.value = datasetId || null;
  Object.assign(importFormState, {
    datasetName: datasetId ? "" : "",
    kbId: null,
    dateRange: null,
    limit: 100,
    description: "",
  });
  importModalVisible.value = true;
}

async function handleImportSubmit() {
  if (importTargetDatasetId.value) {
    // 从已有数据集导入
    importSubmitLoading.value = true;
    try {
      const data = {
        datasetId: importTargetDatasetId.value,
        limit: importFormState.limit,
      };
      if (importFormState.dateRange && importFormState.dateRange.length === 2) {
        data.startTime = importFormState.dateRange[0].toISOString();
        data.endTime = importFormState.dateRange[1].toISOString();
      }
      const res = await importEvalFromLogs(data);
      if (res && res.data.code === "200") {
        message.success(`已发现 ${res.data.data?.importedCount || 0} 条候选，请到候选池审核`);
        importModalVisible.value = false;
        fetchList();
        router.push("/eval/candidates");
      }
    } catch {
      message.error("导入失败");
    } finally {
      importSubmitLoading.value = false;
    }
  } else {
    // 新建数据集并导入
    try {
      await importFormRef.value.validate();
    } catch {
      return;
    }
    importSubmitLoading.value = true;
    try {
      const data = {
        datasetName: importFormState.datasetName,
        description: importFormState.description,
        kbId: importFormState.kbId || undefined,
        sourceType: "import",
        limit: importFormState.limit,
      };
      if (importFormState.dateRange && importFormState.dateRange.length === 2) {
        data.startTime = importFormState.dateRange[0].toISOString();
        data.endTime = importFormState.dateRange[1].toISOString();
      }
      const res = await importEvalFromLogs(data);
      if (res && res.data.code === "200") {
        message.success(`已发现 ${res.data.data?.importedCount || 0} 条候选，请到候选池审核`);
        importModalVisible.value = false;
        fetchList();
        router.push("/eval/candidates");
      }
    } catch {
      message.error("导入失败");
    } finally {
      importSubmitLoading.value = false;
    }
  }
}

// 官方基准集导入（P0-1）
const goldModalVisible = ref(false);
const goldSubmitLoading = ref(false);
const goldFormRef = ref(null);
const goldFormState = reactive({
  datasetName: "",
  kbId: null,
  description: "",
});
const goldFormRules = {
  datasetName: [{ required: true, message: "请输入数据集名称" }],
};

function showGoldModal() {
  Object.assign(goldFormState, { datasetName: "官方基准集 v3", kbId: null, description: "" });
  goldModalVisible.value = true;
}

async function handleGoldSubmit() {
  try {
    await goldFormRef.value.validate();
  } catch {
    return;
  }
  goldSubmitLoading.value = true;
  try {
    const res = await importGoldEvalDataset({
      datasetName: goldFormState.datasetName,
      kbId: goldFormState.kbId || undefined,
      description: goldFormState.description,
    });
    if (res && res.data.code === "200") {
      message.success(`导入成功，新增 ${res.data.data?.importedCount || 0} 条语义锚点用例`);
      goldModalVisible.value = false;
      fetchList();
    }
  } catch {
    message.error("导入失败，请确认后端已实现 import-gold 接口");
  } finally {
    goldSubmitLoading.value = false;
  }
}

// 跳转候选池
function goCandidates() {
  router.push("/eval/candidates");
}

// 删除
async function handleDelete(id) {
  try {
    await deleteEvalDataset(id);
    message.success("删除成功");
    fetchList();
  } catch {
    message.error("删除失败");
  }
}

// 跳转详情
function goDetail(id) {
  router.push(`/eval/dataset/${id}`);
}

onMounted(() => {
  loadKbList();
  fetchList();
});
</script>

<style lang="less" scoped>
.eval-dataset-page {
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

.import-hint {
  margin-top: 16px;
  padding: 10px 12px;
  background: #fff7e6;
  border: 1px solid #ffd591;
  border-radius: 4px;
  color: #ad6800;
  font-size: 13px;
  line-height: 1.6;
}

.gold-import-info {
  padding: 12px;
  background: #f6ffed;
  border: 1px solid #b7eb8f;
  border-radius: 4px;
  color: #3f6600;
  font-size: 13px;
  line-height: 1.7;

  code {
    padding: 1px 5px;
    background: #f0f0f0;
    border-radius: 3px;
    font-size: 12px;
  }
}
</style>

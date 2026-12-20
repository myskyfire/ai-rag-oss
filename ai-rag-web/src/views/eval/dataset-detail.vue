<template>
  <div class="eval-dataset-detail-page">
    <PageBackButton fallback="/eval/dataset" />
    <!-- 面包屑 -->
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/eval/dataset">评测数据集</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>{{ dataset.datasetName || '数据集详情' }}</a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 数据集基本信息 -->
    <div class="dataset-info" v-if="dataset.id">
      <a-descriptions :column="3" bordered size="small">
        <a-descriptions-item label="数据集名称">{{ dataset.datasetName }}</a-descriptions-item>
        <a-descriptions-item label="来源">
          <a-tag v-if="dataset.sourceType === 'manual'" color="blue">手动录入</a-tag>
          <a-tag v-else-if="dataset.sourceType === 'import'" color="orange">日志候选</a-tag>
          <a-tag v-else-if="dataset.sourceType === 'gold'" color="green">官方基准集</a-tag>
          <span v-else>{{ dataset.sourceType }}</span>
        </a-descriptions-item>
        <a-descriptions-item label="评测模式">
          <a-tag :color="dataset.evalMode === 'anchor' ? 'green' : 'blue'">
            {{ dataset.evalMode === 'anchor' ? '语义锚点' : '物理 ID' }}
          </a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="关联知识库">{{ dataset.kbName || '未关联' }}</a-descriptions-item>
        <a-descriptions-item label="用例数量">{{ dataset.caseCount || 0 }}</a-descriptions-item>
        <a-descriptions-item label="创建时间">{{ formatTime(dataset.createdAt) }}</a-descriptions-item>
        <a-descriptions-item label="描述">{{ dataset.description || '-' }}</a-descriptions-item>
      </a-descriptions>
    </div>

    <!-- 用例列表头部 -->
    <div class="page-header" style="margin-top: 24px">
      <h3>评测用例</h3>
      <a-space>
        <a-select
          v-model:value="catFilter"
          placeholder="全部类别"
          allow-clear
          style="width: 140px"
          @change="onCatFilterChange"
        >
          <a-select-option v-for="(meta, key) in CASE_CAT_META" :key="key" :value="key">
            {{ meta.label }}
          </a-select-option>
        </a-select>
        <a-button type="primary" @click="showAddCaseModal">+ 新增用例</a-button>
      </a-space>
    </div>

    <!-- 用例表格 -->
    <a-table
      :columns="caseColumns"
      :data-source="filteredCaseList"
      :loading="caseLoading"
      :pagination="casePagination"
      row-key="id"
      @change="onCaseTableChange"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'question'">
          <div style="max-width: 400px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap" :title="record.question">
            {{ record.question }}
          </div>
        </template>
        <template v-if="column.key === 'difficulty'">
          <a-tag v-if="record.difficulty === 'easy'" color="green">简单</a-tag>
          <a-tag v-else-if="record.difficulty === 'medium'" color="orange">中等</a-tag>
          <a-tag v-else-if="record.difficulty === 'hard'" color="red">困难</a-tag>
          <span v-else>-</span>
        </template>
        <template v-if="column.key === 'labels'">
          <a-tag v-for="label in (record.labels || [])" :key="label.id" style="margin-right: 4px">
            {{ label.labelName }}: {{ label.labelValue }}
          </a-tag>
          <span v-if="!record.labels || record.labels.length === 0" style="color: #999">-</span>
        </template>
        <template v-if="column.key === 'evalMode'">
          <a-tag :color="record.evalMode === 'anchor' ? 'green' : 'blue'" style="margin: 0">
            {{ record.evalMode === 'anchor' ? '锚点' : 'ID' }}
          </a-tag>
        </template>
        <template v-if="column.key === 'cat'">
          <a-tag v-if="caseCat(record)" :color="caseCatColor(caseCat(record))" style="margin: 0">
            {{ caseCatLabel(caseCat(record)) }}
          </a-tag>
          <span v-else style="color: #999">-</span>
        </template>
        <template v-if="column.key === 'expectedChunkIds'">
          <a-tooltip v-if="record.expectedChunkIds" :title="record.expectedChunkIds">
            <span style="color: #1677ff; cursor: pointer">{{ formatIdCount(record.expectedChunkIds) }}</span>
          </a-tooltip>
          <span v-else-if="record.evalMode === 'anchor'" style="color: #999">语义锚点</span>
          <span v-else style="color: #999">-</span>
        </template>
        <template v-if="column.key === 'anchor'">
          <a-tooltip v-if="record.anchorJson" :title="record.anchorJson">
            <span style="color: #52c41a; cursor: pointer">{{ formatAnchorBrief(record.anchorJson) }}</span>
          </a-tooltip>
          <span v-else style="color: #999">-</span>
        </template>
        <template v-if="column.key === 'createdAt'">
          {{ formatTime(record.createdAt) }}
        </template>
        <template v-if="column.key === 'action'">
          <a-button type="link" size="small" @click="showAddLabelModal(record)">添加标签</a-button>
        </template>
      </template>
    </a-table>

    <!-- 新增用例弹窗 -->
    <a-modal
      v-model:visible="caseModalVisible"
      title="新增用例"
      @ok="handleCaseSubmit"
      @cancel="caseModalVisible = false"
      :confirm-loading="caseSubmitLoading"
      width="600px"
    >
      <a-form
        ref="caseFormRef"
        :model="caseFormState"
        :rules="caseFormRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
      >
        <a-form-item label="问题" name="question">
          <a-textarea
            v-model:value="caseFormState.question"
            placeholder="请输入评测问题"
            :rows="3"
          />
        </a-form-item>
        <a-form-item label="评测模式" name="evalMode">
          <a-radio-group v-model:value="caseFormState.evalMode">
            <a-radio value="id">物理 ID</a-radio>
            <a-radio value="anchor">语义锚点</a-radio>
          </a-radio-group>
        </a-form-item>
        <template v-if="caseFormState.evalMode === 'id'">
          <a-form-item label="预期文档ID" name="expectedDocIds">
            <a-textarea
              v-model:value="caseFormState.expectedDocIds"
              placeholder="预期召回的文档 ID（JSON 数组，如 [&quot;123&quot;,&quot;456&quot;]）"
              :rows="2"
            />
          </a-form-item>
          <a-form-item label="预期分块ID" name="expectedChunkIds">
            <a-textarea
              v-model:value="caseFormState.expectedChunkIds"
              placeholder="预期召回的分块 ID（JSON 数组，如 [&quot;789&quot;,&quot;012&quot;]）"
              :rows="2"
            />
          </a-form-item>
        </template>
        <template v-else>
          <a-form-item label="期望锚点" name="anchorExpected">
            <a-textarea
              v-model:value="caseFormState.anchorExpected"
              placeholder="语义锚点 ID（JSON 数组，如 [&quot;simple-001-a1&quot;]）"
              :rows="2"
            />
          </a-form-item>
          <a-form-item label="禁用锚点" name="anchorForbidden">
            <a-textarea
              v-model:value="caseFormState.anchorForbidden"
              placeholder="不应命中的语义锚点 ID（JSON 数组，可选）"
              :rows="2"
            />
          </a-form-item>
          <a-form-item label="限定范围" name="anchorScope">
            <a-textarea
              v-model:value="caseFormState.anchorScope"
              placeholder="逻辑文档键（JSON 数组，可选，限定检索范围）"
              :rows="2"
            />
          </a-form-item>
        </template>
        <a-form-item label="预期答案" name="expectedAnswer">
          <a-textarea
            v-model:value="caseFormState.expectedAnswer"
            placeholder="预期答案（可选）"
            :rows="2"
          />
        </a-form-item>
        <a-form-item label="难度" name="difficulty">
          <a-select v-model:value="caseFormState.difficulty" placeholder="请选择难度">
            <a-select-option value="easy">简单</a-select-option>
            <a-select-option value="medium">中等</a-select-option>
            <a-select-option value="hard">困难</a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 添加标签弹窗 -->
    <a-modal
      v-model:visible="labelModalVisible"
      title="添加标签"
      @ok="handleLabelSubmit"
      @cancel="labelModalVisible = false"
      :confirm-loading="labelSubmitLoading"
      width="400px"
    >
      <a-form
        ref="labelFormRef"
        :model="labelFormState"
        :rules="labelFormRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
      >
        <a-form-item label="标签名" name="labelName">
          <a-input v-model:value="labelFormState.labelName" placeholder="如：领域、场景" />
        </a-form-item>
        <a-form-item label="标签值" name="labelValue">
          <a-input v-model:value="labelFormState.labelValue" placeholder="如：IT、运维" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from "vue";
import { useRoute } from "vue-router";
import { message } from "ant-design-vue";
import { getEvalDatasetDetail, getEvalCaseList, addEvalCase, addEvalCaseLabel } from "@/api";
import PageBackButton from "@/components/PageBackButton.vue";

const route = useRoute();
const datasetId = route.params.datasetId;

// 数据集信息
const dataset = ref({});

// 用例表格列
const caseColumns = [
  { title: "问题", dataIndex: "question", key: "question" },
  { title: "模式", key: "evalMode", width: 70 },
  { title: "类别", key: "cat", width: 90 },
  { title: "难度", key: "difficulty", width: 80 },
  { title: "标签", key: "labels", width: 160 },
  { title: "语义锚点", key: "anchor", width: 120 },
  { title: "预期分块", key: "expectedChunkIds", width: 100 },
  { title: "创建时间", dataIndex: "createdAt", key: "createdAt", width: 170 },
  { title: "操作", key: "action", width: 100, fixed: "right" },
];

const caseList = ref([]);
const caseLoading = ref(false);

const casePagination = reactive({
  current: 1,
  pageSize: 10,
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

function formatIdCount(raw) {
  if (!raw) return "-";
  try {
    const arr = typeof raw === "string" ? JSON.parse(raw) : raw;
    return `${arr.length} 条`;
  } catch {
    return "-";
  }
}

function formatAnchorBrief(raw) {
  if (!raw) return "-";
  try {
    const obj = typeof raw === "string" ? JSON.parse(raw) : raw;
    const exp = Array.isArray(obj.expected) ? obj.expected.length : 0;
    const forb = Array.isArray(obj.forbidden) ? obj.forbidden.length : 0;
    const scope = Array.isArray(obj.scope) ? obj.scope.length : 0;
    return `命中 ${exp} / 禁 ${forb} / 域 ${scope}`;
  } catch {
    return "-";
  }
}

// 从 anchorJson 解析类别（cat），gold 集用真实分类代替无信息量的统一难度
function caseCat(record) {
  if (!record.anchorJson) return null;
  try {
    const obj = typeof record.anchorJson === "string" ? JSON.parse(record.anchorJson) : record.anchorJson;
    return obj.cat || null;
  } catch {
    return null;
  }
}

const CASE_CAT_META = {
  simple: { label: "简单事实", color: "blue" },
  multihop: { label: "多跳", color: "purple" },
  negation: { label: "否定", color: "red" },
  code: { label: "代码", color: "geekblue" },
  scope: { label: "范围", color: "orange" },
  table: { label: "表格", color: "cyan" },
};

function caseCatLabel(cat) {
  return CASE_CAT_META[cat]?.label || cat;
}

function caseCatColor(cat) {
  return CASE_CAT_META[cat]?.color || "default";
}

// 类别筛选（前端本地过滤，后端返回全量用例）
const catFilter = ref(undefined);
const filteredCaseList = computed(() => {
  if (!catFilter.value) return caseList.value;
  return caseList.value.filter((r) => caseCat(r) === catFilter.value);
});
function onCatFilterChange() {
  casePagination.current = 1;
  casePagination.total = filteredCaseList.value.length;
}

// 加载数据集详情
async function loadDataset() {
  try {
    const res = await getEvalDatasetDetail(datasetId);
    if (res && res.data.code === "200") {
      dataset.value = res.data.data || {};
    }
  } catch {
    // ignore
  }
}

// 加载用例列表
async function fetchCaseList() {
  caseLoading.value = true;
  try {
    const res = await getEvalCaseList(datasetId, {
      pageNo: casePagination.current,
      pageSize: casePagination.pageSize,
    });
    if (res && res.data.code === "200") {
      // 后端 listCases 返回裸数组 ApiResponse<List<EvalCaseVO>>，无 list/total 分页包装。
      // 这里同时兼容两种结构：裸数组（当前）与分页对象（未来后端若改造）。
      const data = res.data.data;
      const list = Array.isArray(data) ? data : (data?.list || []);
      caseList.value = list;
      // 前端分页 + 本地类别筛选：total 取过滤后的条数
      casePagination.total = filteredCaseList.value.length;
    }
  } catch {
    // ignore
  } finally {
    caseLoading.value = false;
  }
}

function onCaseTableChange(pag) {
  casePagination.current = pag.current;
  casePagination.pageSize = pag.pageSize;
  fetchCaseList();
}

// 新增用例
const caseModalVisible = ref(false);
const caseSubmitLoading = ref(false);
const caseFormRef = ref(null);

const caseFormState = reactive({
  question: "",
  evalMode: "id",
  expectedDocIds: "",
  expectedChunkIds: "",
  anchorExpected: "",
  anchorForbidden: "",
  anchorScope: "",
  expectedAnswer: "",
  difficulty: "medium",
});

const caseFormRules = {
  question: [{ required: true, message: "请输入问题" }],
};

function showAddCaseModal() {
  const isAnchor = dataset.value.evalMode === "anchor";
  Object.assign(caseFormState, {
    question: "",
    evalMode: isAnchor ? "anchor" : "id",
    expectedDocIds: "",
    expectedChunkIds: "",
    anchorExpected: "",
    anchorForbidden: "",
    anchorScope: "",
    expectedAnswer: "",
    difficulty: "medium",
  });
  caseModalVisible.value = true;
}

async function handleCaseSubmit() {
  try {
    await caseFormRef.value.validate();
  } catch {
    return;
  }
  caseSubmitLoading.value = true;
  try {
    const data = {
      question: caseFormState.question,
      evalMode: caseFormState.evalMode,
      expectedAnswer: caseFormState.expectedAnswer || undefined,
      difficulty: caseFormState.difficulty,
    };
    if (caseFormState.evalMode === "anchor") {
      // anchor 模式：把三段 JSON 合成 anchorJson 提交（后端需支持该字段）
      let anchorJson;
      try {
        anchorJson = JSON.stringify({
          expected: caseFormState.anchorExpected ? JSON.parse(caseFormState.anchorExpected) : [],
          forbidden: caseFormState.anchorForbidden ? JSON.parse(caseFormState.anchorForbidden) : [],
          scope: caseFormState.anchorScope ? JSON.parse(caseFormState.anchorScope) : [],
        });
      } catch {
        message.error("锚点字段不是合法 JSON 数组");
        return;
      }
      data.anchorJson = anchorJson;
    } else {
      data.expectedDocIds = caseFormState.expectedDocIds || undefined;
      data.expectedChunkIds = caseFormState.expectedChunkIds || undefined;
    }
    const res = await addEvalCase(datasetId, data);
    if (res && res.data.code === "200") {
      message.success("新增用例成功");
      caseModalVisible.value = false;
      fetchCaseList();
    }
  } catch {
    message.error("新增用例失败");
  } finally {
    caseSubmitLoading.value = false;
  }
}

// 添加标签
const labelModalVisible = ref(false);
const labelSubmitLoading = ref(false);
const labelFormRef = ref(null);
const currentLabelCaseId = ref(null);

const labelFormState = reactive({
  labelName: "",
  labelValue: "",
});

const labelFormRules = {
  labelName: [{ required: true, message: "请输入标签名" }],
  labelValue: [{ required: true, message: "请输入标签值" }],
};

function showAddLabelModal(record) {
  currentLabelCaseId.value = record.id;
  Object.assign(labelFormState, {
    labelName: "",
    labelValue: "",
  });
  labelModalVisible.value = true;
}

async function handleLabelSubmit() {
  try {
    await labelFormRef.value.validate();
  } catch {
    return;
  }
  labelSubmitLoading.value = true;
  try {
    const res = await addEvalCaseLabel(currentLabelCaseId.value, {
      labelName: labelFormState.labelName,
      labelValue: labelFormState.labelValue,
    });
    if (res && res.data.code === "200") {
      message.success("标签添加成功");
      labelModalVisible.value = false;
      fetchCaseList();
    }
  } catch {
    message.error("添加标签失败");
  } finally {
    labelSubmitLoading.value = false;
  }
}

onMounted(() => {
  loadDataset();
  fetchCaseList();
});
</script>

<style lang="less" scoped>
.eval-dataset-detail-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.dataset-info {
  margin-bottom: 8px;
}

.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;

  h3 {
    margin: 0;
    font-size: 16px;
  }
}
</style>

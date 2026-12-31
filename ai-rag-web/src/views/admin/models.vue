<template>
  <div class="models-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>系统设置</a-breadcrumb-item>
      <a-breadcrumb-item>模型配置</a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 来自文档导入页的跳转：醒目提示并高亮缺失项 -->
    <a-alert
      v-if="missingGuideTypes.length > 0"
      type="warning"
      show-icon
      banner
      style="margin-bottom: 16px"
    >
      <template #message>
        文档导入需要以下模型配置，当前尚未就绪：{{ missingGuideLabels }}
      </template>
      <template #description>
        <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-top: 6px">
          <a-tag v-for="t in missingGuideTypes" :key="t" color="red">{{ typeLabelMap[t] || t }}</a-tag>
          <span>请新增对应类型模型并填写 API Key；已创建的模型请确认「已启用」并配置密钥。</span>
          <a-button size="small" type="primary" @click="openCreateForType(missingGuideTypes[0])">立即新增</a-button>
          <a-button v-if="backQuery.from" size="small" @click="goBackSource">返回继续导入</a-button>
        </div>
      </template>
    </a-alert>

    <a-card title="模型管理" :bordered="false">
      <template #title>
        <span>模型管理</span>
        <span style="font-size: 12px; font-weight: 400; color: #8c8c8c; margin-left: 10px">
          团队自带模型与平台试用模型分开计费，平台试用池可在「试用模型池」统一维护
        </span>
      </template>
      <template #extra>
        <a-button type="primary" @click="openCreate">
          <template #icon>+</template>
          新增模型
        </a-button>
      </template>

      <!-- 筛选栏 -->
      <a-row :gutter="16" style="margin-bottom: 16px">
        <a-col :span="6">
          <a-select v-model:value="filterType" placeholder="按类型筛选" allow-clear @change="loadModels">
            <a-select-option value="">全部类型</a-select-option>
            <a-select-option value="embedding">Embedding <span v-if="isMissingGuideType('embedding')" style="color:#cf1322">· 待配置</span></a-select-option>
            <a-select-option value="reranker">Reranker</a-select-option>
            <a-select-option value="llm">LLM <span v-if="isMissingGuideType('llm')" style="color:#cf1322">· 待配置</span></a-select-option>
            <a-select-option value="file_processing">文件处理</a-select-option>
            <a-select-option value="multimodal">多模态</a-select-option>
            <a-select-option value="multimodal_embedding">多模态 Embedding</a-select-option>
            <a-select-option value="asr">ASR 语音转写</a-select-option>
          </a-select>
        </a-col>
        <a-col :span="6">
          <a-select v-model:value="filterEnabled" placeholder="按状态筛选" allow-clear @change="loadModels">
            <a-select-option value="">全部状态</a-select-option>
            <a-select-option :value="1">已启用</a-select-option>
            <a-select-option :value="0">已禁用</a-select-option>
          </a-select>
        </a-col>
        <a-col :span="6">
          <a-select v-model:value="filterSource" placeholder="按来源筛选" allow-clear @change="loadModels">
            <a-select-option value="">全部来源</a-select-option>
            <a-select-option value="team">团队自带</a-select-option>
            <a-select-option value="trial">平台试用</a-select-option>
          </a-select>
        </a-col>
      </a-row>

      <a-table
        :columns="columns"
        :data-source="models"
        :pagination="pagination"
        :loading="loading"
        row-key="id"
        size="small"
        @change="onPageChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'source'">
            <a-tag :color="record.source === 'trial' ? 'purple' : 'blue'">
              {{ record.source === 'trial' ? '平台试用' : '团队自带' }}
            </a-tag>
          </template>
          <template v-if="column.key === 'modelType'">
            <a-tag :color="typeColorMap[record.modelType]">
              {{ typeLabelMap[record.modelType] || record.modelType }}
            </a-tag>
          </template>
          <template v-if="column.key === 'isEnabled'">
            <a-tag :color="record.isEnabled ? 'green' : 'default'">
              {{ record.isEnabled ? '已启用' : '已禁用' }}
            </a-tag>
          </template>
          <template v-if="column.key === 'isDefault'">
            <a-tag v-if="record.isDefault" color="blue">默认</a-tag>
            <span v-else style="color: #ccc">—</span>
          </template>
          <template v-if="column.key === 'provider'">
            {{ record.provider || '—' }}
          </template>
          <template v-if="column.key === 'apiUrl'">
            <span v-if="record.apiUrl" style="font-size: 12px; color: #666">{{ record.apiUrl }}</span>
            <span v-else style="color: #ccc">—</span>
          </template>
          <template v-if="column.key === 'apiKeyConfigured'">
            <a-tooltip v-if="record.apiKeyConfigured" :title="record.apiKeyMasked || '已配置密钥'">
              <a-tag color="green">已配置</a-tag>
            </a-tooltip>
            <a-tag v-else color="default">未配置</a-tag>
          </template>
          <template v-if="column.key === 'action'">
            <a-space size="small">
              <a-button type="link" size="small" @click="openEdit(record)">编辑</a-button>
              <a-button
                v-if="!record.isDefault && record.isEnabled"
                type="link"
                size="small"
                @click="handleSetDefault(record)"
              >设为默认</a-button>
              <a-button
                v-if="record.isDefault && record.isEnabled"
                type="link"
                size="small"
                @click="handleCancelDefault(record)"
              >取消默认</a-button>
              <a-popconfirm
                v-if="record.isEnabled"
                title="确定要禁用该模型吗？"
                ok-text="确定"
                cancel-text="取消"
                @confirm="handleDelete(record.id)"
              >
                <a-button type="link" size="small" danger>禁用</a-button>
              </a-popconfirm>
              <a-button
                type="link"
                size="small"
                :loading="testingId === record.id"
                @click="handleTestConnection(record)"
              >测试连接</a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 新增/编辑弹窗 -->
    <a-modal
      v-model:visible="modalVisible"
      :title="isEdit ? '编辑模型' : '新增模型'"
      :confirm-loading="saveLoading"
      @ok="handleSave"
      @cancel="closeModal"
      ok-text="保存"
      cancel-text="取消"
      width="640px"
    >
      <a-form
        :model="form"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
        :rules="formRules"
        ref="formRef"
      >
        <!-- 从服务自动拉取模型 -->
        <a-card
          v-if="!isEdit"
          size="small"
          title="从服务拉取模型（推荐）"
          style="margin-bottom: 20px; background: #fafafa"
          :bordered="true"
        >
          <div style="color: #888; font-size: 12px; margin-bottom: 12px">
            填写 Base URL 与 API Key 拉取可用模型，选择后自动填充下方字段（含密钥），无需手动输入编码与维度。
          </div>
          <a-form-item label="Base URL" :label-col="{ span: 5 }" :wrapper-col="{ span: 19 }">
            <a-input
              v-model:value="discover.apiUrl"
              placeholder="如 https://dashscope.aliyuncs.com/compatible-mode/v1"
              allow-clear
            />
          </a-form-item>
          <a-form-item label="API Key" :label-col="{ span: 5 }" :wrapper-col="{ span: 19 }">
            <a-input-password
              v-model:value="discover.apiKey"
              placeholder="用于拉取列表；选中模型后自动带入下方密钥字段"
              autocomplete="new-password"
              allow-clear
            />
          </a-form-item>
          <a-form-item label="模型类型" :label-col="{ span: 5 }" :wrapper-col="{ span: 19 }">
            <a-select
              v-model:value="discover.modelType"
              placeholder="按类型过滤（可选）"
              allow-clear
              style="width: 100%"
            >
              <a-select-option value="">全部类型</a-select-option>
              <a-select-option value="embedding">Embedding</a-select-option>
              <a-select-option value="reranker">Reranker</a-select-option>
              <a-select-option value="llm">LLM</a-select-option>
              <a-select-option value="multimodal">多模态</a-select-option>
              <a-select-option value="multimodal_embedding">多模态 Embedding</a-select-option>
              <a-select-option value="file_processing">文件处理</a-select-option>
              <a-select-option value="asr">ASR 语音转写</a-select-option>
            </a-select>
          </a-form-item>
          <a-row :gutter="8" style="margin-bottom: 4px">
            <a-col :span="16">
              <a-button
                type="primary"
                block
                :loading="discoverLoading"
                :disabled="!discover.apiUrl || !discover.apiKey"
                @click="handleDiscover"
              >拉取模型列表</a-button>
            </a-col>
            <a-col :span="8">
              <a-button block @click="resetDiscover">清空</a-button>
            </a-col>
          </a-row>
          <a-form-item
            v-if="discover.models.length > 0"
            label="选择模型"
            :label-col="{ span: 5 }"
            :wrapper-col="{ span: 19 }"
          >
            <a-select
              v-model:value="discover.selected"
              placeholder="请选择一个模型"
              show-search
              :filter-option="filterModelOption"
              style="width: 100%"
              @change="onModelSelected"
            >
              <a-select-option
                v-for="m in discover.models"
                :key="m.modelId"
                :value="m.modelId"
              >
                {{ m.modelId }}
                <span style="color: #999"> · {{ typeLabelMap[m.suggestedType] || m.suggestedType }}</span>
              </a-select-option>
            </a-select>
            <div style="color: #999; font-size: 12px; margin-top: 4px">
              共 {{ discover.models.length }} 个模型，选择后自动填入下方字段（仍可修改）
            </div>
          </a-form-item>
        </a-card>

        <a-form-item label="模型编码" name="modelCode">
          <a-input
            v-model:value="form.modelCode"
            placeholder="唯一标识，如 gpt-4o"
            :disabled="isEdit"
          />
        </a-form-item>
        <a-form-item label="模型名称" name="modelName">
          <a-input v-model:value="form.modelName" placeholder="显示名称，如 GPT-4o" />
        </a-form-item>
        <a-form-item label="模型类型" name="modelType">
          <a-select v-model:value="form.modelType" placeholder="请选择模型类型" :disabled="isEdit">
            <a-select-option value="embedding">Embedding（向量化）</a-select-option>
            <a-select-option value="reranker">Reranker（重排）</a-select-option>
            <a-select-option value="llm">LLM（大语言模型）</a-select-option>
            <a-select-option value="file_processing">文件处理</a-select-option>
            <a-select-option value="multimodal">多模态</a-select-option>
            <a-select-option value="multimodal_embedding">多模态 Embedding</a-select-option>
            <a-select-option value="asr">ASR 语音转写</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="供应商" name="provider">
          <a-input v-model:value="form.provider" placeholder="如 OpenAI / 阿里云 / 本地部署" />
        </a-form-item>
        <a-form-item label="API 地址" name="apiUrl">
          <a-input v-model:value="form.apiUrl" placeholder="如 https://api.openai.com/v1" />
        </a-form-item>
        <a-form-item label="API Key" name="apiKeyRef">
          <a-input-password
            v-model:value="form.apiKeyRef"
            :placeholder="isEdit ? '留空表示不更换；如需更换请输入新的密钥' : '输入明文密钥，保存后加密存储'"
            autocomplete="new-password"
          />
          <div v-if="isEdit && form.apiKeyConfigured" style="color: #999; font-size: 12px; margin-top: 2px">
            当前状态：<a-tag color="green" style="margin: 0">已配置</a-tag>
            <span style="font-family: monospace">{{ form.apiKeyMasked }}</span>
            （出于安全不回显，留空即保持不变）
          </div>
          <div v-else-if="!isEdit" style="color: #999; font-size: 12px; margin-top: 2px">
            密钥加密存储，保存后不再回显，仅支持更换
          </div>
        </a-form-item>
        <a-form-item label="可用性测试">
          <a-button
            :loading="testingDraft"
            :disabled="!form.modelType || !form.modelCode || !form.apiUrl"
            @click="handleTestDraft"
          >测试模型是否可用</a-button>
          <div style="color: #999; font-size: 12px; margin-top: 4px">
            使用上方填写的地址、编码与密钥发起一次真实调用；密钥仅本次使用，不落库。测试失败不影响保存。
          </div>
          <div v-if="draftTestResult" style="margin-top: 6px; font-size: 12px"
               :style="{ color: draftTestResult.success ? '#389e0d' : '#cf1322' }">
            {{ draftTestResult.success ? '✓' : '✗' }} {{ draftTestResult.message }}
            <span v-if="draftTestResult.success && draftTestResult.dimensionReturned">，实际返回向量维度: {{ draftTestResult.dimensionReturned }}</span>
            <div v-if="draftTestResult.success && draftTestResult.dimensionMismatch" style="color: #fa8c16; margin-top: 2px">
              ⚠ 实际返回维度 {{ draftTestResult.dimensionReturned }} 与配置的期望维度 {{ draftTestResult.dimensionExpected }} 不一致，请核对模型或修改「向量维度」，否则知识库检索将维度不匹配
            </div>
          </div>
        </a-form-item>
        <a-form-item v-if="form.modelType === 'embedding' || form.modelType === 'multimodal_embedding'" label="向量维度" name="defaultDimension">
          <a-input-number v-model:value="form.defaultDimension" :min="1" :max="8192" placeholder="如 1536" style="width: 100%" />
          <div style="color: #999; font-size: 12px; margin-top: 2px">
            必填。以该模型实际输出向量维度为准；知识库配置会以此维度为准自动同步，切换模型后提示重建索引
          </div>
        </a-form-item>
        <a-form-item v-if="form.modelType === 'llm'" label="Max Tokens" name="maxTokens">
          <a-input-number v-model:value="form.maxTokens" :min="1" :max="262144" placeholder="如 4096" style="width: 100%" />
        </a-form-item>
        <a-form-item label="排序序号" name="sortOrder">
          <a-input-number v-model:value="form.sortOrder" :min="0" :max="9999" placeholder="越小越靠前" style="width: 100%" />
        </a-form-item>
        <a-form-item label="描述" name="description">
          <a-textarea v-model:value="form.description" placeholder="模型说明（可选）" :rows="2" />
        </a-form-item>
        <a-form-item label="扩展配置" name="extConfig">
          <a-textarea v-model:value="form.extConfig" placeholder='JSON 格式，如 {"temperature": 0.7}；主备切换 {"fallbackModelCode": "备用模型编码"}；每模型限流 {"maxConcurrency": 4, "qps": 10}（0 或不填为不限）' :rows="3" />
          <div style="color: #999; font-size: 12px; margin-top: 2px">
            可选 JSON，用于传递 provider 特有的额外参数
          </div>
        </a-form-item>
        <a-form-item v-if="isEdit" label="启用状态" name="isEnabled">
          <a-switch v-model:checked="form.isEnabled" checked-children="启用" un-checked-children="禁用" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { message } from "ant-design-vue";
import { getModelList, getModelDetail, createModel, updateModel, deleteModel, setModelDefault, cancelModelDefault, testModelConnection, testModelConnectionDraft, discoverModels } from "@/api";

const route = useRoute();
const router = useRouter();

/** 从导入页跳转携带的缺失模型类型（逗号分隔），用于高亮引导 */
const missingGuideTypes = computed(() => {
  const raw = route.query.missing;
  if (!raw || typeof raw !== "string") return [];
  return raw.split(",").map((s) => s.trim()).filter(Boolean);
});
const missingGuideLabels = computed(() =>
  missingGuideTypes.value.map((t) => typeLabelMap[t] || t).join("、")
);
const backQuery = computed(() => ({
  from: route.query.from || "",
  kbId: route.query.kbId || "",
}));
function isMissingGuideType(type) {
  return missingGuideTypes.value.includes(type);
}
function openCreateForType(type) {
  openCreate();
  if (type) form.modelType = type;
}
function goBackSource() {
  const kbId = backQuery.value.kbId;
  const from = backQuery.value.from;
  if ((from === "import" || from === "items") && kbId) {
    router.push(`/kb/${kbId}/items`);
  } else {
    router.push("/kb/list");
  }
}

const loading = ref(false);
const saveLoading = ref(false);
const testingId = ref(null);
const testingDraft = ref(false);
const draftTestResult = ref(null);
const modalVisible = ref(false);
const isEdit = ref(false);
const formRef = ref(null);

const filterType = ref("");
const filterEnabled = ref(null);
const filterSource = ref("team");

const models = ref([]);
const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

const typeLabelMap = {
  embedding: "Embedding",
  reranker: "Reranker",
  llm: "LLM",
  file_processing: "文件处理",
  multimodal: "多模态",
  multimodal_embedding: "多模态 Embedding",
  asr: "ASR 语音转写",
};

const typeColorMap = {
  embedding: "blue",
  reranker: "purple",
  llm: "green",
  file_processing: "orange",
  multimodal: "cyan",
  multimodal_embedding: "geekblue",
  asr: "magenta",
};

const columns = [
  { title: "来源", key: "source", dataIndex: "source", width: 90 },
  { title: "模型编码", key: "modelCode", dataIndex: "modelCode", width: 120 },
  { title: "模型名称", key: "modelName", dataIndex: "modelName", width: 120 },
  { title: "类型", key: "modelType", dataIndex: "modelType", width: 100 },
  { title: "供应商", key: "provider", dataIndex: "provider", width: 100 },
  { title: "API 地址", key: "apiUrl", dataIndex: "apiUrl", ellipsis: true },
  { title: "密钥", key: "apiKeyConfigured", dataIndex: "apiKeyConfigured", width: 90 },
  { title: "维度", key: "defaultDimension", dataIndex: "defaultDimension", width: 70 },
  { title: "状态", key: "isEnabled", dataIndex: "isEnabled", width: 80 },
  { title: "默认", key: "isDefault", dataIndex: "isDefault", width: 70 },
  { title: "操作", key: "action", width: 220, fixed: "right" },
];

const defaultForm = () => ({
  modelCode: "",
  modelName: "",
  modelType: undefined,
  provider: "",
  apiUrl: "",
  apiKeyRef: "",
  apiKeyConfigured: false,
  apiKeyMasked: "",
  defaultDimension: null,
  maxTokens: null,
  sortOrder: 0,
  description: "",
  extConfig: "",
  isEnabled: true,
});

const form = reactive(defaultForm());

// 从服务拉取模型的状态
const discoverLoading = ref(false);
const discover = reactive({
  apiUrl: "",
  apiKey: "",
  modelType: undefined,
  models: [],
  selected: undefined,
});

const formRules = {
  modelCode: [{ required: true, message: "请输入模型编码" }],
  modelName: [{ required: true, message: "请输入模型名称" }],
  modelType: [{ required: true, message: "请选择模型类型" }],
  defaultDimension: [
    {
      validator: (_rule, value) => {
        const isEmbedding = form.modelType === "embedding" || form.modelType === "multimodal_embedding";
        if (!isEmbedding) return Promise.resolve();
        if (value === undefined || value === null || value === "") {
          return Promise.reject(new Error("请输入向量维度（1~8192）"));
        }
        const dim = Number(value);
        if (!Number.isInteger(dim) || dim < 1 || dim > 8192) {
          return Promise.reject(new Error("向量维度需为 1~8192 的整数"));
        }
        return Promise.resolve();
      },
      trigger: ["change", "blur"],
    },
  ],
};

async function loadModels(p) {
  loading.value = true;
  try {
    const params = {
      pageNo: pagination.current,
      pageSize: pagination.pageSize,
    };
    if (filterType.value) params.modelType = filterType.value;
    if (filterEnabled.value !== null && filterEnabled.value !== "") params.isEnabled = filterEnabled.value;
    if (filterSource.value) params.source = filterSource.value;

    const res = await getModelList(params);
    if (res.data.code === "200" && res.data.data) {
      const data = res.data.data;
      // 兼容分页/非分页返回
      if (data.records) {
        models.value = data.records;
        pagination.total = data.total || 0;
      } else {
        models.value = Array.isArray(data) ? data : [];
        pagination.total = models.value.length;
      }
    }
  } catch {
    message.error("加载模型列表失败");
  } finally {
    loading.value = false;
  }
}

function onPageChange(pag) {
  pagination.current = pag.current;
  pagination.pageSize = pag.pageSize;
  loadModels();
}

function resetDiscover() {
  discover.apiUrl = "";
  discover.apiKey = "";
  discover.modelType = undefined;
  discover.models = [];
  discover.selected = undefined;
}

function filterModelOption(input, option) {
  const text = option.children?.[0]?.children || option.key || "";
  return String(text).toLowerCase().includes(input.toLowerCase());
}

async function handleDiscover() {
  if (!discover.apiUrl || !discover.apiKey) {
    message.warning("请先填写 Base URL 和 API Key");
    return;
  }
  discoverLoading.value = true;
  try {
    const res = await discoverModels({
      apiUrl: discover.apiUrl.trim(),
      apiKey: discover.apiKey,
      modelType: discover.modelType || null,
    });
    const d = res.data?.data;
    if (res.data?.code === "200" && d?.success) {
      discover.models = d.models || [];
      discover.selected = undefined;
      message.success(`拉取到 ${discover.models.length} 个模型`);
    } else {
      message.error(d?.message || "拉取模型列表失败");
    }
  } catch {
    message.error("拉取模型列表失败，请检查地址和密钥");
  } finally {
    discoverLoading.value = false;
  }
}

function onModelSelected(modelId) {
  const m = discover.models.find((x) => x.modelId === modelId);
  if (!m) return;
  // 自动填充表单字段
  form.modelCode = m.modelId;
  form.modelName = m.modelId;
  form.modelType = m.suggestedType || "llm";
  form.apiUrl = discover.apiUrl.trim();
  // 将拉取用的明文 key 带入，保存时由后端加密存储（不在前端留存）
  if (discover.apiKey) {
    form.apiKeyRef = discover.apiKey;
  }
  // Embedding 常见维度预填，用户可修改
  if ((m.suggestedType === "embedding" || m.suggestedType === "multimodal_embedding") && !form.defaultDimension) {
    form.defaultDimension = 1024;
  }
}

function openCreate() {
  isEdit.value = false;
  Object.assign(form, defaultForm());
  draftTestResult.value = null;
  resetDiscover();
  modalVisible.value = true;
}

async function openEdit(record) {
  isEdit.value = true;
  draftTestResult.value = null;
  form._editId = record.id;
  try {
    const res = await getModelDetail(record.id);
    if (res.data.code === "200" && res.data.data) {
      const m = res.data.data;
      form.modelCode = m.modelCode || "";
      form.modelName = m.modelName || "";
      form.modelType = m.modelType;
      form.provider = m.provider || "";
      form.apiUrl = m.apiUrl || "";
      // 密钥不回显：输入框始终留空，仅展示脱敏串与配置状态
      form.apiKeyRef = "";
      form.apiKeyConfigured = !!m.apiKeyConfigured;
      form.apiKeyMasked = m.apiKeyMasked || "";
      form.defaultDimension = m.defaultDimension;
      form.maxTokens = m.maxTokens;
      form.sortOrder = m.sortOrder || 0;
      form.description = m.description || "";
      form.extConfig = m.extConfig ? (typeof m.extConfig === "string" ? m.extConfig : JSON.stringify(m.extConfig, null, 2)) : "";
      form.isEnabled = m.isEnabled !== 0;
    }
  } catch {
    message.error("获取模型详情失败");
    return;
  }
  modalVisible.value = true;
}

function closeModal() {
  modalVisible.value = false;
  formRef.value?.resetFields();
  draftTestResult.value = null;
  resetDiscover();
}

async function handleSave() {
  try {
    await formRef.value?.validate();
  } catch {
    return;
  }

  saveLoading.value = true;
  try {
    const payload = {
      modelCode: form.modelCode,
      modelName: form.modelName,
      modelType: form.modelType,
      provider: form.provider || null,
      apiUrl: form.apiUrl || null,
      defaultDimension: form.defaultDimension,
      maxTokens: form.maxTokens,
      sortOrder: form.sortOrder,
      description: form.description || null,
    };
    // 只有填入新密钥才提交；编辑态留空即"不更换"，完全不带该字段
    if (form.apiKeyRef && form.apiKeyRef.trim()) {
      payload.apiKeyRef = form.apiKeyRef.trim();
    }
    // extConfig: 尝试解析 JSON
    if (form.extConfig && form.extConfig.trim()) {
      try {
        payload.extConfig = JSON.parse(form.extConfig);
      } catch {
        message.warning("扩展配置 JSON 格式无效，将忽略");
        payload.extConfig = null;
      }
    }

    if (isEdit.value) {
      payload.isEnabled = form.isEnabled ? 1 : 0;
      // get the id from the current editing record
      const res = await updateModel(form._editId, payload);
      if (res.data.code === "200") {
        message.success("模型更新成功");
      }
    } else {
      const res = await createModel(payload);
      if (res.data.code === "200") {
        message.success("模型创建成功");
      }
    }
    closeModal();
    loadModels();
  } catch {
    message.error(isEdit.value ? "更新失败" : "创建失败");
  } finally {
    saveLoading.value = false;
  }
}

async function handleDelete(id) {
  try {
    const res = await deleteModel(id);
    if (res.data.code === "200") {
      message.success("模型已禁用");
      loadModels();
    }
  } catch {
    message.error("禁用失败");
  }
}

async function handleSetDefault(record) {
  try {
    const res = await setModelDefault(record.id);
    if (res.data.code === "200") {
      message.success(`已将 ${record.modelName} 设为默认 ${typeLabelMap[record.modelType] || record.modelType} 模型`);
      loadModels();
    }
  } catch {
    message.error("设置默认失败");
  }
}

async function handleCancelDefault(record) {
  try {
    const res = await cancelModelDefault(record.id);
    if (res.data.code === "200") {
      message.success(`已取消 ${record.modelName} 的默认 ${typeLabelMap[record.modelType] || record.modelType} 模型`);
      loadModels();
    }
  } catch {
    message.error("取消默认失败");
  }
}

async function handleTestDraft() {
  if (!form.modelType || !form.modelCode || !form.apiUrl) {
    message.warning("请先填写模型类型、编码与 API 地址");
    return;
  }
  if (!form.apiKeyRef || !form.apiKeyRef.trim()) {
    message.warning(isEdit.value
      ? "测试需要密钥；出于安全旧密钥不回显，请重新输入 API Key 后再测试"
      : "请先填写 API Key 再测试");
    return;
  }
  testingDraft.value = true;
  draftTestResult.value = null;
  try {
    const res = await testModelConnectionDraft({
      modelType: form.modelType,
      modelCode: form.modelCode,
      apiUrl: form.apiUrl.trim(),
      apiKey: form.apiKeyRef.trim(),
      maxTokens: form.maxTokens,
      defaultDimension: form.defaultDimension,
    });
    const d = res.data?.data;
    if (res.data?.code === "200" && d) {
      draftTestResult.value = d;
      if (d.success) {
        let msg = `连接成功，耗时 ${d.latencyMs}ms`;
        if (d.dimensionReturned) msg += `，实际返回向量维度: ${d.dimensionReturned}`;
        if (d.dimensionMismatch) {
          msg += `（警告：与配置的期望维度 ${d.dimensionExpected} 不一致）`;
          message.warning(msg);
        } else {
          message.success(msg);
        }
      } else {
        message.error(`连接失败: ${d.message}`);
      }
    } else {
      const msg = d?.message || "测试失败";
      draftTestResult.value = { success: false, message: msg };
      message.error(msg);
    }
  } catch {
    const msg = "测试失败，请检查地址与密钥";
    draftTestResult.value = { success: false, message: msg };
    message.error(msg);
  } finally {
    testingDraft.value = false;
  }
}

async function handleTestConnection(record) {
  testingId.value = record.id;
  try {
    const res = await testModelConnection(record.id);
    if (res.data.code === "200" && res.data.data) {
      const d = res.data.data;
      if (d.success) {
        let msg = `连接成功，耗时 ${d.latencyMs}ms`;
        if (d.dimensionReturned) msg += `，实际返回向量维度: ${d.dimensionReturned}`;
        if (d.dimensionMismatch) {
          msg += `（警告：与配置的期望维度 ${d.dimensionExpected} 不一致）`;
          message.warning(msg);
        } else {
          message.success(msg);
        }
      } else {
        message.error(`连接失败: ${d.message}`);
      }
    }
  } catch {
    message.error("连接测试失败");
  } finally {
    testingId.value = null;
  }
}

onMounted(() => {
  // 从导入页跳转而来时，自动筛选到首个缺失类型，便于定位与补齐
  if (missingGuideTypes.value.length > 0) {
    filterType.value = missingGuideTypes.value[0];
  }
  loadModels();
});
</script>

<style lang="less" scoped>
.models-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}
</style>

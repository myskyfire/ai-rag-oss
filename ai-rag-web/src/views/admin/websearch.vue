<template>
  <div class="websearch-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>系统管理</a-breadcrumb-item>
      <a-breadcrumb-item>联网搜索</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <h2>联网搜索配置</h2>
      <a-button type="primary" @click="handleCreate">+ 新增搜索引擎</a-button>
    </div>

    <a-alert
      type="info"
      show-icon
      style="margin-bottom: 16px"
      message="Chatbot 遇到知识库之外的实时问题时会自动调用联网搜索。可配置多个引擎并设默认；API Key 加密存储，不会回显。"
    />

    <a-spin :spinning="loading">
      <a-table :columns="columns" :data-source="providers" :pagination="false" row-key="providerId" size="middle">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'type'">
            <a-tag color="blue">{{ typeName(record.providerType) }}</a-tag>
          </template>
          <template v-if="column.key === 'key'">
            <a-tag :color="record.apiKeyConfigured ? 'green' : 'default'">
              {{ record.apiKeyConfigured ? "已配置" : (typeRequiresKey(record.providerType) ? "未配置" : "免Key") }}
            </a-tag>
          </template>
          <template v-if="column.key === 'default'">
            <a-tag v-if="record.isDefault === 1" color="gold">默认</a-tag>
            <a-button v-else type="link" size="small" @click="handleSetDefault(record)">设为默认</a-button>
          </template>
          <template v-if="column.key === 'action'">
            <a-space>
              <a-button type="link" size="small" @click="handleTest(record)">测试</a-button>
              <a-button type="link" size="small" @click="handleEdit(record)">编辑</a-button>
              <a-popconfirm title="确定删除该引擎配置？" @confirm="handleDelete(record)">
                <a-button type="link" danger size="small">删除</a-button>
              </a-popconfirm>
            </a-space>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!loading && providers.length === 0" description="尚未配置搜索引擎，点击右上角新增" style="margin:32px 0" />
    </a-spin>

    <!-- 新增/编辑弹窗 -->
    <a-modal
      v-model:visible="dialogVisible"
      :title="editing ? '编辑搜索引擎' : '新增搜索引擎'"
      @ok="handleSubmit"
      :confirm-loading="submitting"
      ok-text="保存"
      cancel-text="取消"
      width="520px"
    >
      <a-form :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }" style="margin-top:16px">
        <a-form-item label="引擎类型" required>
          <a-select
            v-model:value="form.providerType"
            :disabled="!!editing"
            placeholder="选择搜索引擎"
            @change="onTypeChange"
          >
            <a-select-option v-for="t in types" :key="t.type" :value="t.type">
              {{ t.name }}
            </a-select-option>
          </a-select>
          <div v-if="selectedTypeDesc" class="field-hint">{{ selectedTypeDesc }}</div>
        </a-form-item>
        <a-form-item label="实例名称" required>
          <a-input v-model:value="form.name" placeholder="如：我的 Tavily / 本地 SearXNG" />
        </a-form-item>
        <a-form-item v-if="typeRequiresKey(form.providerType)" label="API Key">
          <a-input-password
            v-model:value="form.apiKey"
            :placeholder="editing ? '留空表示不修改' : '填入 API Key'"
          />
        </a-form-item>
        <a-form-item v-if="form.providerType === 'searxng'" label="服务地址" required>
          <a-input v-model:value="form.baseUrl" placeholder="http://127.0.0.1:8888" />
          <div class="field-hint">自建 SearXNG 需开启 JSON 输出（search.formats=[json]）</div>
        </a-form-item>
        <a-form-item v-if="form.providerType === 'google'" label="Engine ID" required>
          <a-input v-model:value="form.engineId" placeholder="Google 自定义搜索引擎 ID (cx)" />
        </a-form-item>
        <a-form-item label="返回条数">
          <a-input-number v-model:value="form.maxResults" :min="1" :max="10" style="width:100%" />
        </a-form-item>
      </a-form>
      <div style="text-align:right; margin-top:8px">
        <a-button size="small" :loading="testing" @click="handleTestRaw">测试连接</a-button>
      </div>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from "vue";
import { message } from "ant-design-vue";
import {
  listWebSearchProviders,
  listWebSearchProviderTypes,
  createWebSearchProvider,
  updateWebSearchProvider,
  deleteWebSearchProvider,
  setDefaultWebSearchProvider,
  testWebSearchProvider,
  testWebSearchRaw,
} from "@/api/webSearch";

const providers = ref([]);
const types = ref([]);
const loading = ref(false);
const submitting = ref(false);
const testing = ref(false);
const dialogVisible = ref(false);
const editing = ref(null);

const emptyForm = () => ({
  providerType: undefined,
  name: "",
  apiKey: "",
  baseUrl: "",
  engineId: "",
  maxResults: 5,
});
const form = ref(emptyForm());

const columns = [
  { title: "名称", dataIndex: "name", key: "name" },
  { title: "类型", dataIndex: "providerType", key: "type" },
  { title: "API Key", key: "key" },
  { title: "服务地址 / 引擎ID", key: "endpoint", customRender: ({ record }) =>
      record.baseUrl || record.engineId || "-" },
  { title: "返回条数", dataIndex: "maxResults", key: "maxResults" },
  { title: "默认", key: "default" },
  { title: "操作", key: "action", width: 200 },
];

const selectedTypeDesc = computed(() => {
  const t = types.value.find((x) => x.type === form.value.providerType);
  return t ? t.description : "";
});

function typeName(type) {
  const t = types.value.find((x) => x.type === type);
  return t ? t.name : type;
}
function typeRequiresKey(type) {
  const t = types.value.find((x) => x.type === type);
  return t ? t.requiresApiKey : true;
}

async function fetchAll() {
  loading.value = true;
  try {
    const [p, t] = await Promise.all([listWebSearchProviders(), listWebSearchProviderTypes()]);
    // 响应体结构：res.data = { code, message, data }，业务数组在 res.data.data
    providers.value = Array.isArray(p?.data?.data) ? p.data.data : [];
    types.value = Array.isArray(t?.data?.data) ? t.data.data : [];
  } catch (e) {
    message.error("加载配置失败");
  } finally {
    loading.value = false;
  }
}

function onTypeChange() {
  form.value.apiKey = "";
  form.value.baseUrl = "";
  form.value.engineId = "";
}

function handleCreate() {
  editing.value = null;
  form.value = emptyForm();
  dialogVisible.value = true;
}

function handleEdit(record) {
  editing.value = record;
  form.value = {
    providerType: record.providerType,
    name: record.name,
    apiKey: "",
    baseUrl: record.baseUrl || "",
    engineId: record.engineId || "",
    maxResults: record.maxResults || 5,
  };
  dialogVisible.value = true;
}

async function handleSubmit() {
  if (!form.value.name || !form.value.providerType) {
    message.warning("请填写实例名称并选择引擎类型");
    return;
  }
  submitting.value = true;
  try {
    if (editing.value) {
      await updateWebSearchProvider(editing.value.providerId, form.value);
      message.success("已更新");
    } else {
      await createWebSearchProvider(form.value);
      message.success("已新增");
    }
    dialogVisible.value = false;
    await fetchAll();
  } catch (e) {
    message.error(e.response?.data?.message || "保存失败");
  } finally {
    submitting.value = false;
  }
}

async function handleDelete(record) {
  try {
    await deleteWebSearchProvider(record.providerId);
    message.success("已删除");
    await fetchAll();
  } catch (e) {
    message.error("删除失败");
  }
}

async function handleSetDefault(record) {
  try {
    await setDefaultWebSearchProvider(record.providerId);
    message.success("已设为默认");
    await fetchAll();
  } catch (e) {
    message.error("设置失败");
  }
}

async function handleTest(record) {
  const hide = message.loading("正在测试连接...", 0);
  try {
    const res = await testWebSearchProvider(record.providerId);
    if (res.data?.data?.success) {
      message.success("连接正常");
    } else {
      message.warning("连接失败，请检查配置");
    }
  } catch (e) {
    message.error("测试失败");
  } finally {
    hide();
  }
}

async function handleTestRaw() {
  if (!form.value.providerType || !form.value.name) {
    message.warning("请先填写引擎类型和名称");
    return;
  }
  testing.value = true;
  try {
    const res = await testWebSearchRaw(form.value);
    if (res.data?.data?.success) {
      message.success("连接正常，可以保存");
    } else {
      message.warning("连接失败，请检查 API Key / 地址配置");
    }
  } catch (e) {
    message.error("测试失败");
  } finally {
    testing.value = false;
  }
}

onMounted(fetchAll);
</script>

<style scoped>
.websearch-page { padding: 0; }
.page-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px; }
.page-header h2 { margin: 0; font-size: 20px; }
.field-hint { color: #999; font-size: 12px; margin-top: 4px; }
</style>

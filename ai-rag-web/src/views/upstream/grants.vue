<template>
  <div class="upstream-grant-page">
    <!-- 独立顶部栏（不挂 RAG 主布局） -->
    <div class="topbar">
      <div class="topbar-left">
        <span class="brand">RAG · 结构化来源授权</span>
      </div>
      <div class="topbar-right">
        <a-button type="link" @click="goMain">返回 RAG 平台</a-button>
      </div>
    </div>

    <div class="content">
      <div class="page-header">
        <div>
          <h2>结构化来源发布授权</h2>
          <p class="sub">管理「哪个系统能往哪个知识库发布哪种结构化来源」。改动即时生效，无需改配置或重启。</p>
        </div>
        <a-button type="primary" @click="openCreate">+ 新增授权</a-button>
      </div>

      <a-alert
        type="info"
        show-icon
        style="margin-bottom: 16px"
        message="systemId 必须已加入跨系统白名单；发布接口按 系统 + 来源类型 + 知识库编码 + 模板版本 + 输入格式 精确匹配启用的授权。"
      />

      <a-spin :spinning="loading">
        <a-table :columns="columns" :data-source="grants" :pagination="false" row-key="id" size="middle">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'enabled'">
              <a-switch
                :checked="record.enabled"
                size="small"
                @change="(checked) => handleToggle(record, checked)"
              />
            </template>
            <template v-if="column.key === 'action'">
              <a-popconfirm title="撤销后该系统将立即无法发布到该知识库，确定？" @confirm="handleDelete(record)">
                <a-button type="link" danger size="small">撤销</a-button>
              </a-popconfirm>
            </template>
          </template>
        </a-table>
        <a-empty v-if="!loading && grants.length === 0" description="暂无授权记录" style="margin:32px 0" />
      </a-spin>
    </div>

    <!-- 新增授权弹窗 -->
    <a-modal
      v-model:visible="modalVisible"
      title="新增结构化来源授权"
      :confirm-loading="saving"
      @ok="handleSubmit"
      @cancel="modalVisible = false"
    >
      <a-form ref="formRef" :model="form" :rules="rules" :label-col="{ span: 5 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="系统标识" name="systemId">
          <a-input v-model:value="form.systemId" placeholder="跨系统白名单内的 systemId，如 ai-cr-manage-service" />
        </a-form-item>
        <a-form-item label="来源类型" name="sourceType">
          <a-input v-model:value="form.sourceType" placeholder="如 prd" />
        </a-form-item>
        <a-form-item label="知识库编码" name="kbCode">
          <a-input v-model:value="form.kbCode" placeholder="目标知识库 kbCode" />
        </a-form-item>
        <a-form-item label="模板标识" name="templateId">
          <a-input v-model:value="form.templateId" placeholder="如 points-prd-json" />
        </a-form-item>
        <a-form-item label="模板版本" name="templateVersion">
          <a-input v-model:value="form.templateVersion" placeholder="如 1" />
        </a-form-item>
        <a-form-item label="输入格式" name="inputFormat">
          <a-input v-model:value="form.inputFormat" placeholder="如 application/json" />
        </a-form-item>
        <a-form-item label="命名空间" name="sourceNamespace">
          <a-input v-model:value="form.sourceNamespace" placeholder="声明图命名空间，如 points-prd" />
        </a-form-item>
        <a-form-item label="来源前缀" name="sourceRefPrefix">
          <a-input v-model:value="form.sourceRefPrefix" placeholder="上游 sourceRef 前缀约束，留空不约束" />
        </a-form-item>
        <a-form-item label="立即启用">
          <a-switch v-model:checked="form.enabled" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from "vue";
import { useRouter } from "vue-router";
import { message } from "ant-design-vue";
import {
  getStructuredSourceGrants,
  createStructuredSourceGrant,
  setStructuredSourceGrantEnabled,
  deleteStructuredSourceGrant,
} from "@/api";

const router = useRouter();
const grants = ref([]);
const loading = ref(false);
const modalVisible = ref(false);
const saving = ref(false);
const formRef = ref(null);

const columns = [
  { title: "系统标识", dataIndex: "systemId", key: "systemId" },
  { title: "来源类型", dataIndex: "sourceType", key: "sourceType", width: 90 },
  { title: "知识库编码", dataIndex: "kbCode", key: "kbCode" },
  { title: "模板", key: "template", width: 170 },
  { title: "命名空间", dataIndex: "sourceNamespace", key: "sourceNamespace" },
  { title: "来源前缀", dataIndex: "sourceRefPrefix", key: "sourceRefPrefix", ellipsis: true },
  { title: "启用", key: "enabled", width: 70 },
  { title: "操作", key: "action", width: 80 },
];

const emptyForm = () => ({
  systemId: "",
  sourceType: "",
  kbCode: "",
  templateId: "",
  templateVersion: "",
  inputFormat: "",
  sourceNamespace: "",
  sourceRefPrefix: "",
  enabled: true,
});
const form = reactive(emptyForm());

const rules = {
  systemId: [{ required: true, message: "请输入系统标识" }],
  sourceType: [{ required: true, message: "请输入来源类型" }],
  kbCode: [{ required: true, message: "请输入知识库编码" }],
  templateId: [{ required: true, message: "请输入模板标识" }],
  templateVersion: [{ required: true, message: "请输入模板版本" }],
  inputFormat: [{ required: true, message: "请输入输入格式" }],
  sourceNamespace: [{ required: true, message: "请输入命名空间" }],
};

function goMain() {
  router.push("/kb/list");
}

function openCreate() {
  Object.assign(form, emptyForm());
  modalVisible.value = true;
}

async function fetchGrants() {
  loading.value = true;
  try {
    const res = await getStructuredSourceGrants();
    if (res.data.code === "200") {
      grants.value = (res.data.data || []).map((item) => ({
        ...item,
        template: `${item.templateId}@${item.templateVersion}`,
      }));
    }
  } catch {
    message.error("加载失败");
  } finally {
    loading.value = false;
  }
}

async function handleSubmit() {
  try {
    await formRef.value.validate();
  } catch {
    return;
  }
  saving.value = true;
  try {
    const res = await createStructuredSourceGrant({
      systemId: form.systemId.trim(),
      sourceType: form.sourceType.trim(),
      kbCode: form.kbCode.trim(),
      templateId: form.templateId.trim(),
      templateVersion: form.templateVersion.trim(),
      inputFormat: form.inputFormat.trim(),
      sourceNamespace: form.sourceNamespace.trim(),
      sourceRefPrefix: form.sourceRefPrefix.trim(),
      enabled: form.enabled,
    });
    if (res.data.code === "200") {
      message.success("授权已新增");
      modalVisible.value = false;
      fetchGrants();
    } else {
      message.error(res.data.message || "新增失败");
    }
  } catch {
    message.error("新增失败");
  } finally {
    saving.value = false;
  }
}

async function handleToggle(record, enabled) {
  try {
    const res = await setStructuredSourceGrantEnabled(record.id, enabled);
    if (res.data.code === "200") {
      record.enabled = enabled;
      message.success(enabled ? "已启用" : "已停用");
    } else {
      message.error(res.data.message || "操作失败");
    }
  } catch {
    message.error("操作失败");
  }
}

async function handleDelete(record) {
  try {
    await deleteStructuredSourceGrant(record.id);
    message.success("已撤销");
    fetchGrants();
  } catch {
    message.error("撤销失败");
  }
}

onMounted(fetchGrants);
</script>

<style lang="less" scoped>
.upstream-grant-page {
  min-height: 100vh;
  background: #f0f2f5;
}

.topbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  height: 56px;
  padding: 0 24px;
  background: #001529;
  color: #fff;

  .brand {
    font-size: 16px;
    font-weight: 600;
  }

  :deep(.ant-btn-link) {
    color: rgba(255, 255, 255, 0.85);

    &:hover {
      color: #fff;
    }
  }
}

.content {
  max-width: 1200px;
  margin: 0 auto;
  padding: 24px;
}

.page-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  margin-bottom: 16px;

  h2 {
    margin: 0;
    font-size: 20px;
  }

  .sub {
    margin: 6px 0 0;
    color: #888;
    font-size: 13px;
  }
}
</style>

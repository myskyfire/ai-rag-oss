<template>
  <div class="apikey-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>系统管理</a-breadcrumb-item>
      <a-breadcrumb-item>API Key 管理</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <h2>API Key 管理</h2>
      <a-button type="primary" @click="handleCreate">+ 创建 API Key</a-button>
    </div>

    <a-alert
      type="info"
      show-icon
      style="margin-bottom: 16px"
      message="API Key 用于外部系统调用 RAG 平台。创建后请立即复制保存，关闭后无法再次查看完整密钥。"
    />

    <a-spin :spinning="loading">
      <a-table :columns="columns" :data-source="keys" :pagination="false" row-key="id" size="middle">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'">
            <a-tag :color="record.status === 'active' ? 'green' : 'default'">
              {{ record.status === "active" ? "启用" : "已吊销" }}
            </a-tag>
          </template>
          <template v-if="column.key === 'action'">
            <a-popconfirm
              v-if="record.status === 'active'"
              title="吊销后该 Key 将立即失效，确定？"
              @confirm="handleRevoke(record.id)"
            >
              <a-button type="link" danger size="small">吊销</a-button>
            </a-popconfirm>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!loading && keys.length === 0" description="暂无 API Key" style="margin:32px 0" />
    </a-spin>

    <!-- 创建结果弹窗 -->
    <a-modal v-model:visible="showKey" title="API Key 创建成功" :footer="null" @cancel="showKey = false">
      <a-alert type="warning" show-icon message="请立即复制保存，关闭后无法再次查看完整密钥！" style="margin-bottom:12px" />
      <a-input-password v-model:value="newKey" readonly style="margin-bottom:8px" />
      <a-button type="primary" block @click="copyKey">📋 复制到剪贴板</a-button>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, onMounted } from "vue";
import { message } from "ant-design-vue";
import API from "@/api/request/platform";

const keys = ref([]);
const loading = ref(false);
const showKey = ref(false);
const newKey = ref("");

const columns = [
  { title: "名称", dataIndex: "name", key: "name" },
  { title: "Key 前缀", dataIndex: "prefix", key: "prefix" },
  { title: "状态", dataIndex: "status", key: "status" },
  { title: "最后使用", dataIndex: "lastUsedAt", key: "lastUsedAt" },
  { title: "创建时间", dataIndex: "createdAt", key: "createdAt" },
  { title: "操作", key: "action", width: 80 },
];

async function fetchKeys() {
  loading.value = true;
  try {
    const res = await API.get("/rag/api-keys");
    if (res.data.code === "200") keys.value = res.data.data || [];
  } catch { message.error("加载失败"); }
  finally { loading.value = false; }
}

async function handleCreate() {
  try {
    const res = await API.post("/rag/api-keys", { name: "API Key " + new Date().toLocaleDateString() });
    if (res.data.code === "200") {
      newKey.value = res.data.data.apiKey;
      showKey.value = true;
      fetchKeys();
    }
  } catch { message.error("创建失败"); }
}

function copyKey() {
  navigator.clipboard.writeText(newKey.value).then(() => message.success("已复制"));
}

async function handleRevoke(id) {
  try {
    await API.delete(`/rag/api-keys/${id}`);
    message.success("已吊销");
    fetchKeys();
  } catch { message.error("操作失败"); }
}

onMounted(fetchKeys);
</script>

<style lang="less" scoped>
.apikey-page {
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
  h2 { margin: 0; font-size: 18px; }
}
</style>

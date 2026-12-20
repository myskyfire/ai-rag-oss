<template>
  <div class="mcp-page">
    <a-alert
      message="本团队的外部 MCP 服务会作为工具挂载到团队会话（Chat）。配置仅对本工作空间生效，密钥加密保存且不回显；留空表示不修改已有密钥。"
      type="info"
      show-icon
      closable
      style="margin-bottom: 16px"
    />

    <div class="page-header">
      <div>
        <h2>外部 MCP 服务</h2>
        <span class="page-desc">挂载社区或自建的 MCP Server（Streamable HTTP），让团队会话可以调用外部工具。</span>
      </div>
      <a-space>
        <a-button :loading="refreshing" @click="handleRefresh">重连并刷新工具</a-button>
        <a-button type="primary" @click="showCreate">+ 新增服务</a-button>
      </a-space>
    </div>

    <a-card :bordered="false" class="status-card">
      <div class="status-line">
        <a-tag :color="status.enabled ? 'green' : 'default'">
          {{ status.enabled ? '已启用' : '未启用' }}
        </a-tag>
        <span>已连接服务：{{ status.connectedClients ?? 0 }}</span>
        <span>缓存工具：{{ status.cachedTools ?? 0 }}</span>
        <span v-if="status.message" class="status-msg">{{ status.message }}</span>
      </div>
      <div v-if="!status.enabled" class="status-hint">
        需在服务端开启 <code>rag.mcp.client.enabled=true</code> 后，团队会话才会挂载外部工具。
      </div>
    </a-card>

    <a-table
      :columns="columns"
      :data-source="list"
      :loading="loading"
      row-key="serverId"
      size="middle"
      style="margin-top: 14px"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'name'">
          <span style="font-weight: 500">{{ record.name }}</span>
          <div class="cell-sub">{{ record.url }}</div>
        </template>
        <template v-if="column.key === 'auth'">
          <a-tag :color="record.authConfigured ? 'blue' : 'default'">
            {{ record.authConfigured ? '已配置' : '无' }}
          </a-tag>
          <div v-if="record.authHeader" class="cell-sub">{{ record.authHeader }}</div>
        </template>
        <template v-if="column.key === 'isActive'">
          <a-switch :checked="record.isActive === 1" :loading="switchingId === record.serverId"
            @change="checked => handleToggle(record, checked)" />
        </template>
        <template v-if="column.key === 'lastStatus'">
          <a-tag :color="statusColor(record.lastStatus)">{{ statusLabel(record.lastStatus) }}</a-tag>
          <div v-if="record.lastError" class="cell-sub error" :title="record.lastError">{{ record.lastError }}</div>
        </template>
        <template v-if="column.key === 'action'">
          <a-button type="link" size="small" :loading="testingId === record.serverId" @click="handleTest(record)">测试</a-button>
          <a-button type="link" size="small" @click="showEdit(record)">编辑</a-button>
          <a-popconfirm title="确定删除该服务？" ok-text="确定" cancel-text="取消" @confirm="handleDelete(record)">
            <a-button type="link" danger size="small">删除</a-button>
          </a-popconfirm>
        </template>
      </template>
    </a-table>
    <a-empty v-if="!loading && list.length === 0" description="本团队还没有外部 MCP 服务" style="margin: 32px 0" />

    <!-- 新增/编辑弹窗 -->
    <a-modal
      v-model:visible="modalVisible"
      :title="editing ? '编辑 MCP 服务' : '新增 MCP 服务'"
      @ok="handleSubmit"
      :confirm-loading="submitting"
      ok-text="保存"
      cancel-text="取消"
      width="560px"
    >
      <a-form :label-col="{ span: 5 }" :wrapper-col="{ span: 19 }" style="margin-top: 16px">
        <a-form-item label="名称" required>
          <a-input v-model:value="form.name" placeholder="如：Jira / 自建工具服务" :maxlength="128" />
        </a-form-item>
        <a-form-item label="Endpoint" required>
          <a-input v-model:value="form.url" placeholder="http://host:8000/mcp" />
        </a-form-item>
        <a-form-item label="鉴权 Header">
          <a-input v-model:value="form.authHeader" placeholder="如 Authorization / X-Api-Key（可选）" />
        </a-form-item>
        <a-form-item label="鉴权值">
          <a-input-password v-model:value="form.authValue" :placeholder="editing ? '留空表示不修改已有密钥' : '可选，密钥将加密保存'" />
        </a-form-item>
        <a-form-item label="超时(ms)">
          <a-input-number v-model:value="form.timeoutMs" :min="1000" :max="120000" style="width: 160px" />
        </a-form-item>
        <a-form-item label="启用">
          <a-switch v-model:checked="form.isActive" checked-children="启用" un-checked-children="停用" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import {
  listMcpServers, createMcpServer, updateMcpServer, deleteMcpServer,
  testMcpServer, refreshMcpServers, getMcpStatus,
} from '@/api';

const loading = ref(false);
const refreshing = ref(false);
const list = ref([]);
const status = ref({ enabled: false, connectedClients: 0, cachedTools: 0 });

const testingId = ref(null);
const switchingId = ref(null);
const modalVisible = ref(false);
const editing = ref(null);
const submitting = ref(false);
const form = reactive({ name: '', url: '', authHeader: '', authValue: '', timeoutMs: 10000, isActive: true });

const columns = [
  { title: '服务', key: 'name', width: 260 },
  { title: '鉴权', key: 'auth', width: 150 },
  { title: '启用', key: 'isActive', width: 80 },
  { title: '连接状态', key: 'lastStatus', width: 200 },
  { title: '操作', key: 'action', width: 170 },
];

function statusColor(s) {
  return s === 'connected' ? 'green' : s === 'failed' ? 'red' : 'default';
}
function statusLabel(s) {
  return s === 'connected' ? '已连接' : s === 'failed' ? '失败' : '未检测';
}

async function load() {
  loading.value = true;
  try {
    const [listRes, statusRes] = await Promise.all([listMcpServers(), getMcpStatus()]);
    list.value = listRes.data?.code === '200' ? (listRes.data.data || []) : [];
    status.value = statusRes.data?.code === '200' ? (statusRes.data.data || status.value) : status.value;
  } catch {
    message.error('加载外部 MCP 服务失败');
  } finally {
    loading.value = false;
  }
}

function resetForm() {
  form.name = '';
  form.url = '';
  form.authHeader = '';
  form.authValue = '';
  form.timeoutMs = 10000;
  form.isActive = true;
}

function showCreate() {
  editing.value = null;
  resetForm();
  modalVisible.value = true;
}

function showEdit(record) {
  editing.value = record;
  form.name = record.name;
  form.url = record.url;
  form.authHeader = record.authHeader || '';
  form.authValue = ''; // 不回显密钥
  form.timeoutMs = record.timeoutMs || 10000;
  form.isActive = record.isActive === 1;
  modalVisible.value = true;
}

async function handleSubmit() {
  if (!form.name?.trim() || !form.url?.trim()) {
    message.warning('请填写名称和 Endpoint');
    return;
  }
  submitting.value = true;
  try {
    const payload = {
      name: form.name.trim(),
      url: form.url.trim(),
      authHeader: form.authHeader.trim() || null,
      authValue: form.authValue || null,
      timeoutMs: Number(form.timeoutMs) || 10000,
      isActive: form.isActive ? 1 : 0,
    };
    const res = editing.value
      ? await updateMcpServer(editing.value.serverId, payload)
      : await createMcpServer(payload);
    if (res.data?.code === '200') {
      message.success(editing.value ? '已保存' : '已新增');
      modalVisible.value = false;
      await load();
    } else {
      message.error(res.data?.message || '保存失败');
    }
  } catch {
    message.error('保存失败');
  } finally {
    submitting.value = false;
  }
}

async function handleToggle(record, checked) {
  switchingId.value = record.serverId;
  try {
    const res = await updateMcpServer(record.serverId, { isActive: checked ? 1 : 0 });
    if (res.data?.code === '200') {
      message.success(checked ? '已启用' : '已停用');
      await load();
    } else {
      message.error(res.data?.message || '操作失败');
    }
  } catch {
    message.error('操作失败');
  } finally {
    switchingId.value = null;
  }
}

async function handleTest(record) {
  testingId.value = record.serverId;
  try {
    const res = await testMcpServer(record.serverId);
    if (res.data?.code === '200' && res.data.data?.status === 'connected') {
      message.success(`连接成功，工具数：${res.data.data.tools ?? 0}`);
    } else {
      message.error(res.data?.data?.error || res.data?.message || '连接失败');
    }
    await load();
  } catch {
    message.error('测试连接失败');
  } finally {
    testingId.value = null;
  }
}

async function handleDelete(record) {
  try {
    const res = await deleteMcpServer(record.serverId);
    if (res.data?.code === '200') {
      message.success('已删除');
      await load();
    } else {
      message.error(res.data?.message || '删除失败');
    }
  } catch {
    message.error('删除失败');
  }
}

async function handleRefresh() {
  refreshing.value = true;
  try {
    const res = await refreshMcpServers();
    if (res.data?.code === '200') {
      const d = res.data.data || {};
      message.success(`重连完成：已连接 ${d.connected ?? 0}/${d.configured ?? 0} 个服务`);
    } else {
      message.error(res.data?.message || '重连失败');
    }
    await load();
  } catch {
    message.error('重连失败');
  } finally {
    refreshing.value = false;
  }
}

onMounted(load);
</script>

<style lang="less" scoped>
.mcp-page { max-width: 1100px; }
.page-header { display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 14px; gap: 16px; }
.page-header h2 { margin: 0 0 4px 0; font-size: 20px; }
.page-desc { color: #999; font-size: 13px; }
.status-card { border-radius: 8px; }
.status-line { display: flex; align-items: center; gap: 16px; flex-wrap: wrap; font-size: 13px; color: #555; }
.status-msg { color: #999; }
.status-hint { margin-top: 10px; font-size: 12px; color: #999; }
.status-hint code { background: #f5f5f5; padding: 1px 5px; border-radius: 3px; }
.cell-sub { color: #999; font-size: 11px; margin-top: 2px; max-width: 240px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cell-sub.error { color: #cf1322; }
</style>

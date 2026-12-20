<template>
  <div class="webhook-page">
    <a-alert
      message="出站 Webhook 会把本工作空间的指定事件（入库、审批、任务死信等）推送到你的外部系统。订阅仅对本工作空间生效，签名密钥加密保存且不回显。"
      type="info" show-icon closable style="margin-bottom: 16px" />

    <div class="page-header">
      <div>
        <h2>Webhook 订阅</h2>
        <span class="page-desc">配置事件回调端点，让外部系统实时感知知识库中的变化。</span>
      </div>
      <a-space>
        <a-button :loading="deadLetterLoading" @click="openDeadLetters">死信记录</a-button>
        <a-button type="primary" @click="showCreate">+ 新增订阅</a-button>
      </a-space>
    </div>

    <a-card :bordered="false" class="status-card">
      <div class="status-line">
        <a-tag :color="enabled ? 'green' : 'default'">{{ enabled ? '推送已启用' : '推送未启用' }}</a-tag>
        <span>共 {{ list.length }} 条订阅</span>
        <span v-for="t in activeEvents" :key="t" class="evt-chip">{{ t }}</span>
      </div>
      <div v-if="!enabled" class="status-hint">
        推送总开关未开启，订阅不会实际投递。需在服务端开启 Webhook 能力后生效。
      </div>
    </a-card>

    <a-table :columns="columns" :data-source="list" :loading="loading" row-key="subscriptionId"
      size="middle" style="margin-top: 14px">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'name'">
          <span style="font-weight: 500">{{ record.name || '未命名' }}</span>
          <div class="cell-sub">{{ record.url }}</div>
        </template>
        <template v-if="column.key === 'eventTypes'">
          <template v-if="record.eventTypes === '*'">
            <a-tag color="purple">全部事件</a-tag>
          </template>
          <template v-else>
            <a-tag v-for="t in splitEvents(record.eventTypes)" :key="t" style="margin-bottom:4px">{{ eventLabel(t) }}</a-tag>
          </template>
        </template>
        <template v-if="column.key === 'secretConfigured'">
          <a-tag :color="record.secretConfigured ? 'blue' : 'default'">
            {{ record.secretConfigured ? '已配置' : '无' }}
          </a-tag>
        </template>
        <template v-if="column.key === 'isActive'">
          <a-switch :checked="record.isActive === 1" :loading="switchingId === record.subscriptionId"
            @change="checked => handleToggle(record, checked)" />
        </template>
        <template v-if="column.key === 'lastStatus'">
          <a-tag :color="statusColor(record.lastStatus)">{{ statusLabel(record.lastStatus) }}</a-tag>
          <div v-if="record.lastError" class="cell-sub err">{{ record.lastError }}</div>
        </template>
        <template v-if="column.key === 'action'">
          <a-space>
            <a @click="handleTest(record)">测试</a>
            <a @click="showEdit(record)">编辑</a>
            <a-popconfirm title="确定删除该订阅？" ok-text="删除" cancel-text="取消" @confirm="handleDelete(record)">
              <a style="color:#ff4d4f">删除</a>
            </a-popconfirm>
          </a-space>
        </template>
      </template>
    </a-table>

    <!-- 新建/编辑 -->
    <a-modal v-model:visible="modalVisible" :title="editingId ? '编辑订阅' : '新增订阅'"
      @ok="handleSave" :confirm-loading="saving" ok-text="保存" cancel-text="取消" width="560px">
      <a-form :label-col="{ span: 4 }" :wrapper-col="{ span: 20 }" style="margin-top:16px">
        <a-form-item label="名称" required>
          <a-input v-model:value="form.name" placeholder="便于识别的订阅名称" />
        </a-form-item>
        <a-form-item label="回调地址" required>
          <a-input v-model:value="form.url" placeholder="https://your-system.com/webhook" />
        </a-form-item>
        <a-form-item label="事件类型" required>
          <a-select v-model:value="form.eventTypes" mode="multiple" placeholder="选择要订阅的事件"
            :options="eventOptions" />
          <div class="field-hint">不选择表示订阅全部事件（*）。支持多选。</div>
        </a-form-item>
        <a-form-item label="签名密钥">
          <a-input-password v-model:value="form.secret" placeholder="留空表示不修改已有密钥" />
          <div class="field-hint">用于签名校验；留空保持不变。新建时留空则不使用签名。</div>
        </a-form-item>
        <a-form-item v-if="editingId && form.secretConfigured" label="清空密钥">
          <a-switch v-model:checked="form.clearSecret" />
          <span class="field-hint" style="margin-left:8px">打开后保存将清除已配置的密钥</span>
        </a-form-item>
        <a-form-item label="重试次数">
          <a-input-number v-model:value="form.maxAttempts" :min="1" :max="10" />
        </a-form-item>
        <a-form-item label="启用">
          <a-switch v-model:checked="form.isActive" checked-children="启用" un-checked-children="停用" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 死信记录 -->
    <a-modal v-model:visible="deadLetterVisible" title="投递死信记录" :footer="null" width="760px">
      <a-table :columns="deadLetterColumns" :data-source="deadLetters" :loading="deadLetterLoading"
        row-key="id" size="small" :pagination="false">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'error'">
            <span class="err">{{ record.error || record.lastError || '—' }}</span>
          </template>
          <template v-if="column.key === 'createdAt'">
            {{ formatTime(record.createdAt) }}
          </template>
        </template>
      </a-table>
      <a-empty v-if="deadLetters.length === 0 && !deadLetterLoading" description="暂无死信记录" />
    </a-modal>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import {
  listWebhookSubscriptions, createWebhookSubscription, updateWebhookSubscription,
  deleteWebhookSubscription, testWebhookSubscription, getWebhookEventTypes, getWebhookDeadLetters,
} from '@/api';

const loading = ref(false);
const list = ref([]);
const enabled = ref(false);
const eventTypes = ref([]);
const switchingId = ref(null);

const modalVisible = ref(false);
const saving = ref(false);
const editingId = ref(null);
const form = ref(emptyForm());

const deadLetterVisible = ref(false);
const deadLetterLoading = ref(false);
const deadLetters = ref([]);

function emptyForm() {
  return {
    name: '', url: '', eventTypes: [], secret: '', clearSecret: false,
    isActive: true, maxAttempts: 3, secretConfigured: false,
  };
}

const eventOptions = computed(() =>
  (eventTypes.value || []).map(t => ({ label: eventLabel(t), value: t }))
);
const activeEvents = computed(() => {
  const set = new Set();
  (list.value || []).forEach(s => splitEvents(s.eventTypes).forEach(t => set.add(t)));
  return [...set];
});

const EVENT_LABELS = {
  'item.ingested': '文档入库',
  'item.failed': '入库失败',
  'review.approved': '审批通过',
  'task.dead_letter': '任务死信',
};
function eventLabel(t) { return EVENT_LABELS[t] || t; }
function splitEvents(raw) {
  if (!raw) return [];
  if (raw === '*') return ['全部事件'];
  return String(raw).split(',').map(s => s.trim()).filter(Boolean);
}
function statusColor(s) {
  if (s === 'success' || s === 'ok') return 'green';
  if (s === 'failed' || s === 'error') return 'red';
  return 'default';
}
function statusLabel(s) {
  return ({ success: '成功', ok: '成功', failed: '失败', error: '失败' })[s] || s || '未投递';
}
function formatTime(v) { return v ? String(v).replace('T', ' ').slice(0, 19) : '—'; }

const columns = [
  { title: '订阅', key: 'name', width: 240 },
  { title: '事件', key: 'eventTypes' },
  { title: '签名', key: 'secretConfigured', width: 90 },
  { title: '启用', key: 'isActive', width: 80 },
  { title: '最近投递', key: 'lastStatus', width: 160 },
  { title: '操作', key: 'action', width: 150 },
];
const deadLetterColumns = [
  { title: '订阅', dataIndex: 'subscriptionName', key: 'subscriptionName', width: 140 },
  { title: '事件', dataIndex: 'eventType', key: 'eventType', width: 140 },
  { title: '错误', key: 'error' },
  { title: '时间', key: 'createdAt', width: 160 },
];

async function load() {
  loading.value = true;
  try {
    const resp = await listWebhookSubscriptions();
    const data = resp.data?.data || {};
    list.value = data.list || [];
    enabled.value = !!data.enabled;
  } catch (e) {
    message.error('加载订阅失败：' + (e.response?.data?.msg || e.message));
  } finally {
    loading.value = false;
  }
}

async function loadEventTypes() {
  try {
    const resp = await getWebhookEventTypes();
    eventTypes.value = resp.data?.data || [];
  } catch { /* 静默 */ }
}

function showCreate() {
  editingId.value = null;
  form.value = emptyForm();
  modalVisible.value = true;
}

function showEdit(record) {
  editingId.value = record.subscriptionId;
  form.value = {
    name: record.name || '',
    url: record.url || '',
    eventTypes: record.eventTypes === '*' ? [] : splitEvents(record.eventTypes),
    secret: '',
    clearSecret: false,
    isActive: record.isActive === 1,
    maxAttempts: record.maxAttempts ?? 3,
    secretConfigured: !!record.secretConfigured,
  };
  modalVisible.value = true;
}

async function handleSave() {
  if (!form.value.url?.trim()) { message.warning('请填写回调地址'); return; }
  // 未选事件 = 订阅全部；后端用逗号串，'*' 表示全部
  const eventStr = form.value.eventTypes && form.value.eventTypes.length
    ? form.value.eventTypes.join(',') : '*';
  const payload = {
    name: form.value.name?.trim(),
    url: form.value.url.trim(),
    eventTypes: eventStr,
    secret: form.value.secret || undefined,
    clearSecret: form.value.clearSecret || undefined,
    isActive: form.value.isActive ? 1 : 0,
    maxAttempts: form.value.maxAttempts,
  };
  saving.value = true;
  try {
    if (editingId.value) {
      await updateWebhookSubscription(editingId.value, payload);
      message.success('订阅已更新');
    } else {
      await createWebhookSubscription(payload);
      message.success('订阅已创建');
    }
    modalVisible.value = false;
    await load();
  } catch (e) {
    message.error('保存失败：' + (e.response?.data?.msg || e.message));
  } finally {
    saving.value = false;
  }
}

async function handleToggle(record, checked) {
  switchingId.value = record.subscriptionId;
  try {
    const payload = {
      name: record.name, url: record.url, eventTypes: record.eventTypes,
      isActive: checked ? 1 : 0, maxAttempts: record.maxAttempts,
    };
    await updateWebhookSubscription(record.subscriptionId, payload);
    message.success(checked ? '订阅已启用' : '订阅已停用');
    await load();
  } catch (e) {
    message.error('操作失败：' + (e.response?.data?.msg || e.message));
  } finally {
    switchingId.value = null;
  }
}

async function handleTest(record) {
  try {
    const resp = await testWebhookSubscription(record.subscriptionId);
    const data = resp.data?.data || {};
    if (data.success === false || data.ok === false) {
      message.warning('测试推送未成功：' + (data.error || '请检查端点与签名'));
    } else {
      message.success('测试推送成功');
    }
  } catch (e) {
    message.error('测试失败：' + (e.response?.data?.msg || e.message));
  }
}

async function handleDelete(record) {
  try {
    await deleteWebhookSubscription(record.subscriptionId);
    message.success('订阅已删除');
    await load();
  } catch (e) {
    message.error('删除失败：' + (e.response?.data?.msg || e.message));
  }
}

async function openDeadLetters() {
  deadLetterVisible.value = true;
  deadLetterLoading.value = true;
  try {
    const resp = await getWebhookDeadLetters(50);
    deadLetters.value = resp.data?.data?.list || [];
  } catch {
    deadLetters.value = [];
  } finally {
    deadLetterLoading.value = false;
  }
}

onMounted(() => { load(); loadEventTypes(); });
</script>

<style lang="less" scoped>
.webhook-page { max-width: 1180px; }
.status-card {
  .status-line { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; font-size: 13px; color: var(--ink-700); }
  .evt-chip { font-size: 11px; color: var(--ink-500); background: var(--surface-muted); padding: 2px 8px; border-radius: 10px; }
  .status-hint { margin-top: 8px; font-size: 12px; color: #bfbfbf; }
}
.cell-sub { font-size: 11px; color: var(--ink-500); margin-top: 2px; &.err, &.err { color: #ff4d4f; } }
.err { color: #ff4d4f; }
.field-hint { font-size: 11px; color: #999; margin-top: 4px; }
</style>

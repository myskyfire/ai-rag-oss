<template>
  <div class="trial-page">
    <div class="trial-banner">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 2l2.4 6.6L21 11l-6.6 2.4L12 20l-2.4-6.6L3 11l6.6-2.4z"/></svg>
      <span>平台统一维护的试用模型与额度。团队无需自带 Key 即可按平台额度调用试用模型；团队自带 Key 的模型不计入平台额度。</span>
    </div>

    <a-tabs v-model:activeKey="tab" class="trial-tabs">
      <!-- ========== 试用模型池 ========== -->
      <a-tab-pane key="models" tab="试用模型池">
        <div class="tab-toolbar">
          <span class="tab-hint">共 {{ models.length }} 个平台试用模型，对所有团队可见可用。</span>
          <a-button type="primary" size="small" @click="openModelModal()">
            <template #icon><PlusOutlined /></template>新增试用模型
          </a-button>
        </div>
        <a-table :columns="modelColumns" :data-source="models" row-key="id" :loading="loadingModels"
                 size="small" :pagination="false" bordered>
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'modelType'">{{ typeLabel(record.modelType) }}</template>
            <template v-if="column.key === 'apiKeyConfigured'">
              <a-tag :color="record.apiKeyConfigured ? 'green' : 'red'">{{ record.apiKeyConfigured ? '已配置' : '未配置' }}</a-tag>
            </template>
            <template v-if="column.key === 'isEnabled'">
              <a-tag :color="record.isEnabled === 1 ? 'green' : 'default'">{{ record.isEnabled === 1 ? '启用' : '停用' }}</a-tag>
            </template>
            <template v-if="column.key === 'action'">
              <a-space>
                <a @click="toggleModel(record)">{{ record.isEnabled === 1 ? '停用' : '启用' }}</a>
                <a-popconfirm title="确认删除该试用模型？" @confirm="removeModel(record.id)">
                  <a class="danger-link">删除</a>
                </a-popconfirm>
              </a-space>
            </template>
          </template>
        </a-table>
        <a-empty v-if="!loadingModels && models.length === 0" description="暂无试用模型，点击右上角新增" style="margin-top:24px" />
      </a-tab-pane>

      <!-- ========== 额度配置 ========== -->
      <a-tab-pane key="quota" tab="额度配置">
        <div class="tab-toolbar">
          <span class="tab-hint">按模型类型设置每个团队的 token 上限。0 表示不限；ENFORCE 超限拦截，WARN 仅告警放行。</span>
          <a-button type="primary" size="small" @click="openQuotaModal()">
            <template #icon><PlusOutlined /></template>新增/编辑额度
          </a-button>
        </div>
        <a-table :columns="quotaColumns" :data-source="quotas" row-key="id" :loading="loadingQuota"
                 size="small" :pagination="false" bordered>
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'modelType'">{{ typeLabel(record.modelType) }}</template>
            <template v-if="column.key === 'dailyTokenLimit'">{{ record.dailyTokenLimit ? Number(record.dailyTokenLimit).toLocaleString() : '不限' }}</template>
            <template v-if="column.key === 'monthlyTokenLimit'">{{ record.monthlyTokenLimit ? Number(record.monthlyTokenLimit).toLocaleString() : '不限' }}</template>
            <template v-if="column.key === 'mode'">
              <a-tag :color="record.mode === 'ENFORCE' ? 'red' : 'blue'">{{ record.mode }}</a-tag>
            </template>
            <template v-if="column.key === 'enabled'">
              <a-tag :color="record.enabled === 1 ? 'green' : 'default'">{{ record.enabled === 1 ? '启用' : '停用' }}</a-tag>
            </template>
            <template v-if="column.key === 'action'">
              <a-space>
                <a @click="openQuotaModal(record)">编辑</a>
                <a-popconfirm title="确认删除该额度配置？" @confirm="removeQuota(record.id)">
                  <a class="danger-link">删除</a>
                </a-popconfirm>
              </a-space>
            </template>
          </template>
        </a-table>
        <a-empty v-if="!loadingQuota && quotas.length === 0" description="未配置额度，默认不限" style="margin-top:24px" />
      </a-tab-pane>

      <!-- ========== 用量统计 ========== -->
      <a-tab-pane key="usage" tab="用量统计">
        <div class="tab-toolbar">
          <span class="tab-hint">全部团队试用 token 消耗（按团队 + 模型 + 日期累计）。合计 {{ Number(usageTotal).toLocaleString() }} tokens。</span>
          <a-button size="small" @click="loadUsage">刷新</a-button>
        </div>
        <a-table :columns="usageColumns" :data-source="usageItems" row-key="id" :loading="loadingUsage"
                 size="small" :pagination="{ pageSize: 10 }" bordered>
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'modelType'">{{ typeLabel(record.modelType) }}</template>
            <template v-if="column.key === 'totalTokens'">{{ Number(record.totalTokens || 0).toLocaleString() }}</template>
          </template>
        </a-table>
        <a-empty v-if="!loadingUsage && usageItems.length === 0" description="暂无试用用量记录" style="margin-top:24px" />
      </a-tab-pane>
    </a-tabs>

    <!-- 新增/编辑试用模型弹窗 -->
    <a-modal v-model:visible="modelModal" :title="modelForm.id ? '编辑试用模型' : '新增试用模型'"
             @ok="saveModel" :confirm-loading="saving" ok-text="保存" cancel-text="取消" width="600px">
      <a-form :model="modelForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="模型编码" required>
          <a-input v-model:value="modelForm.modelCode" placeholder="唯一标识，如 qwen-plus" :disabled="!!modelForm.id" />
        </a-form-item>
        <a-form-item label="模型名称" required>
          <a-input v-model:value="modelForm.modelName" placeholder="显示名称" />
        </a-form-item>
        <a-form-item label="模型类型" required>
          <a-select v-model:value="modelForm.modelType" placeholder="请选择" :disabled="!!modelForm.id">
            <a-select-option v-for="t in MODEL_TYPES" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="供应商">
          <a-input v-model:value="modelForm.provider" placeholder="如 阿里云 / OpenAI" />
        </a-form-item>
        <a-form-item label="API 地址">
          <a-input v-model:value="modelForm.apiUrl" placeholder="如 https://dashscope.aliyuncs.com/compatible-mode/v1" />
        </a-form-item>
        <a-form-item label="API Key">
          <a-input-password v-model:value="modelForm.apiKeyRef" :placeholder="modelForm.id ? '留空表示不更换密钥' : '输入明文密钥，加密存储'" autocomplete="new-password" />
        </a-form-item>
        <a-form-item label="可用性测试">
          <a-button :loading="testingDraft" :disabled="!modelForm.modelType || !modelForm.modelCode || !modelForm.apiUrl" @click="testModelDraft">测试模型是否可用</a-button>
          <div style="color: #999; font-size: 12px; margin-top: 4px">
            使用上方填写的地址、编码与密钥发起一次真实调用；密钥仅本次使用，不落库。测试失败不影响保存。
          </div>
          <div v-if="draftTestResult" style="margin-top: 6px; font-size: 12px"
               :style="{ color: draftTestResult.success ? '#389e0d' : '#cf1322' }">
            {{ draftTestResult.success ? '✓' : '✗' }} {{ draftTestResult.message }}
            <span v-if="draftTestResult.success && draftTestResult.dimensionReturned">，向量维度: {{ draftTestResult.dimensionReturned }}</span>
          </div>
        </a-form-item>
        <a-form-item v-if="modelForm.modelType === 'embedding' || modelForm.modelType === 'multimodal_embedding'" label="向量维度">
          <a-input-number v-model:value="modelForm.defaultDimension" :min="1" :max="8192" style="width:100%" placeholder="如 1536" />
        </a-form-item>
        <a-form-item v-if="modelForm.modelType === 'llm'" label="Max Tokens">
          <a-input-number v-model:value="modelForm.maxTokens" :min="1" :max="262144" style="width:100%" placeholder="如 4096" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 新增/编辑额度弹窗 -->
    <a-modal v-model:visible="quotaModal" :title="quotaForm.id ? '编辑额度' : '新增额度'"
             @ok="saveQuota" :confirm-loading="saving" ok-text="保存" cancel-text="取消" width="520px">
      <a-form :model="quotaForm" :label-col="{ span: 8 }" :wrapper-col="{ span: 15 }">
        <a-form-item label="模型类型" required>
          <a-select v-model:value="quotaForm.modelType" placeholder="请选择" :disabled="!!quotaForm.id">
            <a-select-option v-for="t in MODEL_TYPES" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="每日上限">
          <a-input-number v-model:value="quotaForm.dailyTokenLimit" :min="0" style="width:100%" placeholder="0=不限" />
        </a-form-item>
        <a-form-item label="每月上限">
          <a-input-number v-model:value="quotaForm.monthlyTokenLimit" :min="0" style="width:100%" placeholder="0=不限" />
        </a-form-item>
        <a-form-item label="超限模式">
          <a-select v-model:value="quotaForm.mode">
            <a-select-option value="WARN">WARN（告警放行）</a-select-option>
            <a-select-option value="ENFORCE">ENFORCE（强制拦截）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="启用">
          <a-switch v-model:checked="quotaEnabledBool" />
        </a-form-item>
        <a-form-item label="备注">
          <a-input v-model:value="quotaForm.remark" placeholder="可选" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import { PlusOutlined } from '@ant-design/icons-vue';
import API from '@/api/request/platform';

const MODEL_TYPES = [
  { value: 'llm', label: 'LLM（大语言模型）' },
  { value: 'embedding', label: 'Embedding' },
  { value: 'reranker', label: 'Reranker' },
  { value: 'multimodal', label: '多模态' },
  { value: 'multimodal_embedding', label: '多模态 Embedding' },
  { value: 'file_processing', label: '文件处理' },
];
function typeLabel(v) { const t = MODEL_TYPES.find(x => x.value === v); return t ? t.label : v; }

const tab = ref('models');
const loadingModels = ref(false);
const loadingQuota = ref(false);
const loadingUsage = ref(false);
const saving = ref(false);
const testingDraft = ref(false);
const draftTestResult = ref(null);
const models = ref([]);
const quotas = ref([]);
const usageItems = ref([]);
const usageTotal = ref(0);

const modelColumns = [
  { title: '模型编码', dataIndex: 'modelCode', key: 'modelCode', width: 150 },
  { title: '名称', dataIndex: 'modelName', key: 'modelName' },
  { title: '类型', dataIndex: 'modelType', key: 'modelType', width: 130 },
  { title: '供应商', dataIndex: 'provider', key: 'provider', width: 120 },
  { title: '密钥', key: 'apiKeyConfigured', width: 90 },
  { title: '状态', key: 'isEnabled', width: 80 },
  { title: '操作', key: 'action', width: 130 },
];
const quotaColumns = [
  { title: '模型类型', dataIndex: 'modelType', key: 'modelType', width: 180 },
  { title: '每日上限', key: 'dailyTokenLimit', width: 130 },
  { title: '每月上限', key: 'monthlyTokenLimit', width: 130 },
  { title: '超限模式', key: 'mode', width: 130 },
  { title: '状态', key: 'enabled', width: 90 },
  { title: '备注', dataIndex: 'remark', key: 'remark' },
  { title: '操作', key: 'action', width: 130 },
];
const usageColumns = [
  { title: '团队 ID', dataIndex: 'teamId', key: 'teamId', width: 150 },
  { title: '模型', dataIndex: 'modelId', key: 'modelId', width: 150 },
  { title: '类型', dataIndex: 'modelType', key: 'modelType', width: 130 },
  { title: '日期', dataIndex: 'usageDate', key: 'usageDate', width: 120 },
  { title: 'Tokens', key: 'totalTokens', width: 130 },
  { title: '调用次数', dataIndex: 'callCount', key: 'callCount', width: 100 },
];

function unwrap(resp) { return resp?.data?.data; }

async function loadModels() {
  loadingModels.value = true;
  try { models.value = unwrap(await API.get('/rag/trial/models')) || []; }
  catch { models.value = []; } finally { loadingModels.value = false; }
}
async function loadQuota() {
  loadingQuota.value = true;
  try { quotas.value = unwrap(await API.get('/rag/trial/quota')) || []; }
  catch { quotas.value = []; } finally { loadingQuota.value = false; }
}
async function loadUsage() {
  loadingUsage.value = true;
  try {
    const d = unwrap(await API.get('/rag/trial/usage', { params: { limit: 200 } })) || {};
    usageItems.value = d.items || [];
    usageTotal.value = d.totalTokens || 0;
  } catch { usageItems.value = []; usageTotal.value = 0; }
  finally { loadingUsage.value = false; }
}
function reload() { if (tab.value === 'models') loadModels(); else if (tab.value === 'quota') loadQuota(); else loadUsage(); }
onMounted(() => { loadModels(); loadQuota(); loadUsage(); });

// ---- 试用模型 ----
const modelModal = ref(false);
const modelForm = ref({});
function openModelModal(record) {
  modelForm.value = record ? { ...record } : {
    modelCode: '', modelName: '', modelType: undefined, provider: '',
    apiUrl: '', apiKeyRef: '', defaultDimension: null, maxTokens: null,
  };
  draftTestResult.value = null;
  modelModal.value = true;
}
async function testModelDraft() {
  const f = modelForm.value;
  if (!f.modelType || !f.modelCode || !f.apiUrl) {
    message.warning('请先填写模型类型、编码与 API 地址'); return;
  }
  if (!f.apiKeyRef || !f.apiKeyRef.trim()) {
    message.warning(f.id ? '测试需要密钥；出于安全旧密钥不回显，请重新输入 API Key 后再测试' : '请先填写 API Key 再测试');
    return;
  }
  testingDraft.value = true;
  draftTestResult.value = null;
  try {
    const res = await API.post('/rag/trial/models/test', {
      modelType: f.modelType,
      modelCode: f.modelCode,
      apiUrl: String(f.apiUrl).trim(),
      apiKey: f.apiKeyRef.trim(),
      maxTokens: f.maxTokens,
      defaultDimension: f.defaultDimension,
    });
    const d = unwrap(res);
    if (d) {
      draftTestResult.value = d;
      if (d.success) {
        let msg = `连接成功，耗时 ${d.latencyMs}ms`;
        if (d.dimensionReturned) msg += `，向量维度: ${d.dimensionReturned}`;
        message.success(msg);
      } else {
        message.error(`连接失败: ${d.message}`);
      }
    }
  } catch (e) {
    const msg = e?.response?.data?.message || '测试失败，请检查地址与密钥';
    draftTestResult.value = { success: false, message: msg };
    message.error(msg);
  } finally { testingDraft.value = false; }
}
async function saveModel() {
  if (!modelForm.value.modelCode || !modelForm.value.modelName || !modelForm.value.modelType) {
    message.warning('模型编码、名称、类型为必填'); return;
  }
  saving.value = true;
  try {
    const payload = { ...modelForm.value };
    delete payload.id; delete payload.apiKeyConfigured; delete payload.apiKeyMasked; delete payload.isDefault;
    await API.post('/rag/trial/models', payload);
    message.success('已保存试用模型'); modelModal.value = false; await loadModels();
  } catch (e) { message.error(e?.response?.data?.message || '保存失败'); }
  finally { saving.value = false; }
}
async function toggleModel(record) {
  try {
    await API.put(`/rag/trial/models/${record.id}/enabled`, null, { params: { enabled: record.isEnabled === 1 ? 0 : 1 } });
    message.success('状态已更新'); await loadModels();
  } catch (e) { message.error(e?.response?.data?.message || '操作失败'); }
}
async function removeModel(id) {
  try { await API.delete(`/rag/trial/models/${id}`); message.success('已删除'); await loadModels(); }
  catch (e) { message.error(e?.response?.data?.message || '删除失败'); }
}

// ---- 额度配置 ----
const quotaModal = ref(false);
const quotaForm = ref({});
const quotaEnabledBool = computed({
  get: () => quotaForm.value.enabled !== 0,
  set: (v) => { quotaForm.value.enabled = v ? 1 : 0; },
});
function openQuotaModal(record) {
  quotaForm.value = record ? { ...record } : {
    modelType: undefined, dailyTokenLimit: 0, monthlyTokenLimit: 0, mode: 'WARN', enabled: 1, remark: '',
  };
  quotaModal.value = true;
}
async function saveQuota() {
  if (!quotaForm.value.modelType) { message.warning('请选择模型类型'); return; }
  saving.value = true;
  try {
    const payload = { ...quotaForm.value };
    delete payload.id;
    await API.post('/rag/trial/quota', payload);
    message.success('额度配置已保存'); quotaModal.value = false; await loadQuota();
  } catch (e) { message.error(e?.response?.data?.message || '保存失败'); }
  finally { saving.value = false; }
}
async function removeQuota(id) {
  try { await API.delete(`/rag/trial/quota/${id}`); message.success('已删除'); await loadQuota(); }
  catch (e) { message.error(e?.response?.data?.message || '删除失败'); }
}
</script>

<style lang="less" scoped>
.trial-page { max-width: 1240px; }
.trial-banner { display: flex; align-items: center; gap: 9px; padding: 11px 15px; border-radius: 8px; font-size: 12.5px; line-height: 1.5; margin-bottom: 16px; background: #f0f6f2; border: 1px solid #d9e9df; color: #3c6650;
  svg { width: 16px; height: 16px; flex: 0 0 16px; }
}
.tab-toolbar { display: flex; align-items: center; justify-content: space-between; margin-bottom: 14px; gap: 16px; }
.tab-hint { font-size: 12.5px; color: var(--ink-500, #7a8694); }
.danger-link { color: #ff4d4f; }
:deep(.ant-tabs-bar) { margin-bottom: 16px; }
</style>

<template>
  <div class="gate-page">
    <div class="page-header">
      <div class="page-desc">为一个知识库配置评测质量门禁。门禁在评测任务完成后自动判定，threshold 不达标时按报告/阻断模式处理。</div>
      <a-select v-model:value="kbId" show-search placeholder="选择知识库" style="width: 260px"
                :filter-option="filterKb" @change="loadGate">
        <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">
          {{ kb.name || kb.kbName || kb.kbNameCn || ('KB ' + kb.id) }}
        </a-select-option>
      </a-select>
    </div>

    <a-card :bordered="false" class="gate-card" title="门禁策略">
      <a-form layout="vertical">
        <a-form-item label="策略 JSON（thresholds / minSampleSize / relativeRegression）">
          <a-textarea v-model:value="policyJson" :rows="12" placeholder='{"thresholds":{"hit@10":0.8}}' />
          <div class="field-note">
            示例：
            <code>{"thresholds":{"hit@10":0.8,"recall@5":0.6},"minSampleSize":20,"relativeRegression":{"ndcg@10":0.1}}</code>
          </div>
        </a-form-item>
        <a-form-item>
          <a-switch v-model:checked="reportOnly" />
          <span class="switch-label">report-only（只报告，不阻断发布）</span>
        </a-form-item>
        <a-form-item>
          <a-button type="primary" :loading="saving" :disabled="!kbId" @click="save">保存门禁配置</a-button>
          <span v-if="gate?.updatedBy" class="save-note">最近由 {{ gate.updatedBy }} 更新</span>
        </a-form-item>
      </a-form>
      <a-alert v-if="error" type="error" show-icon :message="error" class="gate-alert" />
    </a-card>

    <a-card :bordered="false" class="gate-card" title="当前配置">
      <pre class="json-block">{{ pretty(gate || {}) }}</pre>
    </a-card>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import { getKbList, getEvalGate, configureEvalGate } from '@/api';

const kbList = ref([]);
const kbId = ref(null);
const gate = ref(null);
const policyJson = ref('{\n  "thresholds": {},\n  "minSampleSize": 0,\n  "relativeRegression": {}\n}');
const reportOnly = ref(true);
const saving = ref(false);
const error = ref('');

const DEFAULT_POLICY = policyJson.value;

function filterKb(input, option) {
  return String(option.children || '').toLowerCase().includes(String(input).toLowerCase());
}

async function loadKbList() {
  try {
    const res = await getKbList({ pageNo: 1, pageSize: 200 });
    if (res.data?.code === '200') {
      const d = res.data.data || {};
      kbList.value = Array.isArray(d) ? d : (d.list || d.records || []);
    }
  } catch { /* 静默 */ }
}

async function loadGate() {
  error.value = '';
  gate.value = null;
  if (!kbId.value) return;
  try {
    const res = await getEvalGate(kbId.value);
    if (res.data?.code === '200') {
      const g = res.data.data || {};
      gate.value = g;
      policyJson.value = g.policyJson || DEFAULT_POLICY;
      reportOnly.value = g.reportOnly !== false;
    } else {
      error.value = res.data?.msg || '读取门禁配置失败';
    }
  } catch (e) {
    error.value = e?.response?.data?.message || '读取门禁配置失败';
  }
}

async function save() {
  error.value = '';
  let parsed;
  try {
    parsed = JSON.parse(policyJson.value);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('顶层必须是对象');
  } catch (e) {
    message.warning('策略 JSON 格式不正确：' + e.message);
    return;
  }
  saving.value = true;
  try {
    const res = await configureEvalGate({
      kbId: kbId.value,
      policyJson: JSON.stringify(parsed),
      reportOnly: reportOnly.value,
    });
    if (res.data?.code === '200') {
      message.success('门禁配置已保存');
      await loadGate();
    } else {
      message.error(res.data?.msg || '保存失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '保存失败');
  } finally {
    saving.value = false;
  }
}

function pretty(v) {
  try { return JSON.stringify(v, null, 2); } catch { return String(v); }
}

onMounted(loadKbList);
</script>

<style lang="less" scoped>
.gate-page { max-width: 1000px; }
.page-header { display: flex; align-items: center; justify-content: space-between; gap: 16px; flex-wrap: wrap; margin-bottom: 14px; }
.page-desc { font-size: 13px; color: var(--ink-500); line-height: 1.6; flex: 1 1 420px; }
.gate-card { border-radius: 10px; margin-bottom: 14px; :deep(.ant-card-body) { padding: 18px 20px; } }
.field-note { font-size: 11px; color: var(--ink-500); line-height: 1.6; margin-top: 6px; code { color: var(--brand-primary); } }
.switch-label { margin-left: 10px; font-size: 12px; color: var(--ink-700); }
.save-note { margin-left: 12px; font-size: 11px; color: var(--ink-500); }
.gate-alert { margin-top: 8px; }
.json-block { background: #f6f8fa; border: 1px solid var(--line); border-radius: 6px; padding: 12px; font-size: 11.5px; line-height: 1.6; max-height: 280px; overflow: auto; margin: 0; }
</style>

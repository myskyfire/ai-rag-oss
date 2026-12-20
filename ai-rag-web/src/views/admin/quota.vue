<template>
  <div class="quota-page">
    <div class="quota-banner" :class="enabled ? 'on' : 'off'">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8h.01"/></svg>
      <span>中台为本团队承担 {{ quotaGbText }} GB 存储额度；超出部分需团队自行承担费用，达到额度时上传将被拦截。如需扩容请联系平台管理员。</span>
    </div>

    <a-card :bordered="false" class="storage-card">
      <template #extra>
        <a-button type="primary" size="small" @click="openApply">申请扩容</a-button>
      </template>
      <div class="sc-head">
        <div class="sc-icon"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M4 7v10c0 1.1 3.6 2 8 2s8-.9 8-2V7"/><ellipse cx="12" cy="7" rx="8" ry="2"/></svg></div>
        <div>
          <div class="sc-title">团队存储额度</div>
          <div class="sc-sub">已用 / 限额</div>
        </div>
      </div>
      <div class="sc-numbers">
        <span class="sc-used">{{ usedGbText }}</span>
        <span class="sc-unit">GB</span>
        <span class="sc-sep">/</span>
        <span class="sc-limit">{{ quotaGbText }}</span>
        <span class="sc-unit">GB</span>
      </div>
      <a-progress :percent="percent" :show-info="false" :stroke-color="barColor" size="small" />
      <div class="sc-foot">
        <span>使用率 {{ percent }}%</span>
        <span v-if="usedBytes != null">剩余 {{ remainGbText }} GB</span>
      </div>
    </a-card>

    <a-card :bordered="false" class="storage-card req-history" v-if="myRequests.length">
      <div class="rh-title">我的扩容申请</div>
      <a-table :columns="reqColumns" :data-source="myRequests" row-key="id" size="small" :pagination="false">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'requested'">
            {{ record.requestedGb }} GB <span class="rh-arrow">（原 {{ record.currentGb }} GB）</span>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="statusColor(record.status)">{{ statusLabel(record.status) }}</a-tag>
          </template>
          <template v-else-if="column.key === 'decision'">
            <span :title="record.decisionNote || ''">{{ record.decisionNote || '—' }}</span>
          </template>
        </template>
      </a-table>
    </a-card>

    <div class="trial-section" v-if="trialUsage.length">
      <div class="trial-title">平台试用额度（本团队今日 / 本月 token 用量）</div>
      <div class="trial-grid">
        <div class="trial-cell" v-for="t in trialUsage" :key="t.modelType">
          <div class="tc-name">{{ trialLabel(t.modelType) }}</div>
          <div class="tc-nums">
            <span>今日 {{ fmtNum(t.dayUsed) }}</span><span class="tc-sep">/</span><span>{{ t.dayLimit ? fmtNum(t.dayLimit) : '不限' }}</span>
          </div>
          <div class="tc-nums tc-sub">
            <span>本月 {{ fmtNum(t.monthUsed) }}</span><span class="tc-sep">/</span><span>{{ t.monthLimit ? fmtNum(t.monthLimit) : '不限' }}</span>
          </div>
          <a-progress :percent="trialPercent(t)" :show-info="false" size="small"
                      :stroke-color="trialPercent(t) >= 90 ? '#ff4d4f' : '#2f6b52'" />
        </div>
      </div>
    </div>

    <div class="quota-note">
      <b>口径说明</b>
      <p>团队存储额度按团队下所有知识库未删除文档的实际文件大小统计（同一文件被多库引用只算一次）。LLM / Embedding / Rerank 的 Token 用量分两种口径：团队自带 Key 的模型由各模型 Key 自行结算（见「团队模型配置」）；平台试用模型（source=trial）按团队计入上方平台试用额度。</p>
    </div>

    <a-modal v-model:open="applyOpen" title="申请扩容团队存储额度" :confirm-loading="applySaving"
             ok-text="提交申请" cancel-text="取消" @ok="submitApply">
      <div class="apply-tip">提交后由平台管理员处理，结果会通过站内信通知你。当前额度 {{ quotaGbText }} GB，已用 {{ usedGbText }} GB。</div>
      <a-form layout="vertical" style="margin-top:14px">
        <a-form-item label="期望额度（GB）" required>
          <a-input-number v-model:value="applyGb" :min="0" :step="1" style="width:100%" placeholder="大于当前额度" />
        </a-form-item>
        <a-form-item label="申请原因（选填）">
          <a-textarea v-model:value="applyReason" :rows="3" :maxlength="500" show-count placeholder="例如：新增业务文档，预计需要更多存储空间" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import API from '@/api/request/platform';
import { submitQuotaRequest, getMyQuotaRequests } from '@/api';

const GB = 1073741824;
const usage = ref(null);
const currentTeamId = ref(null);

const enabled = computed(() => usage.value?.enabled !== false);
const quotaBytes = computed(() => usage.value?.quotaBytes ?? null);
const usedBytes = computed(() => usage.value?.usedBytes ?? null);
const quotaGbText = computed(() => fmtGb(quotaBytes.value));
const usedGbText = computed(() => usedBytes.value == null ? '—' : fmtGb(usedBytes.value));
const remainGbText = computed(() => {
  if (quotaBytes.value == null || usedBytes.value == null) return '—';
  return fmtGb(Math.max(0, quotaBytes.value - usedBytes.value));
});
const percent = computed(() => {
  if (!quotaBytes.value || usedBytes.value == null) return 0;
  return Math.min(100, Math.round(usedBytes.value * 100 / quotaBytes.value));
});
const barColor = computed(() => percent.value >= 90 ? '#ff4d4f' : (percent.value >= 70 ? '#fa8c16' : '#2f6b52'));

function fmtGb(bytes) {
  if (bytes == null) return '—';
  const n = Number(bytes) / GB;
  return n.toFixed(n % 1 === 0 ? 0 : 2);
}

const trialUsage = ref([]);
function fmtNum(n) { return n == null ? '—' : Number(n).toLocaleString(); }
function trialLabel(t) {
  return ({ llm: 'LLM', embedding: 'Embedding', reranker: 'Rerank',
    multimodal: '多模态', multimodal_embedding: '多模态向量', file_processing: '文件处理' })[t] || t;
}
function trialPercent(t) {
  return t.dayLimit ? Math.min(100, Math.round((t.dayUsed / t.dayLimit) * 100)) : 0;
}
async function loadTrial() {
  const types = ['llm', 'embedding', 'reranker'];
  const results = await Promise.all(types.map(t =>
    API.get('/rag/trial/my-usage', { params: { modelType: t } }).catch(() => null)));
  trialUsage.value = results.map((r, i) => r?.data?.data).filter(Boolean)
    .filter(d => d.enabled); // 只显示平台启用了额度的类型
}

// ===== 扩容申请 =====
const myRequests = ref([]);
const reqColumns = [
  { title: '申请额度', key: 'requested', width: '30%' },
  { title: '状态', key: 'status', width: '16%' },
  { title: '提交时间', dataIndex: 'createdAt', key: 'createdAt', width: '24%' },
  { title: '审批意见', key: 'decision', width: '30%' },
];
const applyOpen = ref(false);
const applySaving = ref(false);
const applyGb = ref(0);
const applyReason = ref('');
function statusLabel(s) { return ({ PENDING: '待处理', APPROVED: '已批准', REJECTED: '已驳回' })[s] || s; }
function statusColor(s) { return ({ PENDING: 'processing', APPROVED: 'success', REJECTED: 'error' })[s] || 'default'; }

function openApply() {
  applyGb.value = quotaBytes.value == null ? 0 : Number(fmtGb(quotaBytes.value)) + 10;
  applyReason.value = '';
  applyOpen.value = true;
}

async function submitApply() {
  const gb = Number(applyGb.value);
  if (!Number.isFinite(gb) || gb <= 0) { message.error('请填写大于 0 的额度'); return; }
  applySaving.value = true;
  try {
    const res = await submitQuotaRequest({
      teamId: currentTeamId.value,
      requestedBytes: Math.round(gb * GB),
      reason: applyReason.value || null,
    });
    if (res.data?.code === '200') {
      message.success('申请已提交，等待平台管理员处理');
      applyOpen.value = false;
      await loadMyRequests();
    } else {
      message.error(res.data?.msg || '提交失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '提交失败');
  } finally {
    applySaving.value = false;
  }
}

async function loadMyRequests() {
  if (!currentTeamId.value) return;
  try {
    const res = await getMyQuotaRequests(currentTeamId.value);
    if (res.data?.code === '200') myRequests.value = res.data.data?.requests || [];
  } catch { /* 静默 */ }
}

async function load() {
  try {
    // 当前团队 ID 来自登录会话（userinfo），不接收用户选择，避免越权查询其它团队
    const info = await API.get('/rag/auth/userinfo');
    const teamId = info.data?.data?.teamId;
    currentTeamId.value = teamId || null;
    if (teamId) {
      const resp = await API.get('/rag/system/quota-usage', { params: { teamId } });
      if (resp.data?.code === '200') usage.value = resp.data.data;
    }
  } catch { /* 静默 */ }
  loadTrial();
  loadMyRequests();
}

onMounted(load);
</script>

<style lang="less" scoped>
.quota-page { max-width: 1180px; }
.quota-banner { display: flex; align-items: center; gap: 9px; padding: 11px 15px; border-radius: 8px; font-size: 12.5px; line-height: 1.5; margin-bottom: 16px;
  svg { width: 16px; height: 16px; flex: 0 0 16px; }
  &.on { background: #f0f6f2; border: 1px solid #d9e9df; color: #3c6650; }
  &.off { background: #faf6ec; border: 1px solid #efe3c4; color: #8a6d2f; }
}
.storage-card { border-radius: 10px; max-width: 560px; :deep(.ant-card-body) { padding: 22px 24px; } }
.req-history { max-width: 760px; margin-top: 14px; }
.rh-title { font-size: 14px; font-weight: 600; color: var(--ink-900); margin-bottom: 10px; }
.rh-arrow { color: var(--ink-500); font-size: 11px; }
.apply-tip { background: #f0f6f2; border: 1px solid #d9e9df; color: #3c6650; border-radius: 6px; padding: 9px 12px; font-size: 12.5px; line-height: 1.6; }
.sc-head { display: flex; align-items: center; gap: 12px; margin-bottom: 18px; }
.sc-icon { width: 42px; height: 42px; border-radius: 10px; flex: 0 0 42px; display: flex; align-items: center; justify-content: center;
  background: #fbf2e2; color: #b98220; svg { width: 21px; height: 21px; } }
.sc-title { font-size: 15px; font-weight: 600; color: var(--ink-900); }
.sc-sub { font-size: 11px; color: var(--ink-500); margin-top: 2px; }
.sc-numbers { display: flex; align-items: baseline; gap: 5px; margin-bottom: 12px; }
.sc-used { font-size: 30px; font-weight: 600; color: var(--ink-900); line-height: 1; }
.sc-limit { font-size: 22px; font-weight: 600; color: var(--ink-500); }
.sc-unit { font-size: 12px; color: var(--ink-500); }
.sc-sep { font-size: 18px; color: var(--ink-400); margin: 0 2px; }
.sc-foot { display: flex; justify-content: space-between; font-size: 11px; color: var(--ink-500); margin-top: 9px; }
.quota-note { margin-top: 18px; padding: 14px 18px; background: #fff; border: 1px solid var(--line); border-radius: 8px; font-size: 12px; color: var(--ink-500); line-height: 1.7;
  b { color: var(--ink-900); }
  p { margin: 4px 0 0; }
  strong { color: var(--ink-700); font-weight: 600; }
}
.trial-section { margin-top: 22px; }
.trial-title { font-size: 14px; font-weight: 600; color: var(--ink-900); margin-bottom: 12px; }
.trial-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px; }
.trial-cell { background: #fff; border: 1px solid var(--line); border-radius: 10px; padding: 16px 18px; }
.tc-name { font-size: 13px; font-weight: 600; color: var(--ink-700); margin-bottom: 10px; }
.tc-nums { display: flex; align-items: baseline; gap: 5px; font-size: 12px; color: var(--ink-700); margin-bottom: 4px; }
.tc-sep { color: var(--ink-500); }
.tc-sub { color: var(--ink-500); margin-bottom: 10px; }
@media (max-width: 900px) { .trial-grid { grid-template-columns: 1fr; } }
</style>

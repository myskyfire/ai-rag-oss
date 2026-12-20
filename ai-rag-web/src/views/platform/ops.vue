<template>
  <div class="ops-page">
    <div class="ops-banner" v-if="!fixedTab">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 9v4M12 17h.01"/><path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/></svg>
      <span>平台级运维操作，仅平台管理员可见。所有变更类操作均写入审计日志，请确认口径后再执行。</span>
    </div>

    <a-tabs v-model:activeKey="activeTab" type="line" :class="{ 'solo-tabs': !!fixedTab }">
      <!-- 检索质量（兼容旧路由，菜单已改为「检索分析」） -->
      <a-tab-pane key="quality" tab="检索质量" v-if="showTab('quality')">
        <div class="ops-toolbar">
          <span class="field-label">统计区间</span>
          <a-input v-model:value="from" placeholder="yyyy-MM-dd" style="width: 140px" />
          <span class="dash">至</span>
          <a-input v-model:value="to" placeholder="yyyy-MM-dd" style="width: 140px" />
          <span class="field-label">知识库 ID</span>
          <a-input-number v-model:value="kbId" :min="1" placeholder="全部" style="width: 120px" />
          <a-button type="primary" :loading="qualityLoading" @click="loadQuality">查询</a-button>
          <a-button @click="resetQuality">重置</a-button>
        </div>
        <div class="metric-grid">
          <div class="metric-cell" v-for="m in qualityMetrics" :key="m.key">
            <div class="mc-label">{{ m.label }}</div>
            <div class="mc-value">{{ m.value }}<span v-if="m.suffix" class="mc-suffix">{{ m.suffix }}</span></div>
            <div class="mc-note">{{ m.note }}</div>
          </div>
        </div>
        <a-card title="分布概览" :bordered="false" class="ops-card" size="small">
          <div class="dist-row" v-for="d in distributions" :key="d.title">
            <div class="dist-title">{{ d.title }}</div>
            <div class="dist-items">
              <a-tag v-for="(v, k) in d.data" :key="k" color="blue">{{ k }}：{{ v }}</a-tag>
              <span v-if="!Object.keys(d.data || {}).length" class="muted">暂无数据</span>
            </div>
          </div>
          <div class="dist-foot" v-if="quality?.recallSourceSampleSize != null">
            召回来源分布采样 {{ quality.recallSourceSampleSize }} 条
          </div>
        </a-card>
      </a-tab-pane>

      <!-- 团队存储额度 -->
      <a-tab-pane key="quota" tab="团队存储额度" v-if="showTab('quota')">
        <a-card title="团队存储额度" :bordered="false" class="ops-card" size="small">
          <template #extra>
            <a-button size="small" :loading="teamQuotaLoading" @click="loadTeamQuotas">刷新</a-button>
          </template>
          <a-alert type="info" show-icon class="result-alert"
                   message="中台为每个团队承担默认 10GB 存储；超额部分需团队自行承担费用，达到额度时上传将被拦截。管理员可为团队调整额度（付费扩容入口），改动即时生效。" />
          <a-table :columns="teamQuotaColumns" :data-source="teamQuotas" row-key="teamId"
                   size="small" :pagination="false" :loading="teamQuotaLoading">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'teamName'">
                <span class="team-name-cell">{{ record.teamName || '—' }}</span>
                <span class="team-code-cell">{{ record.teamCode }}</span>
              </template>
              <template v-else-if="column.key === 'quota'">
                <template v-if="editingTeamId === record.teamId">
                  <a-input-number v-model:value="quotaEditGb" :min="0" :step="1" size="small" style="width:110px" />
                  <span class="field-hint"> GB</span>
                </template>
                <span v-else class="quota-num">{{ fmtGb(record.quotaBytes) }} GB</span>
              </template>
              <template v-else-if="column.key === 'used'">
                <span class="quota-num">{{ record.usedBytes == null ? '统计失败' : fmtGb(record.usedBytes) + ' GB' }}</span>
                <a-progress :percent="record.percent || 0" :show-info="false" size="small"
                            :stroke-color="(record.percent || 0) >= 90 ? '#ff4d4f' : ((record.percent || 0) >= 70 ? '#fa8c16' : '#2f6b52')"
                            style="margin-top:4px" />
              </template>
              <template v-else-if="column.key === 'action'">
                <template v-if="editingTeamId === record.teamId">
                  <a-button type="primary" size="small" :loading="quotaSaving" @click="saveTeamQuota(record)">保存</a-button>
                  <a-button size="small" style="margin-left:6px" @click="editingTeamId = null">取消</a-button>
                </template>
                <a-button v-else size="small" @click="startTeamQuotaEdit(record)">调整额度</a-button>
              </template>
            </template>
          </a-table>
          <div class="card-foot">仅统计协作团队，个人空间不纳入团队额度体系。已用 = 团队所有知识库未删除文档的实际文件大小之和。</div>
        </a-card>
      </a-tab-pane>

      <!-- 保留期策略 -->
      <a-tab-pane key="retention" tab="保留期策略" v-if="showTab('retention')">
        <a-card title="保留期与归档策略" :bordered="false" class="ops-card" size="small">
          <div class="kv-grid">
            <div class="kv-item" v-for="(v, k) in retentionPolicy" :key="k">
              <span class="kv-k">{{ policyLabel(k) }}</span>
              <span class="kv-v">{{ formatValue(v) }}</span>
            </div>
            <div v-if="!Object.keys(retentionPolicy).length" class="muted">暂无数据</div>
          </div>
          <div class="card-actions">
            <a-popconfirm title="立即触发一轮保留期策略？仍受各开关约束。" ok-text="确认执行" cancel-text="取消" @confirm="triggerRetention">
              <a-button :loading="retentionRunning">手动触发一轮</a-button>
            </a-popconfirm>
          </div>
          <a-alert v-if="retentionResult" type="info" show-icon class="result-alert"
                   :message="'执行结果：' + JSON.stringify(retentionResult)" />
        </a-card>
      </a-tab-pane>

      <!-- 扩容申请 -->
      <a-tab-pane key="quotaRequests" tab="扩容申请" v-if="showTab('quotaRequests')">
        <a-card :bordered="false" class="ops-card" size="small">
          <template #extra>
            <a-radio-group v-model:value="reqFilter" size="small" @change="loadQuotaRequests">
              <a-radio-button value="PENDING">待处理</a-radio-button>
              <a-radio-button value="ALL">全部</a-radio-button>
              <a-radio-button value="APPROVED">已批准</a-radio-button>
              <a-radio-button value="REJECTED">已驳回</a-radio-button>
            </a-radio-group>
            <a-button size="small" style="margin-left:10px" :loading="reqLoading" @click="loadQuotaRequests">刷新</a-button>
          </template>
          <a-alert type="info" show-icon class="result-alert"
                   message="团队提交扩容申请后在此处理。批准将直接调整团队额度并即时生效；驳回需填写原因。处理结果通过站内信通知申请人。" />
          <a-table :columns="reqColumns" :data-source="quotaRequests" row-key="id" size="small"
                   :pagination="false" :loading="reqLoading">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'team'">
                <span class="team-name-cell">{{ record.teamName || '—' }}</span>
                <span class="team-code-cell">申请人 {{ record.applicantName || '—' }}</span>
              </template>
              <template v-else-if="column.key === 'quota'">
                {{ record.currentGb }} GB → <b>{{ record.requestedGb }} GB</b>
              </template>
              <template v-else-if="column.key === 'status'">
                <a-tag :color="reqStatusColor(record.status)">{{ reqStatusLabel(record.status) }}</a-tag>
              </template>
              <template v-else-if="column.key === 'reason'">
                <span :title="record.reason || ''">{{ record.reason || '—' }}</span>
              </template>
              <template v-else-if="column.key === 'action'">
                <template v-if="record.status === 'PENDING'">
                  <a-popconfirm title="批准后将直接调整团队额度并即时生效，确认？" ok-text="确认批准" cancel-text="取消" @confirm="decideRequest(record, 'approve')">
                    <a-button type="primary" size="small" :loading="reqDeciding === record.id">批准</a-button>
                  </a-popconfirm>
                  <a-button size="small" danger style="margin-left:6px" :loading="reqDeciding === record.id" @click="openReject(record)">驳回</a-button>
                </template>
                <span v-else class="muted">{{ record.decidedAt || '' }}</span>
              </template>
            </template>
          </a-table>
          <div class="card-foot" v-if="!quotaRequests.length">当前筛选条件下暂无申请。</div>
        </a-card>
      </a-tab-pane>

      <!-- 动态配置 -->
      <a-tab-pane key="config" tab="动态配置" v-if="showTab('config')">
        <div class="config-intro">
          下面列出系统所有支持"页面修改、即时生效"的配置项。修改后立即广播到所有实例，无需重启服务；
          未修改的项使用配置文件里的默认值。
        </div>
        <a-card title="可配置项" :bordered="false" class="ops-card" size="small">
          <a-spin :spinning="configLoading">
            <div class="config-item-row" v-for="item in configItems" :key="item.key">
              <div class="config-item-info">
                <div class="ci-name">
                  {{ item.name }}
                  <a-tag v-if="item.overridden" color="orange" class="ci-tag">已覆盖默认值</a-tag>
                </div>
                <div class="ci-desc">{{ item.description }}</div>
                <div class="ci-key"><code>{{ item.key }}</code> · 配置文件默认：<code>{{ item.configDefault }}{{ item.unit }}</code></div>
              </div>
              <div class="config-item-ctrl">
                <!-- 布尔：开关 -->
                <a-switch
                  v-if="item.type === 'boolean'"
                  :checked="item.value === 'true'"
                  :loading="configSavingKey === item.key"
                  checked-children="已开启" un-checked-children="已关闭"
                  @change="(v) => onConfigChange(item, String(v))"
                />
                <!-- 数值：带单位的输入框 -->
                <a-space v-else-if="item.type === 'number'">
                  <a-input-number
                    :value="Number(item.value)"
                    :min="Number(item.min)" :max="Number(item.max)"
                    :disabled="configSavingKey === item.key"
                    style="width: 120px"
                    @change="(v) => v !== null && onConfigChange(item, String(v))"
                  />
                  <span class="ci-unit">{{ item.unit }}</span>
                </a-space>
                <code v-else>{{ item.value }}</code>
              </div>
            </div>
            <div class="muted config-empty" v-if="!configItems.length && !configLoading">
              暂无可动态配置项。
            </div>
          </a-spin>
        </a-card>
        <div class="card-foot">
          仅平台管理员可见。所有项按类型与范围校验，非法值会被拒绝；修改写入 Redis 并广播，各实例秒级生效。
        </div>
      </a-tab-pane>

      <!-- 危险操作 -->
      <a-tab-pane key="danger" tab="重建索引" v-if="showTab('danger')">
        <a-card title="全量重建索引" :bordered="false" class="ops-card danger-card" size="small">
          <div class="danger-note">
            以 MySQL 为权威源逐条重建，单批上限 2000 条；每条走既有单条重建链路（异步任务）。仅在向量库/全文索引出现漂移时使用，执行前请完成备份。
          </div>
          <div class="ops-toolbar">
            <span class="field-label">知识库 ID</span>
            <a-input-number v-model:value="reindexForm.kbId" :min="1" placeholder="全部" style="width: 120px" />
            <span class="field-label">审批态</span>
            <a-input v-model:value="reindexForm.reviewStatus" placeholder="如 published" style="width: 140px" />
            <span class="field-label">游标 lastId</span>
            <a-input-number v-model:value="reindexForm.lastId" :min="0" style="width: 110px" />
            <span class="field-label">本批条数</span>
            <a-input-number v-model:value="reindexForm.maxItems" :min="1" :max="2000" style="width: 110px" />
          </div>
          <div class="card-actions">
            <a-button type="primary" danger :loading="reindexLoading" @click="confirmReindex">发起重建</a-button>
            <span class="muted">需二次确认；confirm=true 才会真正执行。</span>
          </div>
          <pre v-if="reindexResult" class="json-block">{{ pretty(reindexResult) }}</pre>
        </a-card>
      </a-tab-pane>

      <!-- 链路排障 -->
      <a-tab-pane key="trace" tab="链路排障" v-if="showTab('trace')">
        <a-card title="按 traceId 聚合查询" :bordered="false" class="ops-card" size="small">
          <div class="ops-toolbar">
            <a-input v-model:value="traceId" placeholder="输入 traceId" style="width: 360px" @pressEnter="loadTrace" />
            <a-button type="primary" :loading="traceLoading" @click="loadTrace">查询</a-button>
          </div>
          <div v-if="traceView">
            <div class="trace-head">
              <span>otelTraceId：<code>{{ traceView.otelTraceId || '-' }}</code></span>
              <a v-if="traceView.langfuseUrl" :href="traceView.langfuseUrl" target="_blank" rel="noopener">打开 Langfuse 链路 ↗</a>
            </div>
            <div class="trace-cols">
              <div class="trace-col">
                <div class="trace-title">查询日志</div>
                <a-table :columns="logColumns" :data-source="traceView.queryLogs || []" :pagination="false" row-key="id" size="small" />
              </div>
              <div class="trace-col">
                <div class="trace-title">审计记录</div>
                <a-table :columns="auditColumns" :data-source="traceView.audits || []" :pagination="false" row-key="id" size="small" />
              </div>
            </div>
            <div class="trace-title" style="margin-top:14px">诊断快照</div>
            <pre class="json-block">{{ pretty(traceView.diagnostics || []) }}</pre>
          </div>
          <div v-else class="muted">输入 traceId 查询查询日志、审计记录与诊断快照的聚合视图。</div>
        </a-card>
      </a-tab-pane>
    </a-tabs>

    <a-modal v-model:open="rejectOpen" title="驳回扩容申请" :confirm-loading="reqDeciding != null"
             ok-text="确认驳回" cancel-text="取消" @ok="doReject">
      <div class="apply-tip">团队「{{ rejectTarget?.teamName }}」申请 {{ rejectTarget?.requestedGb }} GB。驳回理由会随站内信通知申请人。</div>
      <a-form layout="vertical" style="margin-top:14px">
        <a-form-item label="驳回原因（选填）">
          <a-textarea v-model:value="rejectNote" :rows="3" :maxlength="500" show-count placeholder="例如：请先说明新增文档规模与预计用量" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted } from 'vue';
import { useRoute } from 'vue-router';
import { message, Modal } from 'ant-design-vue';
import {
  getSearchQuality, getTeamStorageQuotas, updateTeamStorageQuota, getRetentionPolicy, runRetentionOnce,
  getConfigItems, setConfigItem, reindexAllItems, getTraceView,
  listQuotaRequests, approveQuotaRequest, rejectQuotaRequest,
} from '@/api';

const route = useRoute();
// 单功能入口：路由 meta.tab 指定只显示某个 tab；未指定则显示全部（兼容旧「运维面板」入口）
const fixedTab = computed(() => route.meta?.tab || null);
function showTab(key) {
  return !fixedTab.value || fixedTab.value === key;
}
const activeTab = ref(fixedTab.value || 'quality');
// 同一组件被多个路由复用：从全 tab 的旧入口跳到单功能入口时，同步激活项，避免空白。
watch(fixedTab, (tab) => {
  if (tab) activeTab.value = tab;
});

function dateStr(d) {
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}
function defaultFrom() {
  const d = new Date();
  d.setDate(d.getDate() - 7);
  return dateStr(d);
}
const from = ref(defaultFrom());
const to = ref(dateStr(new Date()));
const kbId = ref(null);
const quality = ref(null);
const qualityLoading = ref(false);

function resetQuality() {
  from.value = defaultFrom();
  to.value = dateStr(new Date());
  kbId.value = null;
  loadQuality();
}

async function loadQuality() {
  qualityLoading.value = true;
  try {
    const params = {};
    if (from.value) params.from = from.value;
    if (to.value) params.to = to.value;
    if (kbId.value) params.kbId = kbId.value;
    const res = await getSearchQuality(params);
    if (res.data?.code === '200') quality.value = res.data.data || {};
    else message.error(res.data?.msg || '查询失败');
  } catch (e) {
    message.error(e?.response?.data?.message || '查询失败');
  } finally {
    qualityLoading.value = false;
  }
}

const pct = (v) => (Number(v || 0) * 100).toFixed(1);
const qualityMetrics = computed(() => {
  const q = quality.value || {};
  return [
    { key: 'total', label: '参与查询数', value: q.totalSearches ?? 0, note: '统计区间内的检索请求' },
    { key: 'zero', label: '零结果查询', value: q.zeroResultSearches ?? 0, suffix: '', note: `零结果率 ${pct(q.zeroResultRate)}%` },
    { key: 'noans', label: '证据不足', value: q.noAnswerSearches ?? 0, note: `占比 ${pct(q.noAnswerRate)}%` },
    { key: 'lat', label: '平均耗时', value: Number(q.avgLatencyMs || 0).toFixed(0), suffix: ' ms', note: '端到端平均响应' },
    { key: 'score', label: '平均最高分', value: q.avgTopScore == null ? '—' : Number(q.avgTopScore).toFixed(3), note: '融合后 top 分' },
  ];
});
const distributions = computed(() => [
  { title: '检索模式分布', data: quality.value?.searchModeDistribution || {} },
  { title: '召回来源分布', data: quality.value?.recallSourceDistribution || {} },
]);

const retentionPolicy = ref({});
const retentionRunning = ref(false);
const retentionResult = ref(null);

const GB = 1073741824;
function fmtGb(bytes) {
  if (bytes == null) return '—';
  const n = Number(bytes) / GB;
  return n.toFixed(n % 1 === 0 ? 0 : 2);
}

// ===== 团队存储额度 =====
const teamQuotas = ref([]);
const teamQuotaLoading = ref(false);
const quotaSaving = ref(false);
const editingTeamId = ref(null);
const quotaEditGb = ref(0);
const teamQuotaColumns = [
  { title: '团队', key: 'teamName', width: '28%' },
  { title: '存储额度', key: 'quota', width: '20%' },
  { title: '已用 / 使用率', key: 'used', width: '34%' },
  { title: '操作', key: 'action', width: '18%' },
];

async function loadTeamQuotas() {
  teamQuotaLoading.value = true;
  try {
    const res = await getTeamStorageQuotas();
    if (res.data?.code === '200') teamQuotas.value = res.data.data?.teams || [];
    else message.error(res.data?.msg || '查询团队额度失败');
  } catch (e) {
    message.error(e?.response?.data?.message || '查询团队额度失败');
  } finally {
    teamQuotaLoading.value = false;
  }
}

function startTeamQuotaEdit(record) {
  editingTeamId.value = record.teamId;
  quotaEditGb.value = fmtGb(record.quotaBytes) === '—' ? 0 : Number(fmtGb(record.quotaBytes));
}

async function saveTeamQuota(record) {
  quotaSaving.value = true;
  try {
    const gb = Number(quotaEditGb.value);
    if (!Number.isFinite(gb) || gb < 0) { message.error('额度必须是非负数字'); return; }
    const res = await updateTeamStorageQuota({ teamId: record.teamId, quotaBytes: Math.round(gb * GB) });
    if (res.data?.code === '200') {
      message.success('团队额度已保存并即时生效');
      editingTeamId.value = null;
      await loadTeamQuotas();
    } else {
      message.error(res.data?.msg || '保存失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '保存失败');
  } finally {
    quotaSaving.value = false;
  }
}

async function loadPolicies() {
  try {
    const [q, r] = await Promise.all([loadTeamQuotas(), getRetentionPolicy()]);
    if (r?.data?.code === '200') retentionPolicy.value = r.data.data || {};
  } catch { /* 静默：无权限时接口会返回 403 */ }
}

// ===== 扩容申请（平台管理员处理） =====
const reqFilter = ref('PENDING');
const quotaRequests = ref([]);
const reqLoading = ref(false);
const reqDeciding = ref(null);
const reqColumns = [
  { title: '团队 / 申请人', key: 'team', width: '22%' },
  { title: '额度调整', key: 'quota', width: '18%' },
  { title: '状态', key: 'status', width: '10%' },
  { title: '申请原因', key: 'reason', width: '28%' },
  { title: '提交时间', dataIndex: 'createdAt', key: 'createdAt', width: '14%' },
  { title: '操作', key: 'action', width: '18%' },
];
function reqStatusLabel(s) { return ({ PENDING: '待处理', APPROVED: '已批准', REJECTED: '已驳回' })[s] || s; }
function reqStatusColor(s) { return ({ PENDING: 'processing', APPROVED: 'success', REJECTED: 'error' })[s] || 'default'; }

async function loadQuotaRequests() {
  reqLoading.value = true;
  try {
    const status = reqFilter.value === 'ALL' ? null : reqFilter.value;
    const res = await listQuotaRequests(status);
    if (res.data?.code === '200') quotaRequests.value = res.data.data?.requests || [];
    else message.error(res.data?.msg || '查询申请失败');
  } catch (e) {
    message.error(e?.response?.data?.message || '查询申请失败');
  } finally {
    reqLoading.value = false;
  }
}

async function decideRequest(record, action, note) {
  reqDeciding.value = record.id;
  try {
    const res = action === 'approve'
      ? await approveQuotaRequest(record.id, {})
      : await rejectQuotaRequest(record.id, { decisionNote: note });
    if (res.data?.code === '200') {
      message.success(action === 'approve' ? '已批准，团队额度已即时生效' : '已驳回');
      await loadQuotaRequests();
      await loadTeamQuotas();
    } else {
      message.error(res.data?.msg || '处理失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '处理失败');
  } finally {
    reqDeciding.value = null;
  }
}

const rejectOpen = ref(false);
const rejectTarget = ref(null);
const rejectNote = ref('');
function openReject(record) {
  rejectTarget.value = record;
  rejectNote.value = '';
  rejectOpen.value = true;
}
async function doReject() {
  if (!rejectTarget.value) return;
  await decideRequest(rejectTarget.value, 'reject', rejectNote.value || null);
  rejectOpen.value = false;
}

async function triggerRetention() {
  retentionRunning.value = true;
  try {
    const res = await runRetentionOnce();
    if (res.data?.code === '200') {
      retentionResult.value = res.data.data;
      message.success('保留期策略已执行一轮');
    } else {
      message.error(res.data?.msg || '执行失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '执行失败');
  } finally {
    retentionRunning.value = false;
  }
}

const POLICY_LABELS = {
  enabled: '总开关', archiveEnabled: '自动归档', purgeEnabled: '自动清理',
  staleThreshold: '新鲜度阈值', archiveAfterStaleDays: '连续 STALE 天数阈值',
  batchSize: '单次批处理上限', purgeGraceDays: '清理宽限期（天）',
  quotaEnabled: '配额治理开关', defaultMode: '默认超限动作',
  teamKbCountLimit: '团队知识库数上限', kbItemCountLimit: '单库文档数上限',
  kbStorageBytesLimit: '单库存储上限（字节）', teamDailyUploadCountLimit: '团队每日上传上限',
};
function policyLabel(k) { return POLICY_LABELS[k] || k; }
function formatValue(v) {
  if (typeof v === 'boolean') return v ? '开启' : '关闭';
  if (v == null) return '—';
  return String(v);
}

const configItems = ref([]);
const configLoading = ref(false);
const configSavingKey = ref(null);

async function loadConfig() {
  configLoading.value = true;
  try {
    const res = await getConfigItems();
    if (res.data?.code === '200') configItems.value = res.data.data?.items || [];
  } catch { /* 静默 */ }
  finally { configLoading.value = false; }
}

async function onConfigChange(item, value) {
  if (value === item.value) return;
  configSavingKey.value = item.key;
  try {
    const res = await setConfigItem(item.key, value);
    if (res.data?.code === '200') {
      item.value = res.data.data?.value ?? value;
      item.overridden = true;
      message.success(`「${item.name}」已更新，即时生效`);
    } else {
      message.error(res.data?.msg || '更新失败');
      await loadConfig();
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '更新失败');
    await loadConfig();
  } finally {
    configSavingKey.value = null;
  }
}

const reindexForm = ref({ kbId: null, reviewStatus: '', lastId: 0, maxItems: 500 });
const reindexLoading = ref(false);
const reindexResult = ref(null);

function confirmReindex() {
  const parts = [];
  if (reindexForm.value.kbId) parts.push(`知识库 ${reindexForm.value.kbId}`);
  else parts.push('全部知识库');
  if (reindexForm.value.reviewStatus) parts.push(`审批态 ${reindexForm.value.reviewStatus}`);
  Modal.confirm({
    title: '确认发起全量重建索引？',
    content: `范围：${parts.join('，')}；本批最多 ${reindexForm.value.maxItems} 条。该操作会提交大量异步任务，请确认已完成备份。`,
    okText: '确认执行',
    okType: 'danger',
    cancelText: '取消',
    onOk: doReindex,
  });
}

async function doReindex() {
  reindexLoading.value = true;
  try {
    const params = {
      confirm: true,
      lastId: reindexForm.value.lastId || 0,
      maxItems: reindexForm.value.maxItems || 500,
    };
    if (reindexForm.value.kbId) params.kbId = reindexForm.value.kbId;
    if (reindexForm.value.reviewStatus) params.reviewStatus = reindexForm.value.reviewStatus;
    const res = await reindexAllItems(params);
    if (res.data?.code === '200') {
      reindexResult.value = res.data.data;
      message.success('重建任务已提交');
    } else {
      message.error(res.data?.msg || '提交失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '提交失败');
  } finally {
    reindexLoading.value = false;
  }
}

const traceId = ref('');
const traceView = ref(null);
const traceLoading = ref(false);
const logColumns = [
  { title: '查询', dataIndex: 'queryText', key: 'queryText', ellipsis: true },
  { title: '结果数', dataIndex: 'resultCount', key: 'resultCount', width: 70 },
  { title: '耗时', dataIndex: 'latencyMs', key: 'latencyMs', width: 70 },
  { title: '缓存', dataIndex: 'cacheStatus', key: 'cacheStatus', width: 80 },
];
const auditColumns = [
  { title: '动作', dataIndex: 'action', key: 'action' },
  { title: '结果', dataIndex: 'outcome', key: 'outcome', width: 80 },
  { title: '角色', dataIndex: 'actorRole', key: 'actorRole', width: 90 },
];

async function loadTrace() {
  if (!traceId.value) { message.warning('请输入 traceId'); return; }
  traceLoading.value = true;
  try {
    const res = await getTraceView(traceId.value);
    if (res.data?.code === '200') traceView.value = res.data.data || {};
    else message.error(res.data?.msg || '查询失败');
  } catch (e) {
    message.error(e?.response?.data?.message || '查询失败');
  } finally {
    traceLoading.value = false;
  }
}

function pretty(v) {
  try { return JSON.stringify(v, null, 2); } catch { return String(v); }
}

function loadTab(key) {
  if (key === 'quality') loadQuality();
  else if (key === 'quota' || key === 'retention') loadPolicies();
  else if (key === 'quotaRequests') loadQuotaRequests();
  else if (key === 'config') loadConfig();
}
watch(activeTab, loadTab);
onMounted(() => loadTab(activeTab.value));
</script>

<style lang="less" scoped>
.ops-page { max-width: 1240px; }
.solo-tabs :deep(.ant-tabs-nav) { display: none; }
.ops-banner { display: flex; align-items: center; gap: 9px; padding: 10px 14px; border-radius: 8px;
  background: #fbf6ea; border: 1px solid #f0e2bd; color: #8a6d2f; font-size: 12.5px; margin-bottom: 14px;
  svg { width: 16px; height: 16px; flex: 0 0 16px; }
}
.ops-toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.field-label { font-size: 12px; color: var(--ink-500); }
.dash { font-size: 12px; color: var(--ink-500); }
.metric-grid { display: grid; grid-template-columns: repeat(5, 1fr); gap: 12px; margin-bottom: 14px; }
.metric-cell { background: #fff; border: 1px solid var(--line); border-radius: 10px; padding: 14px 16px; }
.mc-label { font-size: 12px; color: var(--ink-500); }
.mc-value { font-size: 22px; font-weight: 600; color: var(--ink-900); margin: 6px 0 4px; }
.mc-suffix { font-size: 12px; color: var(--ink-500); font-weight: 400; margin-left: 2px; }
.mc-note { font-size: 11px; color: var(--ink-500); }
.ops-card { border-radius: 10px; margin-bottom: 14px; :deep(.ant-card-body) { padding: 16px 18px; } }
.dist-row { display: flex; gap: 14px; padding: 7px 0; border-bottom: 1px solid var(--line); &:last-child { border-bottom: none; } }
.dist-title { width: 110px; flex: 0 0 110px; font-size: 12px; color: var(--ink-700); }
.dist-items { display: flex; flex-wrap: wrap; gap: 6px; }
.dist-foot { font-size: 11px; color: var(--ink-500); margin-top: 10px; }
.kv-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 2px 24px; }
.kv-item { display: flex; justify-content: space-between; gap: 12px; font-size: 12px; padding: 6px 0; border-bottom: 1px dashed var(--line); }
.kv-k { color: var(--ink-500); }
.kv-v { color: var(--ink-900); font-weight: 500; text-align: right; }
.card-foot { font-size: 11px; color: var(--ink-500); margin-top: 12px; line-height: 1.6; }
.card-actions { display: flex; align-items: center; gap: 12px; margin-top: 14px; }
.result-alert { margin-top: 12px; }
.quota-form { margin-top: 6px; max-width: 560px; }
.field-hint { display: block; color: var(--ink-500); font-size: 11px; line-height: 1.5; margin-top: 2px; }
.apply-tip { background: #f0f6f2; border: 1px solid #d9e9df; color: #3c6650; border-radius: 6px; padding: 9px 12px; font-size: 12.5px; line-height: 1.6; }
.muted { color: var(--ink-500); font-size: 12px; }
.config-empty { padding: 16px 0; text-align: center; }
.config-intro { background: #f0f6f2; border: 1px solid #d9e9df; color: #3c6650; border-radius: 6px; padding: 9px 12px; font-size: 12.5px; line-height: 1.6; margin-bottom: 14px; }
.config-item-row { display: flex; align-items: flex-start; justify-content: space-between; gap: 20px; padding: 13px 2px; border-bottom: 1px solid var(--line); }
.config-item-row:last-child { border-bottom: none; }
.config-item-info { flex: 1; min-width: 0; }
.ci-name { font-size: 13.5px; font-weight: 600; color: var(--ink-900); display: flex; align-items: center; gap: 8px; }
.ci-tag { font-size: 11px; line-height: 18px; }
.ci-desc { font-size: 12px; color: var(--ink-600); line-height: 1.55; margin-top: 4px; }
.ci-key { font-size: 11px; color: var(--ink-500); margin-top: 5px; }
.ci-key code { font-size: 11px; }
.config-item-ctrl { flex: 0 0 auto; padding-top: 2px; min-width: 130px; display: flex; justify-content: flex-end; }
.ci-unit { color: var(--ink-500); font-size: 12px; }
.danger-card { border-color: #ffccc7; }
.danger-note { background: #fff2f0; border: 1px solid #ffccc7; color: #a8071a; font-size: 12px; line-height: 1.6; padding: 10px 12px; border-radius: 6px; margin-bottom: 14px; }
.json-block { background: #f6f8fa; border: 1px solid var(--line); border-radius: 6px; padding: 12px; font-size: 11.5px; line-height: 1.6; overflow: auto; max-height: 320px; margin: 12px 0 0; }
.trace-head { display: flex; justify-content: space-between; flex-wrap: wrap; gap: 10px; font-size: 12px; color: var(--ink-500); margin-bottom: 12px; }
.trace-cols { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.trace-title { font-size: 13px; font-weight: 600; color: var(--ink-900); margin-bottom: 8px; }
@media (max-width: 1000px) { .metric-grid { grid-template-columns: repeat(2, 1fr); } .kv-grid, .trace-cols { grid-template-columns: 1fr; } }
</style>

<template>
  <div class="ra-page">
    <a-tabs v-model:activeKey="activeTab" type="line">
      <!-- 概览指标 -->
      <a-tab-pane key="overview" tab="概览指标">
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

      <!-- 无结果词 -->
      <a-tab-pane key="missed" tab="无结果词">
        <a-row :gutter="16">
          <a-col :span="8"><a-statistic title="总搜索次数" :value="stats.totalSearches" /></a-col>
          <a-col :span="8"><a-statistic title="无结果搜索" :value="stats.zeroResultSearches" :value-style="{ color: '#ff4d4f' }" /></a-col>
          <a-col :span="8"><a-statistic title="命中率" :value="hitRate" suffix="%" :precision="1" /></a-col>
        </a-row>
        <a-card title="高频无结果搜索词（需要补充知识）" :bordered="false" style="margin-top:16px" size="small">
          <a-table :columns="missColumns" :data-source="stats.missedQueries" :pagination="false" row-key="query" size="middle">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'count'"><a-tag color="red">{{ record.count }} 次</a-tag></template>
              <template v-if="column.key === 'action'">
                <a-button size="small" @click="searchQuery(record.query)">搜一下</a-button>
              </template>
            </template>
          </a-table>
          <a-empty v-if="!stats.missedQueries?.length" description="暂无无结果搜索记录" style="margin:24px 0" />
        </a-card>
      </a-tab-pane>
    </a-tabs>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import { message } from 'ant-design-vue';
import { getSearchQuality } from '@/api';
import API from '@/api/request/platform';

const router = useRouter();
const activeTab = ref('overview');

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

// ===== 无结果词（原搜索统计） =====
const stats = ref({ totalSearches: 0, zeroResultSearches: 0, missedQueries: [] });
const hitRate = computed(() => {
  if (!stats.value.totalSearches) return 100;
  return ((1 - stats.value.zeroResultSearches / stats.value.totalSearches) * 100);
});
const missColumns = [
  { title: '搜索词', dataIndex: 'query', key: 'query' },
  { title: '次数', key: 'count', width: 100 },
  { title: '操作', key: 'action', width: 100 },
];
function searchQuery(q) { router.push(`/kb/1/search?q=${encodeURIComponent(q)}`); }
async function loadMissed() {
  try {
    const res = await API.get('/rag/system/search-stats');
    if (res.data?.code === '200') stats.value = res.data.data;
  } catch { /* ignore */ }
}

onMounted(() => {
  loadQuality();
  loadMissed();
});
</script>

<style lang="less" scoped>
.ra-page { max-width: 1240px; }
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
.muted { color: var(--ink-500); font-size: 12px; }
@media (max-width: 1000px) { .metric-grid { grid-template-columns: repeat(2, 1fr); } }
</style>

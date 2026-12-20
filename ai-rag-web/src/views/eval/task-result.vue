<template>
  <div class="eval-task-result-page">
    <PageBackButton fallback="/eval/task" />
    <!-- 面包屑 -->
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/eval/task">评测任务</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>{{ task.taskCode || '评测结果' }}</a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 任务基本信息 -->
    <div class="task-info" v-if="task.id">
      <a-descriptions :column="4" bordered size="small">
        <a-descriptions-item label="任务编码">{{ task.taskCode }}</a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-badge :status="statusBadge[task.taskStatus]?.badge || 'default'" />
          <span>{{ statusBadge[task.taskStatus]?.label || task.taskStatus }}</span>
        </a-descriptions-item>
        <a-descriptions-item label="进度">
          {{ task.completedCases || 0 }} / {{ task.totalCases || 0 }}
        </a-descriptions-item>
        <a-descriptions-item label="评测配置">
          <span v-if="parsedConfig">{{ parsedConfig.searchMode || 'hybrid' }} / Top{{ parsedConfig.topK || 20 }}</span>
          <span v-else>-</span>
        </a-descriptions-item>
        <a-descriptions-item label="创建时间">{{ formatTime(task.createdAt) }}</a-descriptions-item>
        <a-descriptions-item label="开始时间">{{ formatTime(task.startedAt) }}</a-descriptions-item>
        <a-descriptions-item label="完成时间">{{ formatTime(task.finishedAt) }}</a-descriptions-item>
        <a-descriptions-item label="错误信息">
          <span v-if="task.errorMessage" style="color: #ff4d4f">{{ task.errorMessage }}</span>
          <span v-else>-</span>
        </a-descriptions-item>
      </a-descriptions>
    </div>

    <!-- 聚合指标 -->
    <div class="section" style="margin-top: 24px" v-if="aggregateMetrics">
      <h3>聚合指标</h3>
      <a-row :gutter="16">
        <a-col :span="6" v-for="card in metricCards" :key="card.key">
          <a-card size="small" class="metric-card">
            <div class="metric-label">{{ card.label }}</div>
            <div class="metric-value" :style="{ color: card.color || '#333' }">{{ card.value }}</div>
          </a-card>
        </a-col>
      </a-row>
    </div>

    <!-- 基线操作（report-only） -->
    <div class="section" style="margin-top: 24px">
      <h3>基线</h3>
      <a-space wrap>
        <a-button type="primary" ghost :disabled="task.taskStatus !== 'completed'" @click="handlePromote">
          设为基线
        </a-button>
        <a-button :disabled="task.taskStatus !== 'completed'" @click="handleCompare">与基线比较</a-button>
        <a-tag v-if="!task.id || task.taskStatus !== 'completed'" color="default">
          仅已完成任务可 promote / 比较
        </a-tag>
      </a-space>

      <!-- 比较报告 -->
      <a-card v-if="compareReport" size="small" style="margin-top: 16px">
        <a-descriptions :column="2" size="small" bordered>
          <a-descriptions-item label="结论">
            <a-tag :color="compareVerdictColor(compareReport.verdict)">{{ compareReport.verdict }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="基线任务 ID">{{ compareReport.baselineTaskId || '-' }}</a-descriptions-item>
          <a-descriptions-item label="report-only">{{ compareReport.reportOnly ? '是' : '否' }}</a-descriptions-item>
          <a-descriptions-item label="说明">{{ compareReport.reason || '与基线对比（当前任务指标见上方聚合指标）' }}</a-descriptions-item>
        </a-descriptions>
      </a-card>
    </div>

    <!-- 门禁判定 -->
    <div class="section" style="margin-top: 24px" v-if="gateVerdict">
      <h3>质量门禁</h3>
      <a-card size="small">
        <a-descriptions :column="3" size="small" bordered>
          <a-descriptions-item label="门禁结论">
            <a-tag :color="gateTagColor">{{ gateVerdict.gateStatus || 'none' }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="是否阻断">
            <a-tag :color="gateVerdict.blocking ? 'red' : 'green'">
              {{ gateVerdict.blocking ? '阻断发布' : '不阻断' }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="任务状态">{{ gateVerdict.taskStatus || '-' }}</a-descriptions-item>
          <a-descriptions-item label="判定说明" :span="2">{{ gateVerdict.reason || '-' }}</a-descriptions-item>
          <a-descriptions-item label="代码溯源">
            <span :title="gateVerdict.provenanceChecksum || ''">
              {{ gateVerdict.provenanceChecksum ? gateVerdict.provenanceChecksum.slice(0, 12) + '…' : '-' }}
            </span>
          </a-descriptions-item>
        </a-descriptions>
        <div v-if="parsedGateReport" class="gate-report">
          <div class="gate-report-title">违例明细（gateReport）</div>
          <pre>{{ formatJson(parsedGateReport) }}</pre>
        </div>
      </a-card>
    </div>

    <!-- 逐用例结果表格 -->
    <div class="section" style="margin-top: 24px">
      <h3>逐用例结果</h3>
      <a-table
        :columns="resultColumns"
        :data-source="resultList"
        :loading="resultLoading"
        :pagination="resultPagination"
        row-key="id"
        @change="onResultTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'question'">
            <div style="max-width: 300px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap" :title="record.question">
              {{ record.question || '-' }}
            </div>
          </template>
          <template v-if="column.key === 'recallAt5'">
            <span v-if="record.recallAtK">
              {{ formatRecallAtK(record.recallAtK, 5) }}
            </span>
            <span v-else>-</span>
          </template>
          <template v-if="column.key === 'recallAt10'">
            <span v-if="record.recallAtK">
              {{ formatRecallAtK(record.recallAtK, 10) }}
            </span>
            <span v-else>-</span>
          </template>
          <template v-if="column.key === 'mrr'">
            <span v-if="record.mrr != null">{{ Number(record.mrr).toFixed(4) }}</span>
            <span v-else>-</span>
          </template>
          <template v-if="column.key === 'ndcgAt5'">
            <span v-if="record.ndcgAtK">
              {{ formatNdcgAtK(record.ndcgAtK, 5) }}
            </span>
            <span v-else>-</span>
          </template>
          <template v-if="column.key === 'recalledCount'">
            {{ record.recalledDocIds ? formatIdCount(record.recalledDocIds) : '-' }}
          </template>
          <template v-if="column.key === 'latencyMs'">
            <span v-if="record.latencyMs != null">{{ record.latencyMs }}ms</span>
            <span v-else>-</span>
          </template>
          <template v-if="column.key === 'errorMessage'">
            <a-tooltip v-if="record.errorMessage" :title="record.errorMessage">
              <a-tag color="red">错误</a-tag>
            </a-tooltip>
            <a-tag v-else color="green">正常</a-tag>
          </template>
          <template v-if="column.key === 'answerQuality'">
            <a-tag v-if="record.answerMetricsJson" color="blue">已评测</a-tag>
            <a-tag v-else-if="record.answerText" color="cyan">有回答</a-tag>
            <span v-else style="color: #ccc">-</span>
          </template>
          <template v-if="column.key === 'action'">
            <a v-if="record.answerText || record.answerMetricsJson" @click="openDrilldown(record)">查看</a>
            <span v-else style="color: #ccc">-</span>
          </template>
        </template>
      </a-table>
    </div>

    <!-- 逐用例 drill-down（答案 + 引用 + 证据） -->
    <a-modal
      v-model:visible="drilldownVisible"
      title="答案评测详情"
      width="820px"
      :footer="null"
      destroy-on-close
    >
      <a-descriptions v-if="drilldown" :column="2" size="small" bordered style="margin-bottom: 16px">
        <a-descriptions-item label="问题" :span="2">{{ drilldown.question || '-' }}</a-descriptions-item>
        <a-descriptions-item label="Token" :span="1">{{ drilldown.tokenCount ?? '-' }}</a-descriptions-item>
        <a-descriptions-item label="成本" :span="1">{{ drilldown.cost != null ? drilldown.cost : '-' }}</a-descriptions-item>
        <a-descriptions-item label="延迟" :span="1">{{ drilldown.latencyMs != null ? drilldown.latencyMs + 'ms' : '-' }}</a-descriptions-item>
        <a-descriptions-item label="失败类型" :span="1">{{ drilldown.failureType || '-' }}</a-descriptions-item>
      </a-descriptions>

      <a-divider style="margin: 12px 0">回答</a-divider>
      <div v-if="answerQuality && answerQuality.found" class="answer-quality-bar">
        <a-tag color="green">忠实度 {{ (answerQuality.faithfulness * 100).toFixed(0) }}%</a-tag>
        <a-tag color="red">幻觉率 {{ (answerQuality.hallucinationRate * 100).toFixed(0) }}%</a-tag>
        <a-tag color="blue">相关度 {{ (answerQuality.relevancy * 100).toFixed(0) }}%</a-tag>
        <a-tag v-if="answerQuality.selfBias" color="orange" title="判官与生成模型相同，存在自评偏差">自评偏差</a-tag>
      </div>
      <div class="answer-pane">{{ drilldown?.answerText || '（无回答）' }}</div>

      <a-divider style="margin: 12px 0">引用（citations）</a-divider>
      <div v-if="citationList.length" class="citation-pane">
        <a-tag v-for="(c, i) in citationList" :key="i" color="blue">{{ c }}</a-tag>
      </div>
      <span v-else style="color: #999">无引用</span>

      <a-divider style="margin: 12px 0">答案质量指标（answerMetrics）</a-divider>
      <pre v-if="drilldown?.answerMetricsJson" class="metrics-json">{{ formatJson(drilldown.answerMetricsJson) }}</pre>
      <span v-else style="color: #999">无</span>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from "vue";
import { useRoute } from "vue-router";
import { message } from "ant-design-vue";
import { getEvalTaskDetail, getEvalTaskResults, promoteEvalBaseline, compareEvalBaseline, getEvalGateVerdict } from "@/api";
import PageBackButton from "@/components/PageBackButton.vue";

const route = useRoute();
const taskId = route.params.taskId;

// 状态映射
const statusBadge = {
  pending: { badge: "default", label: "待执行", color: "default" },
  running: { badge: "processing", label: "执行中", color: "blue" },
  completed: { badge: "success", label: "已完成", color: "green" },
  failed: { badge: "error", label: "失败", color: "red" },
  cancelled: { badge: "warning", label: "已取消", color: "orange" },
};

// 任务信息
const task = ref({});

// 解析评测配置
const parsedConfig = computed(() => {
  const raw = task.value.evalConfig;
  if (!raw) return null;
  try {
    return typeof raw === "string" ? JSON.parse(raw) : raw;
  } catch {
    return null;
  }
});

// 评测模式（id 物理 ID / anchor 语义锚点）
const evalMode = computed(() => task.value.evalMode || (parsedConfig.value?.evalMode) || "id");

// 门禁判定结果
const gateVerdict = ref(null);
const gateTagColor = computed(() => {
  const s = gateVerdict.value?.gateStatus;
  if (s === "fail") return "red";
  if (s === "pass") return "green";
  if (s === "report_only") return "orange";
  return "default";
});
const parsedGateReport = computed(() => {
  const raw = gateVerdict.value?.gateReport;
  if (!raw) return null;
  try {
    return typeof raw === "string" ? JSON.parse(raw) : raw;
  } catch {
    return raw;
  }
});

// 聚合指标
const aggregateMetrics = ref(null);

function loadMetrics(raw) {
  if (!raw) return null;
  try {
    return typeof raw === "string" ? JSON.parse(raw) : raw;
  } catch {
    return null;
  }
}

// 指标卡片
const metricCards = computed(() => {
  const m = aggregateMetrics.value;
  if (!m) return [];
  const cards = [];
  const fmt = (v, digits) => {
    if (v == null) return "-";
    return (v * 100).toFixed(digits || 1) + "%";
  };
  const fmtDecimal = (v, digits) => {
    if (v == null) return "-";
    return Number(v).toFixed(digits || 3);
  };

  if (evalMode.value === "anchor") {
    // anchor 口径（eval_core.aggregate 的 overall）：hit@10 / recall@5 / recall@10 / mrr / ndcg@10
    const a = m.overall && typeof m.overall === "object" ? m.overall : m;
    if (a["hit@10"] != null) {
      cards.push({ key: "hit10", label: "Hit@10", value: fmt(a["hit@10"]), color: "#1677ff" });
    }
    if (a["recall@5"] != null) {
      cards.push({ key: "recall5", label: "Recall@5", value: fmt(a["recall@5"]), color: "#1677ff" });
    }
    if (a["recall@10"] != null) {
      cards.push({ key: "recall10", label: "Recall@10", value: fmt(a["recall@10"]), color: "#1677ff" });
    }
    if (a.mrr != null) {
      cards.push({ key: "mrr", label: "平均 MRR", value: fmtDecimal(a.mrr), color: "#52c41a" });
    }
    if (a["ndcg@10"] != null) {
      cards.push({ key: "ndcg10", label: "nDCG@10", value: fmtDecimal(a["ndcg@10"]), color: "#fa8c16" });
    }
  } else {
    // id 口径（既有 metrics.py）
    if (m.avgRecallAt5 != null) {
      cards.push({ key: "recall5", label: "平均 Recall@5", value: fmt(m.avgRecallAt5), color: "#1677ff" });
    }
    if (m.avgRecallAt10 != null) {
      cards.push({ key: "recall10", label: "平均 Recall@10", value: fmt(m.avgRecallAt10), color: "#1677ff" });
    }
    if (m.avgMRR != null) {
      cards.push({ key: "mrr", label: "平均 MRR", value: fmtDecimal(m.avgMRR), color: "#52c41a" });
    }
    if (m.avgNdcgAt5 != null) {
      cards.push({ key: "ndcg5", label: "平均 nDCG@5", value: fmt(m.avgNdcgAt5), color: "#fa8c16" });
    }
    if (m.avgNdcgAt10 != null) {
      cards.push({ key: "ndcg10", label: "平均 nDCG@10", value: fmt(m.avgNdcgAt10), color: "#fa8c16" });
    }
  }
  if (m.zeroResultRate != null) {
    cards.push({ key: "zeroResult", label: "零结果率", value: fmt(m.zeroResultRate), color: m.zeroResultRate > 0.1 ? "#ff4d4f" : "#52c41a" });
  }
  if (m.totalCases != null) {
    cards.push({ key: "total", label: "总用例数", value: m.totalCases, color: "#333" });
  }
  if (m.avgLatencyMs != null) {
    cards.push({ key: "latency", label: "平均延迟", value: `${Math.round(m.avgLatencyMs)}ms`, color: "#722ed1" });
  }
  return cards;
});

// 加载任务详情
async function loadTask() {
  try {
    const res = await getEvalTaskDetail(taskId);
    if (res && res.data.code === "200") {
      task.value = res.data.data || {};
      aggregateMetrics.value = loadMetrics(task.value.metricSummary);
    }
  } catch {
    message.error("加载任务详情失败");
  }
}

// 加载门禁判定（后端端点已存在，失败时静默——老数据可能没有门禁配置）
async function loadGateVerdict() {
  try {
    const res = await getEvalGateVerdict(taskId);
    if (res && res.data.code === "200") {
      gateVerdict.value = res.data.data || null;
    }
  } catch {
    gateVerdict.value = null;
  }
}

// 结果表格列
const resultColumns = [
  { title: "问题", key: "question", width: 300 },
  { title: "Recall@5", key: "recallAt5", width: 100 },
  { title: "Recall@10", key: "recallAt10", width: 100 },
  { title: "MRR", key: "mrr", width: 100 },
  { title: "nDCG@5", key: "ndcgAt5", width: 100 },
  { title: "召回数", key: "recalledCount", width: 80 },
  { title: "延迟", key: "latencyMs", width: 90 },
  { title: "答案评测", key: "answerQuality", width: 90 },
  { title: "状态", key: "errorMessage", width: 70 },
  { title: "操作", key: "action", width: 70, fixed: "right" },
];

const resultList = ref([]);
const resultLoading = ref(false);

const resultPagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

function formatTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function formatRecallAtK(raw, k) {
  try {
    const obj = typeof raw === "string" ? JSON.parse(raw) : raw;
    const val = obj[String(k)];
    if (val == null) return "-";
    return (val * 100).toFixed(1) + "%";
  } catch {
    return "-";
  }
}

function formatNdcgAtK(raw, k) {
  try {
    const obj = typeof raw === "string" ? JSON.parse(raw) : raw;
    const val = obj[String(k)];
    if (val == null) return "-";
    return Number(val).toFixed(4);
  } catch {
    return "-";
  }
}

function formatIdCount(raw) {
  if (!raw) return "0";
  try {
    const arr = typeof raw === "string" ? JSON.parse(raw) : raw;
    return Array.isArray(arr) ? arr.length : 0;
  } catch {
    return "0";
  }
}

// 逐用例 drill-down
const drilldownVisible = ref(false);
const drilldown = ref(null);

const citationList = computed(() => {
  if (!drilldown.value?.citations) return [];
  try {
    const raw = typeof drilldown.value.citations === "string"
      ? JSON.parse(drilldown.value.citations)
      : drilldown.value.citations;
    if (Array.isArray(raw)) return raw.map(String);
    if (raw && typeof raw === "object") return Object.values(raw).map(String);
    return [];
  } catch {
    return [];
  }
});

const answerQuality = computed(() => {
  if (!drilldown.value?.answerMetricsJson) return null;
  try {
    const raw = typeof drilldown.value.answerMetricsJson === "string"
      ? JSON.parse(drilldown.value.answerMetricsJson)
      : drilldown.value.answerMetricsJson;
    if (!raw || typeof raw !== "object") return null;
    return {
      faithfulness: raw.faithfulness ?? null,
      hallucinationRate: raw.hallucination_rate ?? null,
      relevancy: raw.answer_relevancy ?? null,
      selfBias: raw.judge_self_bias === true,
      found: raw.judge_found !== false,
      judgeModel: raw.judge_model || "",
    };
  } catch {
    return null;
  }
});

function openDrilldown(record) {
  drilldown.value = record;
  drilldownVisible.value = true;
}

function formatJson(raw) {
  try {
    const obj = typeof raw === "string" ? JSON.parse(raw) : raw;
    return JSON.stringify(obj, null, 2);
  } catch {
    return String(raw);
  }
}

// 加载结果列表
async function fetchResults() {
  resultLoading.value = true;
  try {
    const res = await getEvalTaskResults(taskId, {
      pageNo: resultPagination.current,
      pageSize: resultPagination.pageSize,
    });
    if (res && res.data.code === "200") {
      resultList.value = res.data.data?.list || [];
      resultPagination.total = Number(res.data.data?.total) || 0;
    }
  } catch {
    // ignore
  } finally {
    resultLoading.value = false;
  }
}

function onResultTableChange(pag) {
  resultPagination.current = pag.current;
  resultPagination.pageSize = pag.pageSize;
  fetchResults();
}

// 基线操作
const compareReport = ref(null);

async function handlePromote() {
  try {
    await promoteEvalBaseline(taskId);
    message.success("已设为基线");
  } catch {
    message.error("设置基线失败");
  }
}

async function handleCompare() {
  try {
    const res = await compareEvalBaseline(taskId);
    if (res && res.data.code === "200") {
      compareReport.value = res.data.data || null;
    }
  } catch {
    message.error("比较失败");
  }
}

function compareVerdictColor(verdict) {
  if (verdict === "not-comparable") return "default";
  return "blue";
}

onMounted(() => {
  loadTask();
  loadGateVerdict();
  fetchResults();
});
</script>

<style lang="less" scoped>
.eval-task-result-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.task-info {
  margin-bottom: 8px;
}

.section {
  h3 {
    margin: 0 0 16px;
    font-size: 16px;
    font-weight: 600;
  }
}

.metric-card {
  text-align: center;
  border-radius: 8px;

  .metric-label {
    font-size: 13px;
    color: #999;
    margin-bottom: 8px;
  }

  .metric-value {
    font-size: 24px;
    font-weight: bold;
  }
}

.answer-quality-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.answer-pane {
  padding: 12px;
  background: #f5f5f5;
  border-radius: 4px;
  white-space: pre-wrap;
  line-height: 1.8;
  max-height: 300px;
  overflow-y: auto;
}

.citation-pane {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.metrics-json {
  background: #f5f5f5;
  border-radius: 4px;
  padding: 12px;
  max-height: 300px;
  overflow-y: auto;
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 12px;
}

.gate-report {
  margin-top: 12px;

  .gate-report-title {
    font-size: 13px;
    font-weight: 600;
    margin-bottom: 6px;
  }

  pre {
    background: #f5f5f5;
    border-radius: 4px;
    padding: 12px;
    max-height: 240px;
    overflow-y: auto;
    white-space: pre-wrap;
    word-break: break-all;
    font-size: 12px;
    margin: 0;
  }
}
</style>

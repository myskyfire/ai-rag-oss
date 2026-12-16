<template>
  <div class="progress-timeline">
    <div v-if="!progress" class="empty">暂无进度数据</div>
    <template v-else>
      <div class="overview">
        <a-progress
          :percent="progress.progress || 0"
          :status="progressStatus"
          :stroke-color="progress.taskStatus === 'failed' ? '#ff4d4f' : undefined"
          size="small"
        />
        <div class="overview-meta">
          <span class="stage-label">{{ currentStageLabel }}</span>
          <span v-if="progress.stalled" class="stalled-tag">疑似卡住</span>
          <span class="status-text">{{ statusText }}</span>
        </div>
      </div>

      <a-alert
        v-if="progress.taskStatus === 'failed'"
        type="error"
        show-icon
        class="error-alert"
        :message="errorTitle"
        :description="progress.errorMessage || '处理失败，请重试上传'"
      />

      <a-timeline class="stage-list">
        <a-timeline-item
          v-for="stage in normalizedStages"
          :key="stage.stage"
          :color="stageColor(stage)"
        >
          <div class="stage-item">
            <div class="stage-head">
              <span class="stage-name">{{ stage.label }}</span>
              <span class="stage-state">{{ stageStateText(stage) }}</span>
              <span v-if="stage.durationMs != null" class="stage-duration">{{ formatDuration(stage.durationMs) }}</span>
            </div>
            <div v-if="stage.metrics && Object.keys(stage.metrics).length" class="stage-metrics">
              {{ formatMetrics(stage.metrics) }}
            </div>
            <div v-if="stage.errorMessage" class="stage-error">{{ stage.errorMessage }}</div>
          </div>
        </a-timeline-item>
      </a-timeline>
    </template>
  </div>
</template>

<script setup>
import { computed } from "vue";

const props = defineProps({
  progress: { type: Object, default: null },
});

// 保证所有阶段都展示，即使 Worker 还没上报到那一步
const ALL_STAGES = [
  { stage: "queued", label: "排队中" },
  { stage: "download", label: "下载文件" },
  { stage: "parse", label: "解析文档" },
  { stage: "clean", label: "文本清洗" },
  { stage: "chunk", label: "文本分块" },
  { stage: "embed", label: "生成向量" },
  { stage: "index", label: "写入索引" },
  { stage: "finalize", label: "完成收尾" },
];

const normalizedStages = computed(() => {
  const reported = new Map(
    (props.progress?.stages || []).map((s) => [s.stage, { ...s, label: s.stageLabel || s.stage }])
  );
  const taskStatus = props.progress?.taskStatus;
  return ALL_STAGES.map((def) => {
    const existing = reported.get(def.stage);
    if (existing) return existing;
    // 未上报的阶段：成功任务里视为跳过（已完成但无细粒度上报），否则待执行
    return {
      stage: def.stage,
      label: def.label,
      stageStatus: taskStatus === "success" ? "skipped" : "pending",
    };
  });
});

const currentStageLabel = computed(() => {
  return props.progress?.currentStageLabel || "准备中";
});

const statusText = computed(() => {
  const map = {
    pending: "待处理",
    processing: "处理中",
    success: "已完成",
    failed: "失败",
    cancelled: "已取消",
  };
  return map[props.progress?.taskStatus] || props.progress?.taskStatus || "-";
});

const progressStatus = computed(() => {
  const s = props.progress?.taskStatus;
  if (s === "success") return "success";
  if (s === "failed") return "exception";
  return "active";
});

const errorTitle = computed(() => {
  const stage = (props.progress?.stages || []).find((s) => s.stageStatus === "failed");
  return stage ? `${stage.stageLabel || stage.stage} 阶段失败` : "处理失败";
});

function stageColor(stage) {
  if (stage.stageStatus === "success") return "green";
  if (stage.stageStatus === "failed") return "red";
  if (stage.stageStatus === "running") return "blue";
  return "gray";
}

function stageStateText(stage) {
  const map = {
    success: "完成",
    failed: "失败",
    running: "进行中",
    skipped: "跳过",
    pending: "等待",
  };
  return map[stage.stageStatus] || stage.stageStatus || "";
}

function formatDuration(ms) {
  if (ms == null) return "";
  if (ms < 1000) return `${ms}ms`;
  if (ms < 60000) return `${(ms / 1000).toFixed(1)}s`;
  return `${Math.floor(ms / 60000)}m${Math.round((ms % 60000) / 1000)}s`;
}

function formatMetrics(metrics) {
  const labelMap = {
    characters: "字符",
    chunks: "块",
    vectors: "向量",
    dimension: "维度",
    qdrant: "Qdrant",
    opensearch: "OpenSearch",
    bytes: "字节",
    degraded: "降级",
    itemId: "文档",
    title: "标题",
    errorCode: "错误码",
  };
  return Object.entries(metrics)
    .filter(([, v]) => v !== null && v !== undefined && v !== "")
    .map(([k, v]) => `${labelMap[k] || k}: ${v}`)
    .join(" · ");
}
</script>

<style scoped>
.progress-timeline {
  padding: 4px 0;
}
.empty {
  color: #999;
  text-align: center;
  padding: 24px 0;
}
.overview {
  margin-bottom: 16px;
}
.overview-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
  font-size: 12px;
  color: #666;
}
.stage-label {
  font-weight: 600;
  color: #333;
}
.stalled-tag {
  color: #fa8c16;
  background: #fff7e6;
  border: 1px solid #ffd591;
  border-radius: 3px;
  padding: 0 5px;
}
.status-text {
  margin-left: auto;
}
.error-alert {
  margin-bottom: 16px;
}
.stage-list {
  margin-top: 4px;
}
.stage-item {
  font-size: 13px;
}
.stage-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
.stage-name {
  font-weight: 500;
}
.stage-state {
  color: #888;
  font-size: 12px;
}
.stage-duration {
  color: #aaa;
  font-size: 12px;
}
.stage-metrics {
  color: #888;
  font-size: 12px;
  margin-top: 2px;
}
.stage-error {
  color: #ff4d4f;
  font-size: 12px;
  margin-top: 2px;
}
</style>

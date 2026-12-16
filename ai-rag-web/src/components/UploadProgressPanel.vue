<template>
  <a-drawer
    v-model:open="visible"
    title="上传任务"
    placement="bottom"
    :height="panelHeight"
    :closable="true"
    @close="onClose"
  >
    <div class="upload-progress-panel">
      <div class="panel-toolbar">
        <span class="summary">
          共 {{ items.length }} 个 ·
          <b>{{ doneCount }}</b> 完成 ·
          <b class="processing">{{ processingCount }}</b> 处理中 ·
          <b v-if="failedCount" class="failed">{{ failedCount }}</b> 失败
        </span>
        <a-button type="link" size="small" @click="refresh">立即刷新</a-button>
      </div>

      <a-list :data-source="items" :loading="loading" size="small">
        <template #renderItem="{ item }">
          <a-list-item>
            <a-list-item-meta>
              <template #title>
                <span class="doc-title">{{ item.title || `文档 ${item.itemId}` }}</span>
                <a-tag v-if="item.stalled" color="orange" class="stall-tag">疑似卡住</a-tag>
              </template>
              <template #description>
                {{ statusText(item) }}<span v-if="item.currentStageLabel"> · {{ item.currentStageLabel }}</span>
              </template>
            </a-list-item-meta>
            <div class="progress-cell">
              <a-progress
                :percent="item.progress || 0"
                :status="progressStatus(item)"
                size="small"
                :style="{ width: '160px' }"
              />
            </div>
            <a slot="actions">
              <a-button type="link" size="small" @click="openTimeline(item)">时间线</a-button>
            </a>
          </a-list-item>
        </template>
      </a-list>
    </div>

    <a-drawer
      v-model:open="timelineOpen"
      :title="`处理时间线 · ${timelineItem?.title || ''}`"
      width="480"
      placement="right"
      :get-container="false"
      :style="{ position: 'absolute' }"
    >
      <DocumentProgressTimeline :progress="timelineItem" />
    </a-drawer>
  </a-drawer>
</template>

<script setup>
import { ref, computed, onBeforeUnmount } from "vue";
import { message } from "ant-design-vue";
import { getDocumentProgressBatch, getDocumentProgress } from "@/api";
import DocumentProgressTimeline from "./DocumentProgressTimeline.vue";

const props = defineProps({
  itemIds: { type: Array, default: () => [] },
});

const visible = ref(false);
const loading = ref(false);
const items = ref([]);
const timelineOpen = ref(false);
const timelineItem = ref(null);
let timer = null;

const POLL_INTERVAL = 2000;
const panelHeight = 380;

const doneCount = computed(() => items.value.filter((i) => ["success", "cancelled"].includes(i.taskStatus)).length);
const processingCount = computed(() => items.value.filter((i) => ["pending", "processing"].includes(i.taskStatus)).length);
const failedCount = computed(() => items.value.filter((i) => i.taskStatus === "failed").length);
const allSettled = computed(() => items.value.length > 0 && processingCount.value === 0);

function statusText(item) {
  const map = { pending: "待处理", processing: "处理中", success: "已完成", failed: "失败", cancelled: "已取消" };
  return map[item.taskStatus] || item.taskStatus || "-";
}

function progressStatus(item) {
  if (item.taskStatus === "success") return "success";
  if (item.taskStatus === "failed") return "exception";
  return "active";
}

async function refresh() {
  if (!props.itemIds.length) return;
  loading.value = true;
  try {
    const res = await getDocumentProgressBatch(props.itemIds);
    if (res.data?.code === "200") {
      items.value = Array.isArray(res.data.data) ? res.data.data : [];
      // 已全部结束则停止轮询
      if (allSettled.value) stopPolling();
    }
  } catch {
    // 轮询失败不打断面板
  } finally {
    loading.value = false;
  }
}

async function openTimeline(item) {
  timelineItem.value = item;
  timelineOpen.value = true;
  try {
    const res = await getDocumentProgress(item.itemId);
    if (res.data?.code === "200" && res.data.data) {
      timelineItem.value = res.data.data;
    }
  } catch {
    message.error("加载时间线失败");
  }
}

function startPolling() {
  stopPolling();
  refresh();
  timer = setInterval(refresh, POLL_INTERVAL);
}

function stopPolling() {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
}

function onClose() {
  stopPolling();
}

function open() {
  visible.value = true;
  startPolling();
}

onBeforeUnmount(stopPolling);

defineExpose({ open, refresh });
</script>

<style scoped>
.upload-progress-panel {
  max-width: 1100px;
}
.panel-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}
.summary {
  color: #666;
  font-size: 13px;
}
.summary .processing {
  color: #1890ff;
}
.summary .failed {
  color: #ff4d4f;
}
.doc-title {
  font-weight: 500;
}
.stall-tag {
  margin-left: 8px;
}
.progress-cell {
  display: flex;
  align-items: center;
}
</style>

<template>
  <a-modal
    :visible="visible"
    title="文档预审提示"
    :ok-text="okText"
    cancel-text="取消上传"
    :confirm-loading="loading"
    :closable="!loading"
    :mask-closable="false"
    @ok="onConfirm"
    @cancel="onCancel"
    :width="560"
  >
    <a-alert
      type="warning"
      show-icon
      style="margin-bottom: 16px"
      message="系统对文档做了快速预审，发现以下问题。请确认后再决定是否继续入库。"
    />

    <div class="scan-file">
      <span class="scan-file-label">当前文档</span>
      <span class="scan-file-name">{{ fileName || '未命名文档' }}</span>
    </div>

    <a-list size="small" :data-source="findings" bordered>
      <template #header><div class="scan-list-header">发现的问题（{{ findings.length }}）</div></template>
      <template #renderItem="{ item }">
        <a-list-item>
          <a-tag :color="severityColor(item.severity)" size="small">{{ typeLabel(item.type) }}</a-tag>
          <span class="scan-finding-msg">{{ item.message }}</span>
        </a-list-item>
      </template>
      <template #emptyText><a-empty description="无明细" :image="null" /></template>
    </a-list>

    <div class="scan-ack">
      <a-checkbox v-model:checked="acknowledged">
        我已知悉上述问题，确认继续上传并对内容质量负责
      </a-checkbox>
    </div>
    <div class="scan-hint">
      选择「取消上传」后，文档将退回草稿，已上传的文件会被清理；选择「继续」则按您的角色进入入库或审批流程，操作全程留痕。
    </div>
  </a-modal>
</template>

<script setup>
import { ref, computed, watch } from "vue";

const props = defineProps({
  visible: { type: Boolean, default: false },
  report: { type: Object, default: null },
  fileName: { type: String, default: "" },
  loading: { type: Boolean, default: false },
  okText: { type: String, default: "确认继续上传" },
});
const emit = defineEmits(["confirm", "cancel"]);

const acknowledged = ref(false);

const findings = computed(() => {
  const list = props.report?.findings;
  return Array.isArray(list) ? list : [];
});

watch(
  () => props.visible,
  (v) => { if (v) acknowledged.value = false; }
);

function onConfirm() {
  if (!acknowledged.value) return;
  emit("confirm");
}
function onCancel() {
  emit("cancel");
}

function severityColor(sev) {
  return sev === "blocker" ? "red" : sev === "warning" ? "orange" : "blue";
}
const TYPE_LABELS = {
  garbled_text: "乱码", empty_content: "空内容", control_chars: "控制字符",
  too_short: "内容过短", repetitive_content: "高度重复", low_version: "版本偏低",
  high_similarity: "相似度过高", other_version_exists: "存在其他版本",
};
function typeLabel(type) { return TYPE_LABELS[type] || type || "问题"; }
</script>

<style scoped>
.scan-file { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; }
.scan-file-label { color: #999; font-size: 13px; }
.scan-file-name { font-weight: 500; color: #333; }
.scan-list-header { font-weight: 600; color: #555; }
.scan-finding-msg { color: #444; font-size: 13px; }
.scan-ack { margin-top: 16px; padding: 12px; background: #fff7e6; border: 1px solid #ffd591; border-radius: 4px; }
.scan-hint { margin-top: 10px; color: #999; font-size: 12px; line-height: 1.6; }
</style>

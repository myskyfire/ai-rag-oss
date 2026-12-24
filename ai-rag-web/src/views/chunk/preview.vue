<template>
  <div class="chunk-preview-page">
    <div class="preview-nav-bar">
      <a-breadcrumb>
        <a-breadcrumb-item>
          <router-link to="/kb/list">知识库管理</router-link>
        </a-breadcrumb-item>
        <a-breadcrumb-item>
          <router-link :to="`/kb/${kbId}/items`">知识对象列表</router-link>
        </a-breadcrumb-item>
        <a-breadcrumb-item>切片预览</a-breadcrumb-item>
      </a-breadcrumb>
      <a-button size="small" @click="goBack">← 返回上一级</a-button>
    </div>

    <!-- 文档基本信息 -->
    <a-card v-if="itemInfo" title="文档信息" :bordered="false" style="margin-bottom: 16px">
      <a-descriptions :column="3" size="small">
        <a-descriptions-item label="文档名称">{{ itemInfo.itemTitle }}</a-descriptions-item>
        <a-descriptions-item label="切片数量">{{ chunks.length }}</a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-tag :color="statusMap[itemInfo.itemStatus]?.color">
            {{ statusMap[itemInfo.itemStatus]?.label || itemInfo.itemStatus }}
          </a-tag>
        </a-descriptions-item>
      </a-descriptions>
    </a-card>

    <!-- 切片列表 -->
    <a-card title="切片分段预览" :bordered="false">
      <template #extra>
        <a-space>
          <a-button size="small" @click="expandAll">全部展开</a-button>
          <a-button size="small" @click="collapseAll">全部收起</a-button>
        </a-space>
      </template>

      <a-collapse v-model:activeKey="activeKeys" accordion>
        <a-collapse-panel
          v-for="(chunk, idx) in chunks"
          :key="chunk.id || idx"
        >
          <template #header>
            <div class="chunk-header">
              <span class="chunk-idx">#{{ idx + 1 }}</span>
              <span class="chunk-preview">{{ getFirstLine(chunk.chunkText) }}</span>
              <span class="chunk-tokens">{{ chunk.tokenCount || 0 }} tokens</span>
              <a-space class="chunk-actions" @click.stop>
                <a-button
                  type="link"
                  size="small"
                  @click="openRevisionDrawer(chunk)"
                >
                  历史
                </a-button>
                <a-button
                  type="link"
                  size="small"
                  @click="openEditDialog(chunk)"
                >
                  编辑
                </a-button>
                <a-popconfirm
                  title="确定删除该切片？"
                  @confirm="handleDeleteChunk(chunk.id)"
                >
                  <a-button type="link" size="small" danger>
                    删除
                  </a-button>
                </a-popconfirm>
              </a-space>
            </div>
          </template>
          <div class="chunk-text">{{ chunk.chunkText }}</div>
        </a-collapse-panel>
      </a-collapse>

      <a-empty v-if="!chunks.length && !loading" description="暂无切片数据" />
    </a-card>

    <!-- 编辑切片弹窗 -->
    <a-modal
      v-model:visible="editVisible"
      title="编辑切片"
      width="680px"
      @ok="handleEditSave"
      :confirm-loading="editSaving"
    >
      <a-form :label-col="{ span: 4 }" :wrapper-col="{ span: 20 }">
        <a-form-item label="切片内容">
          <a-textarea
            v-model:value="editForm.chunkText"
            :rows="12"
            placeholder="请输入切片文本内容"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-drawer
      v-model:visible="revisionVisible"
      title="切片修订历史"
      width="720"
      :body-style="{ paddingBottom: '16px' }"
    >
      <a-spin :spinning="revisionLoading">
        <a-empty v-if="!revisions.length" description="暂无历史快照" />
        <a-timeline v-else>
          <a-timeline-item v-for="rev in revisions" :key="rev.id">
            <div class="revision-item">
              <div class="revision-meta">
                <span>快照 #{{ rev.id }}</span>
                <span>{{ formatRevisionTime(rev.createdAt) }}</span>
              </div>
              <div class="revision-text">{{ rev.chunkText }}</div>
              <a-space style="margin-top: 8px">
                <a-button
                  size="small"
                  @click="toggleDiff(rev.id)"
                >
                  {{ diffRevisionId === rev.id ? "收起对比" : "对比当前" }}
                </a-button>
                <a-popconfirm
                  title="确定回滚到该快照？"
                  @confirm="handleRollbackRevision(rev.id)"
                >
                  <a-button size="small" type="primary" :loading="rollbackLoading && rollbackRevisionId === rev.id">
                    回滚到此版本
                  </a-button>
                </a-popconfirm>
              </a-space>
              <div v-if="diffRevisionId === rev.id" class="diff-panel">
                <div class="diff-legend">
                  <span class="diff-legend-del">红色 = 当前已删除（本快照有）</span>
                  <span class="diff-legend-ins">绿色 = 当前新增（本快照无）</span>
                </div>
                <pre class="diff-body"><template v-for="(seg, si) in diffSegments" :key="si"><span v-if="seg.type === 'del'" class="diff-del">{{ seg.text }}</span><span v-else-if="seg.type === 'ins'" class="diff-ins">{{ seg.text }}</span><template v-else>{{ seg.text }}</template></template></pre>
              </div>
            </div>
          </a-timeline-item>
        </a-timeline>
      </a-spin>
    </a-drawer>
  </div>
</template>

<script setup>
import { ref, onMounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { message } from "ant-design-vue";
import {
  getItemDetail,
  getItemChunks,
  updateChunk,
  deleteChunk,
  getChunkRevisions,
  rollbackChunk,
} from "@/api";

const route = useRoute();
const router = useRouter();
const kbId = route.params.kbId;
const itemId = route.params.itemId;

// 返回上一级：优先回浏览器历史（即从哪个页面点进来的），无历史时回知识对象列表
function goBack() {
  if (window.history.state?.back) {
    router.back();
  } else {
    router.push(`/kb/${kbId}/items`);
  }
}

const statusMap = {
  active: { color: "green", label: "生效中" },
  draft: { color: "blue", label: "草稿" },
  failed: { color: "red", label: "失败" },
  archived: { color: "default", label: "已归档" },
};

const loading = ref(false);
const itemInfo = ref(null);
const chunks = ref([]);
const activeKeys = ref([]);

// 编辑相关
const editVisible = ref(false);
const editSaving = ref(false);
const editForm = ref({ id: "", chunkText: "" });

// 历史修订相关
const revisionVisible = ref(false);
const revisionLoading = ref(false);
const revisions = ref([]);
const currentChunkId = ref(null);
const currentChunkText = ref("");
const rollbackLoading = ref(false);
const rollbackRevisionId = ref(null);
const diffRevisionId = ref(null);
const diffSegments = ref([]);

async function loadItem() {
  try {
    const res = await getItemDetail(itemId);
    if (res.data.code === "200") itemInfo.value = res.data.data;
  } catch {
    message.error("加载文档信息失败");
  }
}

async function loadChunks() {
  loading.value = true;
  try {
    const res = await getItemChunks(itemId, { pageSize: 200 });
    if (res.data.code === "200") chunks.value = res.data.data.list || [];
  } catch {
    message.error("加载切片失败");
  } finally {
    loading.value = false;
  }
}

function getFirstLine(text) {
  return (text || "").substring(0, 80) + ((text || "").length > 80 ? "..." : "");
}

function expandAll() {
  activeKeys.value = chunks.value.map((c) => c.id);
}

function collapseAll() {
  activeKeys.value = [];
}

function openEditDialog(chunk) {
  editForm.value = { id: chunk.id, chunkText: chunk.chunkText };
  editVisible.value = true;
}

function formatRevisionTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

async function openRevisionDrawer(chunk) {
  currentChunkId.value = chunk.id;
  currentChunkText.value = chunk.chunkText || "";
  revisionVisible.value = true;
  revisionLoading.value = true;
  revisions.value = [];
  diffRevisionId.value = null;
  diffSegments.value = [];
  try {
    const res = await getChunkRevisions(itemId, chunk.id);
    if (res.data.code === "200") {
      revisions.value = res.data.data || [];
    }
  } catch {
    message.error("加载修订历史失败");
  } finally {
    revisionLoading.value = false;
  }
}

// LCS diff：把「快照文本 → 当前文本」的差异切成 del/ins/equal 段
function computeDiff(oldText, newText) {
  const a = Array.from(oldText || "");
  const b = Array.from(newText || "");
  const n = a.length;
  const m = b.length;
  const dp = Array.from({ length: n + 1 }, () => new Array(m + 1).fill(0));
  for (let i = 1; i <= n; i++) {
    for (let j = 1; j <= m; j++) {
      dp[i][j] = a[i - 1] === b[j - 1]
        ? dp[i - 1][j - 1] + 1
        : Math.max(dp[i - 1][j], dp[i][j - 1]);
    }
  }
  const segments = [];
  let i = n;
  let j = m;
  const push = (type, text) => {
    if (!text) return;
    if (segments.length && segments[segments.length - 1].type === type) {
      segments[segments.length - 1].text = text + segments[segments.length - 1].text;
    } else {
      segments.unshift({ type, text });
    }
  };
  while (i > 0 || j > 0) {
    if (i > 0 && j > 0 && a[i - 1] === b[j - 1]) {
      push("equal", a[i - 1]);
      i--;
      j--;
    } else if (j > 0 && (i === 0 || dp[i][j - 1] >= dp[i - 1][j])) {
      push("ins", b[j - 1]); // 当前文本新增（本快照无）
      j--;
    } else {
      push("del", a[i - 1]); // 快照有、当前已删除
      i--;
    }
  }
  return segments;
}

function toggleDiff(revId) {
  if (diffRevisionId.value === revId) {
    diffRevisionId.value = null;
    diffSegments.value = [];
    return;
  }
  const rev = revisions.value.find((r) => r.id === revId);
  if (!rev) return;
  diffSegments.value = computeDiff(rev.chunkText || "", currentChunkText.value || "");
  diffRevisionId.value = revId;
}

async function handleRollbackRevision(revisionId) {
  if (!currentChunkId.value) return;
  rollbackLoading.value = true;
  rollbackRevisionId.value = revisionId;
  try {
    await rollbackChunk(itemId, currentChunkId.value, revisionId);
    message.success("已提交回滚任务");
    revisionVisible.value = false;
    loadChunks();
  } catch {
    message.error("回滚失败");
  } finally {
    rollbackLoading.value = false;
    rollbackRevisionId.value = null;
  }
}

async function handleEditSave() {
  editSaving.value = true;
  try {
    await updateChunk(itemId, editForm.value.id, { chunkText: editForm.value.chunkText });
    message.success("保存成功");
    editVisible.value = false;
    loadChunks();
  } catch {
    message.error("保存失败");
  } finally {
    editSaving.value = false;
  }
}

async function handleDeleteChunk(chunkId) {
  try {
    await deleteChunk(itemId, chunkId);
    message.success("删除成功");
    loadChunks();
  } catch {
    message.error("删除失败");
  }
}

onMounted(() => {
  loadItem();
  loadChunks();
});
</script>

<style lang="less" scoped>
.chunk-preview-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.preview-nav-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

// ant-design-vue 的 collapse header-text 是 flex item，默认 min-width:auto 会被长文本撑开，
// 导致内层 .chunk-preview 的 ellipsis 失效、右侧 tokens/操作按钮被挤出容器。
:deep(.ant-collapse-header-text) {
  min-width: 0;
  overflow: hidden;
}

// 展开态切片正文：长文本及无空格的英文串/URL 都能折行，不撑破卡片
.chunk-text {
  white-space: pre-wrap;
  word-break: break-word;
  overflow-wrap: anywhere;
  line-height: 1.7;
}

.chunk-header {
  display: flex;
  align-items: center;
  width: 100%;
  min-width: 0;
  gap: 12px;
  overflow: hidden;

  .chunk-idx {
    font-weight: bold;
    color: #1677ff;
    min-width: 32px;
    flex-shrink: 0;
  }

  .chunk-preview {
    flex: 1;
    // 关键：flex item 默认 min-width:auto 无法收缩，省略号不生效、内容溢出
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    color: #666;
    font-size: 13px;
  }

  .chunk-tokens {
    font-size: 12px;
    color: #999;
    white-space: nowrap;
    flex-shrink: 0;
  }

  .chunk-actions {
    margin-left: auto;
    flex-shrink: 0;
  }
}

.revision-item {
  padding: 8px 0;

  .revision-meta {
    display: flex;
    justify-content: space-between;
    font-size: 12px;
    color: #999;
    margin-bottom: 8px;
  }

  .revision-text {
    padding: 12px;
    background: #fafafa;
    border-radius: 4px;
    white-space: pre-wrap;
    word-break: break-all;
    line-height: 1.7;
    font-size: 13px;
  }

  .diff-panel {
    margin-top: 12px;
    border: 1px solid #f0f0f0;
    border-radius: 4px;
    overflow: hidden;

    .diff-legend {
      display: flex;
      gap: 16px;
      padding: 8px 12px;
      background: #fafafa;
      border-bottom: 1px solid #f0f0f0;
      font-size: 12px;
      color: #666;

      .diff-legend-del {
        color: #cf1322;
      }

      .diff-legend-ins {
        color: #389e0d;
      }
    }

    .diff-body {
      margin: 0;
      padding: 12px;
      white-space: pre-wrap;
      word-break: break-all;
      line-height: 1.7;
      font-size: 13px;
      background: #fff;

      .diff-del {
        background: #ffd8df;
        color: #cf1322;
        text-decoration: line-through;
      }

      .diff-ins {
        background: #d9f7be;
        color: #389e0d;
      }
    }
  }
}
</style>

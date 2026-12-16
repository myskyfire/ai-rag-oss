<template>
  <div class="datasource-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>数据源管理</a-breadcrumb-item>
    </a-breadcrumb>

    <a-alert
      message="支持同步：URL 网页、Confluence 页面。凭据仅加密保存，编辑时不回显密钥。"
      type="info"
      show-icon
      closable
      style="margin-bottom: 16px"
    />

    <div class="page-header">
      <h2>外部数据源</h2>
      <a-button type="primary" @click="showCreateModal">+ 新增数据源</a-button>
    </div>

    <a-table :columns="columns" :data-source="list" :loading="loading" row-key="id">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'sourceType'">
          <a-tag :color="sourceTypeMeta[record.sourceType]?.color || 'default'">
            {{ sourceTypeMeta[record.sourceType]?.label || record.sourceType }}
          </a-tag>
        </template>
        <template v-if="column.key === 'docUrl'">
          {{ getResourceLabel(record) }}
        </template>
        <template v-if="column.key === 'status'">
          <a-tag :color="record.status === 'active' ? 'green' : 'default'">
            {{ record.status === "active" ? "启用" : "停用" }}
          </a-tag>
        </template>
        <template v-if="column.key === 'lastRun'">
          <span v-if="syncRuns[record.id]">
            {{ syncRuns[record.id].status }} · {{ syncRuns[record.id].runCode }}
          </span>
          <span v-else>-</span>
        </template>
        <template v-if="column.key === 'action'">
          <a-space>
            <a v-if="sourceTypeMeta[record.sourceType]?.syncable !== false" @click="handleSync(record.id)">同步</a>
            <a-tooltip v-else title="该类型连接器暂不支持同步"><a disabled>同步</a></a-tooltip>
            <a @click="showRunHistory(record)">同步历史</a>
            <a @click="showEditModal(record)">编辑</a>
            <a-popconfirm title="确定删除？" @confirm="handleDelete(record.id)">
              <a style="color: #ff4d4f">删除</a>
            </a-popconfirm>
          </a-space>
        </template>
      </template>
    </a-table>

    <a-drawer v-model:visible="runDrawerVisible" title="同步批次历史" width="720" @close="closeRunDrawer">
      <a-spin :spinning="runHistoryLoading">
        <a-descriptions v-if="selectedSource" size="small" :column="2" style="margin-bottom: 16px">
          <a-descriptions-item label="数据源">{{ selectedSource.sourceName }}</a-descriptions-item>
          <a-descriptions-item label="当前状态">{{ selectedRun?.status || "-" }}</a-descriptions-item>
        </a-descriptions>
        <a-table :columns="runColumns" :data-source="runHistory" :pagination="false" row-key="id" size="small">
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'status'">
              <a-tag :color="runStatusColor(record.status)">{{ record.status }}</a-tag>
              <div v-if="record.phase" class="run-phase">{{ record.phase }} · {{ record.progressPercent ?? 0 }}%</div>
            </template>
            <template v-else-if="column.key === 'counts'">
              {{ `总 ${record.totalItems || 0} / 新 ${record.createdCount || 0} / 更 ${record.updatedCount || 0} / 未变 ${record.unchangedCount || 0} / 失败 ${record.failedCount || 0}` }}
            </template>
            <template v-else-if="column.key === 'error'">
              <a-tooltip v-if="record.errorSummary" :title="record.errorSummary">
                <span class="error-summary">{{ record.errorCode || "失败" }}：{{ record.errorSummary }}</span>
              </a-tooltip>
              <span v-else>-</span>
            </template>
            <template v-else-if="column.key === 'action'">
              <a @click="loadRunDetail(record.id)">详情</a>
            </template>
          </template>
        </a-table>
        <a-empty v-if="!runHistoryLoading && !runHistory.length" description="暂无同步批次" />

        <a-divider v-if="selectedRun">批次详情</a-divider>
        <a-descriptions v-if="selectedRun" bordered size="small" :column="2">
          <a-descriptions-item label="运行编码">{{ selectedRun.runCode }}</a-descriptions-item>
          <a-descriptions-item label="关联任务">{{ selectedRun.task?.taskCode || selectedRun.taskCode || "-" }}</a-descriptions-item>
          <a-descriptions-item label="Trace ID">{{ selectedRun.traceId || "-" }}</a-descriptions-item>
          <a-descriptions-item label="范围 / 强制">{{ selectedRun.syncScope || "-" }} / {{ selectedRun.force ? "是" : "否" }}</a-descriptions-item>
          <a-descriptions-item label="受理时间">{{ selectedRun.acceptedAt || "-" }}</a-descriptions-item>
          <a-descriptions-item label="完成时间">{{ selectedRun.finishedAt || "-" }}</a-descriptions-item>
          <a-descriptions-item label="失败原因" :span="2">{{ selectedRun.errorSummary || "-" }}</a-descriptions-item>
        </a-descriptions>
      </a-spin>
    </a-drawer>

    <a-modal v-model:visible="modalVisible" :title="editing ? '编辑数据源' : '新增数据源'" @ok="handleSubmit" @cancel="modalVisible = false" width="600px">
      <a-form :model="form" :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="知识库">
          <a-select v-model:value="form.kbId" placeholder="选择知识库">
            <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">{{ kb.kbName }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="数据源名称">
          <a-input v-model:value="form.sourceName" placeholder="如：产研文档 / 帮助中心" />
        </a-form-item>
        <a-form-item label="数据源类型">
          <a-select v-model:value="form.sourceType" placeholder="选择类型" :disabled="editing">
            <a-select-option v-for="opt in sourceTypeOptions" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </a-select-option>
          </a-select>
        </a-form-item>

        <!-- 飞书 Docx -->
        <template v-if="form.sourceType === 'feishu'">
          <a-form-item label="Docx URL 或 Token">
            <a-input v-model:value="form.docUrl" placeholder="https://xxx.feishu.cn/docx/xxx 或文档 token" />
          </a-form-item>
          <a-form-item label="飞书 App ID">
            <a-input v-model:value="form.appId" placeholder="创建或替换凭据时填写" />
          </a-form-item>
          <a-form-item label="飞书 App Secret">
            <a-input-password v-model:value="form.appSecret" placeholder="编辑时留空则保留现有凭据" />
          </a-form-item>
        </template>

        <!-- URL 网页 -->
        <template v-else-if="form.sourceType === 'url_import'">
          <a-form-item label="网页 URL">
            <a-input v-model:value="form.docUrl" placeholder="https://example.com/docs/guide" />
          </a-form-item>
          <a-form-item label="超链接策略">
            <a-switch v-model:checked="form.link.followLinks" />
            <span style="margin-left: 8px; color: #8c8c8c; font-size: 12px">跟随页面内链接（默认关闭，仅导入当前页）</span>
          </a-form-item>
          <template v-if="form.link.followLinks">
            <a-form-item label="最大深度">
              <a-input-number v-model:value="form.link.maxDepth" :min="0" :max="5" style="width: 120px" />
              <span style="margin-left: 8px; color: #8c8c8c; font-size: 12px">链接跳数，0 表示仅当前页</span>
            </a-form-item>
            <a-form-item label="最大页数">
              <a-input-number v-model:value="form.link.maxPages" :min="1" :max="500" style="width: 120px" />
            </a-form-item>
            <a-form-item label="包含路径">
              <a-input v-model:value="form.link.includePaths" placeholder="逗号分隔，如 /docs/,/guide/（留空不限）" />
            </a-form-item>
            <a-form-item label="排除路径">
              <a-input v-model:value="form.link.excludePaths" placeholder="逗号分隔，如 /login,/admin（留空不限）" />
            </a-form-item>
            <a-form-item label="跟随外链">
              <a-switch v-model:checked="form.link.includeExternal" />
              <span style="margin-left: 8px; color: #8c8c8c; font-size: 12px">默认关闭，仅跟同域</span>
            </a-form-item>
          </template>
          <a-form-item label="清理裸 URL">
            <a-switch v-model:checked="form.link.removeBareUrls" />
            <span style="margin-left: 8px; color: #8c8c8c; font-size: 12px">正文移除裸链接，保留锚文本（推荐）</span>
          </a-form-item>
        </template>

        <!-- Confluence -->
        <template v-else-if="form.sourceType === 'confluence'">
          <a-form-item label="页面 ID">
            <a-input v-model:value="form.docId" placeholder="Confluence pageId" />
          </a-form-item>
          <a-form-item label="访问令牌">
            <a-input-password v-model:value="form.appSecret" placeholder="创建或替换令牌时填写" />
          </a-form-item>
        </template>

        <a-alert
          v-if="sourceTypeMeta[form.sourceType]?.syncable === false"
          message="该类型连接器暂不可创建同步。"
          type="warning"
          show-icon
          style="margin-top: 8px"
        />
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, onUnmounted } from "vue";
import { message } from "ant-design-vue";
import { getDataSourceList, createDataSource, updateDataSource, deleteDataSource, triggerDataSourceSync, getDataSourceSyncRuns, getDataSourceSyncRunDetail, getKbList } from "@/api";

const list = ref([]);
const loading = ref(false);
const kbList = ref([]);
const modalVisible = ref(false);
const editing = ref(false);
const syncRuns = ref({});
const runDrawerVisible = ref(false);
const runHistoryLoading = ref(false);
const selectedSource = ref(null);
const runHistory = ref([]);
const selectedRun = ref(null);
let runPollTimer = null;
const form = reactive({
  id: null, kbId: null, sourceName: "", sourceType: "feishu",
  docUrl: "", docId: "", appId: "", appSecret: "",
  link: { followLinks: false, maxDepth: 2, maxPages: 50, includePaths: "", excludePaths: "", includeExternal: false, removeBareUrls: true },
});

// 数据源类型元数据：后端 SourceType 全量枚举；syncable=false 表示后端 validateSyncable 暂不支持
const sourceTypeMeta = {
  upload: { label: "本地上传", color: "default", syncable: false },
  manual_input: { label: "人工录入", color: "default", syncable: false },
  feishu: { label: "飞书 Docx", color: "blue", syncable: false },
  confluence: { label: "Confluence", color: "purple", syncable: true },
  jira: { label: "Jira", color: "orange", syncable: false },
  api_push: { label: "API 推送", color: "cyan", syncable: false },
  url_import: { label: "URL 网页", color: "green", syncable: true },
};
// 仅展示可同步类型；未支持的类型不从下拉框暴露。
const sourceTypeOptions = Object.entries(sourceTypeMeta)
  .filter(([, meta]) => meta.syncable !== false)
  .map(([value, meta]) => ({ value, ...meta }));

function getResourceLabel(record) {
  const config = getPublicConfig(record);
  return config.url || config.docUrl || config.docId || config.pageId || "-";
}

function resetLinkForm() {
  Object.assign(form.link, {
    followLinks: false, maxDepth: 2, maxPages: 50,
    includePaths: "", excludePaths: "", includeExternal: false, removeBareUrls: true,
  });
}

const columns = [
  { title: "名称", dataIndex: "sourceName" },
  { title: "类型", key: "sourceType", width: 100 },
  { title: "文档", key: "docUrl", ellipsis: true },
  { title: "状态", key: "status", width: 80 },
  { title: "最近同步批次", key: "lastRun", ellipsis: true },
  { title: "操作", key: "action", width: 230 },
];

const runColumns = [
  { title: "状态 / 进度", key: "status", width: 130 },
  { title: "差异统计", key: "counts", width: 240 },
  { title: "失败原因", key: "error", ellipsis: true },
  { title: "操作", key: "action", width: 60 },
];

onMounted(async () => {
  try {
    const res = await getKbList();
    const body = res.data;
    if (body && body.code === "200") {
      kbList.value = body.data?.list || [];
    }
  } catch (e) { /* ignore */ }
  fetchList();
});

function getPublicConfig(record) {
  try {
    return record.configJson ? JSON.parse(record.configJson) : {};
  } catch {
    return {};
  }
}

async function fetchList() {
  loading.value = true;
  try {
    const res = await getDataSourceList();
    const body = res.data;
    if (body && body.code === "200") {
      list.value = Array.isArray(body.data) ? body.data : (body.data?.list || []);
      await Promise.all(list.value.map((source) => loadLatestSyncRun(source.id)));
    }
  } catch (e) {
    message.error("加载数据源列表失败");
  } finally {
    loading.value = false;
  }
}

function showCreateModal() {
  editing.value = false;
  form.id = null;
  form.kbId = null;
  form.sourceName = "";
  form.sourceType = "url_import";
  form.docUrl = "";
  form.docId = "";
  form.appId = "";
  form.appSecret = "";
  resetLinkForm();
  modalVisible.value = true;
}

function showEditModal(record) {
  editing.value = true;
  form.id = record.id;
  form.kbId = record.kbId;
  form.sourceName = record.sourceName;
  form.sourceType = record.sourceType;
  const config = getPublicConfig(record);
  form.docUrl = config.docUrl || config.url || "";
  form.docId = config.pageId || config.docId || "";
  form.appId = "";
  form.appSecret = "";
  const link = config.linkPolicy || {};
  Object.assign(form.link, {
    followLinks: !!link.followLinks,
    maxDepth: link.maxDepth ?? 2,
    maxPages: link.maxPages ?? 50,
    includePaths: (link.includePaths || []).join(","),
    excludePaths: (link.excludePaths || []).join(","),
    includeExternal: !!link.includeExternal,
    removeBareUrls: link.removeBareUrls !== false,
  });
  modalVisible.value = true;
}

function buildConfigJson() {
  if (form.sourceType === "url_import") {
    const toArr = (s) => (s || "").split(",").map((x) => x.trim()).filter(Boolean);
    return JSON.stringify({
      linkPolicy: {
        followLinks: form.link.followLinks,
        maxDepth: form.link.maxDepth,
        maxPages: form.link.maxPages,
        includeExternal: form.link.includeExternal,
        includePaths: toArr(form.link.includePaths),
        excludePaths: toArr(form.link.excludePaths),
        removeBareUrls: form.link.removeBareUrls,
      },
    });
  }
  if (form.sourceType === "confluence") {
    return JSON.stringify({ pageId: form.docId });
  }
  return "{}";
}

async function handleSubmit() {
  if (!form.kbId || !form.sourceName) {
    message.warning("请填写知识库和数据源名称");
    return;
  }
  if (sourceTypeMeta[form.sourceType]?.syncable === false) {
    message.warning("该类型连接器暂不可创建");
    return;
  }
  try {
    const data = {
      kbId: form.kbId,
      sourceName: form.sourceName,
      sourceType: form.sourceType,
      configJson: buildConfigJson(),
      docUrl: form.docUrl || undefined,
      docId: form.docId || undefined,
      appId: form.appId || undefined,
      appSecret: form.appSecret || undefined,
      syncMode: "manual",
    };
    if (editing.value) {
      await updateDataSource(form.id, data);
      message.success("更新成功");
    } else {
      await createDataSource(data);
      message.success("创建成功");
    }
    modalVisible.value = false;
    fetchList();
  } catch (e) {
    message.error("操作失败");
  }
}

async function handleDelete(id) {
  try {
    await deleteDataSource(id);
    message.success("删除成功");
    fetchList();
  } catch (e) {
    message.error("删除失败");
  }
}

async function handleSync(id) {
  try {
    const res = await triggerDataSourceSync(id);
    const body = res.data;
    const run = body?.data;
    if (body?.code !== "200" || !run) {
      throw new Error("sync request was not accepted");
    }
    syncRuns.value = { ...syncRuns.value, [id]: run };
    message.success(`同步已受理（运行 ${run.runCode || "-"}，任务 ${run.task?.taskCode || "-"}）`);
  } catch (e) {
    message.error("触发同步失败");
  }
}

async function showRunHistory(source) {
  selectedSource.value = source;
  selectedRun.value = syncRuns.value[source.id] || null;
  runDrawerVisible.value = true;
  await loadRunHistory();
}

async function loadRunHistory() {
  if (!selectedSource.value) return;
  runHistoryLoading.value = true;
  try {
    const res = await getDataSourceSyncRuns(selectedSource.value.id, { pageNo: 1, pageSize: 20 });
    runHistory.value = res.data?.data?.list || [];
    if (selectedRun.value) {
      selectedRun.value = runHistory.value.find((run) => run.id === selectedRun.value.id) || selectedRun.value;
    } else {
      selectedRun.value = runHistory.value[0] || null;
    }
    scheduleRunPolling();
  } catch (e) {
    message.error("加载同步历史失败");
  } finally {
    runHistoryLoading.value = false;
  }
}

async function loadRunDetail(runId) {
  if (!selectedSource.value) return;
  try {
    const res = await getDataSourceSyncRunDetail(selectedSource.value.id, runId);
    const run = res.data?.data;
    if (run) selectedRun.value = run;
  } catch (e) {
    message.error("加载同步批次详情失败");
  }
}

function scheduleRunPolling() {
  if (runPollTimer) {
    clearTimeout(runPollTimer);
    runPollTimer = null;
  }
  const hasActiveRun = runHistory.value.some((run) => ["accepted", "processing"].includes(run.status));
  if (runDrawerVisible.value && hasActiveRun) {
    runPollTimer = window.setTimeout(loadRunHistory, 5000);
  }
}

function closeRunDrawer() {
  if (runPollTimer) clearTimeout(runPollTimer);
  runPollTimer = null;
  selectedSource.value = null;
  selectedRun.value = null;
  runHistory.value = [];
}

function runStatusColor(status) {
  return ({ accepted: "blue", processing: "processing", completed: "green", failed: "red" })[status] || "default";
}

onUnmounted(closeRunDrawer);

async function loadLatestSyncRun(id) {
  try {
    const res = await getDataSourceSyncRuns(id, { pageNo: 1, pageSize: 1 });
    const run = res.data?.data?.list?.[0];
    if (run) {
      syncRuns.value = { ...syncRuns.value, [id]: run };
    }
  } catch (e) {
    // 运行历史仅用于辅助展示，不影响数据源列表。
  }
}
</script>

<style lang="less" scoped>
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
  h2 { margin: 0; }
}
.run-phase {
  color: #8c8c8c;
  font-size: 12px;
}
.error-summary {
  color: #cf1322;
}
</style>

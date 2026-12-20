<template>
  <div class="relationship-source-page">
    <PageBackButton fallback="/kb/list" />
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item><router-link to="/kb/list">知识库管理</router-link></a-breadcrumb-item>
      <a-breadcrumb-item><router-link :to="`/kb/${kbId}/detail`">知识库配置</router-link></a-breadcrumb-item>
      <a-breadcrumb-item>关系来源</a-breadcrumb-item>
    </a-breadcrumb>

    <a-alert
      type="info"
      show-icon
      style="margin-bottom: 16px"
      message="声明式关系同步不会上传正文，也不会替代自动 GraphRAG"
      description="请先通过普通文档导入或 API 写入正文，再提交含稳定 sourceRef 的 manifest。预校验和 dry-run 均不写入 Neo4j；确认同步只影响当前知识库、来源命名空间和 sourceRef 范围。"
    />

    <a-card title="关系来源 Manifest" :bordered="false" style="margin-bottom: 16px">
      <a-space style="margin-bottom: 12px" wrap>
        <a-upload :before-upload="loadManifestFile" :show-upload-list="false" accept=".json,application/json">
          <a-button>从 JSON 文件载入</a-button>
        </a-upload>
        <a-button @click="applyExample">填充示例</a-button>
        <a-button @click="clearManifest">清空</a-button>
        <a-button type="primary" :loading="validating" @click="validateManifest">预校验</a-button>
        <a-button :loading="dryRunning" @click="runDryRun">Dry-run 差异预览</a-button>
        <a-popconfirm
          title="确认同步声明式关系？这将只替换当前 kbId、来源命名空间和 sourceRef 范围的数据。"
          ok-text="确认同步"
          cancel-text="取消"
          :disabled="!canSynchronize"
          @confirm="syncManifest"
        >
          <a-button type="primary" danger :disabled="!canSynchronize" :loading="syncing">确认同步</a-button>
        </a-popconfirm>
      </a-space>

      <a-textarea
        v-model:value="manifestText"
        :rows="20"
        :maxlength="1500000"
        show-count
        placeholder="粘贴声明式关系 manifest JSON；kbId 必须与当前知识库一致"
      />
    </a-card>

    <a-card title="来源登记与同步历史" :bordered="false" style="margin-top: 16px">
      <a-alert
        type="info"
        show-icon
        style="margin-bottom: 16px"
        message="此处记录的是已完成的同步请求，不是异步任务"
        description="重放只能使用服务端已登记并经字段白名单净化的 manifest 快照；不会展示或重新接收正文、令牌、凭据、Cypher。"
      />
      <a-space style="margin-bottom: 12px" wrap>
        <a-input v-model:value="historyNamespace" allow-clear placeholder="按来源命名空间筛选" style="width: 240px" />
        <a-button :loading="historyLoading" @click="fetchHistory">刷新历史</a-button>
      </a-space>
      <a-table
        :columns="sourceColumns"
        :data-source="sources"
        :loading="historyLoading"
        :pagination="false"
        row-key="id"
        size="small"
        style="margin-bottom: 20px"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'">
            <a-tag :color="record.status === 'success' ? 'green' : 'red'">{{ record.status === 'success' ? '成功' : '失败' }}</a-tag>
          </template>
          <template v-else-if="column.key === 'action'">
            <a-popconfirm
              title="确认用服务端保存的 manifest 快照重放该来源？"
              ok-text="确认重放"
              cancel-text="取消"
              @confirm="rerunSource(record)"
            >
              <a-button type="link" size="small" :loading="rerunningSourceId === record.id">安全重放</a-button>
            </a-popconfirm>
          </template>
        </template>
      </a-table>
      <a-table
        :columns="historyColumns"
        :data-source="historyRows"
        :loading="historyLoading"
        :pagination="historyPagination"
        row-key="id"
        size="small"
        @change="onHistoryPageChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'operation_status'">
            <a-tag :color="record.operation_status === 'success' ? 'green' : 'red'">{{ record.operation_status === 'success' ? '成功' : '失败' }}</a-tag>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-card title="预览与同步报告" :bordered="false" style="margin-top: 16px">
      <a-empty v-if="!report" description="尚未执行预校验或同步" />
      <template v-else>
        <a-alert
          :type="report.accepted ? 'success' : 'error'"
          :message="report.accepted ? (report.dry_run ? 'Manifest 已通过校验 / Dry-run 未写入图数据库' : '声明式关系同步已提交') : 'Manifest 校验或同步失败'"
          :description="report.errors?.length ? report.errors.join('；') : '仅展示节点、关系、锚定与来源范围统计，不展示正文内容。'"
          show-icon
          style="margin-bottom: 16px"
        />
        <a-row :gutter="16" style="margin-bottom: 16px">
          <a-col :span="4"><a-statistic title="实体" :value="report.entity_count || 0" /></a-col>
          <a-col :span="4"><a-statistic title="关系" :value="report.relation_count || 0" /></a-col>
          <a-col :span="4"><a-statistic title="锚定候选" :value="report.anchor_candidates || 0" /></a-col>
          <a-col :span="4"><a-statistic title="已锚定" :value="report.anchored_entities || 0" /></a-col>
          <a-col :span="4"><a-statistic title="未锚定" :value="report.unanchored_entities || 0" /></a-col>
          <a-col :span="4"><a-statistic title="删除旧关系" :value="report.deleted_relations || 0" /></a-col>
        </a-row>
        <a-descriptions bordered size="small" :column="2">
          <a-descriptions-item label="知识库 ID">{{ report.kb_id || kbId }}</a-descriptions-item>
          <a-descriptions-item label="来源命名空间">{{ report.source_namespace || '-' }}</a-descriptions-item>
          <a-descriptions-item label="同步来源引用">{{ report.source_ref || '-' }}</a-descriptions-item>
          <a-descriptions-item label="版本">{{ report.version || '-' }}</a-descriptions-item>
          <a-descriptions-item label="同步运行 ID">{{ report.run_id || '-' }}</a-descriptions-item>
          <a-descriptions-item label="Trace ID">{{ report.trace_id || '-' }}</a-descriptions-item>
        </a-descriptions>
        <a-divider orientation="left">关系分布</a-divider>
        <a-empty v-if="!relationRows.length" description="暂无关系统计" />
        <a-table v-else :columns="relationColumns" :data-source="relationRows" :pagination="false" row-key="relation" size="small" />
      </template>
    </a-card>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from "vue";
import { useRoute } from "vue-router";
import { message } from "ant-design-vue";
import { getRelationshipSources, rerunRelationshipSource, syncRelationshipSource, validateRelationshipSource } from "@/api";
import PageBackButton from "@/components/PageBackButton.vue";

const route = useRoute();
const kbId = String(route.params.kbId);
const manifestText = ref("");
const report = ref(null);
const validating = ref(false);
const dryRunning = ref(false);
const syncing = ref(false);
const sources = ref([]);
const historyRows = ref([]);
const historyNamespace = ref("");
const historyLoading = ref(false);
const rerunningSourceId = ref(null);
const historyPagination = ref({ current: 1, pageSize: 20, total: 0, showSizeChanger: false });

const relationColumns = [
  { title: "关系类型", dataIndex: "relation", key: "relation" },
  { title: "数量", dataIndex: "count", key: "count" },
];
const sourceColumns = [
  { title: "来源命名空间", dataIndex: "source_namespace", key: "source_namespace" },
  { title: "同步来源引用", dataIndex: "source_ref", key: "source_ref" },
  { title: "版本", dataIndex: "version", key: "version" },
  { title: "最近状态", dataIndex: "status", key: "status" },
  { title: "最近成功", dataIndex: "last_synced_at", key: "last_synced_at" },
  { title: "操作", key: "action" },
];
const historyColumns = [
  { title: "时间", dataIndex: "created_at", key: "created_at" },
  { title: "来源", dataIndex: "source_namespace", key: "source_namespace" },
  { title: "来源引用", dataIndex: "source_ref", key: "source_ref" },
  { title: "运行 ID", dataIndex: "run_id", key: "run_id", ellipsis: true },
  { title: "Trace ID", dataIndex: "trace_id", key: "trace_id", ellipsis: true },
  { title: "状态", dataIndex: "operation_status", key: "operation_status" },
  { title: "实体 / 关系", key: "counts", customRender: ({ record }) => `${record.entity_count || 0} / ${record.relation_count || 0}` },
  { title: "未锚定", dataIndex: "unanchored_entities", key: "unanchored_entities" },
  { title: "受控错误摘要", dataIndex: "error_summary", key: "error_summary", ellipsis: true },
];

const relationRows = computed(() => Object.entries(report.value?.relation_counts || {})
  .map(([relation, count]) => ({ relation, count })));
const canSynchronize = computed(() => Boolean(report.value?.accepted && report.value?.dry_run));

function unwrap(response) {
  const body = response?.data || response;
  return body?.data || body;
}

function parseManifest() {
  if (!manifestText.value.trim()) {
    message.warning("请先粘贴或选择 manifest JSON");
    return null;
  }
  try {
    const manifest = JSON.parse(manifestText.value);
    if (String(manifest.kbId || "") !== kbId) {
      message.error("manifest.kbId 必须与当前知识库 ID 一致");
      return null;
    }
    return manifest;
  } catch {
    message.error("manifest 必须是有效 JSON");
    return null;
  }
}

async function fetchHistory(pageNo = historyPagination.value.current) {
  historyLoading.value = true;
  try {
    const payload = unwrap(await getRelationshipSources(kbId, {
      sourceNamespace: historyNamespace.value || undefined,
      pageNo,
      pageSize: historyPagination.value.pageSize,
    })) || {};
    sources.value = payload.sources || [];
    const page = payload.history || {};
    historyRows.value = page.list || [];
    historyPagination.value = {
      ...historyPagination.value,
      current: page.pageNo || pageNo,
      pageSize: page.pageSize || historyPagination.value.pageSize,
      total: page.total || 0,
    };
  } catch {
    message.error("读取关系来源历史失败");
  } finally {
    historyLoading.value = false;
  }
}

function onHistoryPageChange(pagination) {
  fetchHistory(pagination.current);
}

async function rerunSource(source) {
  rerunningSourceId.value = source.id;
  try {
    report.value = unwrap(await rerunRelationshipSource(kbId, source.id, false));
    if (report.value?.accepted) {
      message.success("关系来源已重放");
    }
    await fetchHistory(1);
  } catch {
    report.value = { accepted: false, errors: ["关系来源重放请求失败"] };
  } finally {
    rerunningSourceId.value = null;
  }
}

async function validateManifest() {
  const manifest = parseManifest();
  if (!manifest) return;
  validating.value = true;
  try {
    report.value = unwrap(await validateRelationshipSource(kbId, manifest));
    if (report.value?.accepted) message.success("预校验通过，尚未写入图数据库");
  } catch {
    report.value = { accepted: false, errors: ["预校验请求失败"] };
  } finally {
    validating.value = false;
  }
}

async function runDryRun() {
  const manifest = parseManifest();
  if (!manifest) return;
  dryRunning.value = true;
  try {
    report.value = unwrap(await syncRelationshipSource(kbId, manifest, true));
    if (report.value?.accepted) message.success("Dry-run 完成，未写入图数据库");
  } catch {
    report.value = { accepted: false, errors: ["Dry-run 请求失败"] };
  } finally {
    dryRunning.value = false;
  }
}

async function syncManifest() {
  const manifest = parseManifest();
  if (!manifest) return;
  syncing.value = true;
  try {
    report.value = unwrap(await syncRelationshipSource(kbId, manifest, false));
    if (report.value?.accepted) {
      message.success("声明式关系同步完成");
    }
    await fetchHistory(1);
  } catch {
    report.value = { accepted: false, errors: ["同步请求失败"] };
  } finally {
    syncing.value = false;
  }
}

function loadManifestFile(file) {
  if (file.size > 1500000) {
    message.error("manifest 文件不能超过 1.5 MB");
    return false;
  }
  const reader = new FileReader();
  reader.onload = () => {
    manifestText.value = String(reader.result || "");
    report.value = null;
  };
  reader.onerror = () => message.error("读取 manifest 文件失败");
  reader.readAsText(file, "UTF-8");
  return false;
}

function clearManifest() {
  manifestText.value = "";
  report.value = null;
}

onMounted(() => fetchHistory());

function applyExample() {
  manifestText.value = JSON.stringify({
    schemaVersion: "1.0",
    kbId,
    sourceNamespace: "example-source",
    sourceRef: `example-source:${kbId}:graph`,
    version: "example-v1",
    entities: [{
      externalId: "entity-1",
      externalType: "requirement",
      name: "示例实体",
      sourceRef: `example-source:${kbId}:entity-1`,
    }],
    relations: [],
  }, null, 2);
  report.value = null;
}
</script>

<style scoped>
.relationship-source-page {
  padding: 16px;
}
</style>

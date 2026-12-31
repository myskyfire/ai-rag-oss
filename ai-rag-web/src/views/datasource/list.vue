<template>
  <div class="datasource-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>数据源管理</a-breadcrumb-item>
    </a-breadcrumb>

    <a-alert
      message="支持同步拉取：飞书文档、Confluence 页面、URL 网页；API 推送为外部系统主动写入入口。凭据仅加密保存，编辑时不回显密钥。"
      type="info"
      show-icon
      closable
      style="margin-bottom: 16px"
    />

    <div class="page-header">
      <h2>外部数据源</h2>
      <a-space>
        <a-button @click="openMappingDrawer">身份映射核对</a-button>
        <a-button type="primary" @click="showCreateModal">+ 新增数据源</a-button>
      </a-space>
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
        <template v-else-if="column.key === 'syncPolicy'">
          <span v-if="record.syncMode === 'schedule' && record.refreshIntervalSec">
            每 {{ formatInterval(record.refreshIntervalSec) }} 自动同步
          </span>
          <span v-else>仅手动</span>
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
              <a-tag v-if="isAclRefreshRun(record)" color="cyan" style="margin-left: 4px">ACL 刷新</a-tag>
              <div v-if="record.phase" class="run-phase">{{ record.phase }} · {{ record.progressPercent ?? 0 }}%</div>
            </template>
            <template v-else-if="column.key === 'counts'">
              {{ formatRunCounts(record) }}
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
          <a-descriptions-item label="批次类型">{{ isAclRefreshRun(selectedRun) ? "ACL 周期重拉" : "数据同步" }}</a-descriptions-item>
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

    <!-- 身份映射核对（P3）：源端用户/组 → 平台身份，未映射项检索时拒绝 -->
    <a-drawer v-model:visible="mappingDrawerVisible" title="身份映射核对" width="760" @close="mappingDrawerVisible = false">
      <a-alert
        message="外部文档的访问权限来自源系统。这里把源端用户/组映射到平台账号；未映射的身份在检索时一律拒绝访问（fail-closed）。"
        type="info" show-icon closable style="margin-bottom: 16px"
      />
      <a-space style="margin-bottom: 12px">
        <a-select v-model:value="mappingFilter.type" placeholder="全部连接器" allowClear style="width: 180px" @change="loadMappings">
          <a-select-option v-for="c in connectors" :key="c.type" :value="c.type">{{ c.label }}</a-select-option>
        </a-select>
        <a-switch v-model:checked="mappingFilter.onlyUnmapped" @change="loadMappings" />
        <span style="color: #8c8c8c; font-size: 12px">仅看未映射</span>
        <a-button size="small" @click="loadMappings">刷新</a-button>
      </a-space>
      <a-table :columns="mappingColumns" :data-source="mappings" :loading="mappingLoading" row-key="id" size="small" :pagination="false">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'identity'">
            <a-tag :color="record.identityType === 'user' ? 'blue' : 'purple'">{{ record.identityType === 'user' ? '用户' : '组' }}</a-tag>
            {{ record.displayName || record.externalId }}
          </template>
          <template v-if="column.key === 'mapped'">
            <a-tag :color="record.mapped ? 'green' : 'red'">{{ record.mapped ? `已映射 ${record.platformId}` : '未映射·拒绝' }}</a-tag>
            <a-tag v-if="record.autoMatched" color="orange">待复核</a-tag>
          </template>
          <template v-if="column.key === 'action'">
            <a @click="openMappingEdit(record)">修正</a>
            <a-popconfirm v-if="record.mapped" title="删除映射后该身份将拒绝访问，确定？" @confirm="handleMappingDelete(record.id)">
              <a style="color: #ff4d4f; margin-left: 12px">删除</a>
            </a-popconfirm>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!mappingLoading && !mappings.length" description="暂无映射记录" />
    </a-drawer>

    <a-modal v-model:visible="mappingEditVisible" title="修正身份映射" @ok="handleMappingSave" @cancel="mappingEditVisible = false" width="480px">
      <a-form :model="mappingForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="连接器"><a-input :value="mappingForm.sourceType" disabled /></a-form-item>
        <a-form-item label="源端身份"><a-input :value="mappingForm.externalId" disabled /></a-form-item>
        <a-form-item label="类型"><a-input :value="mappingForm.identityType === 'user' ? '用户' : '组'" disabled /></a-form-item>
        <a-form-item label="平台 ID" extra="填写平台 user_id（用户）或 team_id（组）；留空表示不映射，检索时拒绝">
          <a-input-number v-model:value="mappingForm.platformId" style="width: 100%" :min="1" placeholder="留空=不映射" />
        </a-form-item>
      </a-form>
    </a-modal>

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
          <a-select v-model:value="form.sourceType" placeholder="选择类型" :disabled="editing" :loading="connectorsLoading">
            <a-select-option v-for="opt in sourceTypeOptions" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </a-select-option>
          </a-select>
        </a-form-item>

        <!-- 扩展连接器（非内置三种）：按后端 configSchema 动态渲染，新增源前端零改 -->
        <template v-if="isDynamicType(form.sourceType)">
          <a-form-item
            v-for="field in currentSchema"
            :key="field.key"
            :label="field.label"
            :extra="field.help"
          >
            <a-select
              v-if="field.type === 'select'"
              v-model:value="form.dynamicConfig[field.key]"
              :placeholder="`请选择${field.label}`"
            >
              <a-select-option v-for="opt in field.options" :key="opt" :value="opt">{{ opt }}</a-select-option>
            </a-select>
            <a-input-password
              v-else-if="field.type === 'secret'"
              v-model:value="form.dynamicConfig[field.key]"
              :placeholder="editing ? '留空则保留现有凭据' : `请输入${field.label}`"
            />
            <a-input
              v-else
              v-model:value="form.dynamicConfig[field.key]"
              :placeholder="field.type === 'url' ? 'https://...' : `请输入${field.label}`"
            />
          </a-form-item>
        </template>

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
          <a-form-item label="站点地址">
            <a-input v-model:value="form.baseUrl" placeholder="https://wiki.example.com" />
          </a-form-item>
          <a-form-item label="页面 ID">
            <a-input v-model:value="form.docId" placeholder="Confluence pageId" />
          </a-form-item>
          <a-form-item label="访问令牌">
            <a-input-password v-model:value="form.appSecret" placeholder="创建或替换令牌时填写" />
          </a-form-item>
        </template>

        <template v-if="sourceTypeMeta[form.sourceType]?.syncable !== false">
          <a-divider style="margin: 12px 0">同步策略</a-divider>
          <a-form-item label="同步模式" extra="定时模式由平台按间隔自动增量拉取，与手动触发共用同一条同步链路">
            <a-select v-model:value="form.syncMode">
              <a-select-option value="manual">仅手动</a-select-option>
              <a-select-option value="schedule">定时同步</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item v-if="form.syncMode === 'schedule'" label="刷新间隔" extra="最短 1 分钟，最长 30 天">
            <a-input-number v-model:value="form.refreshIntervalMin" :min="1" :max="43200" style="width: 160px" />
            <span style="margin-left: 8px; color: #8c8c8c; font-size: 12px">分钟</span>
          </a-form-item>
        </template>

        <a-alert
          v-if="nonSyncNotice"
          :message="nonSyncNotice"
          type="info"
          show-icon
          style="margin-top: 8px"
        />
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, onUnmounted } from "vue";
import { message } from "ant-design-vue";
import { getDataSourceConnectors, getDataSourceList, createDataSource, updateDataSource, deleteDataSource, triggerDataSourceSync, getDataSourceSyncRuns, getDataSourceSyncRunDetail, getKbList, getIdentityMappings, saveIdentityMapping, deleteIdentityMapping } from "@/api";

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
  docUrl: "", docId: "", baseUrl: "", token: "",   appId: "", appSecret: "",
  syncMode: "manual",
  refreshIntervalMin: 60,
  dynamicConfig: {},
  link: { followLinks: false, maxDepth: 2, maxPages: 50, includePaths: "", excludePaths: "", includeExternal: false, removeBareUrls: true },
});

// 连接器类型元信息来自后端注册表（新增源无需改前端）
const connectors = ref([]);
const connectorsLoading = ref(false);
const BUILTIN_TYPES = ["feishu", "confluence", "url_import"];
const TYPE_COLORS = ["blue", "green", "purple", "cyan", "orange", "geekblue"];

// 历史类型兜底：接口异常或存量数据时保证表格展示不变（这些类型不进新建下拉）
const FALLBACK_META = {
  upload: { label: "本地上传", color: "default", syncable: false },
  manual_input: { label: "人工录入", color: "default", syncable: false },
  feishu: { label: "飞书文档", color: "blue", syncable: true },
  confluence: { label: "Confluence 页面", color: "purple", syncable: true },
  jira: { label: "Jira", color: "orange", syncable: false },
  api_push: { label: "API 推送", color: "cyan", syncable: false },
  url_import: { label: "网页 URL", color: "green", syncable: true },
};

// 类型元信息：后端注册表为准，合并历史类型兜底（列表里旧数据仍可正确展示）
const sourceTypeMeta = computed(() => {
  const meta = { ...FALLBACK_META };
  connectors.value.forEach((c, idx) => {
    meta[c.type] = {
      label: c.label,
      color: TYPE_COLORS[idx % TYPE_COLORS.length],
      syncable: (c.capabilities || []).includes("syncable"),
      capabilities: c.capabilities || [],
    };
  });
  return meta;
});

// 已注册连接器均可创建（是否可同步拉取由 syncable 区分：如 api_push 是推送型入口，无拉取能力）；
// 后端未返回时回退到内置三种。
const sourceTypeOptions = computed(() => {
  if (!connectors.value.length) {
    return ["feishu", "url_import", "confluence"].map((value) => ({
      value, ...FALLBACK_META[value],
    }));
  }
  return connectors.value.map((c, idx) => ({
    value: c.type, label: c.label,
    color: TYPE_COLORS[idx % TYPE_COLORS.length],
    syncable: (c.capabilities || []).includes("syncable"),
    capabilities: c.capabilities || [],
  }));
});

// 非同步型连接器的提示文案：推送型源可创建但不主动拉取，其它未知类型仍按不可创建处理。
const nonSyncNotice = computed(() => {
  const meta = sourceTypeMeta.value[form.sourceType];
  if (!meta || meta.syncable !== false) return "";
  return form.sourceType === "api_push"
    ? "推送型数据源：创建后由外部系统通过 API 推送写入，平台不主动拉取。"
    : "该类型连接器暂不支持同步拉取。";
});

// 非内置且已在注册表声明的类型 → 走动态 Schema 表单
function isDynamicType(type) {
  return !!type && !BUILTIN_TYPES.includes(type) && connectors.value.some((c) => c.type === type);
}
const currentSchema = computed(() => {
  const c = connectors.value.find((x) => x.type === form.sourceType);
  return c?.configSchema || [];
});

async function loadConnectors() {
  connectorsLoading.value = true;
  try {
    const res = await getDataSourceConnectors();
    if (res.data?.code === "200" && Array.isArray(res.data.data)) {
      connectors.value = res.data.data;
    }
  } catch (e) {
    // 接口不可用时回退到内置类型，表单仍可创建内置源。
  } finally {
    connectorsLoading.value = false;
  }
}

// ── 身份映射核对（P3）──
const mappingDrawerVisible = ref(false);
const mappingEditVisible = ref(false);
const mappingLoading = ref(false);
const mappings = ref([]);
const mappingFilter = reactive({ type: undefined, onlyUnmapped: false });
const mappingForm = reactive({ id: null, sourceType: "", identityType: "user", externalId: "", platformId: null });
const mappingColumns = [
  { title: "源端身份", key: "identity", ellipsis: true },
  { title: "连接器", dataIndex: "sourceType", width: 120 },
  { title: "映射状态", key: "mapped", width: 180 },
  { title: "操作", key: "action", width: 120 },
];

async function openMappingDrawer() {
  mappingDrawerVisible.value = true;
  await loadMappings();
}

async function loadMappings() {
  mappingLoading.value = true;
  try {
    const params = {};
    if (mappingFilter.type) params.sourceType = mappingFilter.type;
    if (mappingFilter.onlyUnmapped) params.onlyUnmapped = true;
    const res = await getIdentityMappings(params);
    mappings.value = res.data?.data || [];
  } catch (e) {
    message.error("加载身份映射失败");
  } finally {
    mappingLoading.value = false;
  }
}

function openMappingEdit(record) {
  mappingForm.id = record.id;
  mappingForm.sourceType = record.sourceType;
  mappingForm.identityType = record.identityType;
  mappingForm.externalId = record.externalId;
  mappingForm.platformId = record.platformId || null;
  mappingEditVisible.value = true;
}

async function handleMappingSave() {
  try {
    await saveIdentityMapping({
      sourceType: mappingForm.sourceType,
      identityType: mappingForm.identityType,
      externalId: mappingForm.externalId,
      platformId: mappingForm.platformId || null,
    });
    message.success("映射已保存");
    mappingEditVisible.value = false;
    loadMappings();
  } catch (e) {
    message.error("保存失败");
  }
}

async function handleMappingDelete(id) {
  try {
    await deleteIdentityMapping(id);
    message.success("映射已删除，该身份检索时将拒绝访问");
    loadMappings();
  } catch (e) {
    message.error("删除失败");
  }
}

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
  { title: "同步策略", key: "syncPolicy", width: 150 },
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
  loadConnectors();
  fetchList();
});

function formatInterval(sec) {
  if (!sec || sec < 60) return "-";
  if (sec < 3600) return `${Math.round(sec / 60)} 分钟`;
  if (sec < 86400) return `${+(sec / 3600).toFixed(1)} 小时`;
  return `${+(sec / 86400).toFixed(1)} 天`;
}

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
  form.baseUrl = "";
  form.token = "";
  form.appId = "";
  form.appSecret = "";
  form.dynamicConfig = {};
  form.syncMode = "manual";
  form.refreshIntervalMin = 60;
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
  form.baseUrl = config.baseUrl || "";
  form.token = "";
  form.appId = "";
  form.appSecret = "";
  // 扩展连接器：把脱敏后的公开配置回填到动态表单（凭据字段留空）
  form.dynamicConfig = {};
  if (isDynamicType(record.sourceType)) {
    currentSchema.value.forEach((f) => {
      if (f.type !== "secret") form.dynamicConfig[f.key] = config[f.key] ?? "";
    });
  }
  form.syncMode = record.syncMode === "schedule" ? "schedule" : "manual";
  form.refreshIntervalMin = record.refreshIntervalSec
    ? Math.max(1, Math.round(record.refreshIntervalSec / 60))
    : 60;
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
    return JSON.stringify({ pageId: form.docId, baseUrl: form.baseUrl || undefined });
  }
  if (isDynamicType(form.sourceType)) {
    return JSON.stringify(form.dynamicConfig || {});
  }
  return "{}";
}

async function handleSubmit() {
  if (!form.kbId || !form.sourceName) {
    message.warning("请填写知识库和数据源名称");
    return;
  }
  // 可创建判定：已注册连接器（含推送型 api_push）或内置三种；历史类型（upload/manual_input 等）不在其中。
  const knownTypes = connectors.value.length
    ? new Set(connectors.value.map((c) => c.type))
    : new Set(BUILTIN_TYPES);
  if (!knownTypes.has(form.sourceType) && !BUILTIN_TYPES.includes(form.sourceType)) {
    message.warning("该类型连接器暂不可创建");
    return;
  }
  const syncable = sourceTypeMeta.value[form.sourceType]?.syncable !== false;
  if (syncable && form.syncMode === "schedule" && (!form.refreshIntervalMin || form.refreshIntervalMin < 1)) {
    message.warning("请填写有效的刷新间隔（至少 1 分钟）");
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
      baseUrl: form.baseUrl || undefined,
      token: form.token || undefined,
      appId: form.appId || undefined,
      appSecret: form.appSecret || undefined,
      syncMode: syncable ? form.syncMode : "manual",
      refreshIntervalSec: syncable && form.syncMode === "schedule"
        ? form.refreshIntervalMin * 60
        : undefined,
    };
    // 扩展连接器的动态字段并入扁平入参，交由 descriptor.normalizeConfig 消费
    if (isDynamicType(form.sourceType)) {
      Object.assign(data, form.dynamicConfig || {});
    }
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

function parseResultSummary(run) {
  if (!run?.resultSummaryJson) return {};
  if (typeof run.resultSummaryJson === "object") return run.resultSummaryJson;
  try {
    return JSON.parse(run.resultSummaryJson);
  } catch (e) {
    return {};
  }
}

function isAclRefreshRun(run) {
  return parseResultSummary(run).operation === "acl_refresh";
}

function formatRunCounts(record) {
  const summary = parseResultSummary(record);
  if (summary.operation === "acl_refresh") {
    const refreshed = summary.refreshedCount ?? record.updatedCount ?? 0;
    return `ACL 刷新 · 总 ${record.totalItems || 0} / 刷新 ${refreshed} / 未变 ${record.unchangedCount || 0} / 失败 ${record.failedCount || 0}`;
  }
  return `总 ${record.totalItems || 0} / 新 ${record.createdCount || 0} / 更 ${record.updatedCount || 0} / 未变 ${record.unchangedCount || 0} / 失败 ${record.failedCount || 0}`;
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

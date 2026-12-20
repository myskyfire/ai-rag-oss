<template>
  <div class="review-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>内容审批</a-breadcrumb-item>
      <a-breadcrumb-item>待审工作台</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <div>
        <h2>待审工作台</h2>
        <span class="page-desc">集中处理文档/FAQ/删除审批，以及授权变更审批、答案复核、授权定期复核与权限可视化。</span>
      </div>
      <div class="header-actions">
        <a-button @click="fetchList" :loading="loading">刷新</a-button>
      </div>
    </div>

    <a-tabs v-model:activeKey="activeType" @change="onTypeChange" class="type-tabs">
      <a-tab-pane key="item" tab="文档" />
      <a-tab-pane key="faq" tab="FAQ" />
      <a-tab-pane key="delete" tab="删除审批" />
      <a-tab-pane key="aclApproval" tab="授权变更审批" />
      <a-tab-pane key="answerReview" tab="答案复核" />
      <a-tab-pane key="aclReview" tab="授权复核/可见性" />
    </a-tabs>

    <!-- 授权变更审批 -->
    <AclApprovals v-if="activeType === 'aclApproval'" />
    <!-- 答案复核 -->
    <AnswerReviews v-else-if="activeType === 'answerReview'" />
    <!-- 授权复核与权限可视化 -->
    <AclReview v-else-if="activeType === 'aclReview'" />

    <template v-else>
    <a-card :bordered="false" class="filter-card">
      <a-form layout="inline">
        <a-form-item label="团队">
          <a-select v-model:value="filterTeamId" placeholder="全部可管团队" allow-clear
            style="width: 200px" @change="onFilterChange">
            <a-select-option v-for="t in teams" :key="t.id" :value="t.id">{{ t.teamName }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="知识库">
          <a-select v-model:value="filterKbId" placeholder="全部知识库" allow-clear show-search
            style="width: 220px"
            :filter-option="(input, option) => (option.label || '').toLowerCase().includes(input.toLowerCase())"
            @change="onFilterChange">
            <a-select-option v-for="k in kbs" :key="k.id" :value="k.id" :label="k.kbName">
              {{ k.kbName }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="标题">
          <a-input v-model:value="filterKeyword" placeholder="标题关键字" allow-clear
            style="width: 200px" @pressEnter="onFilterChange" />
        </a-form-item>
      </a-form>
    </a-card>

    <a-table :columns="columns" :data-source="list" :loading="loading" :row-key="rowKeyOf"
      :pagination="pagination" @change="onTableChange">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'itemTitle'">
          <template v-if="activeType === 'faq'">
            <span style="font-weight: 500">{{ record.question || ('FAQ #' + record.id) }}</span>
            <div class="cell-sub">{{ record.answer || '-' }}</div>
          </template>
          <template v-else>
            <span style="font-weight: 500">{{ record.itemTitle || record.fileName || ('#' + record.itemId) }}</span>
            <div class="cell-sub">{{ record.knowledgeType || '-' }} · {{ record.sourceType || '-' }}</div>
          </template>
        </template>
        <template v-if="column.key === 'kbName'">
          {{ kbNameOf(record.kbId) }}
        </template>
        <template v-if="column.key === 'status'">
          <a-badge :status="activeType === 'delete' ? 'error' : 'processing'" />
          <span>{{ activeType === 'delete' ? '待删除审批' : '待审核' }}</span>
        </template>
        <template v-if="column.key === 'action'">
          <a-button type="link" size="small" @click="openHistory(record)">历史</a-button>
          <template v-if="activeType === 'delete'">
            <a-button type="link" danger size="small" @click="openDecision(record, 'approve')">批准删除</a-button>
            <a-button type="link" size="small" @click="openDecision(record, 'reject')">驳回申请</a-button>
          </template>
          <template v-else>
            <a-button type="link" size="small" @click="openDecision(record, 'approve')">通过</a-button>
            <a-button type="link" danger size="small" @click="openDecision(record, 'reject')">驳回</a-button>
          </template>
        </template>
      </template>
      <template #emptyText>
        <a-empty description="没有待审内容" />
      </template>
    </a-table>

    <!-- 审批意见弹窗 -->
    <a-modal v-model:visible="decisionVisible" :title="decisionTitle"
      @ok="submitDecision" :confirm-loading="decisionLoading" ok-text="确认" cancel-text="取消">
      <a-alert v-if="decision === 'approve'" type="success" show-icon style="margin-bottom: 16px"
        :message="activeType === 'faq' ? '通过后该 FAQ 立即进入优先匹配，对全团队可见。' : '通过后该文档立即进入检索与问答，对全团队可见。'" />
      <a-alert v-else type="warning" show-icon style="margin-bottom: 16px"
        :message="activeType === 'faq' ? '驳回后 FAQ 回到草稿状态，不会参与匹配；提交人可修改后重新提交。' : '驳回后文档回到草稿状态，不会进入检索；提交人可修改后重新提交。'" />
      <!-- 预审扫描报告：审批决策依据（方案乙） -->
      <div v-if="activeType === 'item'" class="scan-report-block">
        <div class="scan-report-title">预审扫描报告</div>
        <a-spin :spinning="scanReportLoading">
          <template v-if="scanReport">
            <a-descriptions :column="2" size="small" bordered>
              <a-descriptions-item label="扫描结论">
                <a-tag :color="verdictColor(scanReport.verdict)">{{ verdictLabel(scanReport.verdict) }}</a-tag>
              </a-descriptions-item>
              <a-descriptions-item label="扫描版本">{{ scanReport.scanVersion || '-' }}</a-descriptions-item>
              <a-descriptions-item label="上传者确认" :span="2">
                <template v-if="scanReport.confirmAction">
                  {{ confirmActionLabel(scanReport.confirmAction) }}
                  <span v-if="scanReport.confirmedBy"> · 操作人 {{ scanReport.confirmedBy }}</span>
                  <span v-if="scanReport.confirmedAt"> · {{ formatTime(scanReport.confirmedAt) }}</span>
                </template>
                <span v-else style="color:#999">未确认</span>
              </a-descriptions-item>
            </a-descriptions>
            <a-list v-if="scanFindings.length" size="small" :data-source="scanFindings" style="margin-top: 10px" bordered>
              <template #renderItem="{ item }">
                <a-list-item>
                  <a-tag :color="item.severity === 'blocker' ? 'red' : 'orange'" size="small">{{ findingTypeLabel(item.type) }}</a-tag>
                  <span>{{ item.message }}</span>
                </a-list-item>
              </template>
            </a-list>
            <div v-else class="cell-sub" style="margin-top: 8px">未发现问题</div>
          </template>
          <a-empty v-else-if="!scanReportLoading" description="无预审扫描报告" :image="null" />
        </a-spin>
      </div>

      <a-form :label-col="{ span: 4 }" :wrapper-col="{ span: 20 }">
        <a-form-item label="审批意见">
          <a-textarea v-model:value="decisionComment" :rows="3" :maxlength="512" show-count
            :placeholder="decision === 'approve' ? '可选，通过说明' : '建议填写驳回原因，便于提交人修改'" />
        </a-form-item>
      </a-form>
      <div style="color:#999;font-size:12px">目标：{{ targetLabel }}</div>
    </a-modal>

    <!-- 审批历史抽屉 -->
    <a-drawer v-model:visible="historyVisible" title="审批历史" :width="480" :footer="null"
      :loading="historyLoading">
      <a-timeline v-if="history.length">
        <a-timeline-item v-for="(h, i) in history" :key="h.id || i">
          <div style="font-weight: 500">{{ actionLabel(h.action) }}</div>
          <div class="cell-sub">操作人：{{ h.actor || '-' }}</div>
          <div v-if="h.comment" class="cell-sub">意见：{{ h.comment }}</div>
          <div class="cell-sub">{{ formatTime(h.createdAt) }}</div>
        </a-timeline-item>
      </a-timeline>
      <a-empty v-else description="暂无审批记录" />
    </a-drawer>
    </template>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from "vue";
import { message } from "ant-design-vue";
import {
  listPendingReviews, approveReview, rejectReview, getReviewHistory,
  listPendingFaqReviews, approveFaqReview, rejectFaqReview, getFaqReviewHistory,
  listPendingDelete, approveDelete, cancelDelete,
  getMyTeams, getKbList, getScanReport,
} from "@/api";
import { isPlatformAdmin, isTeamAdminPlus } from "@/composables/modelConfigPermission";
import AclApprovals from "./AclApprovals.vue";
import AnswerReviews from "./AnswerReviews.vue";
import AclReview from "./AclReview.vue";

// 新增的三个 tab 由独立子组件自行加载数据，不走本页的文档/FAQ/删除审批逻辑
const EXTRA_TABS = new Set(["aclApproval", "answerReview", "aclReview"]);

const activeType = ref("item");
const loading = ref(false);
const list = ref([]);
const teams = ref([]);
const kbs = ref([]);
const filterTeamId = ref(undefined);
const filterKbId = ref(undefined);
const filterKeyword = ref("");
// 非平台超管进入时自动选一个"我可管理"的团队作为默认条件，避免空条件查询报错
const defaultManagedTeamId = ref(undefined);

const pagination = reactive({ current: 1, pageSize: 20, total: 0, showSizeChanger: true });

const columns = computed(() => [
  { title: activeType.value === "faq" ? "FAQ 问题 / 答案" : (activeType.value === "delete" ? "申请删除的文档" : "文档"), key: "itemTitle" },
  { title: "知识库", key: "kbName", width: 180 },
  { title: "状态", key: "status", width: 110 },
  { title: "操作", key: "action", width: 240 },
]);

const rowKeyOf = (record) => (activeType.value === "faq" ? record.id : record.itemId);
const kbNameOf = (kbId) => kbs.value.find((k) => String(k.id) === String(kbId))?.kbName || `#${kbId}`;

const decisionVisible = ref(false);
const decisionLoading = ref(false);
const decision = ref("approve");
const decisionComment = ref("");
const currentItem = ref(null);
const decisionTitle = computed(() => {
  if (activeType.value === "delete") {
    return decision.value === "approve" ? "批准删除" : "驳回删除申请";
  }
  const noun = activeType.value === "faq" ? "FAQ" : "文档";
  return decision.value === "approve" ? "审批通过" : `驳回${noun}`;
});
const targetLabel = computed(() => {
  if (!currentItem.value) return "-";
  return activeType.value === "faq"
    ? (currentItem.value.question || (`FAQ #${currentItem.value.id}`))
    : (currentItem.value.itemTitle || (`#${currentItem.value.itemId}`));
});

const historyVisible = ref(false);
const historyLoading = ref(false);
const history = ref([]);

// 预审扫描报告（审批决策依据）
const scanReport = ref(null);
const scanReportLoading = ref(false);
const scanFindings = computed(() => {
  const raw = scanReport.value?.findingsJson;
  if (!raw) return [];
  try { return typeof raw === "string" ? JSON.parse(raw) : raw; } catch { return []; }
});
function verdictColor(v) { return v === "suspicious" ? "orange" : v === "duplicate" ? "red" : "green"; }
function verdictLabel(v) { return { clean: "无问题", suspicious: "发现可疑项", duplicate: "重复/损坏" }[v] || v || "-"; }
function confirmActionLabel(a) { return { continue: "知悉后继续上传", cancel: "已取消", uploaded: "已上传待确认" }[a] || a; }
const FINDING_LABELS = {
  garbled_text: "乱码", empty_content: "空内容", control_chars: "控制字符",
  too_short: "内容过短", repetitive_content: "高度重复", low_version: "版本偏低", high_similarity: "相似度过高",
};
function findingTypeLabel(t) { return FINDING_LABELS[t] || t || "问题"; }

const ACTION_LABELS = {
  submit: "提交审批", approve: "审批通过", reject: "审批驳回",
  deprecate: "标记为废弃", archive: "归档", restore: "恢复",
  admin_bypass: "管理员豁免发布",
  request_delete: "申请删除", approve_delete: "批准删除", cancel_delete: "驳回删除申请",
};
function actionLabel(code) { return ACTION_LABELS[code] || code || "-"; }
function formatTime(v) { return v ? String(v).replace("T", " ").slice(0, 19) : "-"; }

async function fetchList() {
  if (EXTRA_TABS.has(activeType.value)) return; // 扩展 tab 数据由子组件自行加载
  // 非平台超管若既没选条件、也无任何可管理团队，说明其没有审批范围，直接给空态不发请求
  if (filterKbId.value == null && filterTeamId.value == null
      && defaultManagedTeamId.value == null && !isPlatformAdmin()) {
    list.value = [];
    pagination.total = 0;
    return;
  }
  loading.value = true;
  try {
    // 后端权限模型：平台超管可查全部；非超管必须指定团队/知识库才能做 ADMIN+ 校验。
    // 用户尚未选条件时，用默认可管理团队兜底，避免一进页面就抛"请指定团队或知识库"。
    if (filterKbId.value == null && filterTeamId.value == null
        && defaultManagedTeamId.value != null) {
      filterTeamId.value = defaultManagedTeamId.value;
    }
    const params = {
      pageNo: pagination.current,
      pageSize: pagination.pageSize,
    };
    if (filterKbId.value != null) params.kbId = filterKbId.value;
    else if (filterTeamId.value != null) params.teamId = filterTeamId.value;
    if (filterKeyword.value?.trim()) params.keyword = filterKeyword.value.trim();
    const api = activeType.value === "faq" ? listPendingFaqReviews
      : activeType.value === "delete" ? listPendingDelete : listPendingReviews;
    const res = await api(params);
    if (res.data?.code === "200") {
      list.value = res.data.data?.list || [];
      pagination.total = Number(res.data.data?.total) || 0;
    }
  } catch (e) {
    message.error("加载待审列表失败：" + (e.response?.data?.message || e.message));
    list.value = [];
  } finally {
    loading.value = false;
  }
}

function onFilterChange() {
  pagination.current = 1;
  fetchList();
}

function onTypeChange() {
  pagination.current = 1;
  list.value = [];
  fetchList();
}

function onTableChange(pag) {
  pagination.current = pag.current;
  pagination.pageSize = pag.pageSize;
  fetchList();
}

async function openDecision(record, type) {
  currentItem.value = record;
  decision.value = type;
  decisionComment.value = "";
  decisionVisible.value = true;
  scanReport.value = null;
  if (activeType.value !== "item" || !record.itemId) return;
  scanReportLoading.value = true;
  try {
    const res = await getScanReport(record.itemId);
    if (res.data?.code === "200") scanReport.value = res.data.data || null;
  } catch { /* 报告加载失败不阻断审批 */ }
  finally { scanReportLoading.value = false; }
}

async function submitDecision() {
  if (!currentItem.value) return;
  decisionLoading.value = true;
  try {
    const isFaq = activeType.value === "faq";
    const isDelete = activeType.value === "delete";
    const resourceId = isFaq ? currentItem.value.id : currentItem.value.itemId;
    const fn = isFaq
      ? (decision.value === "approve" ? approveFaqReview : rejectFaqReview)
      : isDelete
        ? (decision.value === "approve" ? approveDelete : cancelDelete)
        : (decision.value === "approve" ? approveReview : rejectReview);
    await fn(resourceId, decisionComment.value);
    if (isDelete) {
      message.success(decision.value === "approve" ? "已批准删除，条目已删除" : "已驳回，文档已恢复");
    } else {
      const noun = isFaq ? "FAQ" : "文档";
      message.success(decision.value === "approve" ? `已通过，${noun}进入检索` : `已驳回，${noun}退回草稿`);
    }
    decisionVisible.value = false;
    await fetchList();
  } catch (e) {
    message.error("操作失败：" + (e.response?.data?.message || e.message));
  } finally {
    decisionLoading.value = false;
  }
}

async function openHistory(record) {
  currentItem.value = record;
  historyVisible.value = true;
  historyLoading.value = true;
  history.value = [];
  try {
    const resourceId = activeType.value === "faq" ? record.id : record.itemId;
    const fn = activeType.value === "faq" ? getFaqReviewHistory : getReviewHistory;
    const res = await fn(resourceId);
    if (res.data?.code === "200") history.value = res.data.data || [];
  } catch (e) {
    message.error("加载审批历史失败：" + (e.response?.data?.message || e.message));
  } finally {
    historyLoading.value = false;
  }
}

async function loadOptions() {
  try {
    const [teamRes, kbRes] = await Promise.all([getMyTeams(), getKbList({ pageSize: 500 })]);
    teams.value = teamRes.data?.data || [];
    kbs.value = kbRes.data?.data?.list || kbRes.data?.data || [];
    // 平台超管后端允许查全部，无需默认条件；其余用户取第一个 admin/owner 团队兜底，
    // 避免选到普通成员团队后触发 403。
    if (!isPlatformAdmin()) {
      defaultManagedTeamId.value = teams.value.find((t) => isTeamAdminPlus(t.myRole))?.id;
    }
  } catch { /* 筛选项失败不影响主列表 */ }
}

onMounted(async () => {
  // 先加载团队选项，确定默认可管理团队，再发列表请求（否则空条件会被后端拒绝）
  await loadOptions();
  fetchList();
});
</script>

<style scoped>
.review-page { max-width: 1200px; }
.page-header { display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 16px; }
.page-header h2 { margin: 0 0 4px 0; font-size: 20px; }
.page-desc { color: #999; font-size: 13px; }
.header-actions { display: flex; gap: 8px; }
.type-tabs { margin-bottom: 8px; }
.filter-card { margin-bottom: 16px; }
.cell-sub { color: #999; font-size: 12px; }
.scan-report-block { margin-bottom: 16px; padding: 12px; background: #fafafa; border: 1px solid #f0f0f0; border-radius: 4px; }
.scan-report-title { font-weight: 600; color: #555; margin-bottom: 10px; }
</style>

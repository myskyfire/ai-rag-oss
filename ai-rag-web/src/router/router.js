// 布局切换：默认使用两栏浅色工作台；设置 VITE_LAYOUT_MODE=classic 可回退旧版三段式布局
const LAYOUT_MODE = import.meta.env.VITE_LAYOUT_MODE || 'workbench';
const AppLayout = LAYOUT_MODE === 'classic'
  ? () => import('@/views/layout/main.vue')
  : () => import('@/views/layout/workbench.vue');

const routes = [
  {
    path: "/login",
    name: "login",
    meta: { title: "登录" },
    component: () => import("@/views/login/index.vue"),
  },
  {
    path: "/register",
    name: "register",
    meta: { title: "注册" },
    component: () => import("@/views/login/register.vue"),
  },
  {
    path: "/upstream/grants",
    name: "upstreamGrants",
    meta: { title: "结构化来源授权" },
    component: () => import("@/views/upstream/grants.vue"),
  },
  {
    // 根路径按身份分流：管理员进工作台，团队成员进知识门户
    path: "/",
    name: "home",
    component: () => import("@/views/home/index.vue"),
  },
  {
    path: "/portal",
    component: AppLayout,
    children: [{
      path: "",
      name: "portal",
      meta: { title: "知识门户" },
      component: () => import("@/views/portal/index.vue"),
    }],
  },
  {
    path: "/chat",
    component: AppLayout,
    children: [{
      path: "",
      name: "chat",
      meta: { title: "会话" },
      component: () => import("@/views/chat/index.vue"),
    }],
  },
  {
    path: "/platform/overview",
    component: AppLayout,
    children: [{
      path: "",
      name: "platformOverview",
      meta: { title: "平台概览", requiresAdmin: true },
      component: () => import("@/views/platform/overview.vue"),
    }],
  },
  {
    path: "/platform/trial-models",
    component: AppLayout,
    children: [{
      path: "",
      name: "trialModels",
      meta: { title: "试用模型池", requiresAdmin: true },
      component: () => import("@/views/platform/trial-models.vue"),
    }],
  },
  {
    path: "/platform/ops",
    component: AppLayout,
    children: [{
      path: "",
      name: "platformOps",
      meta: { title: "运维面板", requiresAdmin: true, requiresPlatformAdmin: true },
      component: () => import("@/views/platform/ops.vue"),
    }],
  },
  // 平台侧功能按信息架构拆成独立入口，统一复用 ops.vue，通过 meta.tab 只渲染对应面板。
  // 旧 /platform/ops 保留兼容（显示全部面板）。
  ...[
    { path: "storage-quotas", name: "platformStorageQuotas", title: "团队存储额度", tab: "quota" },
    { path: "quota-requests", name: "platformQuotaRequests", title: "扩容申请", tab: "quotaRequests" },
    { path: "retention", name: "platformRetention", title: "保留期策略", tab: "retention" },
    { path: "dynamic-config", name: "platformDynamicConfig", title: "动态配置", tab: "config" },
    { path: "reindex", name: "platformReindex", title: "重建索引", tab: "danger" },
    { path: "trace", name: "platformTrace", title: "链路排障", tab: "trace" },
  ].map((r) => ({
    path: `/platform/${r.path}`,
    component: AppLayout,
    children: [{
      path: "",
      name: r.name,
      meta: { title: r.title, tab: r.tab, requiresAdmin: true, requiresPlatformAdmin: true },
      component: () => import("@/views/platform/ops.vue"),
    }],
  })),
  {
    path: "/platform/retrieval-analysis",
    component: AppLayout,
    children: [{
      path: "",
      name: "retrievalAnalysis",
      meta: { title: "检索分析", requiresAdmin: true, requiresPlatformAdmin: true },
      component: () => import("@/views/platform/retrieval-analysis.vue"),
    }],
  },
  {
    path: "/platform/maintenance-tickets",
    component: AppLayout,
    children: [{
      path: "",
      name: "maintenanceTickets",
      meta: { title: "知识维护工单" },
      component: () => import("@/views/platform/maintenance-tickets.vue"),
    }],
  },
  {
    path: "/profile",
    component: AppLayout,
    children: [{
      path: "",
      name: "profile",
      meta: { title: "个人资料" },
      component: () => import("@/views/profile/index.vue"),
    }],
  },
  {
    path: "/admin/dashboard",
    component: AppLayout,
    children: [{
      path: "",
      name: "dashboard",
      meta: { title: "仪表盘" },
      component: () => import("@/views/admin/dashboard.vue"),
    }],
  },
  {
    path: "/kb",
    component: AppLayout,
    children: [
      {
        path: "list",
        name: "kbList",
        meta: { title: "知识库管理" },
        component: () => import("@/views/kb/list.vue"),
      },
      {
        path: ":kbId/detail",
        name: "kbDetail",
        meta: { title: "知识库详情" },
        component: () => import("@/views/kb/detail.vue"),
      },
    ],
  },
  {
    path: "/kb/:kbId",
    component: AppLayout,
    children: [
      {
        path: "items",
        name: "itemList",
        meta: { title: "知识对象列表" },
        component: () => import("@/views/item/list.vue"),
      },
      {
        path: "import",
        name: "importDoc",
        meta: { title: "文档导入" },
        component: () => import("@/views/import/index.vue"),
      },
      {
        path: "chunks/:itemId",
        name: "chunkPreview",
        meta: { title: "切片预览" },
        component: () => import("@/views/chunk/preview.vue"),
      },
      {
        path: "members",
        name: "kbMembers",
        meta: { title: "成员管理" },
        component: () => import("@/views/kb/members.vue"),
      },
      {
        path: "search",
        name: "searchTest",
        meta: { title: "检索测试" },
        component: () => import("@/views/search/test.vue"),
      },
      {
        path: "input",
        name: "manualInput",
        meta: { title: "人工录入" },
        component: () => import("@/views/input/manual.vue"),
      },
      {
        path: "graph",
        name: "kbGraph",
        meta: { title: "图谱视图", hidden: true },
        component: () => import("@/views/kb/graph.vue"),
      },
      {
        path: "graph-query",
        name: "kbGraphQuery",
        meta: { title: "知识图谱" },
        component: () => import("@/views/kb/graph-query.vue"),
      },
      {
        path: "relationship-sources",
        name: "relationshipSources",
        meta: { title: "声明关系来源", hidden: true },
        component: () => import("@/views/kb/relationship-sources.vue"),
      },
    ],
  },
  {
    path: "/team",
    component: AppLayout,
    children: [
      {
        path: "list",
        name: "teamList",
        meta: { title: "团队管理" },
        component: () => import("@/views/team/list.vue"),
      },
      {
        path: "storage-backend",
        name: "teamStorageBackend",
        meta: { title: "存储后端", requiresAdmin: true },
        component: () => import("@/views/team/storage-backend.vue"),
      },
    ],
  },
  {
    path: "/review",
    component: AppLayout,
    children: [
      {
        path: "pending",
        name: "reviewPending",
        meta: { title: "待审工作台" },
        component: () => import("@/views/review/pending.vue"),
      },
    ],
  },
  {
    path: "/notification",
    component: AppLayout,
    children: [
      {
        path: "list",
        name: "notificationList",
        meta: { title: "消息中心" },
        component: () => import("@/views/notification/list.vue"),
      },
    ],
  },
  {
    path: "/task",
    component: AppLayout,
    children: [
      {
        path: "center",
        name: "taskCenter",
        // 全局任务中心：任务表无 teamId、查询与统计均为全平台维度，仅平台管理员可访问。
        // requiresAdmin 保留兼容，requiresPlatformAdmin 为更严格的平台管理员门禁。
        meta: { title: "任务中心", requiresAdmin: true, requiresPlatformAdmin: true },
        component: () => import("@/views/task/center.vue"),
      },
    ],
  },
  {
    path: "/faq",
    component: AppLayout,
    children: [
      {
        path: "list",
        name: "faqList",
        meta: { title: "FAQ 管理" },
        component: () => import("@/views/faq/list.vue"),
      },
    ],
  },
  {
    path: "/datasource",
    component: AppLayout,
    children: [
      {
        path: "list",
        name: "datasourceList",
        meta: { title: "数据源管理" },
        component: () => import("@/views/datasource/list.vue"),
      },
    ],
  },
  {
    path: "/mcp",
    component: AppLayout,
    children: [
      {
        path: "list",
        name: "mcpList",
        meta: { title: "外部 MCP 服务" },
        component: () => import("@/views/mcp/list.vue"),
      },
    ],
  },
  {
    path: "/webhook",
    component: AppLayout,
    children: [
      {
        path: "list",
        name: "webhookList",
        meta: { title: "Webhook 订阅" },
        component: () => import("@/views/webhook/list.vue"),
      },
    ],
  },
  {
    path: "/prompt",
    component: AppLayout,
    children: [
      {
        path: "list",
        name: "promptList",
        meta: { title: "Prompt 模板" },
        component: () => import("@/views/prompt/list.vue"),
      },
    ],
  },
  {
    path: "/admin",
    component: AppLayout,
    children: [
      {
        path: "models",
        name: "modelConfig",
        meta: { title: "模型配置", requiresAdmin: true },
        component: () => import("@/views/admin/models.vue"),
      },
      {
        path: "apikeys",
        name: "apiKeyConfig",
        meta: { title: "API Key 管理", requiresAdmin: true },
        component: () => import("@/views/admin/apikeys.vue"),
      },
      {
        path: "apps",
        name: "appRegistry",
        meta: { title: "接入应用管理", requiresAdmin: true },
        component: () => import("@/views/admin/apps.vue"),
      },
      {
        path: "searchstats",
        name: "searchStats",
        meta: { title: "搜索统计", requiresAdmin: true },
        component: () => import("@/views/admin/searchstats.vue"),
      },
      {
        path: "feedback",
        name: "feedbackQueue",
        meta: { title: "反馈运营", requiresAdmin: true },
        component: () => import("@/views/feedback/queue.vue"),
      },
      {
        path: "websearch",
        name: "webSearchConfig",
        meta: { title: "联网搜索", requiresAdmin: true },
        component: () => import("@/views/admin/websearch.vue"),
      },
      {
        path: "audit-logs",
        name: "auditLogs",
        meta: { title: "操作审计", requiresAdmin: true },
        component: () => import("@/views/admin/audit-logs.vue"),
      },
      {
        path: "quota",
        name: "quotaUsage",
        meta: { title: "额度与用量" },
        component: () => import("@/views/admin/quota.vue"),
      },
    ],
  },
  {
    path: "/eval",
    component: AppLayout,
    children: [
      {
        path: "candidates",
        name: "evalCandidates",
        meta: { title: "评测候选池", requiresAdmin: true },
        component: () => import("@/views/eval/candidates.vue"),
      },
      {
        path: "gates",
        name: "evalGates",
        meta: { title: "质量门禁", requiresAdmin: true, requiresPlatformAdmin: true },
        component: () => import("@/views/eval/gates.vue"),
      },
      {
        path: "tuning",
        name: "evalTuning",
        meta: { title: "参数微调", requiresAdmin: true, requiresPlatformAdmin: true },
        component: () => import("@/views/eval/tuning.vue"),
      },
      {
        path: "dataset",
        name: "evalDatasetList",
        meta: { title: "评测数据集", requiresAdmin: true },
        component: () => import("@/views/eval/dataset-list.vue"),
      },
      {
        path: "dataset/:datasetId",
        name: "evalDatasetDetail",
        meta: { title: "数据集详情", requiresAdmin: true },
        component: () => import("@/views/eval/dataset-detail.vue"),
      },
      {
        path: "task",
        name: "evalTaskList",
        meta: { title: "评测任务", requiresAdmin: true },
        component: () => import("@/views/eval/task-list.vue"),
      },
      {
        path: "task/:taskId",
        name: "evalTaskResult",
        meta: { title: "评测结果", requiresAdmin: true },
        component: () => import("@/views/eval/task-result.vue"),
      },
    ],
  },
];

export default routes;

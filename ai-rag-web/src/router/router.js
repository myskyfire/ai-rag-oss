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
    path: "/",
    redirect: "/admin/dashboard",
  },
  {
    path: "/admin/dashboard",
    component: () => import("@/views/layout/main.vue"),
    children: [{
      path: "",
      name: "dashboard",
      meta: { title: "仪表盘" },
      component: () => import("@/views/admin/dashboard.vue"),
    }],
  },
  {
    path: "/kb",
    component: () => import("@/views/layout/main.vue"),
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
    component: () => import("@/views/layout/main.vue"),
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
        meta: { title: "图谱可视化" },
        component: () => import("@/views/kb/graph.vue"),
      },
      {
        path: "graph-query",
        name: "kbGraphQuery",
        meta: { title: "图谱分析" },
        component: () => import("@/views/kb/graph-query.vue"),
      },
      {
        path: "relationship-sources",
        name: "relationshipSources",
        meta: { title: "关系来源" },
        component: () => import("@/views/kb/relationship-sources.vue"),
      },
    ],
  },
  {
    path: "/team",
    component: () => import("@/views/layout/main.vue"),
    children: [
      {
        path: "list",
        name: "teamList",
        meta: { title: "团队管理" },
        component: () => import("@/views/team/list.vue"),
      },
    ],
  },
  {
    path: "/review",
    component: () => import("@/views/layout/main.vue"),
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
    component: () => import("@/views/layout/main.vue"),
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
    component: () => import("@/views/layout/main.vue"),
    children: [
      {
        path: "center",
        name: "taskCenter",
        meta: { title: "任务中心", requiresAdmin: true },
        component: () => import("@/views/task/center.vue"),
      },
    ],
  },
  {
    path: "/faq",
    component: () => import("@/views/layout/main.vue"),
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
    component: () => import("@/views/layout/main.vue"),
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
    path: "/admin",
    component: () => import("@/views/layout/main.vue"),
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
    ],
  },
  {
    path: "/eval",
    component: () => import("@/views/layout/main.vue"),
    children: [
      {
        path: "candidates",
        name: "evalCandidates",
        meta: { title: "评测候选池", requiresAdmin: true },
        component: () => import("@/views/eval/candidates.vue"),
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

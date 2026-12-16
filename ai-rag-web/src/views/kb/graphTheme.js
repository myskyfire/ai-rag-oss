/**
 * 图谱可视化主题：按来源命名空间切换「分组 + 染色」策略。
 *
 * 设计目标（应对未来新图谱类型）：
 * - 已知 namespace 用精确主题（分组规则 + 固定色）；
 * - 未知 namespace 用兜底主题：对任意 externalType / 关系类型自动从调色板取色，
 *   保证新类型「开箱即用」，不会报错或退化成无差别一团灰；
 * - 新增一种图谱时，只需在此文件加一个 namespace 主题，或什么都不加。
 */

export const FALLBACK_PALETTE = [
  "#5470c6", "#91cc75", "#fac858", "#ee6666", "#73c0de",
  "#3ba272", "#fc8452", "#9a60b4", "#ea7ccc", "#67e0e3",
  "#ff99c3", "#8d6ec8", "#f18aba", "#9bd1a0", "#7fb9d5", "#c0c4cc",
];

// 已知分组类型 → 固定色（兜底 namespace 里遇到这些类型也能得到稳定、可读的颜色）
const GROUP_COLORS = {
  story: "#5470c6",
  feature: "#91cc75",
  page: "#fac858",
  field: "#ee6666",
  acceptance: "#73c0de",
  stateMachine: "#9a60b4",
  service: "#5470c6",
  external: "#8c8c8c",
};

// 已知关系类型 → 固定色（未命中回退调色板）
const RELATION_COLORS = {
  CALLS: "#5470c6",
  SENDS_MQ: "#91cc75",
  dependsOn: "#ee6666",
  implements: "#5470c6",
  mappedTo: "#73c0de",
  usesField: "#fac858",
  constrainedBy: "#9a60b4",
  owns: "#3ba272",
};

/**
 * 主题定义。
 * groupBy: 'externalType' —— 直接用节点类型做分组（PRD 类）；
 *          'externalIdPrefix' —— 用 externalId 前缀推导域（ECP 类）。
 * groups: 分组规则。externalType 类只需 {key,label,color}；
 *         externalIdPrefix 类还需 {match: RegExp}，可带一个 {default:true} 兜底组。
 */
const THEMES = {
  // ECP 服务架构图谱：externalId 前缀 → 域
  "ecp-graph": {
    groupBy: "externalIdPrefix",
    label: "ECP 服务架构图谱",
    groups: [
      { key: "ecp", label: "ECP 核心", color: "#5470c6", match: /^ecp-/ },
      { key: "ces", label: "CES 合同", color: "#91cc75", match: /^ces-/ },
      { key: "partner", label: "伙伴平台", color: "#fac858", match: /^partner-/ },
      { key: "prm", label: "PRM 项目", color: "#ee6666", match: /^prm-/ },
      { key: "ltc", label: "LTC", color: "#73c0de", match: /^ltc-/ },
      { key: "wpc", label: "WPC 报价", color: "#3ba272", match: /^wpc-/ },
      { key: "pops", label: "POPS 定价", color: "#fc8452", match: /^pops-/ },
      { key: "pm", label: "PM 产品", color: "#9a60b4", match: /^pm-/ },
      { key: "fw", label: "FW 商城", color: "#ea7ccc", match: /^fw-/ },
      { key: "sme", label: "SME 订货", color: "#67e0e3", match: /^sme-/ },
      { key: "dem", label: "DEM 样机", color: "#ff99c3", match: /^dem-/ },
      { key: "esign", label: "签章", color: "#8d6ec8", match: /^esign-/ },
      { key: "approval", label: "审批中心", color: "#f18aba", match: /^approv/ },
      { key: "crm", label: "CRM", color: "#9bd1a0", match: /^crm-/ },
      { key: "external", label: "外部系统", color: "#8c8c8c", match: /./, default: true },
    ],
  },
  // points-prd：externalType 直接作为分组；未来新 type 自动取色
  "points-prd": {
    groupBy: "externalType",
    label: "积分 PRD 图谱",
    groups: [
      { key: "story", label: "用户故事", color: "#5470c6" },
      { key: "feature", label: "功能点", color: "#91cc75" },
      { key: "page", label: "页面", color: "#fac858" },
      { key: "field", label: "字段", color: "#ee6666" },
      { key: "acceptance", label: "验收标准", color: "#73c0de" },
      { key: "stateMachine", label: "状态机", color: "#9a60b4" },
    ],
  },
};

const FALLBACK_THEME = { groupBy: "externalType", label: "通用图谱", groups: [] };

// 运行时动态取色缓存：先灌入已知类型的固定色，未知类型按插入顺序从调色板分配。
const groupColorCache = new Map(Object.entries(GROUP_COLORS).map(([k, v]) => [`type:${k}`, v]));
const relationColorCache = new Map(Object.entries(RELATION_COLORS).map(([k, v]) => [`rel:${k}`, v]));

function dynamicColor(cache, key) {
  if (cache.has(key)) return cache.get(key);
  const color = FALLBACK_PALETTE[cache.size % FALLBACK_PALETTE.length];
  cache.set(key, color);
  return color;
}

export function resolveTheme(sourceNamespace) {
  return THEMES[sourceNamespace] || FALLBACK_THEME;
}

/**
 * 计算节点的分组 { key, label, color }。
 * 兼容三种字段命名：type（全量图）、externalType / external_type（子图/声明图）。
 */
export function groupOf(node, theme) {
  const type = node?.type || node?.externalType || node?.external_type || "";
  const externalId = node?.external_id || node?.externalId || node?.id || "";

  if (theme.groupBy === "externalIdPrefix") {
    for (const g of theme.groups) {
      if (g.default) continue;
      if (g.match && g.match.test(externalId)) return g;
    }
    const def = theme.groups.find((g) => g.default);
    if (def) return def;
  } else {
    const hit = theme.groups.find((g) => g.key === type);
    if (hit) return hit;
  }
  const key = theme.groupBy === "externalIdPrefix" ? `prefix:${externalId}` : `type:${type || "__empty__"}`;
  return { key, label: type || "未分类", color: dynamicColor(groupColorCache, key) };
}

export function edgeColor(relation) {
  const r = relation || "";
  return dynamicColor(relationColorCache, `rel:${r || "__empty__"}`);
}

export function relationLabel(relation) {
  return relation || "关联";
}

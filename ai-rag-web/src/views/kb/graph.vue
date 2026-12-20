<template>
  <div class="kb-graph-page" :class="{ 'kb-graph-page-maximized': isMaximized }">
    <!-- 面包屑导航 -->
    <template v-if="!isMaximized">
    <PageBackButton fallback="/kb/list" />
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>图谱可视化</a-breadcrumb-item>
      <a-breadcrumb-item v-if="isSubgraphMode">
        <a @click="backToGraphQuery">← 返回图谱分析</a>
      </a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 统计摘要栏 -->
    <a-row :gutter="16" style="margin-bottom: 16px">
      <a-col :span="6">
        <a-card size="small" class="stat-card">
          <a-statistic title="实体数" :value="nodeCount" />
        </a-card>
      </a-col>
      <a-col :span="6">
        <a-card size="small" class="stat-card">
          <a-statistic title="关系数" :value="edgeCount" />
        </a-card>
      </a-col>
      <a-col :span="6">
        <a-card size="small" class="stat-card">
          <a-statistic title="关系类型数" :value="relationTypeCount" />
        </a-card>
      </a-col>
      <a-col :span="6">
        <a-card size="small" class="stat-card">
          <a-statistic title="分组数" :value="groupCount" />
        </a-card>
      </a-col>
    </a-row>
    </template>

    <!-- 子图模式提示条 -->
    <a-alert
      v-if="isSubgraphMode"
      type="info"
      show-icon
      closable
      style="margin-bottom: 16px"
      :message="subgraphBannerText"
      @close="exitSubgraphMode"
    >
      <template #action>
        <a-button size="small" type="link" @click="backToGraphQuery">返回图谱分析</a-button>
      </template>
    </a-alert>

    <!-- 图谱画布 -->
    <a-card :bordered="false" :class="{ 'graph-card-maximized': isMaximized }" style="margin-bottom: 16px">
      <!-- 工具栏 -->
      <div style="margin-bottom: 12px; display: flex; gap: 8px; align-items: center; flex-wrap: wrap;">
        <a-input-search
          v-model:value="searchText"
          placeholder="搜索实体名称..."
          style="width: 280px"
          @search="highlightNode"
          @press-enter="highlightNode"
        />
        <a-button @click="resetHighlight">清除高亮</a-button>
        <a-button @click="fitGraph">适应画布</a-button>
        <a-button type="primary" ghost @click="toggleMaximize">
          {{ isMaximized ? '还原' : '最大化' }}
        </a-button>

        <template v-if="!isSubgraphMode">
          <a-divider type="vertical" />
          <span>图谱来源</span>
          <a-select v-model:value="sourceKind" style="width: 150px">
            <a-select-option value="inferred">自动抽取图</a-select-option>
            <a-select-option value="declared">声明式关系图</a-select-option>
            <a-select-option value="all">全部图谱</a-select-option>
          </a-select>
          <a-input
            v-if="sourceKind !== 'inferred'"
            v-model:value="sourceNamespace"
            allow-clear
            placeholder="来源命名空间（可选）"
            style="width: 210px"
            @press-enter="loadData"
          />
          <a-button v-if="sourceKind !== 'inferred'" @click="loadData">应用来源筛选</a-button>
        </template>
      </div>

      <!-- 分组 / 关系类型过滤 -->
      <div v-if="groups.length || relationTypes.length" style="margin-bottom: 8px; display: flex; gap: 8px; flex-wrap: wrap;">
        <template v-if="groups.length">
          <span style="color: #888; font-size: 12px; line-height: 28px;">分组：</span>
          <a-tag
            v-for="g in groups"
            :key="g.key"
            :color="g.color"
            style="cursor: pointer"
            @click="toggleGroupFilter(g.key)"
          >
            {{ g.label }} ({{ g.count }})
            <template v-if="filteredGroups.has(g.key)">✓</template>
          </a-tag>
        </template>
        <template v-if="relationTypes.length">
          <span style="color: #888; font-size: 12px; line-height: 28px;">关系：</span>
          <a-tag
            v-for="r in relationTypes"
            :key="r.type"
            :color="r.color"
            style="cursor: pointer"
            @click="toggleRelationFilter(r.type)"
          >
            {{ r.type }} ({{ r.count }})
            <template v-if="filteredRelations.has(r.type)">✓</template>
          </a-tag>
        </template>
      </div>

      <div id="graph-container" :style="containerStyle"></div>

      <div v-if="loading" style="text-align: center; padding: 60px">
        <a-spin size="large" tip="加载图谱数据..." />
      </div>
      <div v-else-if="nodeCount === 0" style="text-align: center; padding: 60px; color: #999">
        <a-empty :description="isSubgraphMode ? '该次分析未返回可渲染的图谱节点' : '该知识库暂无图谱数据，请先上传文档并触发图谱构建任务'" />
      </div>
    </a-card>

    <!-- 侧边抽屉：实体详情 -->
    <a-drawer
      v-model:visible="detailVisible"
      title="实体详情"
      width="420"
      placement="right"
      :destroy-on-close="true"
    >
      <template v-if="selectedNode">
        <a-descriptions :column="1" bordered size="small">
          <a-descriptions-item label="名称">{{ selectedNode.label }}</a-descriptions-item>
          <a-descriptions-item label="类型">
            <a-tag :color="selectedNode.color">{{ selectedNode.groupLabel }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="图谱来源">
            <a-tag :color="selectedNode.sourceKind === 'declared' ? 'purple' : 'blue'">
              {{ selectedNode.sourceKind === 'declared' ? '声明式关系' : '自动抽取' }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item v-if="selectedNode.sourceNamespace" label="来源命名空间">
            {{ selectedNode.sourceNamespace }}
          </a-descriptions-item>
          <a-descriptions-item v-if="selectedNode.externalId" label="外部实体 ID">
            {{ selectedNode.externalId }}
          </a-descriptions-item>
          <a-descriptions-item v-if="selectedNode.impactTier" label="影响层级">
            <a-tag :color="impactTierColor(selectedNode.impactTier)">{{ impactTierLabel(selectedNode.impactTier) }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="描述">{{ selectedNode.description || '暂无描述' }}</a-descriptions-item>
        </a-descriptions>

        <!-- 关联实体列表 -->
        <a-divider orientation="left">关联实体</a-divider>
        <a-list size="small" :data-source="neighborEdges" bordered>
          <template #renderItem="{ item }">
            <a-list-item>
              <a-list-item-meta>
                <template #title>
                  <span class="neighbor-link" @click="focusNode(item.neighborId)">
                    {{ item.neighborLabel }}
                  </span>
                </template>
                <template #description>
                  <a-tag color="geekblue" size="small">{{ item.relation }}</a-tag>
                  <span style="margin-left: 4px; color: #999; font-size: 12px">
                    {{ item.direction === 'out' ? '→ ' + item.neighborLabel : item.neighborLabel + ' →' }}
                  </span>
                </template>
              </a-list-item-meta>
            </a-list-item>
          </template>
        </a-list>
        <div v-if="neighborEdges.length === 0" style="color: #999; padding: 12px; text-align: center;">无关联实体</div>

        <a-divider />
        <a-button type="primary" block @click="fitToNode(selectedNode.id)">聚焦此节点</a-button>
      </template>
    </a-drawer>
  </div>
</template>

<script setup>
import { ref, onMounted, nextTick, watch, computed } from "vue";
import { useRoute, useRouter } from "vue-router";
import { message } from "ant-design-vue";
import { getGraphData } from "@/api";
import PageBackButton from "@/components/PageBackButton.vue";
import { Network } from "vis-network";
import { DataSet } from "vis-data";
import { resolveTheme, groupOf, edgeColor, relationLabel } from "./graphTheme";

const route = useRoute();
const router = useRouter();
const kbId = route.params.kbId;

// ---------------------------------------------------------------- 状态
const loading = ref(true);
const searchText = ref("");
const nodeCount = ref(0);
const edgeCount = ref(0);
const relationTypeCount = ref(0);
const groupCount = ref(0);
const groups = ref([]);
const relationTypes = ref([]);
const filteredGroups = ref(new Set());
const filteredRelations = ref(new Set());
const sourceKind = ref(["inferred", "declared", "all"].includes(String(route.query.sourceKind))
  ? String(route.query.sourceKind)
  : "inferred");
const sourceNamespace = ref(String(route.query.sourceNamespace || ""));
const requestedExternalId = ref(String(route.query.externalId || ""));
const isMaximized = ref(false);
const isSubgraphMode = ref(false);
const subgraphBannerText = ref("");

const detailVisible = ref(false);
const selectedNode = ref(null);
const neighborEdges = ref([]);

let network = null;
let nodesData = [];
let edgesData = [];
let rawNodes = [];
let rawEdges = [];
let theme = resolveTheme("");

// 影响层级 → 颜色 / 标签（与 graph-query 的 impactSummary 一致）
const IMPACT_TIER = {
  DIRECT: { color: "#f5222d", label: "直接关联", level: 1 },
  INDIRECT: { color: "#fa8c16", label: "多跳关联", level: 2 },
  CONTEXT: { color: "#1677ff", label: "字段上下文", level: 1 },
};
const ANCHOR_COLOR = "#722ed1";

function impactTierColor(tier) { return IMPACT_TIER[tier]?.color || "#999"; }
function impactTierLabel(tier) { return IMPACT_TIER[tier]?.label || tier; }

const containerStyle = computed(() => ({
  height: isMaximized.value ? "calc(100vh - 120px)" : "72vh",
  minHeight: isMaximized.value ? "560px" : "480px",
  border: "1px solid #e8e8e8",
  borderRadius: "4px",
}));

// ---------------------------------------------------------------- 主题
const themeOfNamespace = (ns) => resolveTheme(ns || "");

// ---------------------------------------------------------------- 数据归一化
// full_graph 返回 snake_case（type/external_id/source/target）；
// 声明子图经 Java 映射后是 camelCase（externalType/externalId/fromExternalId）。
function normalizeNodes(nodes) {
  return nodes.map((n) => {
    const externalId = n.external_id || n.externalId || n.id || n.label || n.name || "";
    const type = n.type || n.externalType || n.external_type || n.entityType || n.entity_type || "";
    const group = groupOf({ externalId, type }, theme);
    // 全量图节点 id 是带来源前缀的完整 key（如 "declared|ecp-graph|ecp-agreement"），
    // 边也引用同一 key；子图节点无 id 字段，回退用 externalId。否则节点 id 与边端点对不上，图会退化成孤立节点。
    // 自动抽取子图（inferred）的节点/边只有 "name|type" 复合 id，externalId 为空，需用 name|type 兜底。
    const nodeId = n.id || externalId || (n.name && type ? `${n.name}|${type}` : "") || n.name;
    return {
      id: nodeId,
      label: n.label || n.name || externalId || n.id,
      type,
      description: n.description || "",
      sourceKind: n.source_kind || n.sourceKind || "",
      sourceNamespace: n.source_namespace || n.sourceNamespace || "",
      externalId,
      groupKey: group.key,
      groupLabel: group.label,
      color: group.color,
    };
  });
}

function normalizeEdges(edges) {
  return edges.map((e, i) => {
    let source = e.source ?? e.fromExternalId ?? e.from_external_id ?? "";
    let target = e.target ?? e.toExternalId ?? e.to_external_id ?? "";
    // 自动抽取子图边只有 from_name/from_type/to_name/to_type，与节点 name|type 复合 id 对齐。
    // 子图经 Java toPublicMap 后为 camelCase（fromName/fromType），全量图才可能是 snake_case，两者都兼容。
    const fromName = e.fromName ?? e.from_name;
    const fromType = e.fromType ?? e.from_type;
    const toName = e.toName ?? e.to_name;
    const toType = e.toType ?? e.to_type;
    if (!source && fromName) source = `${fromName}|${fromType || ""}`;
    if (!target && toName) target = `${toName}|${toType || ""}`;
    const relation = e.relation || "";
    return {
      id: e.id || `edge_${i}`,
      source,
      target,
      relation,
      color: edgeColor(relation),
    };
  });
}

// ---------------------------------------------------------------- 加载
async function loadData() {
  loading.value = true;
  try {
    if (network) {
      network.destroy();
      network = null;
    }
    const params = { sourceKind: sourceKind.value };
    if (sourceKind.value !== "inferred" && sourceNamespace.value.trim()) {
      params.sourceNamespace = sourceNamespace.value.trim();
    }
    const res = await getGraphData(kbId, params);
    const body = res.data || {};
    const data = body.data || body;
    theme = themeOfNamespace(sourceNamespace.value || data.source_namespace || "");
    const nodes = normalizeNodes(data.nodes || []);
    const edges = normalizeEdges(data.edges || []);
    renderGraph(nodes, edges, { full: true });
  } catch (e) {
    console.error("加载图谱数据失败", e);
    message.error("加载图谱数据失败");
  } finally {
    loading.value = false;
  }
}

function loadSubgraph() {
  const key = `rag-graph-subgraph:${kbId}`;
  let payload = null;
  try {
    payload = JSON.parse(sessionStorage.getItem(key) || "null");
  } catch (e) {
    payload = null;
  }
  if (!payload || !payload.graph) {
    message.info("未找到可渲染的分析子图，已切换回全图。");
    exitSubgraphMode();
    return;
  }
  loading.value = true;
  theme = themeOfNamespace(payload.sourceNamespace || "");
  // 锚点 ID 需与节点 id 对齐：声明式图用 externalId，自动抽取图用 "name|type" 复合键。
  const sel = payload.selectedEntity || {};
  const anchorId = sel.externalId || sel.external_id
    || (sel.name && sel.entityType ? `${sel.name}|${sel.entityType}` : "")
    || payload.impactSummary?.anchorExternalId || "";
  const nodes = normalizeNodes(payload.graph.nodes || []);
  const edges = normalizeEdges(payload.graph.edges || []);

  // 影响分级映射：externalId → tier
  const tierMap = new Map();
  const levelMap = new Map([[anchorId, 0]]);
  if (payload.impactSummary) {
    const s = payload.impactSummary;
    (s.directReviewItems || []).forEach((it) => tierMap.set(it.externalId, "DIRECT"));
    (s.indirectReviewItems || []).forEach((it) => tierMap.set(it.externalId, "INDIRECT"));
    (s.contextItems || []).forEach((it) => tierMap.set(it.externalId, "CONTEXT"));
    // 用 representativePath 推断层级（无 level 时兜底）
    const collect = (items) => (items || []).forEach((it) => {
      if (!levelMap.has(it.externalId) && typeof it.depth === "number") levelMap.set(it.externalId, it.depth);
    });
    collect(s.directReviewItems); collect(s.indirectReviewItems); collect(s.contextItems);
  }

  // BFS 补全层级（有向，从锚点顺边扩散）
  const adj = new Map();
  edges.forEach((e) => { if (!adj.has(e.source)) adj.set(e.source, []); adj.get(e.source).push(e.target); });
  const q = [anchorId];
  while (q.length) {
    const cur = q.shift();
    const lv = levelMap.get(cur) ?? 0;
    (adj.get(cur) || []).forEach((nxt) => {
      if (!levelMap.has(nxt)) { levelMap.set(nxt, lv + 1); q.push(nxt); }
    });
  }

  // 影响层级颜色覆盖 + 层级
  nodes.forEach((n) => {
    const tier = tierMap.get(n.externalId);
    if (n.externalId === anchorId) {
      n.color = ANCHOR_COLOR; n.impactTier = "ANCHOR"; n.level = 0;
    } else if (tier) {
      n.color = IMPACT_TIER[tier].color; n.impactTier = tier; n.level = levelMap.get(n.externalId) ?? IMPACT_TIER[tier].level;
    } else {
      n.level = levelMap.get(n.externalId);
    }
  });

  // 高亮 representativePath 边
  const boldEdges = new Set();
  if (payload.impactSummary) {
    const s = payload.impactSummary;
    [s.directReviewItems, s.indirectReviewItems, s.contextItems].flat().filter(Boolean).forEach((it) => {
      const path = it.representativePath || it.representative_path || [];
      for (let i = 0; i + 1 < path.length; i++) boldEdges.add(`${path[i]}|${path[i + 1]}`);
    });
  }
  edges.forEach((e) => { if (boldEdges.has(`${e.source}|${e.target}`)) e.bold = true; });

  const goalLabel = { impact_range: "影响范围分析", related_history: "关联历史", general_qa: "通用图谱问答" }[payload.analysisGoal] || "";
  subgraphBannerText.value = `影响分析子图 · 锚点「${anchorId}」${goalLabel ? " · " + goalLabel : ""}（红=直接关联，橙=多跳关联，蓝=字段上下文）`;

  renderGraph(nodes, edges, { full: false });
  loading.value = false;
}

function exitSubgraphMode() {
  try { sessionStorage.removeItem(`rag-graph-subgraph:${kbId}`); } catch (e) { /* ignore */ }
  isSubgraphMode.value = false;
  sourceKind.value = "declared";
  loadData();
}

function backToGraphQuery() {
  router.push({ path: `/kb/${kbId}/graph-query` });
}

// ---------------------------------------------------------------- 渲染
function applyImpactStyle(node) {
  if (node.impactTier && node.impactTier !== "ANCHOR") {
    return { background: node.color, border: node.color, highlight: { background: node.color, border: "#1677ff" }, hover: { background: node.color, border: "#1677ff" } };
  }
  return { background: node.color, border: node.sourceKind === "declared" ? "#722ed1" : "#333", highlight: { background: node.color, border: "#1677ff" }, hover: { background: node.color, border: "#1677ff" } };
}

function renderGraph(nodes, edges, { full }) {
  rawNodes = nodes;
  rawEdges = edges;
  nodesData = nodes.map((n) => ({ ...n, degree: 0 }));
  edgesData = edges;

  // 统计
  const degree = {};
  edges.forEach((e) => { degree[e.source] = (degree[e.source] || 0) + 1; degree[e.target] = (degree[e.target] || 0) + 1; });
  nodesData.forEach((n) => { n.degree = degree[n.id] || 0; });
  nodeCount.value = nodes.length;
  edgeCount.value = edges.length;

  // 分组统计（主题维度）
  const gCount = {};
  nodes.forEach((n) => { gCount[n.groupKey] = (gCount[n.groupKey] || 0) + 1; });
  groups.value = Object.entries(gCount).map(([key, count]) => {
    const n = nodes.find((x) => x.groupKey === key);
    return { key, label: n?.groupLabel || key, color: n?.color || "#999", count };
  }).sort((a, b) => b.count - a.count);
  groupCount.value = groups.value.length;

  // 关系类型统计
  const rCount = {};
  edges.forEach((e) => { rCount[e.relation] = (rCount[e.relation] || 0) + 1; });
  relationTypes.value = Object.entries(rCount).map(([type, count]) => ({ type, color: edgeColor(type), count })).sort((a, b) => b.count - a.count);
  relationTypeCount.value = relationTypes.value.length;

  applyFilters(full);
}

function applyFilters(full = true) {
  const activeGroups = filteredGroups.value;
  const activeRels = filteredRelations.value;
  const hasGroupFilter = activeGroups.size > 0;
  const hasRelFilter = activeRels.size > 0;

  let visibleNodes = rawNodes;
  let visibleEdges = rawEdges;

  if (hasGroupFilter || hasRelFilter) {
    const visibleNodeIds = new Set();
    if (hasGroupFilter) {
      rawNodes.forEach((n) => { if (activeGroups.has(n.groupKey)) visibleNodeIds.add(n.id); });
    } else {
      rawNodes.forEach((n) => visibleNodeIds.add(n.id));
    }
    visibleEdges = rawEdges.filter((e) => {
      const relOk = !hasRelFilter || activeRels.has(e.relation);
      return relOk && visibleNodeIds.has(e.source) && visibleNodeIds.has(e.target);
    });
    // 只有边经过关系过滤时才收缩节点集合
    if (hasRelFilter) {
      const seen = new Set();
      visibleEdges.forEach((e) => { seen.add(e.source); seen.add(e.target); });
      visibleNodes = rawNodes.filter((n) => seen.has(n.id));
    } else {
      visibleNodes = rawNodes.filter((n) => visibleNodeIds.has(n.id));
    }
  }

  // 子图默认用层级布局；但若任一节点缺少 level（如自动抽取图无法从锚点解析层级），
  // 层级 + 关闭物理会把节点叠成空白，此时回退力导向布局兜底。
  const allLeveled = visibleNodes.every((n) => n.level != null);
  const useHierarchical = !full && allLeveled;
  const layout = useHierarchical
    ? buildHierarchicalLayoutOptions()
    : buildForceLayoutOptions();

  const nodes = new DataSet(visibleNodes.map((n) => ({
    id: n.id,
    label: n.label,
    level: n.level,
    title: `<b>${n.label}</b><br/>类型: ${n.groupLabel || '未知'}<br/>来源: ${n.sourceKind === 'declared' ? '声明式关系' : '自动抽取'}${n.sourceNamespace ? `<br/>命名空间: ${n.sourceNamespace}` : ''}<br/>${n.description || ''}`,
    color: applyImpactStyle(n),
    font: { size: 14, color: "#333" },
    shape: "dot",
    size: Math.min(8 + (n.degree || 0) * 3, 40),
    borderWidth: n.impactTier ? 3 : 2,
    group: n.groupKey,
  })));

  const edges = new DataSet(visibleEdges.map((e) => ({
    id: e.id,
    from: e.source,
    to: e.target,
    label: relationLabel(e.relation),
    arrows: "to",
    font: { size: 10, color: "#999", align: "middle", strokeWidth: 2, strokeColor: "#fff" },
    color: { color: e.color, highlight: "#1677ff", hover: "#1677ff" },
    smooth: { type: "curvedCW", roundness: 0.2 },
    width: e.bold ? 3 : 1.5,
  })));

  if (!network) {
    const container = document.getElementById("graph-container");
    if (!container) return;
    network = new Network(container, { nodes, edges }, {
      physics: useHierarchical ? false : buildForcePhysics(),
      interaction: { hover: true, tooltipDelay: 200, zoomView: true, dragView: true },
      ...layout,
      edges: { smooth: { type: "curvedCW", roundness: 0.2 } },
    });
    network.on("click", function (params) {
      if (params.nodes.length > 0) showNodeDetail(params.nodes[0]);
    });
    network.on("doubleClick", function (params) {
      if (params.nodes.length > 0) network.focus(params.nodes[0], { scale: 2, animation: { duration: 500 } });
    });
  } else {
    network.setData({ nodes, edges });
  }
}

function buildForceLayoutOptions() {
  return { layout: { improvedLayout: false } };
}

function buildHierarchicalLayoutOptions() {
  return {
    layout: {
      hierarchical: {
        enabled: true,
        direction: "LR",
        sortMethod: "directed",
        levelSeparation: 220,
        nodeSpacing: 120,
      },
    },
  };
}

function buildForcePhysics() {
  return {
    solver: "forceAtlas2Based",
    forceAtlas2Based: {
      gravitationalConstant: -50,
      centralGravity: 0.01,
      springLength: 200,
      springConstant: 0.08,
      damping: 0.4,
    },
    stabilization: { iterations: 200 },
  };
}

// ---------------------------------------------------------------- 过滤交互
function toggleGroupFilter(key) {
  if (filteredGroups.value.has(key)) filteredGroups.value.delete(key);
  else filteredGroups.value.add(key);
  filteredGroups.value = new Set(filteredGroups.value);
  applyFilters(!isSubgraphMode.value);
}
function toggleRelationFilter(type) {
  if (filteredRelations.value.has(type)) filteredRelations.value.delete(type);
  else filteredRelations.value.add(type);
  filteredRelations.value = new Set(filteredRelations.value);
  applyFilters(!isSubgraphMode.value);
}

// ---------------------------------------------------------------- 交互
function highlightNode(value) {
  if (!network || !value) return;
  const keyword = value.trim().toLowerCase();
  const matched = nodesData.filter((n) => n.label && n.label.toLowerCase().includes(keyword)).map((n) => n.id);
  if (matched.length === 0) { message.info("未找到匹配的实体"); return; }
  network.focus(matched[0], { scale: 1.5, animation: true });
  message.success(`找到 ${matched.length} 个匹配实体`);
}

function resetHighlight() {
  if (!network) return;
  searchText.value = "";
  filteredGroups.value = new Set();
  filteredRelations.value = new Set();
  applyFilters(!isSubgraphMode.value);
  fitGraph();
}

function fitGraph() {
  if (network) network.fit({ animation: { duration: 500, easingFunction: "easeInOutQuad" } });
}

function focusNode(nodeId) {
  if (network) network.focus(nodeId, { scale: 1.5, animation: true });
}

function fitToNode(nodeId) {
  if (network) network.focus(nodeId, { scale: 2, animation: true });
  detailVisible.value = false;
}

function showNodeDetail(nodeId) {
  const node = nodesData.find((n) => n.id === nodeId);
  if (!node) return;
  selectedNode.value = { ...node };
  const connected = edgesData
    .filter((e) => e.source === nodeId || e.target === nodeId)
    .map((e) => {
      const isSource = e.source === nodeId;
      const neighborId = isSource ? e.target : e.source;
      const neighborNode = nodesData.find((n) => n.id === neighborId);
      return { neighborId, neighborLabel: neighborNode ? neighborNode.label : neighborId, relation: e.relation || "", direction: isSource ? "out" : "in" };
    });
  neighborEdges.value = connected;
  detailVisible.value = true;
}

function toggleMaximize() {
  isMaximized.value = !isMaximized.value;
  nextTick(() => { if (network) { network.redraw(); fitGraph(); } });
}

// ---------------------------------------------------------------- 挂载
onMounted(() => {
  const key = `rag-graph-subgraph:${kbId}`;
  let hasSubgraph = false;
  try { hasSubgraph = !!sessionStorage.getItem(key); } catch (e) { hasSubgraph = false; }
  if (route.query.mode === "subgraph" && hasSubgraph) {
    isSubgraphMode.value = true;
    loadSubgraph();
  } else {
    loadData();
  }
});
</script>

<style scoped>
.kb-graph-page { padding: 16px; }
.kb-graph-page-maximized { padding: 8px; }
.graph-card-maximized { margin-bottom: 8px !important; }
.stat-card { text-align: center; }
.stat-card :deep(.ant-statistic-title) { font-size: 13px; color: #999; }
.neighbor-link { color: #1677ff; cursor: pointer; }
.neighbor-link:hover { text-decoration: underline; }
#graph-container { background: #fafafa; }
</style>

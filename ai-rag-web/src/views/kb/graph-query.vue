<template>
  <div class="graph-query-page">
    <PageBackButton fallback="/kb/list" />
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item><router-link to="/kb/list">知识库管理</router-link></a-breadcrumb-item>
      <a-breadcrumb-item>图谱分析</a-breadcrumb-item>
    </a-breadcrumb>

    <a-card title="图谱分析" :bordered="false" style="margin-bottom: 16px">
      <a-alert type="info" show-icon style="margin-bottom: 16px"
        message="声明式关系、自动抽取参考线索和正文检索补充始终分区展示。分析结果仅用于复核，不代表自动变更、已排期或必然受影响。" />
      <a-form layout="vertical">
        <a-form-item label="图谱问题或待分析文本" required>
          <a-textarea v-model:value="form.query" :maxlength="500" :rows="4" show-count
            placeholder="例如：如果“查看兑换订单并跟踪订单进度”改了，会影响哪些故事？" />
          <div class="query-templates" style="margin-top:8px">
            <span class="option-hint" style="margin-right:8px">固定问法模板：</span>
            <a-button v-for="tpl in queryTemplates" :key="tpl.label" size="small" style="margin-right:6px; margin-bottom:6px"
              @click="applyQueryTemplate(tpl)">{{ tpl.label }}</a-button>
          </div>
        </a-form-item>
        <a-row :gutter="16">
          <a-col :xs="24" :md="8">
            <a-form-item label="分析目标">
              <a-select v-model:value="form.analysisGoal" :options="analysisGoalOptions" />
              <small class="option-hint">关联历史只使用声明式图路径已锚定的正文，不回退到全库相似检索。</small>
            </a-form-item>
          </a-col>
          <a-col :xs="24" :md="8">
            <a-form-item label="查看角度">
              <a-select v-model:value="form.audienceRole" :options="audienceRoleOptions" />
              <small class="option-hint">只调整服务端返回的复核优先级，不改变权限或图事实。</small>
            </a-form-item>
          </a-col>
          <a-col :xs="24" :md="8">
            <a-form-item label="图谱来源">
              <a-select v-model:value="form.sourceKind" :options="sourceKindOptions" />
              <small class="option-hint">两种来源同时选择时分别返回，绝不合并为一张事实图。</small>
            </a-form-item>
          </a-col>
        </a-row>
        <a-row :gutter="16">
          <a-col :xs="24" :md="12">
            <a-form-item label="结果模式">
              <a-select v-model:value="form.mode" :options="modeOptions" />
              <small class="option-hint">图文补充仅检索当前已授权知识库，不构成图谱证据。</small>
            </a-form-item>
          </a-col>
          <a-col :xs="24" :md="12">
            <a-form-item label="输出内容">
              <a-space>
                <a-checkbox v-model:checked="form.needEvidence">正文证据 / 参考材料</a-checkbox>
                <a-checkbox v-model:checked="form.needAnswer">AI 摘要</a-checkbox>
              </a-space>
            </a-form-item>
          </a-col>
        </a-row>
        <a-row v-if="needsDeclaredNamespace" :gutter="16">
          <a-col :xs="24" :md="12">
            <a-form-item label="声明关系来源命名空间" required>
              <a-input v-model:value="form.sourceNamespace" :maxlength="64" placeholder="例如 points-prd" />
              <small class="option-hint">仅限制声明式分区；自动抽取图固定限制在当前知识库内。</small>
            </a-form-item>
          </a-col>
        </a-row>
        <a-collapse v-model:activeKey="advancedOpen">
          <a-collapse-panel key="limits" header="高级限制与关系筛选">
            <a-row :gutter="16">
              <a-col :xs="12" :md="4"><a-form-item label="最大跳数"><a-input-number v-model:value="form.maxHops" :min="1" :max="3" style="width: 100%" /></a-form-item></a-col>
              <a-col :xs="12" :md="5"><a-form-item label="节点上限"><a-input-number v-model:value="form.nodeLimit" :min="1" :max="200" style="width: 100%" /></a-form-item></a-col>
              <a-col :xs="12" :md="5"><a-form-item label="关系上限"><a-input-number v-model:value="form.edgeLimit" :min="1" :max="400" style="width: 100%" /></a-form-item></a-col>
              <a-col :xs="12" :md="5"><a-form-item label="路径上限"><a-input-number v-model:value="form.pathLimit" :min="1" :max="100" style="width: 100%" /></a-form-item></a-col>
              <a-col :xs="12" :md="5"><a-form-item label="证据上限"><a-input-number v-model:value="form.evidenceLimit" :min="1" :max="50" style="width: 100%" /></a-form-item></a-col>
            </a-row>
            <a-form-item v-if="needsDeclaredNamespace" label="声明式关系白名单（逗号分隔，可选）">
              <a-input v-model:value="allowedRelationsText" placeholder="例如 dependsOn, uses, calls；仅收紧声明式服务端允许的关系范围" />
            </a-form-item>
          </a-collapse-panel>
        </a-collapse>
        <div class="submit-row">
          <a-button @click="resetForm">重置</a-button>
          <a-button type="primary" :loading="loading" @click="submitQuery">开始分析</a-button>
        </div>
      </a-form>
    </a-card>

    <template v-if="response">
      <a-card title="分析计划" :bordered="false" style="margin-bottom: 16px">
        <a-descriptions :column="3" size="small" bordered>
          <a-descriptions-item label="分析目标">{{ analysisGoalLabel(response.plan?.analysisGoal || form.analysisGoal) }}</a-descriptions-item>
          <a-descriptions-item label="查看角度">{{ audienceRoleLabel(response.plan?.audienceRole || form.audienceRole) }}</a-descriptions-item>
          <a-descriptions-item label="结果模式">{{ modeLabel(response.plan?.mode || form.mode) }}</a-descriptions-item>
          <a-descriptions-item label="图谱来源">{{ sourceKindLabel(response.plan?.sourceKind || form.sourceKind) }}</a-descriptions-item>
          <a-descriptions-item label="服务端策略">{{ response.plan?.policy || '-' }}</a-descriptions-item>
          <a-descriptions-item label="声明来源命名空间">{{ response.plan?.sourceNamespace || '-' }}</a-descriptions-item>
        </a-descriptions>
        <a-alert v-if="response.plan?.sourceKind === 'all'" type="info" show-icon style="margin-top: 12px"
          message="声明式确认/复核结果与自动抽取参考线索分别呈现；两者没有被合并为同一张图或同一影响结论。" />
      </a-card>

      <source-result-card v-if="declaredResult" source-title="声明式确认与影响复核" source-color="green"
        :partition="declaredResult" :need-evidence="form.needEvidence" :allow-impact="true" @open-graph="openInGraph('declared', declaredResult)" />
      <source-result-card v-if="inferredResult" source-title="自动抽取图参考线索" source-color="blue"
        :partition="inferredResult" :need-evidence="form.needEvidence" :allow-impact="false" @open-graph="openInGraph('inferred', inferredResult)" />

      <a-card title="正文检索补充" :bordered="false" style="margin-bottom: 16px">
        <a-alert type="info" show-icon style="margin-bottom: 12px"
          message="正文检索补充只用于理解当前已授权知识库内容，不构成图谱关系、图谱证据或确认影响结论。" />
        <a-empty v-if="!ragSupplement?.searchResults?.length" :description="ragSupplement?.emptyReason || '未返回正文检索补充'" />
        <a-list v-else :data-source="ragSupplement.searchResults" item-layout="vertical">
          <template #renderItem="{ item }"><a-list-item><a-list-item-meta :title="item.title || item.itemTitle || item.itemId || '未命名来源'" /><div>{{ item.snippet || '无正文摘要' }}</div></a-list-item></template>
        </a-list>
      </a-card>

      <a-card v-if="response.warnings?.length" title="待确认项与提示" :bordered="false" style="margin-bottom: 16px">
        <a-alert v-for="(warning, index) in response.warnings" :key="index" type="warning" show-icon :message="warning" style="margin-bottom: 8px" />
      </a-card>
    </template>
  </div>
</template>

<script setup>
import { computed, defineComponent, h, reactive, ref, resolveComponent } from "vue";
import { useRoute, useRouter } from "vue-router";
import { message } from "ant-design-vue";
import { graphQuery } from "@/api";
import PageBackButton from "@/components/PageBackButton.vue";

const route = useRoute();
const router = useRouter();
const kbId = String(route.params.kbId || "");
const loading = ref(false);
const response = ref(null);
const advancedOpen = ref([]);
const allowedRelationsText = ref("");
const form = reactive(defaultForm());

const analysisGoalOptions = [
  { value: "related_history", label: "关联历史内容" },
  { value: "impact_range", label: "影响范围分析" },
  { value: "general_qa", label: "通用图谱问答" },
];
// 固定问法模板：把"要学的功能"变成"点一下就能问"，对应图谱三条产品化路线
const queryTemplates = [
  { label: "查上下游依赖", query: "「{{实体名}}」的上游依赖和下游调用分别是哪些？", goal: "related_history", source: "declared" },
  { label: "依赖链追踪", query: "从「{{实体名}}」出发，沿依赖关系追踪 2-3 跳，列出完整依赖链。", goal: "related_history", source: "declared" },
  { label: "影响范围分析", query: "如果「{{实体名}}」发生变更，会影响哪些关联对象？请按直接/间接分级列出。", goal: "impact_range", source: "declared" },
];
function applyQueryTemplate(tpl) {
  form.query = tpl.query;
  form.analysisGoal = tpl.goal;
  form.sourceKind = tpl.source;
  message.info("已填入问法模板，请把「{{实体名}}」替换为实际对象后提交");
}

const audienceRoleOptions = [
  { value: "product", label: "产品" }, { value: "developer", label: "研发" },
  { value: "tester", label: "测试" }, { value: "operations", label: "运维" }, { value: "general", label: "通用" },
];
const sourceKindOptions = [
  { value: "declared", label: "声明式关系（确认依据）" },
  { value: "inferred", label: "自动抽取图（参考线索）" },
  { value: "all", label: "分别查看两种来源" },
];
const modeOptions = [
  { value: "graph_only", label: "仅图谱" }, { value: "hybrid", label: "图谱 + 正文检索补充" },
];

function defaultForm() {
  return { query: "", sourceKind: "declared", sourceNamespace: "", analysisGoal: "impact_range", audienceRole: "general",
    mode: "graph_only", needAnswer: true, needEvidence: true, maxHops: 2, nodeLimit: 100, edgeLimit: 200, pathLimit: 50, evidenceLimit: 20 };
}

const needsDeclaredNamespace = computed(() => form.sourceKind === "declared" || form.sourceKind === "all");
const declaredResult = computed(() => response.value?.sourceResults?.declared || (response.value?.plan?.sourceKind === "declared" ? legacyPartition("declared") : null));
const inferredResult = computed(() => response.value?.sourceResults?.inferred || (response.value?.plan?.sourceKind === "inferred" ? legacyPartition("inferred") : null));
const ragSupplement = computed(() => response.value?.ragSupplement);

function legacyPartition(sourceKind) {
  if (!response.value) return null;
  return { sourceKind, sourceNamespace: response.value.plan?.sourceNamespace, referenceOnly: sourceKind === "inferred",
    candidates: response.value.plan?.candidates || [], selectedEntity: response.value.plan?.selectedEntity,
    unresolvedTerms: response.value.plan?.unresolvedTerms || [], graph: response.value.graph || {}, evidence: response.value.evidence || [],
    impactSummary: response.value.impactSummary, answer: response.value.answer, answerStatus: response.value.answerStatus,
    warnings: response.value.warnings || [] };
}

const SourceResultCard = defineComponent({
  props: { sourceTitle: String, sourceColor: String, partition: Object, needEvidence: Boolean, allowImpact: Boolean },
  emits: ["open-graph"],
  setup(props, { emit }) {
    const Card = resolveComponent("a-card");
    const Alert = resolveComponent("a-alert");
    const Button = resolveComponent("a-button");
    const Empty = resolveComponent("a-empty");
    const List = resolveComponent("a-list");
    const ListItem = resolveComponent("a-list-item");
    const Tag = resolveComponent("a-tag");
    const itemLabel = item => item?.name || item?.label || item?.externalId || item?.external_id || "未命名实体";
    const answerText = computed(() => props.partition?.answer || "");
    const answerStatus = computed(() => props.partition?.answerStatus || "not_requested");
    const impact = computed(() => props.partition?.impactSummary);
    const referenceItems = computed(() => props.partition?.referenceImpact?.referenceItems || props.partition?.referenceImpact?.reference_items || []);
    const graph = computed(() => props.partition?.graph || {});
    const selected = computed(() => props.partition?.selectedEntity);
    const candidates = computed(() => props.partition?.candidates || []);
    const unresolved = computed(() => props.partition?.unresolvedTerms || props.partition?.unresolved_terms || []);
    const evidence = computed(() => props.partition?.evidence || []);
    const evidenceLabel = item => {
      const title = item?.title || item?.itemTitle || item?.item_id || item?.itemId || "未命名来源";
      const source = item?.sourceKind || item?.source_kind || props.partition?.sourceKind || "未知来源";
      const anchor = item?.anchored ? "已锚定" : "未锚定";
      const identity = [item?.itemId || item?.item_id, item?.chunkId || item?.chunk_id].filter(Boolean).join(" / ");
      const sourceRef = item?.sourceRef || item?.source_ref;
      const revision = [item?.version, item?.status].filter(Boolean).join(" / ");
      const path = item?.pathEntityIds || item?.path_entity_ids || [];
      const provenance = [
        `来源：${source}`, `锚定：${anchor}`,
        identity ? `对象/分块：${identity}` : "",
        sourceRef ? `来源引用：${sourceRef}` : "",
        revision ? `版本/状态：${revision}` : "",
        path.length ? `路径实体：${path.join(" → ")}` : "",
      ].filter(Boolean).join("；");
      return `${title}\n${provenance}\n${item?.snippet || "无正文摘要"}`;
    };
    const hasImpact = computed(() => impact.value && [impact.value.directReviewItems, impact.value.indirectReviewItems, impact.value.contextItems].some(items => items?.length));
    const statusMessage = computed(() => {
      if (answerStatus.value === "llm_generated") return "AI 仅根据本来源分区的受控事实整理，结果仍需复核。";
      if (answerStatus.value === "deterministic_fallback") return "当前为确定性参考说明，未与其他来源的事实混合。";
      if (answerStatus.value === "skipped_unresolved") return "未定位唯一实体，未生成摘要。";
      return "未请求或暂不可生成来源专属摘要。";
    });
    const impactGroup = (title, color, items) => {
      if (!items?.length) return null;
      return h("div", { class: "impact-group" }, [
        h("h4", [h(Tag, { color }, { default: () => title })]),
        h(List, { dataSource: items, bordered: true, size: "small" }, {
          renderItem: ({ item }) => h(ListItem, null, {
            default: () => h("div", [
              h("strong", itemLabel(item)),
              h(Tag, null, { default: () => item.externalType || item.external_type || "未分类" }),
              h("div", item.reason),
              h("small", `路径：${(item.representativePath || item.representative_path || []).join(" → ") || "未提供"}`),
            ]),
          }),
        }),
      ]);
    };
    return () => h(Card, { title: props.sourceTitle, bordered: false, style: { marginBottom: "16px" } }, {
      extra: () => graph.value?.nodes?.length ? h(Button, { type: "link", onClick: () => emit("open-graph") }, { default: () => "在图谱中查看" }) : null,
      default: () => h("div", [
        h(Alert, { type: props.partition?.referenceOnly ? "info" : "success", showIcon: true, style: { marginBottom: "12px" }, message: props.partition?.referenceOnly
          ? "自动抽取图仅提供关联参考线索，不能视为声明式确认关系或确认影响。" : "本区展示可追溯的声明式关系，用于复核；路径连通性不等于自动变更结论。" }),
        selected.value ? h("div", { class: "plan-section" }, [h("strong", "已选实体："), itemLabel(selected.value)]) : null,
        !props.partition?.referenceOnly && props.partition?.sourceNamespace ? h("div", { class: "plan-section provenance" }, `声明式命名空间：${props.partition.sourceNamespace}`) : null,
        candidates.value.length ? h("div", { class: "plan-section" }, [h("strong", "候选实体："), ...candidates.value.map((item, index) => h(Tag, { key: item.externalId || item.external_id || item.name || index }, { default: () => itemLabel(item) }))]) : null,
        unresolved.value.length ? h(Alert, { type: "warning", showIcon: true, style: { marginTop: "12px" }, message: `未解析词：${unresolved.value.join("、")}` }) : null,
        props.allowImpact && impact.value ? h("div", [h(Alert, { type: "info", showIcon: true, style: { marginTop: "12px" }, message: `基于声明式关系生成 ${impact.value.totalReviewCount || 0} 个待复核对象；结果不代表自动变更或必然受影响。` }), impact.value.partial ? h(Alert, { type: "warning", showIcon: true, style: { marginTop: "12px" }, message: "结果受查询上限影响，复核清单可能不完整。" }) : null, !hasImpact.value ? h(Empty, { description: "未返回需要复核的声明式关联对象" }) : null, impactGroup("直接关联：优先复核", "red", impact.value.directReviewItems), impactGroup("多跳关联：结合范围复核", "orange", impact.value.indirectReviewItems), impactGroup("字段引用上下文：不作为传播放大依据", "blue", impact.value.contextItems)]) : null,
        !props.allowImpact && referenceItems.value.length ? h("div", { class: "impact-group" }, [
          h("h4", [h(Tag, { color: "blue" }, { default: () => "关联参考线索" })]),
          h(List, { dataSource: referenceItems.value, bordered: true, size: "small" }, {
            renderItem: ({ item }) => h(ListItem, null, {
              default: () => h("div", [h("strong", itemLabel(item)), h("div", item.reason || "自动抽取图中的关联参考线索，需结合原始正文复核。")]),
            }),
          }),
        ]) : null,
        h("div", { class: "graph-summary" }, `已返回 ${graph.value?.nodes?.length || 0} 个节点、${graph.value?.edges?.length || 0} 条关系。${graph.value?.truncated ? " 结果已截断。" : ""}`),
        graph.value?.paths?.length
          ? h("pre", { class: "graph-paths" }, graph.value.paths.map((item, index) => `路径 ${index + 1}：${JSON.stringify(item)}`).join("\n"))
          : h(Empty, { description: "未返回图路径" }),
        props.needEvidence
          ? h("div", { class: "source-evidence" }, [
              h("h4", props.partition?.referenceOnly ? "正文参考材料" : "可追溯正文证据"),
              !props.partition?.referenceOnly && evidence.value.some(item => !item?.anchored)
                ? h(Alert, { type: "warning", showIcon: true, style: { marginBottom: "8px" }, message: "未锚定的声明式记录仅用于来源追踪，不能作为已确认正文证据或影响结论。" })
                : null,
              evidence.value.length
                ? h("pre", { class: "evidence-list" }, evidence.value.map(evidenceLabel).join("\n\n"))
                : h(Empty, { description: props.partition?.referenceOnly ? "未返回自动抽取图关联的正文参考材料" : "未返回已锚定正文证据" }),
            ])
          : null,
        props.partition?.warnings?.length
          ? h("div", { class: "source-warnings" }, props.partition.warnings.map((warning, index) => h(Alert, { key: index, type: "warning", showIcon: true, message: warning, style: { marginTop: "8px" } })))
          : null,
        answerText.value || answerStatus.value !== "not_requested"
          ? h("div", { class: "source-answer" }, [
              h("h4", props.partition?.referenceOnly ? "自动抽取图参考说明" : "AI 影响复核总结"),
              h(Alert, { type: answerStatus.value === "llm_generated" ? "success" : "info", showIcon: true, message: statusMessage.value }),
              answerText.value ? h("div", { class: "answer" }, answerText.value) : null,
            ])
          : null,
      ].filter(Boolean)),
    });
  },
});

function parseAllowedRelations() { return [...new Set(allowedRelationsText.value.split(",").map(value => value.trim()).filter(Boolean))]; }
function toPayload() {
  const payload = { query: form.query.trim(), kbId, sourceKind: form.sourceKind, analysisGoal: form.analysisGoal, audienceRole: form.audienceRole,
    mode: form.mode, needAnswer: form.needAnswer, needEvidence: form.needEvidence, maxHops: form.maxHops, nodeLimit: form.nodeLimit,
    edgeLimit: form.edgeLimit, pathLimit: form.pathLimit, evidenceLimit: form.evidenceLimit };
  if (needsDeclaredNamespace.value) { payload.sourceNamespace = form.sourceNamespace.trim(); payload.allowedRelations = parseAllowedRelations(); }
  return payload;
}
async function submitQuery() {
  if (!form.query.trim()) { message.warning("请输入图谱问题或待分析文本"); return; }
  if (needsDeclaredNamespace.value && !form.sourceNamespace.trim()) { message.warning("声明式关系图必须填写来源命名空间"); return; }
  loading.value = true; response.value = null;
  try { const res = await graphQuery(toPayload()); const body = res.data || {}; if (body.code !== undefined && body.code !== "200") { message.error(body.message || "图谱分析失败"); return; } response.value = body.data || body; }
  catch (error) { console.error("图谱分析失败", error); message.error("图谱分析失败，请稍后重试"); }
  finally { loading.value = false; }
}
function resetForm() { Object.assign(form, defaultForm()); allowedRelationsText.value = ""; response.value = null; }
function openInGraph(sourceKind, partition) {
  const selected = partition?.selectedEntity || partition?.graph?.nodes?.[0] || {};
  const graph = partition?.graph || {};
  // 把本次分析已算好的聚焦子图 + 影响分级整体传给 graph.vue，
  // 让它渲染子图而非重拉全量毛线。
  const payload = {
    kbId,
    sourceKind,
    sourceNamespace: sourceKind === "declared" ? partition?.sourceNamespace || form.sourceNamespace || "" : "",
    selectedEntity: selected,
    analysisGoal: response.value?.plan?.analysisGoal || form.analysisGoal,
    graph: { nodes: graph.nodes || [], edges: graph.edges || [], paths: graph.paths || [] },
    impactSummary: partition?.impactSummary || null,
  };
  try { sessionStorage.setItem(`rag-graph-subgraph:${kbId}`, JSON.stringify(payload)); } catch (e) { /* 容量/权限异常时退化为普通跳转 */ }
  router.push({ path: `/kb/${kbId}/graph`, query: { mode: "subgraph", sourceKind, sourceNamespace: sourceKind === "declared" ? payload.sourceNamespace || undefined : undefined } });
}
function analysisGoalLabel(value) { return ({ related_history: "关联历史内容", impact_range: "影响范围分析", general_qa: "通用图谱问答" })[value] || value; }
function audienceRoleLabel(value) { return ({ product: "产品", developer: "研发", tester: "测试", operations: "运维", general: "通用" })[value] || value; }
function sourceKindLabel(value) { return ({ declared: "声明式关系", inferred: "自动抽取图参考线索", all: "分别查看两种来源" })[value] || value; }
function modeLabel(value) { return value === "hybrid" ? "图谱 + 正文检索补充" : "仅图谱"; }
</script>

<style scoped>
.graph-query-page { padding: 16px; }
.submit-row { display: flex; justify-content: center; gap: 12px; margin-top: 20px; }
.plan-section, .graph-summary, .source-evidence, .source-answer, .source-warnings { margin-top: 12px; }
.graph-summary, .impact-group small, .provenance { color: #666; }
  .evidence-list { white-space: pre-wrap; overflow-wrap: anywhere; }
.impact-group { margin-top: 16px; }
.impact-group h4 { margin-bottom: 8px; }
.option-hint { display: block; margin-top: 4px; color: #888; font-size: 12px; }
.answer { margin-top: 12px; white-space: pre-wrap; line-height: 1.8; }
</style>

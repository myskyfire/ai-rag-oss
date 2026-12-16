import { flushPromises, mount } from "@vue/test-utils";
import { beforeEach, describe, expect, it, vi } from "vitest";

const graphQuery = vi.hoisted(() => vi.fn());
const push = vi.hoisted(() => vi.fn());
const message = vi.hoisted(() => ({ warning: vi.fn(), error: vi.fn() }));

vi.mock("@/api", () => ({ graphQuery }));
vi.mock("vue-router", () => ({
  useRoute: () => ({ params: { kbId: "101" } }),
  useRouter: () => ({ push }),
}));
vi.mock("ant-design-vue", () => ({ message }));

import GraphQuery from "../graph-query.vue";

const stubs = {
  "a-alert": { props: ["message"], template: "<div class='alert'>{{ message }}</div>" },
  "a-breadcrumb": { template: "<nav><slot /></nav>" },
  "a-breadcrumb-item": { template: "<span><slot /></span>" },
  "a-button": { emits: ["click"], template: "<button @click='$emit(\"click\")'><slot /></button>" },
  "a-card": { props: ["title"], template: "<section class='card'><h3>{{ title }}</h3><slot /><slot name='extra' /></section>" },
  "a-checkbox": { props: ["checked"], emits: ["update:checked"], template: "<input type='checkbox' :checked='checked' @change='$emit(\"update:checked\", $event.target.checked)' />" },
  "a-col": { template: "<div><slot /></div>" },
  "a-collapse": { template: "<div><slot /></div>" },
  "a-collapse-panel": { template: "<div><slot /></div>" },
  "a-descriptions": { template: "<div><slot /></div>" },
  "a-descriptions-item": { props: ["label"], template: "<div>{{ label }}<slot /></div>" },
  "a-empty": { props: ["description"], template: "<div class='empty'>{{ description }}</div>" },
  "a-form": { template: "<form><slot /></form>" },
  "a-form-item": { template: "<label><slot /></label>" },
  "a-input": { props: ["value"], emits: ["update:value"], template: "<input :value='value' @input='$emit(\"update:value\", $event.target.value)' />" },
  "a-input-number": { props: ["value"], emits: ["update:value"], template: "<input type='number' :value='value' @input='$emit(\"update:value\", Number($event.target.value))' />" },
  "a-list": { props: ["dataSource"], template: "<div><slot /></div>" },
  "a-list-item": { template: "<div><slot /></div>" },
  "a-list-item-meta": { props: ["title"], template: "<div>{{ title }}</div>" },
  "a-row": { template: "<div><slot /></div>" },
  "a-select": { props: ["value", "options"], emits: ["update:value"], template: "<select :value='value' @change='$emit(\"update:value\", $event.target.value)'><option v-for='option in options || []' :key='option.value' :value='option.value'>{{ option.label }}</option></select>" },
  "a-space": { template: "<span><slot /></span>" },
  "a-tag": { template: "<span><slot /></span>" },
  "a-textarea": { props: ["value"], emits: ["update:value"], template: "<textarea :value='value' @input='$emit(\"update:value\", $event.target.value)' />" },
  "router-link": { template: "<a><slot /></a>" },
};

function mountPage() {
  return mount(GraphQuery, { global: { stubs } });
}

function fillRequiredDeclaredFields(wrapper) {
  const textarea = wrapper.find("textarea");
  textarea.element.value = "订单查询改动影响什么";
  textarea.trigger("input");
  const sourceNamespace = wrapper.findAll("input").find(input => input.attributes("type") !== "checkbox");
  sourceNamespace.element.value = "points-prd";
  sourceNamespace.trigger("input");
}

function declaredPartition() {
  return {
    sourceKind: "declared",
    sourceNamespace: "points-prd",
    referenceOnly: false,
    selectedEntity: { externalId: "story-1", name: "订单查询" },
    graph: { nodes: [{ external_id: "story-1" }], edges: [], paths: [] },
    evidence: [{
      sourceKind: "declared",
      anchored: false,
      itemId: "item-1",
      chunkId: "chunk-1",
      title: "订单需求",
      snippet: "订单查询正文",
      sourceRef: "points-prd/story-1",
      version: "v1",
      status: "synced",
      pathEntityIds: ["story-1", "acceptance-1"],
    }],
    impactSummary: { totalReviewCount: 0, directReviewItems: [], indirectReviewItems: [], contextItems: [] },
    answer: "声明式关系复核总结",
    answerStatus: "deterministic_fallback",
    warnings: [],
  };
}

describe("图谱分析工作台", () => {
  beforeEach(() => {
    graphQuery.mockReset();
    push.mockReset();
    message.warning.mockReset();
    message.error.mockReset();
  });

  it("在声明式模式发送所有受控字段和声明式筛选", async () => {
    graphQuery.mockResolvedValue({ data: { data: { plan: { sourceKind: "declared" } } } });
    const wrapper = mountPage();
    fillRequiredDeclaredFields(wrapper);

    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    expect(graphQuery).toHaveBeenCalledWith(expect.objectContaining({
      query: "订单查询改动影响什么",
      kbId: "101",
      sourceKind: "declared",
      sourceNamespace: "points-prd",
      analysisGoal: "impact_range",
      audienceRole: "general",
      mode: "graph_only",
      needAnswer: true,
      needEvidence: true,
      maxHops: 2,
      nodeLimit: 100,
      edgeLimit: 200,
      pathLimit: 50,
      evidenceLimit: 20,
      allowedRelations: [],
    }));
  });

  it("自动抽取图不要求或发送声明式命名空间和关系筛选", async () => {
    graphQuery.mockResolvedValue({ data: { data: { plan: { sourceKind: "inferred" } } } });
    const wrapper = mountPage();
    const textarea = wrapper.find("textarea");
    textarea.element.value = "订单查询有什么关联";
    await textarea.trigger("input");
    await wrapper.findAll("select")[2].setValue("inferred");

    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    expect(graphQuery).toHaveBeenCalledWith(expect.objectContaining({
      sourceKind: "inferred",
      query: "订单查询有什么关联",
    }));
    expect(graphQuery.mock.calls[0][0]).not.toHaveProperty("sourceNamespace");
    expect(graphQuery.mock.calls[0][0]).not.toHaveProperty("allowedRelations");
  });

  it("缺少必填问题或声明来源时阻止调用", async () => {
    const wrapper = mountPage();
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    expect(message.warning).toHaveBeenCalledWith("请输入图谱问题或待分析文本");
    expect(graphQuery).not.toHaveBeenCalled();

    const textarea = wrapper.find("textarea");
    textarea.element.value = "待分析问题";
    await textarea.trigger("input");
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    expect(message.warning).toHaveBeenCalledWith("声明式关系图必须填写来源命名空间");
    expect(graphQuery).not.toHaveBeenCalled();
  });

  it("分别展示两类来源、来源免责声明和未锚定证据溯源信息", async () => {
    graphQuery.mockResolvedValue({
      data: {
        data: {
          plan: { sourceKind: "all", analysisGoal: "impact_range", audienceRole: "tester", mode: "graph_only", policy: "impact_range/tester" },
          sourceResults: {
            declared: declaredPartition(),
            inferred: {
              sourceKind: "inferred",
              referenceOnly: true,
              selectedEntity: { name: "订单查询" },
              graph: { nodes: [{ name: "订单查询" }], edges: [], paths: [] },
              evidence: [],
              referenceImpact: { referenceItems: [{ name: "验收条件", reason: "抽取关系", sourceKind: "inferred", referenceOnly: true }] },
              answer: "仅为参考线索",
              answerStatus: "deterministic_fallback",
              warnings: [],
            },
          },
          ragSupplement: { emptyReason: "仅图谱模式未请求正文补充" },
        },
      },
    });
    const wrapper = mountPage();
    fillRequiredDeclaredFields(wrapper);
    await wrapper.findAll("select")[2].setValue("all");
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    const text = wrapper.text();
    expect(text).toContain("声明式确认与影响复核");
    expect(text).toContain("自动抽取图参考线索");
    expect(text).toContain("不能视为声明式确认关系或确认影响");
    expect(text).toContain("未锚定的声明式记录仅用于来源追踪");
    expect(text).toContain("来源：declared");
    expect(text).toContain("对象/分块：item-1 / chunk-1");
    expect(text).toContain("来源引用：points-prd/story-1");
    expect(text).toContain("版本/状态：v1 / synced");
    expect(text).toContain("路径实体：story-1 → acceptance-1");
    expect(text).toContain("两者没有被合并为同一张图或同一影响结论");
  });

  it("兼容旧的单来源顶层结果并按来源导航", async () => {
    graphQuery.mockResolvedValue({
      data: {
        data: {
          plan: { sourceKind: "declared", sourceNamespace: "points-prd", selectedEntity: { externalId: "story-9", name: "订单查询" } },
          graph: { nodes: [{ externalId: "story-9", name: "订单查询" }], edges: [], paths: [] },
          evidence: [],
          impactSummary: { totalReviewCount: 0, directReviewItems: [], indirectReviewItems: [], contextItems: [] },
          answer: "兼容摘要",
          answerStatus: "deterministic_fallback",
          warnings: [],
        },
      },
    });
    const wrapper = mountPage();
    fillRequiredDeclaredFields(wrapper);
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    expect(wrapper.text()).toContain("声明式确认与影响复核");
    await wrapper.findAll("button").find(button => button.text() === "在图谱中查看").trigger("click");
    expect(push).toHaveBeenCalledWith({
      path: "/kb/101/graph",
      query: { mode: "subgraph", sourceKind: "declared", sourceNamespace: "points-prd" },
    });
  });

  it("旧格式带节点/关系/候选实体时正常渲染，且重复分析触发卸载重挂载不崩溃", async () => {
    graphQuery.mockResolvedValue({
      data: {
        data: {
          plan: {
            sourceKind: "declared",
            sourceNamespace: "points-prd",
            selectedEntity: { externalId: "story-2", name: "浏览任务中心并领取任务" },
            candidates: [{ externalId: "story-2", name: "浏览任务中心并领取任务" }],
            unresolvedTerms: [],
          },
          graph: {
            nodes: [{ externalId: "story-2", name: "浏览任务中心并领取任务" }],
            edges: [{ fromExternalId: "story-2", toExternalId: "feature-2", relation: "implements" }],
            paths: [{ hop: 1, entityIds: ["story-2", "feature-2"] }],
          },
          evidence: [],
          impactSummary: { totalReviewCount: 0, directReviewItems: [], indirectReviewItems: [], contextItems: [] },
          answer: "",
          answerStatus: "not_requested",
          warnings: [],
        },
      },
    });
    const wrapper = mountPage();
    fillRequiredDeclaredFields(wrapper);

    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();
    expect(wrapper.text()).toContain("已返回 1 个节点、1 条关系");
    expect(wrapper.text()).toContain("候选实体");

    // 第二次分析：结果区块从 null → 数据 → null → 数据，覆盖此前 nextSibling 崩溃的卸载/重挂载路径
    graphQuery.mockResolvedValue({
      data: {
        data: {
          plan: { sourceKind: "declared", sourceNamespace: "points-prd", selectedEntity: { externalId: "story-9", name: "订单查询" } },
          graph: { nodes: [], edges: [], paths: [] },
          evidence: [],
          warnings: [],
        },
      },
    });
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();
    expect(wrapper.text()).toContain("已返回 0 个节点、0 条关系");
  });
});

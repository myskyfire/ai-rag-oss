import { flushPromises, mount } from "@vue/test-utils";
import { nextTick } from "vue";
import { beforeEach, describe, expect, it, vi } from "vitest";

const graphQuery = vi.hoisted(() => vi.fn());
const getGraphEntityNames = vi.hoisted(() => vi.fn());
const push = vi.hoisted(() => vi.fn());
const message = vi.hoisted(() => ({ warning: vi.fn(), info: vi.fn(), error: vi.fn() }));

vi.mock("@/api", () => ({ graphQuery, getGraphEntityNames }));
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

function textInput(wrapper) {
  return wrapper.findAll("input").find(input => !["checkbox", "number"].includes(input.attributes("type")));
}

function fillQuestion(wrapper, question = "订单查询改动影响什么") {
  const textarea = wrapper.find("textarea");
  textarea.element.value = question;
  textarea.trigger("input");
}

async function selectSourceKind(wrapper, value) {
  // select[0] 选实体，[1] 分析目标，[2] 查看角度，[3] 图谱来源，[4] 结果模式
  await wrapper.findAll("select")[3].setValue(value);
  await nextTick();
}

async function fillRequiredDeclaredFields(wrapper) {
  fillQuestion(wrapper);
  await selectSourceKind(wrapper, "declared");
  const namespace = textInput(wrapper);
  namespace.element.value = "points-prd";
  namespace.trigger("input");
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

describe("知识图谱关系分析工作台", () => {
  beforeEach(() => {
    graphQuery.mockReset();
    getGraphEntityNames.mockReset();
    push.mockReset();
    message.warning.mockReset();
    message.error.mockReset();
    getGraphEntityNames.mockResolvedValue({ data: { data: { entities: [{ name: "订单服务", type: "Service", sourceKind: "declared" }] } } });
  });

  it("加载实体补全，并在缺省来源时交由服务端自动选源", async () => {
    graphQuery.mockResolvedValue({ data: { data: { plan: { sourceKind: "inferred" } } } });
    const wrapper = mountPage();
    await flushPromises();
    expect(getGraphEntityNames).toHaveBeenCalledWith("101", "");
    expect(wrapper.findAll("select")[0].text()).toContain("订单服务");

    fillQuestion(wrapper, "订单查询有什么关联");
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    expect(graphQuery.mock.calls[0][0]).not.toHaveProperty("sourceKind");
    expect(graphQuery.mock.calls[0][0]).not.toHaveProperty("sourceNamespace");
    expect(graphQuery.mock.calls[0][0]).toMatchObject({
      query: "订单查询有什么关联",
      kbId: "101",
      analysisGoal: "related_history",
      audienceRole: "general",
      mode: "hybrid",
    });
  });

  it("显式声明式模式发送所有受控字段和声明式筛选", async () => {
    graphQuery.mockResolvedValue({ data: { data: { plan: { sourceKind: "declared" } } } });
    const wrapper = mountPage();
    await fillRequiredDeclaredFields(wrapper);

    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    expect(graphQuery).toHaveBeenCalledWith(expect.objectContaining({
      query: "订单查询改动影响什么",
      kbId: "101",
      sourceKind: "declared",
      sourceNamespace: "points-prd",
      analysisGoal: "related_history",
      audienceRole: "general",
      mode: "hybrid",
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
    fillQuestion(wrapper, "订单查询有什么关联");
    await selectSourceKind(wrapper, "inferred");

    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    expect(graphQuery).toHaveBeenCalledWith(expect.objectContaining({
      sourceKind: "inferred",
      query: "订单查询有什么关联",
    }));
    expect(graphQuery.mock.calls[0][0]).not.toHaveProperty("sourceNamespace");
    expect(graphQuery.mock.calls[0][0]).not.toHaveProperty("allowedRelations");
  });

  it("缺少必填问题或显式声明来源命名空间时阻止调用", async () => {
    const wrapper = mountPage();
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    expect(message.warning).toHaveBeenCalledWith("请输入图谱问题或待分析文本");
    expect(graphQuery).not.toHaveBeenCalled();

    fillQuestion(wrapper, "待分析问题");
    await selectSourceKind(wrapper, "declared");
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
    await fillRequiredDeclaredFields(wrapper);
    await selectSourceKind(wrapper, "all");
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    const text = wrapper.text();
    expect(text).toContain("已核实关系");
    expect(text).toContain("参考线索（自动抽取）");
    expect(text).toContain("不能视为声明式确认关系或确认影响");
    expect(text).toContain("未锚定的声明式记录仅用于来源追踪");
    expect(text).toContain("来源：declared");
    expect(text).toContain("对象/分块：item-1 / chunk-1");
    expect(text).toContain("来源引用：points-prd/story-1");
    expect(text).toContain("版本/状态：v1 / synced");
    expect(text).toContain("路径实体：story-1 → acceptance-1");
    expect(text).toContain("来源由服务端根据知识库已有数据自动判断");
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
    await fillRequiredDeclaredFields(wrapper);
    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();

    expect(wrapper.text()).toContain("已核实关系");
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
    await fillRequiredDeclaredFields(wrapper);

    await wrapper.findAll("button").find(button => button.text() === "开始分析").trigger("click");
    await flushPromises();
    expect(wrapper.text()).toContain("已返回 1 个节点、1 条关系");
    expect(wrapper.text()).toContain("候选实体");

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

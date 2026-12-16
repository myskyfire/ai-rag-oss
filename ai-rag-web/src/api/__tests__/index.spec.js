import { beforeEach, describe, expect, it, vi } from "vitest";

const api = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}));

vi.mock("../request/platform", () => ({
  default: api,
}));

import {
  askData,
  createEvalTask,
  getEvalTaskResults,
  getGraphData,
  graphQuery,
  getTaskList,
  reindexItem,
  rerunRelationshipSource,
  searchData,
  syncRelationshipSource,
  validateRelationshipSource,
} from "../index";

describe("RAG 前端 API 请求契约", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("应携带图谱来源筛选参数查询知识库图谱", () => {
    const params = { sourceKind: "declared", namespace: "points-prd" };

    getGraphData("test_neo", params);

    expect(api.get).toHaveBeenCalledWith("/rag/kbs/test_neo/graph", { params });
  });

  it("应按关系来源的校验、同步与重放协议发起请求", () => {
    const manifest = { sourceRef: "points-prd", entities: [] };

    validateRelationshipSource("test_neo", manifest);
    syncRelationshipSource("test_neo", manifest, true);
    rerunRelationshipSource("test_neo", "source-8", true);

    expect(api.post).toHaveBeenNthCalledWith(
      1,
      "/rag/kbs/test_neo/relationship-sources/validate",
      manifest,
    );
    expect(api.post).toHaveBeenNthCalledWith(
      2,
      "/rag/kbs/test_neo/relationship-sources/sync",
      manifest,
      { params: { dryRun: true } },
    );
    expect(api.post).toHaveBeenNthCalledWith(
      3,
      "/rag/kbs/test_neo/relationship-sources/source-8/rerun",
      null,
      { params: { dryRun: true } },
    );
  });

  it("未指定演练参数时应明确传递 dryRun=false", () => {
    const manifest = { sourceRef: "points-prd" };

    syncRelationshipSource("test_neo", manifest);
    rerunRelationshipSource("test_neo", "source-8");

    expect(api.post).toHaveBeenNthCalledWith(
      1,
      "/rag/kbs/test_neo/relationship-sources/sync",
      manifest,
      { params: { dryRun: false } },
    );
    expect(api.post).toHaveBeenNthCalledWith(
      2,
      "/rag/kbs/test_neo/relationship-sources/source-8/rerun",
      null,
      { params: { dryRun: false } },
    );
  });

  it("应区分检索与问答请求的接口和请求体", () => {
    const searchRequest = { kbCode: "test_neo", query: "积分规则", topK: 5 };
    const askRequest = { ...searchRequest, stream: true };

    searchData(searchRequest);
    askData(askRequest);

    expect(api.post).toHaveBeenNthCalledWith(1, "/rag/search", searchRequest);
    expect(api.post).toHaveBeenNthCalledWith(2, "/rag/ask", askRequest);
  });

  it("应调用独立图谱分析端点并保留完整公开载荷", () => {
    const request = {
      query: "变更 story-1 影响什么",
      kbId: "101",
      sourceKind: "declared",
      sourceNamespace: "points-prd",
      scope: "related_history",
      analysisGoal: "related_history",
      audienceRole: "developer",
      mode: "hybrid",
      needAnswer: true,
      needEvidence: true,
      maxHops: 2,
      nodeLimit: 100,
      edgeLimit: 200,
      pathLimit: 50,
      evidenceLimit: 20,
      allowedRelations: ["dependsOn"],
    };

    graphQuery(request);

    expect(api.post).toHaveBeenCalledWith("/rag/graph-query", request);
  });

  it("应通过正确路径触发重建索引并携带任务列表筛选条件", () => {
    const taskFilters = { itemId: "2087707592137031681", taskStatus: "failed" };

    reindexItem("2087707592137031681");
    getTaskList(taskFilters);

    expect(api.post).toHaveBeenCalledWith("/rag/items/2087707592137031681/reindex");
    expect(api.get).toHaveBeenCalledWith("/rag/tasks", { params: taskFilters });
  });

  it("应按评测任务协议创建任务并分页查询结果", () => {
    const task = { datasetId: "dataset-1", topK: 10 };
    const pagination = { pageNo: 2, pageSize: 20 };

    createEvalTask(task);
    getEvalTaskResults("eval-task-9", pagination);

    expect(api.post).toHaveBeenCalledWith("/rag/eval/tasks", task);
    expect(api.get).toHaveBeenCalledWith("/rag/eval/tasks/eval-task-9/results", {
      params: pagination,
    });
  });
});

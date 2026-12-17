import { beforeEach, describe, expect, it, vi } from "vitest";

const getModelList = vi.hoisted(() => vi.fn());

vi.mock("@/api", () => ({ getModelList }));

import { useModelReadiness } from "../useModelReadiness";

function responseWith(models) {
  return { data: { code: "200", data: { records: models } } };
}

describe("文档导入前的模型配置就绪检查", () => {
  beforeEach(() => {
    getModelList.mockReset();
  });

  it("Embedding 与 LLM 均已启用且配置密钥时判定为就绪", async () => {
    getModelList.mockResolvedValue(
      responseWith([
        { modelType: "embedding", isEnabled: true, apiKeyConfigured: true },
        { modelType: "llm", isEnabled: true, apiKeyConfigured: true },
        { modelType: "reranker", isEnabled: true, apiKeyConfigured: true },
      ])
    );

    const state = useModelReadiness();
    expect(await state.checkModelReadiness()).toBe(true);
    expect(state.ready.value).toBe(true);
    expect(state.missingModels.value).toHaveLength(0);
  });

  it("缺少 LLM 时判定为未就绪并给出缺失项", async () => {
    getModelList.mockResolvedValue(
      responseWith([{ modelType: "embedding", isEnabled: true, apiKeyConfigured: true }])
    );

    const state = useModelReadiness();
    expect(await state.checkModelReadiness()).toBe(false);
    expect(state.ready.value).toBe(false);
    expect(state.missingModels.value.map((m) => m.type)).toEqual(["llm"]);
    expect(state.missingLabels.value).toContain("LLM");
  });

  it("禁用或未配置密钥的模型不算已配置", async () => {
    getModelList.mockResolvedValue(
      responseWith([
        { modelType: "embedding", isEnabled: false, apiKeyConfigured: true },
        { modelType: "llm", isEnabled: true, apiKeyConfigured: false },
      ])
    );

    const state = useModelReadiness();
    expect(await state.checkModelReadiness()).toBe(false);
    expect(state.missingModels.value.map((m) => m.type)).toEqual(["embedding", "llm"]);
  });

  it("接口读取失败时按未就绪处理（fail-closed）", async () => {
    getModelList.mockRejectedValue(new Error("network error"));

    const state = useModelReadiness();
    expect(await state.checkModelReadiness()).toBe(false);
    expect(state.ready.value).toBe(false);
    expect(state.checkError.value).not.toBe("");
  });

  it("未就绪时跳转配置页并携带缺失类型", async () => {
    getModelList.mockResolvedValue(
      responseWith([{ modelType: "embedding", isEnabled: true, apiKeyConfigured: true }])
    );
    const push = vi.fn();

    const state = useModelReadiness();
    await state.checkModelReadiness();
    state.redirectToModelConfig({ push }, { from: "import", kbId: "7" });

    expect(push).toHaveBeenCalledWith({
      name: "modelConfig",
      query: { from: "import", kbId: "7", missing: "llm" },
    });
  });

  it("checkAndRedirect 在未就绪时自动跳转，就绪时不跳转", async () => {
    const push = vi.fn();
    getModelList.mockResolvedValueOnce(
      responseWith([{ modelType: "embedding", isEnabled: true, apiKeyConfigured: true }])
    );
    const state = useModelReadiness();
    expect(await state.checkAndRedirect({ push })).toBe(false);
    expect(push).toHaveBeenCalledTimes(1);

    getModelList.mockResolvedValueOnce(
      responseWith([
        { modelType: "embedding", isEnabled: true, apiKeyConfigured: true },
        { modelType: "llm", isEnabled: true, apiKeyConfigured: true },
      ])
    );
    const state2 = useModelReadiness();
    expect(await state2.checkAndRedirect({ push })).toBe(true);
    expect(push).toHaveBeenCalledTimes(1);
  });

  it("兼容后端返回数组而非分页对象", async () => {
    getModelList.mockResolvedValue({
      data: {
        code: "200",
        data: [
          { modelType: "embedding", isEnabled: true, apiKeyConfigured: true },
          { modelType: "llm", isEnabled: true, apiKeyConfigured: true },
        ],
      },
    });

    const state = useModelReadiness();
    expect(await state.checkModelReadiness()).toBe(true);
  });
});

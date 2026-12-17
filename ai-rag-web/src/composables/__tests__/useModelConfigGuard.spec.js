import { beforeEach, describe, expect, it, vi } from "vitest";

const getModelList = vi.hoisted(() => vi.fn());
const getKbDetail = vi.hoisted(() => vi.fn());
const getMyTeams = vi.hoisted(() => vi.fn());
const modalWarning = vi.hoisted(() => vi.fn());

vi.mock("@/api", () => ({ getModelList, getKbDetail, getMyTeams }));
vi.mock("ant-design-vue", () => ({ Modal: { warning: modalWarning } }));

import { useModelConfigGuard } from "../useModelConfigGuard";

function responseWith(models) {
  return { data: { code: "200", data: { records: models } } };
}
const missingOne = [{ modelType: "embedding", isEnabled: true, apiKeyConfigured: true }];

function setUser(user) {
  localStorage.setItem("user_info", JSON.stringify(user));
}
/** 团队知识库：getKbDetail 返回 teamId */
function teamKb(teamId = 5) {
  return { data: { code: "200", data: { teamId, ownerId: 100 } } };
}
/** getMyTeams 返回带 myRole 的团队列表 */
function teamsWith(role) {
  return { data: { code: "200", data: [{ id: 5, myRole: role }] } };
}

describe("模型缺失时的角色分流（平台 admin / 团队 owner+admin）", () => {
  beforeEach(() => {
    getModelList.mockReset();
    getKbDetail.mockReset();
    getMyTeams.mockReset();
    modalWarning.mockReset();
    localStorage.clear();
    getModelList.mockResolvedValue(responseWith(missingOne));
  });

  it("平台 admin（role=admin）未就绪时跳转配置页，不弹框", async () => {
    setUser({ id: 1, role: "admin" });
    const push = vi.fn();

    const guard = useModelConfigGuard();
    expect(await guard.checkAndHandle({ push }, "7", { from: "import" })).toBe(false);
    expect(push).toHaveBeenCalledTimes(1);
    expect(modalWarning).not.toHaveBeenCalled();
  });

  it("平台超管（platformAdmin=true 但 role=user）未就绪时跳转配置页", async () => {
    setUser({ id: 1, role: "user", platformAdmin: true });
    const push = vi.fn();

    const guard = useModelConfigGuard();
    expect(await guard.checkAndHandle({ push }, "7", { from: "import" })).toBe(false);
    expect(push).toHaveBeenCalledTimes(1);
    expect(modalWarning).not.toHaveBeenCalled();
  });

  it("团队 owner 未就绪时跳转配置页", async () => {
    setUser({ id: 42, role: "user" });
    getKbDetail.mockResolvedValue(teamKb());
    getMyTeams.mockResolvedValue(teamsWith("owner"));
    const push = vi.fn();

    const guard = useModelConfigGuard();
    expect(await guard.checkAndHandle({ push }, "7", { from: "import" })).toBe(false);
    expect(getKbDetail).toHaveBeenCalledWith("7");
    expect(getMyTeams).toHaveBeenCalled();
    expect(push).toHaveBeenCalledTimes(1);
    expect(modalWarning).not.toHaveBeenCalled();
  });

  it("团队 admin 未就绪时跳转配置页", async () => {
    setUser({ id: 42, role: "user" });
    getKbDetail.mockResolvedValue(teamKb());
    getMyTeams.mockResolvedValue(teamsWith("admin"));
    const push = vi.fn();

    const guard = useModelConfigGuard();
    expect(await guard.checkAndHandle({ push }, "7", { from: "import" })).toBe(false);
    expect(push).toHaveBeenCalledTimes(1);
    expect(modalWarning).not.toHaveBeenCalled();
  });

  it("团队普通成员（member）未就绪时弹框提示联系管理员，不跳转", async () => {
    setUser({ id: 9, role: "user" });
    getKbDetail.mockResolvedValue(teamKb());
    getMyTeams.mockResolvedValue(teamsWith("member"));
    const push = vi.fn();

    const guard = useModelConfigGuard();
    expect(await guard.checkAndHandle({ push }, "7", { from: "import" })).toBe(false);
    expect(push).not.toHaveBeenCalled();
    expect(modalWarning).toHaveBeenCalledTimes(1);
    expect(modalWarning.mock.calls[0][0].content).toContain("管理员");
  });

  it("团队只读成员（readonly）未就绪时弹框，不跳转", async () => {
    setUser({ id: 9, role: "user" });
    getKbDetail.mockResolvedValue(teamKb());
    getMyTeams.mockResolvedValue(teamsWith("readonly"));
    const push = vi.fn();

    const guard = useModelConfigGuard();
    expect(await guard.checkAndHandle({ push }, "7", { from: "import" })).toBe(false);
    expect(push).not.toHaveBeenCalled();
    expect(modalWarning).toHaveBeenCalledTimes(1);
  });

  it("个人知识库（无 teamId）owner 未就绪时可跳转配置页", async () => {
    setUser({ id: 42, role: "user" });
    getKbDetail.mockResolvedValue({ data: { code: "200", data: { teamId: null, ownerId: 42 } } });
    const push = vi.fn();

    const guard = useModelConfigGuard();
    expect(await guard.checkAndHandle({ push }, "7", { from: "import" })).toBe(false);
    expect(getMyTeams).not.toHaveBeenCalled();
    expect(push).toHaveBeenCalledTimes(1);
    expect(modalWarning).not.toHaveBeenCalled();
  });

  it("模型就绪时不跳转也不弹框", async () => {
    setUser({ id: 9, role: "user" });
    getModelList.mockResolvedValue(
      responseWith([
        { modelType: "embedding", isEnabled: true, apiKeyConfigured: true },
        { modelType: "llm", isEnabled: true, apiKeyConfigured: true },
      ])
    );
    const push = vi.fn();

    const guard = useModelConfigGuard();
    expect(await guard.checkAndHandle({ push }, "7")).toBe(true);
    expect(push).not.toHaveBeenCalled();
    expect(modalWarning).not.toHaveBeenCalled();
    expect(getKbDetail).not.toHaveBeenCalled();
    expect(getMyTeams).not.toHaveBeenCalled();
  });
});

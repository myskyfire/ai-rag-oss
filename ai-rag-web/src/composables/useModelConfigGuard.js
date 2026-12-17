/**
 * 模型配置守卫
 *
 * 当文档导入/上传前检测到模型未配置时：
 * - 平台管理员，或该知识库所属团队的 admin/owner → 跳转模型配置页
 * - 其他用户（团队 member/readonly 等）→ 弹框提示联系管理员配置
 *
 * 模型配置是否就绪统一由 useModelReadiness 判定（数据源为后端 kb_model）。
 * 访问权限统一由 modelConfigPermission 判定（与后端 RBAC 对齐）。
 */
import { Modal } from "ant-design-vue";
import { useModelReadiness } from "./useModelReadiness";
import { canAccessModelConfig, isPlatformAdmin } from "./modelConfigPermission";

export function useModelConfigGuard() {
  const readiness = useModelReadiness();

  /** 平台管理员判定（供外部复用） */
  function getIsAdmin() {
    return isPlatformAdmin();
  }

  /** 弹框提示普通用户联系管理员 */
  function promptContactAdmin() {
    const missing = readiness.missingLabels.value || "Embedding / LLM";
    Modal.warning({
      title: "模型配置未完成",
      content: `当前系统缺少 ${missing} 模型配置，暂时无法导入或上传文档。请联系系统管理员在「系统设置 → 模型配置」中完成配置后再试。`,
      okText: "我知道了",
      width: 460,
    });
  }

  /**
   * 处理"模型未就绪"：按角色决定跳转配置页或弹框提示。
   * @param {object} router Vue Router 实例
   * @param {string|number} kbId 知识库 ID（用于判定 owner）
   * @param {object} [extraQuery] 额外的路由 query
   * @returns {Promise<boolean>} 模型是否就绪
   */
  async function handleMissing(router, kbId, extraQuery = {}) {
    if (readiness.ready.value) return true;

    const allowed = await canAccessModelConfig(kbId);

    if (allowed) {
      readiness.redirectToModelConfig(router, { ...extraQuery, kbId });
    } else {
      promptContactAdmin();
    }
    return false;
  }

  /**
   * 检查模型配置，未就绪时按角色分流处理。
   * @param {object} router Vue Router 实例
   * @param {string|number} kbId 知识库 ID
   * @param {object} [extraQuery] 额外的路由 query
   * @returns {Promise<boolean>} 模型是否就绪
   */
  async function checkAndHandle(router, kbId, extraQuery = {}) {
    const ok = await readiness.checkModelReadiness();
    if (!ok) await handleMissing(router, kbId, extraQuery);
    return ok;
  }

  return {
    ...readiness,
    isAdmin: getIsAdmin(),
    canAccessModelConfig,
    promptContactAdmin,
    handleMissing,
    checkAndHandle,
  };
}

/**
 * 模型配置页访问权限判定（纯函数，供守卫与路由守卫共用）。
 *
 * 权限体系（与后端 TeamAuthorizationService / MemberRole 对齐）：
 * - 平台层：role=admin/super_admin 或 platformAdmin=true（sys_user.is_platform_admin），与团队正交；
 * - 团队层：readonly(10) / member(20) / admin(30) / owner(40)，管理角色为 admin + owner（isAdminPlus）。
 *
 * 允许进入「系统设置 → 模型配置」的条件：平台管理员，或该知识库所属团队的 admin/owner。
 * 个人知识库（无 teamId）不按团队角色，回退到知识库 ownerId。
 */
import { getKbDetail, getMyTeams } from "@/api";

/** 团队管理角色等级 >= admin */
const TEAM_ADMIN_ROLES = ["admin", "owner"];

function readUser() {
  try {
    return JSON.parse(localStorage.getItem("user_info") || "{}") || {};
  } catch {
    return {};
  }
}

/** 是否为平台管理员（role 或 platformAdmin 标记） */
export function isPlatformAdmin(user = readUser()) {
  return user.role === "admin" || user.role === "super_admin" || user.platformAdmin === true;
}

/** 当前用户在团队中的角色是否为 admin+（admin 或 owner） */
export function isTeamAdminPlus(myRole) {
  return TEAM_ADMIN_ROLES.includes(String(myRole || "").toLowerCase());
}

/**
 * 判断当前用户是否有权进入模型配置页。
 * @param {string|number} kbId 当前知识库 ID（用于定位所属团队）
 * @returns {Promise<boolean>}
 */
export async function canAccessModelConfig(kbId) {
  const user = readUser();
  if (isPlatformAdmin(user)) return true;

  const uid = user.id;
  if (!kbId || uid == null) return false;

  try {
    const kbRes = await getKbDetail(kbId);
    const kb = kbRes?.data?.data;
    if (!kb) return false;

    // 个人知识库：无 teamId，回退到知识库 owner 判定
    if (kb.teamId == null || kb.teamId === "") {
      return kb.ownerId != null && String(kb.ownerId) === String(uid);
    }

    // 团队知识库：从"我加入的团队"里找该团队的角色（myRole 由后端下发）
    const teamsRes = await getMyTeams();
    const teams = teamsRes?.data?.data || [];
    const team = teams.find((t) => String(t.id) === String(kb.teamId));
    return isTeamAdminPlus(team?.myRole);
  } catch {
    return false;
  }
}

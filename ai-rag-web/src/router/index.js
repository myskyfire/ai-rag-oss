import { createRouter, createWebHistory } from 'vue-router';
import routes from './router';
import NProgress from 'nprogress';
import 'nprogress/nprogress.css';
import API from '@/api/request/platform';
import { canAccessModelConfig } from '@/composables/modelConfigPermission';

NProgress.configure({ showSpinner: false });

const router = createRouter({
  history: createWebHistory(),
  routes,
});

// 登录状态缓存，避免每次路由切换都请求 userinfo
let loginChecked = false;
let isLoggedIn = false;
let currentRole = null;
/** 完整登录用户：role / platformAdmin / teamRole，供角色分流与 Vue 组件读取 */
let currentUser = null;

/** 平台管理员：后端 platformAdmin 标记优先，兼容旧 role=admin/super_admin */
function isPlatformAdminRole() {
  return !!(currentUser && currentUser.platformAdmin)
    || currentRole === 'admin' || currentRole === 'super_admin';
}

/** 团队管理员：团队 owner/admin，平台管理员亦视为具备 */
function isTeamManagerRole() {
  const tr = currentUser && currentUser.teamRole;
  return tr === 'owner' || tr === 'admin' || isPlatformAdminRole();
}

/** 登录成功后由登录页调用，缓存完整用户信息 */
export function markLoggedIn(user) {
  loginChecked = true;
  isLoggedIn = true;
  currentUser = user || null;
  currentRole = user && user.role ? user.role : null;
}

/** 当前用户角色（'admin' / 'user'），供侧边栏菜单按角色隐藏管理项 */
export function getCurrentRole() {
  return currentRole;
}

/** 当前完整登录用户（含 teamRole / platformAdmin） */
export function getCurrentUser() {
  return currentUser;
}

/** 退出登录后调用，清空缓存 */
export function markLoggedOut() {
  loginChecked = false;
  isLoggedIn = false;
  currentRole = null;
  currentUser = null;
}

/** 路由是否要求管理员权限（兼容子路由：检查整条匹配链） */
function needsAdmin(to) {
  return to.matched.some((r) => r.meta && r.meta.requiresAdmin);
}

/** 路由是否要求平台管理员权限（比团队管理员更严格，如全局任务中心） */
function needsPlatformAdmin(to) {
  return to.matched.some((r) => r.meta && r.meta.requiresPlatformAdmin);
}

/**
 * 判断当前用户是否有权访问模型配置页（平台管理员，或该 KB 所属团队 admin/owner）。
 * 用于让被引导至配置页的用户能够访问该页；平台管理员另由 role 分支放行。
 */
async function canAccessConfigQuery(to) {
  const kbId = to.query && to.query.kbId;
  return canAccessModelConfig(kbId);
}

router.beforeEach(async (to, from, next) => {
  NProgress.start();

  // 1. 白名单：登录页、注册页不需要校验
  if (to.path === '/login' || to.path === '/register') {
    next();
    return;
  }

  // 2. 已校验过且已登录：仅对管理员路由做角色拦截
  if (loginChecked && isLoggedIn) {
    // 平台管理员专属路由（如全局任务中心）：团队 owner/admin 一律拦截
    if (needsPlatformAdmin(to) && !isPlatformAdminRole()) {
      next({ path: '/portal' });
      return;
    }
    if (needsAdmin(to) && !isTeamManagerRole()) {
      // 模型配置页：允许被引导而来的团队 admin+ 访问
      if (to.name === 'modelConfig' && (await canAccessConfigQuery(to))) {
        next();
        return;
      }
      next({ path: '/portal' });
      return;
    }
    next();
    return;
  }

  // 3. 调后端校验会话是否有效（同时拿到角色）
  try {
    const resp = await API.get('/rag/auth/userinfo');
    if (resp.data && resp.data.code === '200') {
      loginChecked = true;
      isLoggedIn = true;
      currentUser = resp.data.data || null;
      currentRole = resp.data.data ? resp.data.data.role : null;
      // 平台管理员专属路由（如全局任务中心）：团队 owner/admin 一律拦截
      if (needsPlatformAdmin(to) && !isPlatformAdminRole()) {
        next({ path: '/portal' });
        return;
      }
      if (needsAdmin(to) && !isTeamManagerRole()) {
        // 模型配置页：允许被引导而来的团队 admin+ 访问
        if (to.name === 'modelConfig' && (await canAccessConfigQuery(to))) {
          next();
          return;
        }
        next({ path: '/portal' });
        return;
      }
      next();
      return;
    }
  } catch (e) {
    // 未登录或会话过期，走下方跳转登录页
  }

  // 4. 未登录 — 跳转登录页并带上回跳地址
  loginChecked = false;
  isLoggedIn = false;
  currentRole = null;
  currentUser = null;
  next({ path: '/login', query: { redirect: to.fullPath } });
});

router.afterEach((to) => {
  if (to.meta && to.meta.title) {
    document.title = `${to.meta.title} - 知源`;
  }
  NProgress.done();
});

export default router;

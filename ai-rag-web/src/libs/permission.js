/**
 * 权限指令模块。
 *
 * 用于前端页面的权限检查和控制。
 * 设计依据：RAG权限模型详细设计文档.md § 权限前端实现
 */

/**
 * v-permission 指令
 *
 * 用法：
 *   v-permission="'read'"                    - 检查是否有read权限
 *   v-permission="['read', 'edit']"          - 检查是否有read或edit权限
 *   v-permission:resource="'kb_1'"           - 检查对特定资源的权限
 *   v-permission:action="'manage'"           - 检查特定的权限动作
 */
export const vPermission = {
  mounted(el, binding) {
    const permissionStr = binding.value;
    const resourceId = binding.modifiers.resource || binding.arg;
    const action = binding.modifiers.action;

    // 获取当前用户的权限信息（从全局状态或localStorage）
    const userPermissions = getUserPermissions();
    const userRole = getUserRole();

    // 超级管理员全量访问
    if (userRole === 'super_admin' || userRole === 'admin') {
      return;
    }

    // 权限检查
    let hasPermission = false;

    if (Array.isArray(permissionStr)) {
      // 检查是否有数组中的任一权限
      hasPermission = permissionStr.some(p => checkPermission(p, resourceId, action, userPermissions));
    } else {
      // 检查单个权限
      hasPermission = checkPermission(permissionStr, resourceId, action, userPermissions);
    }

    // 如果没有权限，隐藏或禁用元素
    if (!hasPermission) {
      el.style.display = 'none';
    }
  },
};

/**
 * usePermission Hook
 *
 * 在组件中使用权限检查逻辑
 */
export function usePermission() {
  const userRole = getUserRole();
  const userPermissions = getUserPermissions();

  const isAdmin = () => {
    return userRole === 'admin' || userRole === 'super_admin';
  };

  const canRead = (resourceType, resourceId) => {
    return checkPermission('read', resourceId, null, userPermissions);
  };

  const canEdit = (resourceType, resourceId) => {
    return checkPermission('edit', resourceId, null, userPermissions);
  };

  const canManage = (resourceType, resourceId) => {
    return checkPermission('manage', resourceId, null, userPermissions);
  };

  const canAccess = (resourceType, resourceId) => {
    return isAdmin() || canRead(resourceType, resourceId);
  };

  return {
    isAdmin,
    canRead,
    canEdit,
    canManage,
    canAccess,
  };
}

/**
 * 检查用户是否有权限
 *
 * @param {string} permission - 权限类型 (read/edit/manage)
 * @param {string|number} resourceId - 资源ID
 * @param {string} action - 操作类型
 * @param {Array} userPermissions - 用户权限列表
 * @returns {boolean} 是否有权限
 */
function checkPermission(permission, resourceId, action, userPermissions) {
  // 一期实现：简单的权限检查
  // TODO: 后续需支持细粒度权限检查（资源级、行为级）

  if (!userPermissions) {
    return false;
  }

  // 如果检查特定资源
  if (resourceId) {
    const resourcePerms = userPermissions[resourceId];
    return resourcePerms && resourcePerms.includes(permission);
  }

  // 全局权限检查
  return userPermissions.includes(permission);
}

/**
 * 获取当前用户的权限列表
 *
 * @returns {Array|Object} 用户权限
 */
function getUserPermissions() {
  // 从全局状态或localStorage中获取
  const store = JSON.parse(localStorage.getItem('user_permissions') || '[]');
  return store;
}

/**
 * 获取当前用户的角色
 *
 * @returns {string} 用户角色
 */
function getUserRole() {
  // 从全局状态或localStorage中获取
  const user = JSON.parse(localStorage.getItem('user_info') || '{}');
  return user.role || 'user';
}

/**
 * 权限枚举
 */
export const PermissionTypes = {
  READ: 'read',
  EDIT: 'edit',
  MANAGE: 'manage',
  SYNC: 'sync',
};

export const VisibilityScopes = {
  PUBLIC: 'public',
  TEAM: 'team',
  PROJECT: 'project',
  PRIVATE: 'private',
  CUSTOM: 'custom',
};

/**
 * 初始化权限系统
 *
 * @param {Vue} app - Vue应用实例
 */
export function setupPermissions(app) {
  app.directive('permission', vPermission);
}

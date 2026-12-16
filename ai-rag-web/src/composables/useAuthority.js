/**
 * 权限管理 Composable
 *
 * 设计依据：RAG权限模型详细设计文档.md
 */

import { computed, ref } from 'vue';

/**
 * 权限管理 Hook
 *
 * @returns {Object} 权限管理对象
 */
export function useAuthority() {
  // 获取当前用户信息
  const userInfo = computed(() => {
    const user = JSON.parse(localStorage.getItem('user_info') || '{}');
    return user;
  });

  // 获取当前用户的权限信息
  const permissions = computed(() => {
    const perms = JSON.parse(localStorage.getItem('user_permissions') || '[]');
    return perms;
  });

  /**
   * 检查用户是否为管理员
   */
  const isAdmin = computed(() => {
    const role = userInfo.value?.role;
    return role === 'admin' || role === 'super_admin';
  });

  /**
   * 检查用户是否为知识库管理员
   */
  const isKbAdmin = (kbId) => {
    return isAdmin.value || userInfo.value?.kbAdminIds?.includes(kbId);
  };

  /**
   * 检查用户对知识库是否有读权限
   */
  const canReadKb = (kbId, visibilityScope, resourceTeamId) => {
    if (isAdmin.value) {
      return true;
    }

    const userTeamId = userInfo.value?.team_id;

    // 根据visibility_scope判定
    switch (visibilityScope) {
      case 'public':
        return true;
      case 'team':
        return userTeamId === resourceTeamId;
      case 'project':
        return userTeamId === resourceTeamId;
      case 'private':
        return userInfo.value?.id === resourceTeamId; // 私有资源仅owner可见
      case 'custom':
        // 需要检查ACL规则
        return permissions.value?.includes(`read_${kbId}`) || false;
      default:
        return false;
    }
  };

  /**
   * 检查用户对知识对象是否有读权限
   */
  const canReadItem = (itemId, visibilityScope, resourceTeamId, ownerId) => {
    if (isAdmin.value) {
      return true;
    }

    const userTeamId = userInfo.value?.team_id;
    const userId = userInfo.value?.id;

    switch (visibilityScope) {
      case 'public':
        return true;
      case 'team':
        return userTeamId === resourceTeamId;
      case 'project':
        return userTeamId === resourceTeamId;
      case 'private':
        return userId === ownerId;
      case 'custom':
        return permissions.value?.includes(`read_item_${itemId}`) || false;
      default:
        return false;
    }
  };

  /**
   * 检查用户是否可以编辑知识对象
   */
  const canEditItem = (itemId, kbId) => {
    if (isAdmin.value) {
      return true;
    }

    return (
      isKbAdmin(kbId) ||
      permissions.value?.includes(`edit_item_${itemId}`)
    );
  };

  /**
   * 检查用户是否可以管理知识库
   */
  const canManageKb = (kbId) => {
    if (isAdmin.value) {
      return true;
    }

    return isKbAdmin(kbId);
  };

  /**
   * 检查用户是否可以删除知识对象
   */
  const canDeleteItem = (itemId, kbId, ownerId) => {
    if (isAdmin.value) {
      return true;
    }

    const userId = userInfo.value?.id;
    return isKbAdmin(kbId) || userId === ownerId;
  };

  /**
   * 获取用户可访问的知识库列表
   */
  const getAccessibleKbList = (kbList) => {
    if (isAdmin.value) {
      return kbList;
    }

    return kbList.filter(kb =>
      canReadKb(kb.id, kb.visibilityScope, kb.teamId)
    );
  };

  /**
   * 获取用户可访问的知识对象列表
   */
  const getAccessibleItemList = (itemList) => {
    if (isAdmin.value) {
      return itemList;
    }

    return itemList.filter(item =>
      canReadItem(item.id, item.visibilityScope, item.teamId, item.ownerId)
    );
  };

  return {
    userInfo,
    permissions,
    isAdmin,
    isKbAdmin,
    canReadKb,
    canReadItem,
    canEditItem,
    canManageKb,
    canDeleteItem,
    getAccessibleKbList,
    getAccessibleItemList,
  };
}

/**
 * 权限检查工具函数
 */
export function usePermissionCheck() {
  const { isAdmin, canReadKb, canReadItem, canEditItem, canManageKb } = useAuthority();

  /**
   * 检查权限，无权时抛出异常
   */
  const requirePermission = (permission, resourceType, resourceId, options = {}) => {
    const hasPermission = checkPermission(
      permission,
      resourceType,
      resourceId,
      options
    );

    if (!hasPermission) {
      throw new Error(`无权访问 ${resourceType}(${resourceId})`);
    }
  };

  /**
   * 统一的权限检查函数
   */
  const checkPermission = (permission, resourceType, resourceId, options = {}) => {
    if (isAdmin.value) {
      return true;
    }

    switch (resourceType) {
      case 'kb':
        if (permission === 'read') {
          return canReadKb(resourceId, options.visibilityScope, options.teamId);
        }
        if (permission === 'manage') {
          return canManageKb(resourceId);
        }
        return false;

      case 'item':
        if (permission === 'read') {
          return canReadItem(
            resourceId,
            options.visibilityScope,
            options.teamId,
            options.ownerId
          );
        }
        if (permission === 'edit') {
          return canEditItem(resourceId, options.kbId);
        }
        return false;

      default:
        return false;
    }
  };

  return {
    requirePermission,
    checkPermission,
  };
}

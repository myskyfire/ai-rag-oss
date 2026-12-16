/**
 * 前端权限管理 - API 拦截器
 *
 * 用于在发送API请求时自动携带权限信息，以及处理权限相关的响应错误。
 */

import axios from 'axios';

/**
 * 创建权限相关的API拦截器
 */
export function setupPermissionInterceptors(axiosInstance) {
  // 请求拦截器：在请求头中添加权限相关信息
  axiosInstance.interceptors.request.use(
    (config) => {
      // 从localStorage中获取用户信息
      const userInfo = JSON.parse(localStorage.getItem('user_info') || '{}');

      // 添加用户相关的请求头
      if (userInfo.id) {
        config.headers['X-User-Id'] = userInfo.id;
      }
      if (userInfo.team_id) {
        config.headers['X-Team-Id'] = userInfo.team_id;
      }
      if (userInfo.role) {
        config.headers['X-User-Role'] = userInfo.role;
      }

      return config;
    },
    (error) => {
      return Promise.reject(error);
    }
  );

  // 响应拦截器：处理权限相关的错误
  axiosInstance.interceptors.response.use(
    (response) => {
      return response;
    },
    (error) => {
      // 处理403（无权限）错误
      if (error.response?.status === 403) {
        console.error('权限拒绝:', error.response?.data?.message);
        // TODO: 可以在这里显示权限拒绝的提示框
        // ElMessage.error('您无权访问该资源');
      }

      // 处理401（未认证）错误
      if (error.response?.status === 401) {
        // TODO: 需要重新登录
        // 可以跳转到登录页面
      }

      return Promise.reject(error);
    }
  );
}

/**
 * 权限相关的API调用
 */
export const permissionApi = {
  /**
   * 获取用户的权限列表
   */
  async getUserPermissions(userId) {
    const response = await axios.get(`/api/permissions/users/${userId}`);
    return response.data;
  },

  /**
   * 检查用户对资源的权限
   */
  async checkPermission(resourceType, resourceId, permissionType) {
    const response = await axios.post('/api/permissions/check', {
      resourceType,
      resourceId,
      permissionType,
    });
    return response.data;
  },

  /**
   * 授予用户权限
   */
  async grantPermission(resourceType, resourceId, userId, permissionType) {
    const response = await axios.post('/api/permissions/grant', {
      resourceType,
      resourceId,
      userId,
      permissionType,
    });
    return response.data;
  },

  /**
   * 撤销用户权限
   */
  async revokePermission(resourceType, resourceId, userId, permissionType) {
    const response = await axios.post('/api/permissions/revoke', {
      resourceType,
      resourceId,
      userId,
      permissionType,
    });
    return response.data;
  },

  /**
   * 获取资源的ACL规则列表
   */
  async getResourceAcls(resourceType, resourceId) {
    const response = await axios.get('/api/permissions/acls', {
      params: { resourceType, resourceId },
    });
    return response.data;
  },

  /**
   * 创建ACL规则
   */
  async createAclRule(aclRule) {
    const response = await axios.post('/api/permissions/acls', aclRule);
    return response.data;
  },

  /**
   * 删除ACL规则
   */
  async deleteAclRule(ruleId) {
    const response = await axios.delete(`/api/permissions/acls/${ruleId}`);
    return response.data;
  },
};

/**
 * 权限检查的Promise版本
 * 用于在异步操作中检查权限
 */
export async function checkPermissionAsync(resourceType, resourceId, permissionType) {
  try {
    const result = await permissionApi.checkPermission(
      resourceType,
      resourceId,
      permissionType
    );
    return result.hasPermission;
  } catch (error) {
    console.error('权限检查失败:', error);
    return false;
  }
}

/**
 * 获取资源的可访问列表
 * 用于过滤列表数据
 */
export async function filterAccessibleResources(resourceType, resourceList) {
  const accessible = [];

  for (const resource of resourceList) {
    const hasAccess = await checkPermissionAsync(resourceType, resource.id, 'read');
    if (hasAccess) {
      accessible.push(resource);
    }
  }

  return accessible;
}

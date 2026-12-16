import API from '@/api/request/platform';

/**
 * 管理员登录（用户名 + 密码）。
 *
 * @param {string} username 用户名
 * @param {string} password 密码
 * @returns {Promise} API 响应
 */
export function adminLogin(username, password) {
  return API.post('/rag/auth/login', { username, password });
}

/**
 * 用户自助注册（注册后自动登录并创建个人团队）。
 *
 * @param {object} payload { username, password, displayName, email }
 * @returns {Promise} API 响应
 */
export function register(payload) {
  return API.post('/rag/auth/register', payload);
}

/**
 * 获取当前登录用户信息。
 *
 * @returns {Promise} API 响应
 */
export function getUserInfo() {
  return API.get('/rag/auth/userinfo');
}

/**
 * 退出登录。
 *
 * 清空服务端 Sa-Token 会话并清除本地 Cookie。
 *
 * @returns {Promise} API 响应
 */
export function logout() {
  return API.post('/rag/auth/logout');
}

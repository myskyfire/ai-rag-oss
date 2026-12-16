<template>
  <div class="login-container">
    <div class="login-card">
      <h2>知识库平台</h2>
      <p class="sub">企业知识管理与检索</p>
      <a-form :model="loginForm" layout="vertical" @finish="handleLogin">
        <a-form-item label="用户名 / 邮箱" name="username" :rules="[{ required: true, message: '请输入用户名或邮箱' }]">
          <a-input v-model:value="loginForm.username" size="large" placeholder="请输入用户名或邮箱" autofocus />
        </a-form-item>
        <a-form-item label="密码" name="password" :rules="[{ required: true, message: '请输入密码' }]">
          <a-input-password v-model:value="loginForm.password" size="large" placeholder="请输入密码" />
        </a-form-item>
        <a-form-item>
          <a-button type="primary" html-type="submit" size="large" block :loading="loading">
            登 录
          </a-button>
        </a-form-item>
      </a-form>
      <div v-if="errorMsg" class="error">{{ errorMsg }}</div>
      <div class="footer">
        还没有账号？<router-link to="/register">立即注册</router-link>
      </div>
    </div>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue';
import { useRouter, useRoute } from 'vue-router';
import { adminLogin } from '@/api/auth';
import { markLoggedIn } from '@/router/index';

const router = useRouter();
const route = useRoute();

const loginForm = reactive({ username: '', password: '' });
const loading = ref(false);
const errorMsg = ref('');

/**
 * 本地账号登录。
 */
async function handleLogin() {
  loading.value = true;
  errorMsg.value = '';
  try {
    const resp = await adminLogin(loginForm.username, loginForm.password);
    const body = resp.data;
    if (body && body.code === '200') {
      markLoggedIn();
      const redirect = route.query.redirect || '/kb/list';
      router.replace(redirect);
    } else {
      errorMsg.value = body?.message || '登录失败';
    }
  } catch (e) {
    errorMsg.value = e.response?.data?.message || e.response?.data?.err || '网络异常，请稍后重试';
  } finally {
    loading.value = false;
  }
}
</script>

<style lang="less" scoped>
.login-container {
  display: flex;
  justify-content: center;
  align-items: center;
  min-height: 100vh;
  background: var(--surface-muted);
}
.login-card {
  width: 400px;
  padding: 40px 32px;
  background: #fff;
  border-radius: 8px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.08);
  h2 {
    text-align: center;
    margin-bottom: 4px;
    font-size: 22px;
    color: #1a1a1a;
  }
  .sub {
    text-align: center;
    font-size: 12px;
    color: #999;
    margin-bottom: 24px;
  }
  .error {
    color: #ff4d4f;
    font-size: 13px;
    text-align: center;
    margin-top: 8px;
  }
  .footer {
    text-align: center;
    margin-top: 16px;
    font-size: 13px;
    color: #666;
  }
}
</style>

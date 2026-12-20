<template>
  <a-config-provider :theme="authTheme">
    <div class="auth-shell">
      <!-- 左侧品牌展示 -->
      <div class="auth-brand">
        <div class="brand-top">
          <div class="brand-logo">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 6.3C9.6 4.9 6.6 4.6 3.5 5.2v11.3c3.1-.6 6.1-.3 8.5 1.2 2.4-1.5 5.4-1.8 8.5-1.2V5.2c-3.1-.6-6.1-.3-8.5 1.1z"/>
              <path d="M12 6.3v11.4"/>
              <path d="M15.2 2.2l.7 1.9 1.9.7-1.9.7-.7 1.9-.7-1.9-1.9-.7 1.9-.7.7-1.9z" fill="currentColor" stroke="none"/>
            </svg>
          </div>
          <div class="brand-names">
            <div class="brand-cn">知源</div>
            <div class="brand-en">ZHIYUAN · KNOWLEDGE HUB</div>
          </div>
        </div>
        <div class="brand-pitch">
          <h1>汇聚企业知识<br/>连接团队经验</h1>
          <p>一站式查找、问答与沉淀团队知识，让每一次提问都有据可依。</p>
        </div>
        <div class="brand-foot">企业知识中台 · 内部系统</div>
      </div>

      <!-- 右侧表单区 -->
      <div class="auth-panel">
        <div class="login-card">
          <div class="card-head">
            <h2>欢迎回来</h2>
            <p class="sub">登录后继续使用知源知识平台</p>
          </div>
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
    </div>
  </a-config-provider>
</template>

<script setup>
import { reactive, ref } from 'vue';
import { useRouter, useRoute } from 'vue-router';
import { adminLogin } from '@/api/auth';
import { markLoggedIn } from '@/router/index';

// 认证页独立主题：沿用「知源」品牌墨绿，不影响全局后台主题
const authTheme = {
  token: {
    colorPrimary: '#2f6b52',
    colorPrimaryHover: '#275a44',
    colorPrimaryActive: '#1f4937',
    colorInfo: '#2f6b52',
    colorLink: '#2f6b52',
    colorText: '#1f2733',
    colorTextSecondary: '#4a5568',
    colorBorder: '#e4e8ee',
    borderRadius: 6,
    fontSize: 14,
    fontFamily: '-apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif',
  },
};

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
      markLoggedIn(body?.data);
      const redirect = route.query.redirect || '/';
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
.auth-shell {
  display: flex;
  min-height: 100vh;
  background: #f5f7fa;
}

.auth-brand {
  width: 46%;
  min-width: 380px;
  background: linear-gradient(150deg, #2f6b52 0%, #275a44 55%, #1f4937 100%);
  color: #fff;
  padding: 40px 48px;
  display: flex;
  flex-direction: column;
  position: relative;
  overflow: hidden;
  &::after {
    content: '';
    position: absolute;
    width: 420px;
    height: 420px;
    border-radius: 50%;
    border: 1px solid rgba(255, 255, 255, 0.08);
    right: -140px;
    bottom: -160px;
  }
  .brand-top {
    display: flex;
    align-items: center;
    gap: 12px;
  }
  .brand-logo {
    width: 44px;
    height: 44px;
    border-radius: 11px;
    background: rgba(255, 255, 255, 0.14);
    display: flex;
    align-items: center;
    justify-content: center;
    svg { width: 26px; height: 26px; }
  }
  .brand-names {
    .brand-cn { font-size: 20px; font-weight: 600; letter-spacing: 2px; }
    .brand-en { font-size: 9px; letter-spacing: 1.6px; color: rgba(255, 255, 255, 0.7); margin-top: 2px; }
  }
  .brand-pitch {
    margin: auto 0;
    h1 { font-size: 34px; line-height: 1.4; font-weight: 600; margin: 0 0 16px; }
    p { font-size: 14px; line-height: 1.8; color: rgba(255, 255, 255, 0.78); max-width: 360px; margin: 0; }
  }
  .brand-foot { font-size: 12px; color: rgba(255, 255, 255, 0.55); }
}

.auth-panel {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px 24px;
}

.login-card {
  width: 100%;
  max-width: 380px;
  padding: 36px 34px;
  background: #fff;
  border: 1px solid #eef1f5;
  border-radius: 12px;
  box-shadow: 0 8px 32px rgba(31, 39, 51, 0.06);
  .card-head {
    h2 { text-align: center; margin: 0 0 6px; font-size: 22px; color: #1f2733; }
    .sub { text-align: center; font-size: 13px; color: #7a869a; margin: 0 0 28px; }
  }
  .error {
    color: #ff4d4f;
    font-size: 13px;
    text-align: center;
    margin-top: 4px;
  }
  .footer {
    text-align: center;
    margin-top: 20px;
    font-size: 13px;
    color: #7a869a;
    a { color: #2f6b52; }
  }
}

@media (max-width: 760px) {
  .auth-brand { display: none; }
  .auth-panel { padding: 24px 18px; }
}
</style>

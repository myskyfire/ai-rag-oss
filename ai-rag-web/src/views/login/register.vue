<template>
  <div class="register-container">
    <div class="register-card">
      <h2>注册账号</h2>
      <p class="sub">注册后自动创建您的个人空间</p>
      <a-form :model="form" layout="vertical" @finish="handleRegister">
        <a-form-item label="用户名" name="username"
          :rules="[
            { required: true, message: '请输入用户名' },
            { min: 3, max: 64, message: '长度 3-64 位' },
            { pattern: /^[A-Za-z0-9_.-]+$/, message: '仅支持字母、数字、_ . -' }
          ]">
          <a-input v-model:value="form.username" size="large" placeholder="3-64 位，字母数字下划线" />
        </a-form-item>
        <a-form-item label="显示名称" name="displayName">
          <a-input v-model:value="form.displayName" size="large" placeholder="选填，默认同用户名" />
        </a-form-item>
        <a-form-item label="密码" name="password"
          :rules="[{ required: true, message: '请输入密码' }, { min: 6, message: '至少 6 位' }]">
          <a-input-password v-model:value="form.password" size="large" placeholder="至少 6 位" />
        </a-form-item>
        <a-form-item label="确认密码" name="confirmPassword"
          :rules="[{ required: true, message: '请再次输入密码' }, { validator: validateConfirm }]">
          <a-input-password v-model:value="form.confirmPassword" size="large" placeholder="再次输入密码" />
        </a-form-item>
        <a-form-item label="邮箱" name="email"
          :rules="[
            { required: true, message: '请输入邮箱' },
            { pattern: /^[^@\s]+@[^@\s]+\.[^@\s]+$/, message: '邮箱格式不正确' }
          ]">
          <a-input v-model:value="form.email" size="large" placeholder="必填，作为账号唯一标识，也可用于登录" />
        </a-form-item>
        <a-form-item>
          <a-button type="primary" html-type="submit" size="large" block :loading="loading">
            注 册
          </a-button>
        </a-form-item>
      </a-form>
      <div v-if="errorMsg" class="error">{{ errorMsg }}</div>
      <div class="footer">
        已有账号？<router-link to="/login">返回登录</router-link>
      </div>
    </div>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { register } from '@/api/auth';
import { markLoggedIn } from '@/router/index';

const router = useRouter();
const form = reactive({ username: '', displayName: '', password: '', confirmPassword: '', email: '' });
const loading = ref(false);
const errorMsg = ref('');

function validateConfirm(_rule, value) {
  if (!value) return Promise.reject('请再次输入密码');
  if (value !== form.password) return Promise.reject('两次密码不一致');
  return Promise.resolve();
}

async function handleRegister() {
  loading.value = true;
  errorMsg.value = '';
  try {
    const resp = await register({
      username: form.username.trim(),
      displayName: form.displayName.trim(),
      password: form.password,
      email: form.email.trim(),
    });
    const body = resp.data;
    if (body && body.code === '200') {
      markLoggedIn();
      router.replace('/kb/list');
    } else {
      errorMsg.value = body?.message || '注册失败';
    }
  } catch (e) {
    errorMsg.value = e.response?.data?.message || '网络异常，请稍后重试';
  } finally {
    loading.value = false;
  }
}
</script>

<style lang="less" scoped>
.register-container {
  display: flex;
  justify-content: center;
  align-items: center;
  min-height: 100vh;
  background: #f0f2f5;
}
.register-card {
  width: 420px;
  padding: 36px 32px;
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

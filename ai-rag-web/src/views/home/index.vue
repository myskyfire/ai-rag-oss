<template>
  <div class="home-redirect">
    <div class="mark">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
        <path d="M12 6.3C9.6 4.9 6.6 4.6 3.5 5.2v11.3c3.1-.6 6.1-.3 8.5 1.2 2.4-1.5 5.4-1.8 8.5-1.2V5.2c-3.1-.6-6.1-.3-8.5 1.1z"/>
        <path d="M12 6.3v11.4"/>
      </svg>
    </div>
    <div class="title">知源</div>
    <div class="hint">正在进入你的工作台…</div>
  </div>
</template>

<script setup>
import { onMounted } from 'vue';
import { useRouter } from 'vue-router';
import API from '@/api/request/platform';

const router = useRouter();

/**
 * 根路径按真实身份分流：
 * - 平台管理员 / 团队 owner、admin → 工作台仪表盘
 * - 团队成员（member / readonly / 角色未解析）→ 知识门户
 */
onMounted(async () => {
  let target = '/portal';
  try {
    const resp = await API.get('/rag/auth/userinfo');
    const u = resp.data?.data;
    if (u) {
      const tr = u.teamRole;
      // 平台管理员进平台概览，团队 owner/admin 进工作台仪表盘，成员进门户
      if (u.platformAdmin) target = '/platform/overview';
      else if (tr === 'owner' || tr === 'admin' || u.role === 'admin' || u.role === 'super_admin') {
        target = '/admin/dashboard';
      }
    }
  } catch { /* 未登录由路由守卫处理，这里默认门户 */ }
  router.replace(target);
});
</script>

<style scoped>
.home-redirect {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: #2f6b52;
  background: #f7f9f8;
}
.mark {
  width: 52px; height: 52px; border-radius: 14px;
  background: #2f6b52; color: #fff;
  display: flex; align-items: center; justify-content: center;
}
.mark svg { width: 30px; height: 30px; }
.title { font-size: 17px; font-weight: 600; letter-spacing: 2px; }
.hint { font-size: 12px; color: #7a8694; }
</style>

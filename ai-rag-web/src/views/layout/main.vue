<template>
  <a-layout style="min-height: 100vh">
    <!-- 侧边栏 -->
    <a-layout-sider
      v-model:collapsed="collapsed"
      collapsible
      :width="200"
    >
      <div class="logo">
        <database-outlined class="logo-mark" />
        <span v-if="!collapsed" class="logo-text">知识库平台</span>
      </div>
      <a-menu
        v-model:selectedKeys="selectedKeys"
        theme="dark"
        mode="inline"
        @click="onMenuClick"
      >
        <a-menu-item key="/admin/dashboard">
          <dashboard-outlined />
          <span>仪表盘</span>
        </a-menu-item>
        <a-menu-item key="/chat">
          <message-outlined />
          <span>会话</span>
        </a-menu-item>
        <a-menu-item key="/kb/list">
          <database-outlined />
          <span>知识库</span>
        </a-menu-item>
        <a-menu-item key="/team/list">
          <team-outlined />
          <span>团队</span>
        </a-menu-item>
        <a-menu-item key="/faq/list">
          <question-circle-outlined />
          <span>FAQ</span>
        </a-menu-item>
        <a-menu-item key="/datasource/list">
          <link-outlined />
          <span>数据源</span>
        </a-menu-item>
        <a-menu-item key="/review/pending">
          <audit-outlined />
          <span>内容审批</span>
        </a-menu-item>
        <!-- 全局任务中心为平台管理员专属：任务表无 teamId、全平台维度，团队 owner/admin 不可访问 -->
        <a-menu-item key="/task/center" v-if="isPlatformAdmin">
          <clock-circle-outlined />
          <span>任务中心</span>
        </a-menu-item>
        <a-menu-item key="/platform/storage-quotas" v-if="isPlatformAdmin">
          <setting-outlined />
          <span>团队存储额度</span>
        </a-menu-item>
        <a-menu-item key="/platform/quota-requests" v-if="isPlatformAdmin">
          <setting-outlined />
          <span>扩容申请</span>
        </a-menu-item>
        <a-menu-item key="/platform/retrieval-analysis" v-if="isPlatformAdmin">
          <bar-chart-outlined />
          <span>检索分析</span>
        </a-menu-item>
        <a-menu-item key="/team/storage-backend" v-if="isAdmin">
          <database-outlined />
          <span>存储后端</span>
        </a-menu-item>
        <a-menu-item key="/admin/models" v-if="isAdmin">
          <setting-outlined />
          <span>模型配置</span>
        </a-menu-item>
        <a-menu-item key="/admin/apikeys" v-if="isAdmin">
          <key-outlined />
          <span>API Key</span>
        </a-menu-item>
        <a-menu-item key="/admin/apps" v-if="isAdmin">
          <appstore-outlined />
          <span>接入应用</span>
        </a-menu-item>
        <a-menu-item key="/webhook/list" v-if="isAdmin">
          <notification-outlined />
          <span>Webhook</span>
        </a-menu-item>
        <a-menu-item key="/admin/websearch" v-if="isAdmin">
          <global-outlined />
          <span>联网搜索</span>
        </a-menu-item>
        <a-menu-item key="/admin/searchstats" v-if="isAdmin">
          <bar-chart-outlined />
          <span>搜索统计</span>
        </a-menu-item>
        <a-menu-item key="/admin/feedback" v-if="isAdmin">
          <message-outlined />
          <span>反馈运营</span>
        </a-menu-item>
        <a-menu-item key="/platform/maintenance-tickets" v-if="isAdmin">
          <file-protect-outlined />
          <span>知识维护工单</span>
        </a-menu-item>
        <a-sub-menu key="/eval" v-if="isAdmin">
          <template #icon><line-chart-outlined /></template>
          <template #title>评测体系</template>
          <a-menu-item key="/eval/dataset">
            <database-outlined />
            <span>评测数据集</span>
          </a-menu-item>
          <a-menu-item key="/eval/task">
            <play-circle-outlined />
            <span>评测任务</span>
          </a-menu-item>
          <a-menu-item key="/eval/candidates">
            <inbox-outlined />
            <span>候选池</span>
          </a-menu-item>
          <a-menu-item key="/eval/gates">
            <safety-certificate-outlined />
            <span>质量门禁</span>
          </a-menu-item>
          <a-menu-item key="/eval/tuning">
            <sliders-outlined />
            <span>参数微调</span>
          </a-menu-item>
        </a-sub-menu>
      </a-menu>
    </a-layout-sider>

    <!-- 内容区 -->
    <a-layout>
      <a-layout-header class="top-header">
        <div class="header-right">
          <a-badge :count="unreadCount" :overflow-count="99" :offset="[-2, 2]">
            <button class="bell-btn" title="消息中心" @click="router.push('/notification/list')">
              <bell-outlined />
            </button>
          </a-badge>
          <span class="user-name">{{ userName }}</span>
          <a-button type="link" @click="handleLogout">退出登录</a-button>
        </div>
      </a-layout-header>
      <a-layout-content style="padding: 16px; overflow-y: auto">
        <router-view />
      </a-layout-content>
    </a-layout>
  </a-layout>
</template>

<script setup>
import { ref, watch, onMounted, onUnmounted } from "vue";
import { useRouter, useRoute } from "vue-router";
import API from "@/api/request/platform";
import { markLoggedOut } from "@/router/index";
// 使用内联符号替代图标

const router = useRouter();
const route = useRoute();
const collapsed = ref(false);
const selectedKeys = ref([route.path]);
const userName = ref("");
// 团队级管理菜单（模型配置、API Key、联网搜索、搜索统计、反馈运营、评测体系）
// 可见口径与后端 PermissionHelper.isTeamAdmin() / 路由守卫 isTeamManagerRole() 一致：
// 平台管理员（role=admin/super_admin 或 platformAdmin）或团队 owner/admin 均视为管理员。
// 默认 false，userinfo 返回后再放开；避免普通成员短暂看到管理菜单。
const isAdmin = ref(false);
// 平台管理员专属菜单（任务中心）：全局运维视图，无团队隔离，团队 owner/admin 不可见。
const isPlatformAdmin = ref(false);
// 未读通知数（顶栏铃铛角标），每 60 秒刷新一次
const unreadCount = ref(0);
let unreadTimer = null;

async function loadUnreadCount() {
  try {
    const resp = await API.get("/rag/notifications/unread-count");
    if (resp.data && resp.data.code === "200" && resp.data.data != null) {
      unreadCount.value = resp.data.data;
    }
  } catch {
    // 静默：角标失败不影响主界面
  }
}

onMounted(async () => {
  loadUnreadCount();
  unreadTimer = setInterval(loadUnreadCount, 60000);
  try {
    const resp = await API.get("/rag/auth/userinfo");
    if (resp.data.code === "200" && resp.data.data) {
      const user = resp.data.data;
      userName.value = user.displayName || user.username;
      // 与后端 isTeamAdmin() 对齐：平台管理员 + 团队 owner/admin
      const teamRole = String(user.teamRole || "").toLowerCase();
      isPlatformAdmin.value = user.role === "admin" || user.role === "super_admin"
        || user.platformAdmin === true;
      isAdmin.value = isPlatformAdmin.value || teamRole === "owner" || teamRole === "admin";
    }
  } catch {
    userName.value = "";
    isAdmin.value = false;
    isPlatformAdmin.value = false;
  }
});

onUnmounted(() => {
  if (unreadTimer) clearInterval(unreadTimer);
});

async function handleLogout() {
  try {
    await API.post("/rag/auth/logout");
  } catch {
    // ignore
  }
  markLoggedOut();
  router.replace("/login");
}

watch(
  () => route.path,
  (path) => {
    // 匹配到最接近的父路由
    if (path.startsWith("/kb")) {
      selectedKeys.value = ["/kb/list"];
    } else if (path.startsWith("/faq")) {
      selectedKeys.value = ["/faq/list"];
    } else if (path.startsWith("/datasource")) {
      selectedKeys.value = ["/datasource/list"];
    } else if (path.startsWith("/review")) {
      selectedKeys.value = ["/review/pending"];
    } else if (path.startsWith("/task")) {
      selectedKeys.value = ["/task/center"];
    } else if (path.startsWith("/platform/ops")) {
      selectedKeys.value = ["/platform/ops"];
    } else if (path.startsWith("/eval/task")) {
      selectedKeys.value = ["/eval/task"];
    } else if (path.startsWith("/eval/candidates")) {
      selectedKeys.value = ["/eval/candidates"];
    } else if (path.startsWith("/eval/gates")) {
      selectedKeys.value = ["/eval/gates"];
    } else if (path.startsWith("/eval/tuning")) {
      selectedKeys.value = ["/eval/tuning"];
    } else if (path.startsWith("/eval")) {
      selectedKeys.value = ["/eval/dataset"];
    } else if (path.startsWith("/admin/models")) {
      selectedKeys.value = ["/admin/models"];
    } else if (path.startsWith("/admin/apikeys")) {
      selectedKeys.value = ["/admin/apikeys"];
    } else if (path.startsWith("/admin/apps")) {
      selectedKeys.value = ["/admin/apps"];
    } else if (path.startsWith("/webhook")) {
      selectedKeys.value = ["/webhook/list"];
    } else if (path.startsWith("/admin/searchstats")) {
      selectedKeys.value = ["/admin/searchstats"];
    } else if (path.startsWith("/admin/feedback")) {
      selectedKeys.value = ["/admin/feedback"];
    } else if (path.startsWith("/platform/maintenance-tickets")) {
      selectedKeys.value = ["/platform/maintenance-tickets"];
    } else if (path.startsWith("/admin/websearch")) {
      selectedKeys.value = ["/admin/websearch"];
    } else if (path.startsWith("/admin")) {
      selectedKeys.value = ["/admin/dashboard"];
    }
  },
  { immediate: true }
);

function onMenuClick({ key }) {
  router.push(key);
}
</script>

<style lang="less" scoped>
.logo {
  height: 64px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: #fff;
  font-size: 16px;
  font-weight: 500;
  letter-spacing: 0.5px;
  background: rgba(255, 255, 255, 0.06);
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  margin-bottom: 0;
  white-space: nowrap;
  overflow: hidden;
}

.logo-mark {
  font-size: 20px;
  color: #8fb4d9;
}

// 折叠时只保留图标
:deep(.ant-layout-sider-collapsed) .logo-text {
  display: none;
}

.top-header {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  background: #fff;
  padding: 0 24px;
  height: 48px;
  line-height: 48px;
  border-bottom: 1px solid #f0f0f0;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 12px;
}

.user-name {
  color: #333;
  font-size: 14px;
}

.bell-btn {
  border: none;
  background: transparent;
  cursor: pointer;
  font-size: 18px;
  color: #555;
  padding: 4px 8px;
  line-height: 1;
}
.bell-btn:hover {
  color: #1677ff;
}
</style>

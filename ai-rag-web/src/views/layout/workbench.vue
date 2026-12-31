<template>
  <div class="wb-shell">
    <!-- ============ 侧边栏 ============ -->
    <aside class="sidebar" :class="{ collapsed }">
      <!-- 品牌区 -->
      <div class="brand">
        <div class="brand-mark">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 6.3C9.6 4.9 6.6 4.6 3.5 5.2v11.3c3.1-.6 6.1-.3 8.5 1.2 2.4-1.5 5.4-1.8 8.5-1.2V5.2c-3.1-.6-6.1-.3-8.5 1.1z"/>
            <path d="M12 6.3v11.4"/>
            <path d="M15.2 2.2l.7 1.9 1.9.7-1.9.7-.7 1.9-.7-1.9-1.9-.7 1.9-.7.7-1.9z" fill="currentColor" stroke="none"/>
          </svg>
        </div>
        <div v-if="!collapsed" class="brand-text">
          <div class="brand-cn">知源</div>
          <div class="brand-en">ZHIYUAN · KNOWLEDGE HUB</div>
        </div>
      </div>

      <!-- 导航 -->
      <nav class="nav">
        <div class="nav-group-title" :class="{ closed: !isGroupOpen('workspace') }" @click="toggleGroup('workspace')">
          <span>工作区</span>
          <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
        </div>
        <div class="nav-group-items" v-show="collapsed || isGroupOpen('workspace')">
        <a v-if="viewMode === 'member'" class="nav-item" :class="{ active: isActive('/portal') }" @click="go('/portal')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M3 10l9-7 9 7v10a1 1 0 0 1-1 1h-5v-7H9v7H4a1 1 0 0 1-1-1z"/></svg>
          <span>知识门户</span>
        </a>
        <a v-else class="nav-item" :class="{ active: viewMode === 'platform' ? route.path === '/platform/overview' : isActive('/admin/dashboard') }" @click="go(viewMode === 'platform' ? '/platform/overview' : '/admin/dashboard')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/></svg>
          <span>{{ viewMode === 'platform' ? '平台概览' : '工作台' }}</span>
        </a>
        <a v-if="viewMode !== 'platform'" class="nav-item" :class="{ active: isActive('/chat') }" @click="go('/chat')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/></svg>
          <span>会话</span>
        </a>
        <a v-if="viewMode !== 'platform'" class="nav-item" :class="{ active: isActive('/kb/list') }" @click="go('/kb/list')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M3 5v14c0 1.7 4 3 9 3s9-1.3 9-3V5"/><path d="M3 12c0 1.7 4 3 9 3s9-1.3 9-3"/></svg>
          <span>知识库</span>
        </a>
        <a v-if="viewMode === 'team' && !isPersonalSpace" class="nav-item" :class="{ active: isActive('/review/pending') }" @click="go('/review/pending')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M9 11l3 3L22 4"/><path d="M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11"/></svg>
          <span>内容审批</span>
          <span v-if="pendingReviewCount" class="badge">{{ pendingReviewCount }}</span>
        </a>
        <a v-if="viewMode !== 'platform'" class="nav-item" :class="{ active: isActive('/faq/list') }" @click="go('/faq/list')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="10"/><path d="M9.1 9a3 3 0 0 1 5.8 1c0 2-3 2-3 4"/><path d="M12 17h.01"/></svg>
          <span>FAQ 管理</span>
        </a>
        <!-- 模型配置：个人空间用它自带 Key；协作团队在"团队配置"分组里 -->
        <a v-if="isPersonalSpace" class="nav-item" :class="{ active: isActive('/admin/models') }" @click="go('/admin/models')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .34 1.87M4.6 9A1.7 1.7 0 0 0 3 10.8"/></svg>
          <span>模型配置</span>
        </a>
        <a v-if="!isPersonalSpace" class="nav-item" :class="{ active: isActive('/notification/list') }" @click="go('/notification/list')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9"/><path d="M10 21h4"/></svg>
          <span>消息中心</span>
        </a>
        </div>

        <template v-if="viewMode !== 'platform' && !isPersonalSpace">
          <div class="nav-group-title" :class="{ closed: !isGroupOpen('myTeam') }" @click="toggleGroup('myTeam')">
            <span>{{ viewMode === 'member' ? '我的' : '团队' }}</span>
            <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
          </div>
          <div class="nav-group-items" v-show="collapsed || isGroupOpen('myTeam')">
          <a class="nav-item" :class="{ active: isActive('/team/list') }" @click="go('/team/list')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M23 21v-2a4 4 0 0 0-3-3.87"/></svg>
            <span>{{ viewMode === 'member' ? '我的团队' : '团队成员' }}</span>
          </a>
          </div>
        </template>

        <!-- 能力接入：对接外部数据源与系统（owner / admin）；个人空间不展示 -->
        <template v-if="viewMode === 'team' && !isPersonalSpace">
          <div class="nav-group-title" :class="{ closed: !isGroupOpen('integration') }" @click="toggleGroup('integration')">
            <span>能力接入</span>
            <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
          </div>
          <div class="nav-group-items" v-show="collapsed || isGroupOpen('integration')">
          <a class="nav-item" :class="{ active: isActive('/datasource/list') }" @click="go('/datasource/list')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.5 1.5"/><path d="M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.5-1.5"/></svg>
            <span>数据源</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/mcp/list') }" @click="go('/mcp/list')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="3"/><path d="M12 2v4M12 18v4M2 12h4M18 12h4M4.9 4.9l2.8 2.8M16.3 16.3l2.8 2.8M19.1 4.9l-2.8 2.8M7.7 16.3l-2.8 2.8"/></svg>
            <span>MCP 服务</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/admin/apps') }" @click="go('/admin/apps')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><path d="M14 17.5h7M17.5 14v7"/></svg>
            <span>接入应用</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/webhook/list') }" @click="go('/webhook/list')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9"/><path d="M10 21h4"/><path d="M8 4l8 8M16 4L8 12" stroke-width="1.2"/></svg>
            <span>Webhook</span>
          </a>
          </div>
        </template>

        <!-- 团队配置：owner / admin；个人空间不展示（模型配置已单列到工作区） -->
        <template v-if="viewMode === 'team' && !isPersonalSpace">
          <div class="nav-group-title" :class="{ closed: !isGroupOpen('teamConfig') }" @click="toggleGroup('teamConfig')">
            <span>团队配置</span>
            <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
          </div>
          <div class="nav-group-items" v-show="collapsed || isGroupOpen('teamConfig')">
          <a class="nav-item" :class="{ active: isActive('/admin/models') }" @click="go('/admin/models')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .34 1.87M4.6 9A1.7 1.7 0 0 0 3 10.8"/></svg>
            <span>团队模型配置</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/admin/apikeys') }" @click="go('/admin/apikeys')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="8" cy="15" r="4"/><path d="M10.8 12.2L21 2l2 2-2.5 2.5 2 2-3 3-2-2-2.1 2.1"/></svg>
            <span>API Key</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/admin/quota') }" @click="go('/admin/quota')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 2v20M17 6H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6"/></svg>
            <span>额度与用量</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/team/storage-backend') }" @click="go('/team/storage-backend')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M3 5v14c0 1.7 4 3 9 3s9-1.3 9-3V5M3 12c0 1.7 4 3 9 3s9-1.3 9-3"/></svg>
            <span>存储后端</span>
          </a>
          </div>
          <!-- 全局任务中心仅平台管理员可见，团队配置分组不再展示；平台侧分组保留 -->
        </template>

        <!-- 平台侧：仅平台管理员，按信息架构分组 -->
        <template v-if="viewMode === 'platform'">
          <div class="nav-group-title" :class="{ closed: !isGroupOpen('resources') }" @click="toggleGroup('resources')">
            <span>资源与配额</span>
            <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
          </div>
          <div class="nav-group-items" v-show="collapsed || isGroupOpen('resources')">
          <a class="nav-item" :class="{ active: isActive('/platform/storage-quotas') }" @click="go('/platform/storage-quotas')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M3 5v14c0 1.7 4 3 9 3s9-1.3 9-3V5"/></svg>
            <span>团队存储额度</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/platform/quota-requests') }" @click="go('/platform/quota-requests')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 2v20M17 6H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6"/></svg>
            <span>扩容申请</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/platform/trial-models') }" @click="go('/platform/trial-models')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 2l2.4 6.6L21 11l-6.6 2.4L12 20l-2.4-6.6L3 11l6.6-2.4z"/></svg>
            <span>试用模型池</span>
          </a>
          </div>

          <div class="nav-group-title" :class="{ closed: !isGroupOpen('monitoring') }" @click="toggleGroup('monitoring')">
            <span>监控分析</span>
            <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
          </div>
          <div class="nav-group-items" v-show="collapsed || isGroupOpen('monitoring')">
          <a class="nav-item" :class="{ active: isActive('/platform/retrieval-analysis') }" @click="go('/platform/retrieval-analysis')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M3 3v18h18M7 15l3-4 3 2 4-6"/></svg>
            <span>检索分析</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/admin/feedback') }" @click="go('/admin/feedback')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/></svg>
            <span>反馈运营</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/platform/maintenance-tickets') }" @click="go('/platform/maintenance-tickets')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M9 5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-2M9 5a2 2 0 0 0 2 2h2a2 2 0 0 0 2-2M9 5a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2m-6 9h6m-6 4h4"/></svg>
            <span>知识维护工单</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/task/center') }" @click="go('/task/center')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>
            <span>任务中心</span>
          </a>
          </div>

          <div class="nav-group-title" :class="{ closed: !isGroupOpen('security') }" @click="toggleGroup('security')">
            <span>系统与安全</span>
            <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
          </div>
          <div class="nav-group-items" v-show="collapsed || isGroupOpen('security')">
          <a class="nav-item" :class="{ active: isActive('/platform/dynamic-config') }" @click="go('/platform/dynamic-config')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M4 7h16M4 17h16"/><circle cx="9" cy="7" r="2"/><circle cx="15" cy="17" r="2"/></svg>
            <span>动态配置</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/admin/websearch') }" @click="go('/admin/websearch')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3a15 15 0 0 1 0 18M12 3a15 15 0 0 0 0 18"/></svg>
            <span>联网搜索</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/admin/audit-logs') }" @click="go('/admin/audit-logs')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6M9 13h6M9 17h4"/></svg>
            <span>操作审计</span>
          </a>
          </div>

          <div class="nav-group-title" :class="{ closed: !isGroupOpen('evaluation') }" @click="toggleGroup('evaluation')">
            <span>评测体系</span>
            <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
          </div>
          <div class="nav-group-items" v-show="collapsed || isGroupOpen('evaluation')">
          <a class="nav-item nav-sub" :class="{ active: isActive('/eval/dataset') }" @click="go('/eval/dataset')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M3 5v14c0 1.7 4 3 9 3s9-1.3 9-3V5"/></svg>
            <span>评测数据集</span>
          </a>
          <a class="nav-item nav-sub" :class="{ active: isActive('/eval/task') }" @click="go('/eval/task')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M5 3l14 9-14 9z"/></svg>
            <span>评测任务</span>
          </a>
          <a class="nav-item nav-sub" :class="{ active: isActive('/eval/candidates') }" @click="go('/eval/candidates')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M3 7l2-4h14l2 4M3 7v13a1 1 0 0 0 1 1h16a1 1 0 0 0 1-1V7zM3 7h18"/></svg>
            <span>候选池</span>
          </a>
          <a class="nav-item nav-sub" :class="{ active: isActive('/eval/gates') }" @click="go('/eval/gates')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 2l8 4v6c0 5-3.4 8.7-8 10-4.6-1.3-8-5-8-10V6z"/><path d="M9 12l2 2 4-4"/></svg>
            <span>质量门禁</span>
          </a>
          <a class="nav-item nav-sub" :class="{ active: isActive('/eval/tuning') }" @click="go('/eval/tuning')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6"/></svg>
            <span>参数微调</span>
          </a>
          </div>

          <div class="nav-group-title" :class="{ closed: !isGroupOpen('opsTools') }" @click="toggleGroup('opsTools')">
            <span>运维工具</span>
            <svg class="grp-caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
          </div>
          <div class="nav-group-items" v-show="collapsed || isGroupOpen('opsTools')">
          <a class="nav-item" :class="{ active: isActive('/platform/retention') }" @click="go('/platform/retention')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 8v4l3 2"/><circle cx="12" cy="12" r="9"/></svg>
            <span>保留期策略</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/platform/trace') }" @click="go('/platform/trace')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="11" cy="11" r="7"/><path d="M21 21l-4-4"/></svg>
            <span>链路排障</span>
          </a>
          <a class="nav-item" :class="{ active: isActive('/platform/reindex') }" @click="go('/platform/reindex')">
            <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M20 11a8 8 0 1 0-2 6M20 4v7h-7"/></svg>
            <span>重建索引</span>
          </a>
          </div>
        </template>
      </nav>

      <!-- 折叠按钮 -->
      <button class="collapse-btn" @click="collapsed = !collapsed" :title="collapsed ? '展开侧栏' : '收起侧栏'">
        <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" :style="{ transform: collapsed ? 'rotate(180deg)' : 'none' }"><path d="M15 18l-6-6 6-6"/></svg>
        <span v-if="!collapsed">收起侧栏</span>
      </button>

      <!-- 左下角用户区 -->
      <div class="sidebar-foot">
        <div class="user-trigger" @click="toggleUserPop" title="账户与偏好">
          <div class="avatar">{{ avatarText }}</div>
          <div v-if="!collapsed" class="user-meta">
            <div class="user-name">{{ userName }}</div>
            <div class="user-role">{{ roleLabel }}</div>
          </div>
        </div>
      </div>
    </aside>

    <!-- ============ 主区 ============ -->
    <div class="main">
      <header class="topbar">
        <div class="crumb">
          知源 <span class="sep">/</span> <b>{{ pageTitle }}</b>
        </div>
        <div class="topbar-right">
          <!-- 多身份切换：仅平台管理员（兼任团队角色）可见，一步切换 -->
          <div v-if="canSwitchView" class="identity" @click.stop>
            <button class="identity-chip" @click="identityOpen = !identityOpen" title="切换身份">
              <span class="id-dot"></span>
              <span>{{ identityLabel }}</span>
              <svg class="caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M6 9l6 6 6-6"/></svg>
            </button>
            <div v-if="identityOpen" class="identity-menu">
              <div class="im-title">切换身份</div>
              <button v-for="v in availableViews" :key="v.value" class="im-item" :class="{ active: viewMode === v.value }" @click="switchView(v.value)">
                <svg v-if="v.value === 'platform'" class="im-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M12 2l2.4 6.6L21 11l-6.6 2.4L12 20l-2.4-6.6L3 11l6.6-2.4z"/></svg>
                <svg v-else class="im-ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M23 21v-2a4 4 0 0 0-3-3.87"/></svg>
                {{ v.label }}
                <span v-if="viewMode === v.value" class="check">✓</span>
              </button>
              <div class="im-note">仅切换界面视角，实际权限以服务端角色为准</div>
            </div>
          </div>
          <a-badge v-if="!isPersonalSpace" :count="unreadCount" :overflow-count="99" :offset="[-2, 2]">
            <button class="icon-btn" title="消息中心" @click="go('/notification/list')">
              <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9"/><path d="M10 21h4"/></svg>
            </button>
          </a-badge>
        </div>
      </header>
      <div class="content">
        <router-view />
      </div>
    </div>

    <!-- 用户弹层 -->
    <div v-if="userPopOpen" class="pop-mask" @click="closeUserPop">
      <div class="user-pop" @click.stop>
        <div class="up-head">
          <div class="up-avatar">{{ avatarText }}</div>
          <div>
            <div class="up-name">{{ userName }}</div>
            <div class="up-role">{{ roleLabel }}</div>
            <div class="up-mail">{{ userEmail }}</div>
          </div>
        </div>
        <!-- 工作空间切换：平台视角隐藏；个人空间单独固定，协作团队才进可切换列表 -->
        <div v-if="canSwitchWorkspace" class="up-section">
          <div class="up-section-title">当前工作空间 · {{ currentTeamName }}</div>

          <!-- 个人空间：每人自己一个，私有、不可拉人；单独一个入口 -->
          <template v-if="personalSpace">
            <button
              class="up-ws-item" :class="{ active: personalSpace.teamId === currentTeamId }"
              :disabled="switchingTeam || personalSpace.teamId === currentTeamId"
              @click="switchWorkspace(personalSpace.teamId)"
            >
              <span class="ws-dot"></span>
              <span class="ws-name">{{ personalSpace.teamName }}</span>
              <span class="ws-role">个人空间</span>
              <span v-if="personalSpace.teamId === currentTeamId" class="ws-check">✓</span>
            </button>
            <div class="up-ws-hint">个人空间仅自己可见，成员请另建协作团队</div>
          </template>

          <!-- 协作团队：需要拉人协作时用，可切换 -->
          <template v-if="collabTeams.length > 0">
            <div class="up-section-title" style="margin-top:10px">协作团队</div>
            <button
              v-for="m in collabTeams" :key="m.teamId"
              class="up-ws-item" :class="{ active: m.teamId === currentTeamId }"
              :disabled="switchingTeam || m.teamId === currentTeamId"
              @click="switchWorkspace(m.teamId)"
            >
              <span class="ws-dot"></span>
              <span class="ws-name">{{ m.teamName }}</span>
              <span class="ws-role">{{ teamRoleLabel(m.role) }}</span>
              <span v-if="m.teamId === currentTeamId" class="ws-check">✓</span>
            </button>
            <div class="up-ws-hint">点击其它团队即可切换（数据随团队隔离）</div>
          </template>
        </div>
        <div class="up-divider"></div>
        <button class="up-item" @click="go('/profile')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="12" cy="8" r="4"/><path d="M4 21v-1a7 7 0 0 1 14 0v1"/></svg>
          个人资料<span class="tail">›</span>
        </button>
        <button v-if="!isPersonalSpace" class="up-item" @click="go('/notification/list')">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9"/><path d="M10 21h4"/></svg>
          消息通知<span class="tail">›</span>
        </button>
        <div class="up-divider"></div>
        <button class="up-item danger" @click="handleLogout">
          <svg class="ico" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"/><path d="M16 17l5-5-5-5M21 12H9"/></svg>
          退出登录
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted, onUnmounted } from 'vue';
import { useRouter, useRoute } from 'vue-router';
import { message } from 'ant-design-vue';
import API from '@/api/request/platform';
import { markLoggedOut, markLoggedIn } from '@/router/index';

const router = useRouter();
const route = useRoute();

const collapsed = ref(false);

/** 菜单分组展开状态：默认全部展开，用户可逐个收拢；按 key 持久化到 localStorage */
const NAV_GROUP_STATE_KEY = 'wb-nav-group-state';
const groupOpen = reactive(loadNavGroupState());
function loadNavGroupState() {
  try {
    const raw = localStorage.getItem(NAV_GROUP_STATE_KEY);
    return raw ? JSON.parse(raw) : {};
  } catch { return {}; }
}
function isGroupOpen(key) {
  return groupOpen[key] !== false; // 默认展开
}
function toggleGroup(key) {
  groupOpen[key] = !isGroupOpen(key);
}
watch(groupOpen, (v) => {
  try { localStorage.setItem(NAV_GROUP_STATE_KEY, JSON.stringify(v)); } catch { /* ignore */ }
}, { deep: true });

const userName = ref('');
const userEmail = ref('');
const teamRole = ref('');
const currentTeamId = ref(null);
const memberships = ref([]);
const switchingTeam = ref(false);
const isPlatformAdmin = ref(false);
const viewMode = ref('member'); // platform | team | member
const identityOpen = ref(false);
const unreadCount = ref(0);
const pendingReviewCount = ref(0);
const userPopOpen = ref(false);
let unreadTimer = null;

const avatarText = computed(() => (userName.value || 'U').charAt(0).toUpperCase());
const roleLabel = computed(() => {
  if (isPlatformAdmin.value) return '平台管理员';
  if (teamRole.value === 'owner') return '团队 Owner';
  if (teamRole.value === 'admin') return '团队管理员';
  if (teamRole.value === 'readonly') return '只读成员';
  return '团队成员';
});
/** 只有平台管理员具备双身份，才需要切换（团队 owner / 成员身份单一，不显示） */
const canSwitchView = computed(() => isPlatformAdmin.value);
const availableViews = [
  { value: 'platform', label: '平台管理员' },
  { value: 'team', label: '团队管理员' },
];
const identityLabel = computed(() => (viewMode.value === 'platform' ? '平台管理员' : '团队管理员'));
const pageTitle = computed(() => route.meta?.title || '工作台');

/** 团队角色中文标签（工作空间列表用） */
const teamRoleLabel = (r) => ({
  owner: '创建者', admin: '管理员', member: '成员', readonly: '只读'
}[r] || '成员');
/** 当前工作空间名称 */
const currentTeamName = computed(() => {
  const hit = memberships.value.find((m) => m.teamId === currentTeamId.value);
  return hit ? hit.teamName : '当前工作空间';
});
/** 个人空间：teamCode 以 personal- 开头，每人自己一个、不可拉人，单独固定展示 */
const personalSpace = computed(() =>
  (memberships.value || []).find((m) => String(m.teamCode || '').startsWith('personal-')) || null
);
/** 协作团队：排除个人空间，只有这类才出现在可切换列表（需要拉人协作时建的就是它） */
const collabTeams = computed(() =>
  (memberships.value || []).filter((m) => !String(m.teamCode || '').startsWith('personal-'))
);
/** 当前是否处于个人空间：个人空间是单人私有空间，不展示团队协作/审批/消息类菜单。
 *  平台视角下恒为 false——平台管理员仍需消息中心处理扩容申请等平台事务。 */
const isPersonalSpace = computed(() =>
  viewMode.value !== 'platform' && !!personalSpace.value && personalSpace.value.teamId === currentTeamId.value
);
/** 工作空间切换器是否可见：团队/成员视角且有可切换空间（平台视角按设计隐藏） */
const canSwitchWorkspace = computed(() => viewMode.value !== 'platform'
  && (collabTeams.value.length > 0 || personalSpace.value !== null));

const isActive = (path) => {
  if (path === '/kb/list') return route.path.startsWith('/kb');
  if (path === '/admin/dashboard') return route.path === '/admin/dashboard';
  // 评测子项：详情路由也要保持父项高亮
  if (path.startsWith('/eval/')) return route.path.startsWith(path);
  return route.path === path;
};

function go(path) {
  userPopOpen.value = false;
  router.push(path);
}

/** 身份切换：只改菜单与首页，服务端权限不变 */
function switchView(mode) {
  if (!availableViews.some((v) => v.value === mode)) return;
  viewMode.value = mode;
  identityOpen.value = false;
  userPopOpen.value = false;
  message.success(`已切换到${mode === 'platform' ? '平台管理员' : '团队管理员'}（权限以服务端角色为准）`);
  router.replace(mode === 'platform' ? '/platform/overview' : '/admin/dashboard');
}

/** 切换工作空间：改会话上下文后整页回到目标团队门户，确保所有数据重新加载 */
async function switchWorkspace(teamId) {
  if (!teamId || teamId === currentTeamId.value || switchingTeam.value) return;
  switchingTeam.value = true;
  try {
    const resp = await API.post('/rag/auth/switch-team', { teamId });
    if (resp.data?.code === '200' && resp.data.data) {
      const user = resp.data.data;
      markLoggedIn(user);
      userPopOpen.value = false;
      message.success(`已切换到「${currentTeamNameFrom(user, teamId)}」`);
      // 整页跳转：重新触发路由守卫与所有组件挂载，避免残留上一工作空间数据
      window.location.href = '/portal';
    } else {
      message.error(resp.data?.msg || '切换失败，请重试');
    }
  } catch (e) {
    message.error(e?.response?.data?.msg || '切换失败，请重试');
  } finally {
    switchingTeam.value = false;
  }
}

/** 从切换响应里取目标团队名（此时 currentTeamName computed 尚未更新） */
function currentTeamNameFrom(user, teamId) {
  const hit = (user.memberships || []).find((m) => m.teamId === teamId);
  return hit ? hit.teamName : '目标工作空间';
}

async function loadUnreadCount() {
  try {
    const resp = await API.get('/rag/notifications/unread-count');
    if (resp.data?.code === '200' && resp.data.data != null) unreadCount.value = resp.data.data;
  } catch { /* 静默 */ }
}

/** 侧栏「内容审批」角标只取待审队列总数，与铃铛的未读通知数分开 */
async function loadPendingReviewCount() {
  try {
    const resp = await API.get('/rag/review/pending-count');
    if (resp.data?.code === '200' && resp.data.data != null) {
      pendingReviewCount.value = Number(resp.data.data.total) || 0;
    }
  } catch { /* 静默 */ }
}

function refreshBadges() {
  loadUnreadCount();
  loadPendingReviewCount();
}

onMounted(async () => {
  document.addEventListener('click', onGlobalClick);
  refreshBadges();
  unreadTimer = setInterval(refreshBadges, 60000);
  try {
    const resp = await API.get('/rag/auth/userinfo');
    if (resp.data?.code === '200' && resp.data.data) {
      const user = resp.data.data;
      userName.value = user.displayName || user.username || '';
      userEmail.value = user.email || '';
      teamRole.value = user.teamRole || '';
      currentTeamId.value = user.teamId || null;
      memberships.value = Array.isArray(user.memberships) ? user.memberships : [];
      isPlatformAdmin.value = !!user.platformAdmin;
      if (isPlatformAdmin.value) viewMode.value = 'platform';
      else if (teamRole.value === 'owner' || teamRole.value === 'admin') viewMode.value = 'team';
      else viewMode.value = 'member';
    }
  } catch {
    userName.value = '';
    teamRole.value = '';
    isPlatformAdmin.value = false;
    viewMode.value = 'member';
  }
});

function onGlobalClick() { identityOpen.value = false; }

onUnmounted(() => {
  if (unreadTimer) clearInterval(unreadTimer);
  document.removeEventListener('click', onGlobalClick);
});

watch(() => route.path, () => { userPopOpen.value = false; });

function toggleUserPop() { userPopOpen.value = !userPopOpen.value; }
function closeUserPop() { userPopOpen.value = false; }

async function handleLogout() {
  try { await API.post('/rag/auth/logout'); } catch { /* ignore */ }
  markLoggedOut();
  router.replace('/login');
}
</script>

<style lang="less" scoped>
.wb-shell {
  display: flex;
  min-height: 100vh;
  background: var(--surface-muted);
}

.sidebar {
  width: 208px;
  flex: 0 0 208px;
  background: #fff;
  border-right: 1px solid var(--line);
  display: flex;
  flex-direction: column;
  position: sticky;
  top: 0;
  height: 100vh;
  transition: width .18s, flex-basis .18s;
  &.collapsed { width: 60px; flex-basis: 60px; }
}

.brand {
  height: 68px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px;
  flex: 0 0 auto;
  .brand-mark {
    width: 34px; height: 34px; border-radius: 9px; flex: 0 0 34px;
    background: var(--brand-primary); color: #fff;
    display: flex; align-items: center; justify-content: center;
    box-shadow: 0 3px 8px rgba(47,107,82,.25);
    svg { width: 21px; height: 21px; }
  }
  .brand-text { min-width: 0; overflow: hidden; }
  .brand-cn { font-size: 15px; font-weight: 600; letter-spacing: 1px; color: var(--ink-900); }
  .brand-en { font-size: 8px; letter-spacing: 1.1px; color: var(--ink-500); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; margin-top: 2px; }
}

.nav {
  flex: 1;
  overflow-y: auto;
  padding: 0 10px 10px;
}
.nav-group-title {
  font-size: 11px; color: var(--ink-500); padding: 14px 10px 6px; letter-spacing: .5px;
  display: flex; align-items: center; justify-content: space-between;
  cursor: pointer; user-select: none;
  &:hover { color: var(--ink-900); }
  .grp-caret { width: 12px; height: 12px; flex: 0 0 12px; transition: transform .18s; }
  &.closed .grp-caret { transform: rotate(-90deg); }
}
.collapsed .nav-group-title { text-align: center; font-size: 0; padding: 12px 0 6px; display: block; }
.collapsed .nav-group-title::after { content: '···'; font-size: 12px; }
.collapsed .nav-group-title .grp-caret { display: none; }
.nav-item {
  display: flex; align-items: center; gap: 10px;
  padding: 9px 11px; margin-bottom: 2px; border-radius: var(--radius-md);
  color: var(--ink-700); font-size: 13px; cursor: pointer; transition: .12s;
  .ico { width: 17px; height: 17px; flex: 0 0 17px; color: var(--ink-500); }
  &:hover { background: var(--surface-hover); color: var(--ink-900); }
  &.active { background: #eaf3ee; color: var(--brand-primary); font-weight: 500; }
  &.active .ico { color: var(--brand-primary); }
  .badge { margin-left: auto; background: #ff4d4f; color: #fff; font-size: 10px; border-radius: 9px; padding: 0 6px; line-height: 15px; }
}
.collapsed .nav-item { justify-content: center; padding: 10px 0; span:not(.badge) { display: none; } .badge { display: none; } }
.nav-item.nav-sub { padding-left: 22px; .ico { width: 15px; height: 15px; flex-basis: 15px; } }
.collapsed .nav-item.nav-sub { padding-left: 0; }

.collapse-btn {
  margin: 0 10px 8px; padding: 8px 11px; border: none; background: transparent;
  border-radius: var(--radius-md); color: var(--ink-500); font-size: 12px;
  display: flex; align-items: center; gap: 10px; cursor: pointer;
  .ico { width: 17px; height: 17px; flex: 0 0 17px; }
  &:hover { background: var(--surface-hover); color: var(--ink-900); }
}
.collapsed .collapse-btn { justify-content: center; span { display: none; } }

.sidebar-foot {
  border-top: 1px solid var(--line); padding: 10px 12px; flex: 0 0 auto;
}
.user-trigger {
  display: flex; align-items: center; gap: 10px; cursor: pointer;
  border-radius: var(--radius-md); padding: 3px;
  &:hover { background: var(--surface-hover); }
  .avatar {
    width: 30px; height: 30px; border-radius: 50%; flex: 0 0 30px;
    background: var(--brand-primary); color: #fff; font-size: 13px; font-weight: 500;
    display: flex; align-items: center; justify-content: center;
  }
  .user-meta { min-width: 0; }
  .user-name { font-size: 12px; font-weight: 500; color: var(--ink-900); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .user-role { font-size: 11px; color: var(--ink-500); }
}
.collapsed .user-trigger { justify-content: center; }

/* 主区 */
.main { flex: 1; display: flex; flex-direction: column; min-width: 0; }
.topbar {
  height: 52px; flex: 0 0 52px; background: #fff; border-bottom: 1px solid var(--line);
  display: flex; align-items: center; justify-content: space-between; padding: 0 24px;
  .crumb { font-size: 13px; color: var(--ink-500); .sep { margin: 0 8px; color: #c4cbd5; } b { color: var(--ink-900); font-weight: 500; } }
  .topbar-right { display: flex; align-items: center; gap: 8px; }
}
/* 顶栏身份切换 */
.identity { position: relative; }
.identity-chip {
  display: flex; align-items: center; gap: 7px;
  height: 30px; padding: 0 10px; border: 1px solid var(--line);
  background: var(--surface-muted); border-radius: 15px;
  font-size: 12px; color: var(--ink-700); cursor: pointer; font-family: inherit;
  transition: .15s;
  .id-dot { width: 6px; height: 6px; border-radius: 50%; background: var(--brand-primary); }
  .caret { width: 13px; height: 13px; color: var(--ink-500); transition: .15s; }
  &:hover { background: #eaf3ee; border-color: var(--brand-primary); color: var(--brand-primary); }
}
.identity-menu {
  position: absolute; right: 0; top: calc(100% + 9px); width: 188px; z-index: 120;
  background: #fff; border: 1px solid var(--line); border-radius: 10px;
  box-shadow: 0 10px 28px rgba(31,39,51,.16); padding: 6px;
  .im-title { font-size: 10px; color: var(--ink-500); padding: 5px 8px 7px; letter-spacing: .5px; }
  .im-item {
    display: flex; align-items: center; gap: 8px; width: 100%;
    padding: 8px; border: none; background: transparent; border-radius: var(--radius-md);
    font-size: 12px; color: var(--ink-700); text-align: left; cursor: pointer; font-family: inherit;
    .im-ico { width: 15px; height: 15px; flex: 0 0 15px; color: var(--ink-500); }
    .check { margin-left: auto; color: var(--brand-primary); font-size: 12px; }
    &:hover { background: var(--surface-hover); }
    &.active { background: #eaf3ee; color: var(--brand-primary); font-weight: 500; .im-ico { color: var(--brand-primary); } }
  }
  .im-note { font-size: 10px; color: var(--ink-500); padding: 7px 8px 3px; line-height: 1.4; border-top: 1px solid var(--line); margin-top: 4px; }
}
.icon-btn {
  border: none; background: transparent; color: var(--ink-500);
  width: 32px; height: 32px; border-radius: var(--radius-md);
  display: flex; align-items: center; justify-content: center; cursor: pointer;
  .ico { width: 18px; height: 18px; }
  &:hover { background: var(--surface-hover); color: var(--brand-primary); }
}
.content {
  flex: 1; overflow-y: auto; padding: 8px 12px;

  /* ===== 统一内容区规范：顶栏 crumb 是唯一标题层，业务页内部不再重复大标题 =====
     兼容三种历史结构：裸 h1/h2、div 包 h1/h2、以及含描述的复合头。
     一律用 !important 压过各页面 scoped 样式（子样式后加载会覆盖父 deep 规则）。 */
  :deep(.ant-breadcrumb) { display: none !important; }
  :deep(.page-header > h1:first-child),
  :deep(.page-header > h2:first-child),
  :deep(.page-header > div > h1:first-child),
  :deep(.page-header > div > h2:first-child) { display: none !important; }

  /* page-header 统一为紧凑单行：左描述、右操作，标题隐藏后不留空档 */
  :deep(.page-header) {
    display: flex !important;
    align-items: center !important;
    justify-content: flex-start !important;
    flex-wrap: wrap;
    gap: 8px 16px;
    margin: 0 0 12px !important;
    min-height: 0 !important;
  }
  /* 描述文字统一为副标题，占据左侧主区 */
  :deep(.page-desc), :deep(.page-header .sub) {
    color: var(--ink-500) !important;
    font-size: 13px !important;
    line-height: 1.6 !important;
    margin: 0 !important;
  }
  :deep(.page-header > div:has(.page-desc, .sub)) { flex: 1 1 auto; min-width: 0; }
  /* 操作区（按钮 / header-actions / a-space / 搜索框）统一靠右 */
  :deep(.page-header > *:last-child:not(:first-child)) { margin-left: auto !important; }
}

/* 用户弹层 */
.pop-mask { position: fixed; inset: 0; z-index: 100; }
.user-pop {
  position: absolute; left: 8px; bottom: 58px; width: 192px;
  background: #fff; border: 1px solid var(--line); border-radius: 10px;
  box-shadow: 0 10px 28px rgba(31,39,51,.16); padding: 6px;
  .up-head { display: flex; align-items: center; gap: 9px; padding: 8px 8px 10px; border-bottom: 1px solid var(--line); }
  .up-avatar { width: 34px; height: 34px; border-radius: 50%; flex: 0 0 34px; background: var(--brand-primary); color: #fff; font-size: 14px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
  .up-name { font-size: 13px; font-weight: 600; color: var(--ink-900); }
  .up-role { font-size: 11px; color: var(--ink-500); margin-top: 1px; }
  .up-mail { display: none; }
  .up-item { display: flex; align-items: center; gap: 8px; width: 100%; padding: 7px 8px; border: none; background: transparent; border-radius: var(--radius-md); font-size: 12px; color: var(--ink-700); text-align: left; cursor: pointer; font-family: inherit;
    .ico { width: 15px; height: 15px; flex: 0 0 15px; color: var(--ink-500); }
    .tail { margin-left: auto; font-size: 10px; color: var(--ink-500); max-width: 52px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    &:hover { background: var(--surface-hover); color: var(--ink-900); }
    &.danger { color: #ff4d4f; .ico { color: #ff4d4f; } }
  }
  .up-divider { height: 1px; background: var(--line); margin: 4px 2px; }
  /* 工作空间切换区 */
  .up-section { padding: 4px 2px 6px; border-bottom: 1px solid var(--line); margin-bottom: 4px; }
  .up-section-title { font-size: 10px; color: var(--ink-500); padding: 4px 6px 6px; line-height: 1.4; }
  .up-ws-item {
    display: flex; align-items: center; gap: 7px; width: 100%;
    padding: 7px 6px; border: none; background: transparent; border-radius: var(--radius-md);
    font-size: 12px; color: var(--ink-700); text-align: left; cursor: pointer; font-family: inherit;
    .ws-dot { width: 6px; height: 6px; border-radius: 50%; flex: 0 0 6px; background: #c4cbd5; }
    .ws-name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .ws-role { font-size: 10px; color: var(--ink-500); flex: 0 0 auto; }
    .ws-check { color: var(--brand-primary); font-size: 11px; flex: 0 0 auto; }
    &:hover:not(:disabled) { background: var(--surface-hover); color: var(--ink-900); }
    &.active { background: #eaf3ee; color: var(--brand-primary); font-weight: 500; .ws-dot { background: var(--brand-primary); } }
    &:disabled { cursor: default; }
  }
  .up-ws-hint { font-size: 10px; color: var(--ink-500); padding: 5px 6px 1px; line-height: 1.4; }
}
</style>

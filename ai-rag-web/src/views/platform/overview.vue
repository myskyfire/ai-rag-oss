<template>
  <div class="po-page">
    <div class="po-head">
      <div>
        <h1>平台概览</h1>
        <p>知源平台运营状况一览 · 仅平台维度数据，不含任何团队知识内容</p>
      </div>
      <div class="po-date">{{ today }}</div>
    </div>

    <!-- 平台级指标 -->
    <div class="po-stats">
      <a-card :bordered="false" class="po-stat">
        <div class="ps-ico ps-green"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><path d="M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M23 21v-2a4 4 0 0 0-3-3.87"/></svg></div>
        <div class="ps-body"><div class="ps-label">注册用户</div><div class="ps-value">{{ stats.users }}</div></div>
      </a-card>
      <a-card :bordered="false" class="po-stat">
        <div class="ps-ico ps-teal"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><path d="M3 21h18M5 21V7l7-4 7 4v14M9 21v-6h6v6"/></svg></div>
        <div class="ps-body"><div class="ps-label">团队总数</div><div class="ps-value">{{ stats.teams }}</div></div>
      </a-card>
      <a-card :bordered="false" class="po-stat">
        <div class="ps-ico ps-amber"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .34 1.87l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.7 1.7 0 0 0-1.87-.34 1.7 1.7 0 0 0-1 1.55V21a2 2 0 1 1-4 0v-.09a1.7 1.7 0 0 0-1.1-1.55 1.7 1.7 0 0 0-1.87.34l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.7 1.7 0 0 0 .34-1.87 1.7 1.7 0 0 0-1.55-1H3a2 2 0 1 1 0-4h.09A1.7 1.7 0 0 0 4.64 8.5a1.7 1.7 0 0 0-.34-1.87l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.7 1.7 0 0 0 1.87.34H9a1.7 1.7 0 0 0 1-1.55V3a2 2 0 1 1 4 0v.09a1.7 1.7 0 0 0 1 1.55 1.7 1.7 0 0 0 1.87-.34l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.7 1.7 0 0 0-.34 1.87V9a1.7 1.7 0 0 0 1.55 1H21a2 2 0 1 1 0 4h-.09a1.7 1.7 0 0 0-1.51 1z"/></svg></div>
        <div class="ps-body"><div class="ps-label">平台模型</div><div class="ps-value">{{ stats.models }}</div></div>
      </a-card>
      <a-card :bordered="false" class="po-stat">
        <div class="ps-ico ps-blue"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6M9 13h6M9 17h4"/></svg></div>
        <div class="ps-body"><div class="ps-label">审计记录</div><div class="ps-value">{{ stats.audits }}</div></div>
      </a-card>
    </div>

    <!-- 快捷入口 -->
    <div class="po-title">运营入口</div>
    <div class="po-entries">
      <a-card :bordered="false" class="po-entry" hoverable @click="go('/admin/audit-logs')">
        <div class="pe-ico"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><path d="M12 8v4l3 2"/><circle cx="12" cy="12" r="9"/></svg></div>
        <div class="pe-name">操作审计</div>
        <div class="pe-desc">查看全平台关键操作记录，追溯变更来源</div>
      </a-card>
      <a-card :bordered="false" class="po-entry" hoverable @click="go('/eval/dataset')">
        <div class="pe-ico"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><path d="M3 3v18h18M7 16l4-5 3 3 5-7"/></svg></div>
        <div class="pe-name">评测体系</div>
        <div class="pe-desc">管理评测集与任务，把控平台整体回答质量</div>
      </a-card>
      <a-card :bordered="false" class="po-entry" hoverable @click="go('/platform/trial-models')">
        <div class="pe-ico"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><path d="M12 2l2.4 6.6L21 11l-6.6 2.4L12 20l-2.4-6.6L3 11l6.6-2.4z"/></svg></div>
        <div class="pe-name">试用模型池</div>
        <div class="pe-desc">维护平台统一提供的模型试用额度</div>
      </a-card>
    </div>

    <div class="po-note">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8h.01"/></svg>
      <span>平台管理员负责平台运营与公共治理，默认不查看任何团队的知识库、文档与问答内容。</span>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import API from '@/api/request/platform';

const router = useRouter();
const stats = ref({ users: '—', teams: '—', models: '—', audits: '—' });
const today = new Date().toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric' });

function go(path) { router.push(path); }

onMounted(async () => {
  try {
    const resp = await API.get('/rag/system/platform-stats');
    const d = resp?.data?.data ?? {};
    stats.value = {
      users: d.users ?? '—', teams: d.teams ?? '—', models: d.models ?? '—', audits: d.audits ?? '—',
    };
  } catch {
    stats.value = { users: '—', teams: '—', models: '—', audits: '—' };
  }
});
</script>

<style lang="less" scoped>
.po-page { max-width: 1180px; }
.po-head { display: flex; align-items: flex-start; justify-content: space-between; margin-bottom: 20px;
  h1 { font-size: 20px; font-weight: 600; color: var(--ink-900, #1f2733); margin: 0 0 5px; }
  p { font-size: 12.5px; color: var(--ink-500, #7a8694); margin: 0; }
  .po-date { font-size: 12px; color: var(--ink-500, #7a8694); padding-top: 6px; }
}
.po-stats { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; }
.po-stat { border-radius: 10px;
  :deep(.ant-card-body) { display: flex; align-items: center; gap: 13px; padding: 18px; }
}
.ps-ico { width: 42px; height: 42px; border-radius: 10px; flex: 0 0 42px; display: flex; align-items: center; justify-content: center;
  svg { width: 21px; height: 21px; }
  &.ps-green { background: #e8f3ed; color: #2f6b52; }
  &.ps-teal { background: #e5f2f1; color: #2c7a72; }
  &.ps-amber { background: #fbf2e2; color: #b98220; }
  &.ps-blue { background: #eaf0f7; color: #3b6ea5; }
}
.ps-value { font-size: 24px; font-weight: 600; color: var(--ink-900, #1f2733); line-height: 1.2; }
.ps-label { font-size: 12px; color: var(--ink-500, #7a8694); margin-bottom: 2px; }
.po-title { font-size: 14px; font-weight: 600; color: var(--ink-900, #1f2733); margin: 26px 0 14px; }
.po-entries { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; }
.po-entry { border-radius: 10px; cursor: pointer;
  :deep(.ant-card-body) { padding: 18px; }
  &:hover { border-color: #2f6b52; }
  .pe-ico { width: 36px; height: 36px; border-radius: 9px; background: #e8f3ed; color: #2f6b52; display: flex; align-items: center; justify-content: center; margin-bottom: 12px;
    svg { width: 19px; height: 19px; }
  }
  .pe-name { font-size: 14px; font-weight: 600; color: var(--ink-900, #1f2733); margin-bottom: 5px; }
  .pe-desc { font-size: 12px; color: var(--ink-500, #7a8694); line-height: 1.5; }
}
.po-note { display: flex; align-items: center; gap: 9px; margin-top: 22px; padding: 12px 16px;
  background: #f0f6f2; border: 1px solid #d9e9df; border-radius: 8px; font-size: 12.5px; color: #3c6650;
  svg { width: 16px; height: 16px; flex: 0 0 16px; }
}
@media (max-width: 1100px) {
  .po-stats, .po-entries { grid-template-columns: repeat(2, 1fr); }
}
</style>

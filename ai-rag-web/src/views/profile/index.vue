<template>
  <div class="profile-page">
    <div class="pf-grid">
      <!-- 左侧：账户概览 -->
      <a-card :bordered="false" class="pf-card pf-side">
        <div class="pf-avatar">{{ avatarText }}</div>
        <div class="pf-uname">{{ profile.displayName || profile.username || '用户' }}</div>
        <div class="pf-uid">@{{ profile.username || '—' }}</div>
        <div class="pf-tags">
          <a-tag :color="profile.platformAdmin ? 'blue' : 'green'">{{ profile.platformAdmin ? '平台管理员' : roleText }}</a-tag>
        </div>
        <div class="pf-divider"></div>
        <div class="pf-meta-row"><span>用户 ID</span><b>{{ profile.userId || '—' }}</b></div>
        <div class="pf-meta-row"><span>登录账号</span><b>{{ profile.username || '—' }}</b></div>
        <div class="pf-hint">账户资料仅用于平台内身份展示，邮箱作为对外身份锚点。</div>
      </a-card>

      <!-- 右侧：资料编辑 + 修改密码 -->
      <div class="pf-main">
        <a-card :bordered="false" class="pf-card" title="基本资料">
          <a-form layout="vertical" class="pf-form">
            <a-form-item label="显示名称">
              <a-input v-model:value="form.displayName" :maxlength="32" placeholder="用于界面展示的姓名或昵称" :disabled="!profile.editable" />
            </a-form-item>
            <a-form-item label="登录账号">
              <a-input :value="profile.username" disabled />
              <div class="pf-field-note">登录账号不可修改</div>
            </a-form-item>
            <a-form-item label="邮箱">
              <a-input v-model:value="form.email" placeholder="name@example.com" :disabled="!profile.editable" />
            </a-form-item>
            <a-form-item v-if="!profile.editable">
              <div class="pf-warn">配置管理员的账户资料由系统配置管理，不支持在线修改。</div>
            </a-form-item>
            <a-form-item v-else>
              <a-button type="primary" :loading="saving" @click="saveProfile">保存资料</a-button>
            </a-form-item>
          </a-form>
        </a-card>

        <a-card :bordered="false" class="pf-card" title="试用额度明细" style="margin-top:14px">
          <div class="pf-usage-sum">
            当前工作空间累计试用 token：<b>{{ fmtNum(trialDetail.totalTokens) }}</b>
            <a-button size="small" style="margin-left:12px" :loading="usageLoading" @click="loadTrialDetail">刷新</a-button>
          </div>
          <a-table :columns="usageColumns" :data-source="trialDetail.items || []" row-key="id"
                   :pagination="false" size="small" :scroll="{ y: 260 }">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'modelType'">{{ trialLabel(record.modelType) }}</template>
              <template v-else-if="column.key === 'totalTokens'"><b>{{ fmtNum(record.totalTokens) }}</b></template>
            </template>
          </a-table>
          <a-empty v-if="!trialDetail.items?.length" description="暂无试用用量记录" style="margin:18px 0" />
          <div class="pf-field-note">按当前工作空间展示，明细为服务端按日聚合的最近记录。</div>
        </a-card>

        <a-card v-if="profile.editable" :bordered="false" class="pf-card" title="修改密码" style="margin-top:14px">
          <a-form layout="vertical" class="pf-form">
            <a-form-item label="原密码">
              <a-input-password v-model:value="pwd.oldPassword" placeholder="请输入当前密码" autocomplete="off" />
            </a-form-item>
            <a-form-item label="新密码">
              <a-input-password v-model:value="pwd.newPassword" placeholder="8-64 位" autocomplete="new-password" />
            </a-form-item>
            <a-form-item label="确认新密码">
              <a-input-password v-model:value="pwd.confirm" placeholder="再次输入新密码" autocomplete="new-password" />
            </a-form-item>
            <a-form-item>
              <a-button :loading="changing" @click="changePassword">更新密码</a-button>
              <span class="pf-pwd-note">修改成功后需使用新密码重新登录</span>
            </a-form-item>
          </a-form>
        </a-card>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import API from '@/api/request/platform';
import { getTrialUsageDetail } from '@/api';

const profile = ref({ userId: '', username: '', displayName: '', email: '', platformAdmin: false, editable: false });
const form = ref({ displayName: '', email: '' });
const pwd = ref({ oldPassword: '', newPassword: '', confirm: '' });
const saving = ref(false);
const changing = ref(false);

const avatarText = computed(() => (profile.value.displayName || profile.value.username || 'U').charAt(0).toUpperCase());
const roleText = computed(() => ({
  owner: '团队 Owner', admin: '团队管理员', readonly: '只读成员', member: '团队成员'
})[profile.value.teamRole] || '团队成员');

async function load() {
  try {
    const resp = await API.get('/rag/auth/profile');
    if (resp.data?.code === '200' && resp.data.data) {
      profile.value = resp.data.data;
      form.value.displayName = resp.data.data.displayName || '';
      form.value.email = resp.data.data.email || '';
    }
  } catch { /* 静默 */ }
}

async function saveProfile() {
  if (!form.value.displayName?.trim()) { message.warning('显示名称不能为空'); return; }
  saving.value = true;
  try {
    const resp = await API.put('/rag/auth/profile', {
      displayName: form.value.displayName.trim(),
      email: form.value.email.trim(),
    });
    if (resp.data?.code === '200') {
      message.success('资料已保存');
      await load();
    } else {
      message.error(resp.data?.msg || '保存失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '保存失败');
  } finally { saving.value = false; }
}

async function changePassword() {
  if (!pwd.value.oldPassword) { message.warning('请输入原密码'); return; }
  if (!pwd.value.newPassword || pwd.value.newPassword.length < 8) { message.warning('新密码至少 8 位'); return; }
  if (pwd.value.newPassword !== pwd.value.confirm) { message.warning('两次输入的新密码不一致'); return; }
  changing.value = true;
  try {
    const resp = await API.post('/rag/auth/change-password', {
      oldPassword: pwd.value.oldPassword,
      newPassword: pwd.value.newPassword,
    });
    if (resp.data?.code === '200') {
      message.success('密码已更新，请使用新密码重新登录');
      pwd.value = { oldPassword: '', newPassword: '', confirm: '' };
    } else {
      message.error(resp.data?.msg || '修改失败');
    }
  } catch (e) {
    message.error(e?.response?.data?.message || '修改失败');
  } finally { changing.value = false; }
}

const trialDetail = ref({ totalTokens: 0, items: [] });
const usageLoading = ref(false);
const usageColumns = [
  { title: '日期', dataIndex: 'usageDate', key: 'usageDate', width: 120 },
  { title: '模型类型', key: 'modelType', width: 130 },
  { title: '输入 token', dataIndex: 'promptTokens', key: 'promptTokens' },
  { title: '输出 token', dataIndex: 'completionTokens', key: 'completionTokens' },
  { title: '合计', key: 'totalTokens' },
  { title: '调用次数', dataIndex: 'callCount', key: 'callCount', width: 100 },
];
function fmtNum(n) { return n == null ? '—' : Number(n).toLocaleString(); }
function trialLabel(t) {
  return ({ llm: 'LLM', embedding: 'Embedding', reranker: 'Rerank',
    multimodal: '多模态', multimodal_embedding: '多模态向量', file_processing: '文件处理' })[t] || t;
}
async function loadTrialDetail() {
  usageLoading.value = true;
  try {
    const res = await getTrialUsageDetail(100);
    if (res.data?.code === '200') trialDetail.value = res.data.data || {};
  } catch { /* 静默 */ } finally { usageLoading.value = false; }
}

onMounted(() => { load(); loadTrialDetail(); });
</script>

<style lang="less" scoped>
.profile-page { max-width: 1080px; }
.pf-grid { display: grid; grid-template-columns: 260px 1fr; gap: 16px; align-items: start; }
.pf-card { border-radius: 10px; :deep(.ant-card-body) { padding: 20px; } }
.pf-side { text-align: center; }
.pf-avatar { width: 64px; height: 64px; border-radius: 50%; margin: 4px auto 12px; background: var(--brand-primary); color: #fff; font-size: 26px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.pf-uname { font-size: 16px; font-weight: 600; color: var(--ink-900); }
.pf-uid { font-size: 12px; color: var(--ink-500); margin-top: 3px; }
.pf-tags { margin-top: 12px; }
.pf-divider { height: 1px; background: var(--line); margin: 18px 0 14px; }
.pf-meta-row { display: flex; justify-content: space-between; gap: 10px; font-size: 12px; padding: 5px 0; color: var(--ink-500); b { color: var(--ink-900); font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 150px; } }
.pf-hint { font-size: 11px; color: var(--ink-500); line-height: 1.6; margin-top: 14px; text-align: left; }
.pf-form { max-width: 460px; margin-top: 6px; }
.pf-field-note { font-size: 11px; color: var(--ink-500); margin-top: 2px; }
.pf-warn { font-size: 12px; color: #b98220; background: #fbf6ea; border: 1px solid #f0e2bd; border-radius: 6px; padding: 8px 12px; }
.pf-pwd-note { font-size: 11px; color: var(--ink-500); margin-left: 12px; }
.pf-usage-sum { font-size: 12px; color: var(--ink-500); margin-bottom: 10px; b { color: var(--ink-900); } }
@media (max-width: 800px) { .pf-grid { grid-template-columns: 1fr; } }
</style>

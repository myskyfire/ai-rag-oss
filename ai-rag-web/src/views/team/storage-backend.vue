<template>
  <div class="sb-page">
    <a-alert type="info" show-icon class="sb-alert"
      message="配置后，本团队上传的原文会存入你自己的 S3 存储（兼容 MinIO / RustFS / AWS S3 等），与平台默认存储隔离。留空则使用平台默认存储。" />

    <a-card :bordered="false" class="sb-card" :title="`存储后端 · ${teamName || '当前团队'}`">
      <a-form :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="启用独立存储">
          <a-switch v-model:checked="form.enabled" :disabled="!canEdit"
            checked-children="启用" un-checked-children="用默认" />
        </a-form-item>
        <a-form-item label="Endpoint">
          <a-input v-model:value="form.endpoint" placeholder="http://s3.example.com:9000" :disabled="!canEdit" />
        </a-form-item>
        <a-form-item label="Bucket">
          <a-input v-model:value="form.bucket" placeholder="my-kb-bucket" :disabled="!canEdit" />
        </a-form-item>
        <a-form-item label="Access Key">
          <a-input v-model:value="form.accessKey" placeholder="留空则沿用已保存的密钥" :disabled="!canEdit" autocomplete="off" />
        </a-form-item>
        <a-form-item label="Secret Key">
          <a-input-password v-model:value="form.secretKey" placeholder="留空则沿用已保存的密钥" :disabled="!canEdit" autocomplete="off" />
        </a-form-item>
        <a-form-item label="路径前缀">
          <a-input v-model:value="form.pathPrefix" placeholder="可选，如 ai-rag/team-a" :disabled="!canEdit" />
        </a-form-item>
        <a-form-item label="Region">
          <a-input v-model:value="form.region" placeholder="可选，S3 兼容服务一般留空" :disabled="!canEdit" />
        </a-form-item>
      </a-form>

      <div v-if="info?.updatedAt" class="sb-meta">
        已保存配置（AK/SK 脱敏）：AK {{ info.accessKeyMasked || '—' }} / SK {{ info.secretKeyMasked || '—' }}，更新于 {{ info.updatedAt }}
      </div>

      <div class="sb-actions">
        <a-button type="primary" :loading="saving" :disabled="!canEdit" @click="save">保存配置</a-button>
        <a-button :loading="testing" :disabled="!canEdit || !form.endpoint" @click="test">测试连接</a-button>
        <a-button v-if="info?.configured" danger :disabled="!canEdit" @click="restore">恢复默认存储</a-button>
      </div>
      <div class="sb-note">切换存储后端后，此前已上传的原文仍在原存储中，不会自动迁移；请在确认数据迁移后再切换。</div>
      <div v-if="!canEdit" class="sb-note">当前角色为只读成员，仅团队管理员及以上可配置存储后端。</div>
    </a-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue';
import { message, Modal } from 'ant-design-vue';
import API from '@/api/request/platform';
import {
  getTeamStorageBackend, saveTeamStorageBackend, deleteTeamStorageBackend, testTeamStorageBackend,
} from '@/api';

const teamId = ref(null);
const teamName = ref('');
const memberRole = ref('');
// 团队 OWNER/ADMIN 可配置，普通成员只读（后端仍会二次校验兜底）
const canEdit = computed(() => ['owner', 'admin'].includes(String(memberRole.value || '').toLowerCase()));

const saving = ref(false);
const testing = ref(false);
const info = ref(null);
const form = ref({
  enabled: false, endpoint: '', bucket: '', accessKey: '', secretKey: '', pathPrefix: '', region: '',
});

async function load() {
  try {
    const resp = await API.get('/rag/auth/userinfo');
    const user = resp.data?.data || {};
    teamId.value = user.teamId || null;
    memberRole.value = user.teamRole || '';
    const memberships = Array.isArray(user.memberships) ? user.memberships : [];
    const hit = memberships.find((m) => String(m.teamId) === String(teamId.value));
    teamName.value = hit ? hit.teamName : '';
    if (!teamId.value) return;
    const r = await getTeamStorageBackend(teamId.value);
    if (r.data?.code === '200') {
      const d = r.data.data || {};
      info.value = d;
      form.value = {
        enabled: !!d.enabled,
        endpoint: d.endpoint || '',
        bucket: d.bucket || '',
        accessKey: d.accessKeyMasked || '',
        secretKey: d.secretKeyMasked || '',
        pathPrefix: d.pathPrefix || '',
        region: d.region || '',
      };
    }
  } catch (e) {
    message.error('读取存储配置失败：' + (e.response?.data?.message || e.message));
  }
}

async function save() {
  if (!canEdit.value) { message.warning('仅团队管理员及以上可配置存储后端'); return; }
  const f = form.value;
  if (f.enabled && (!f.endpoint || !f.bucket)) {
    message.warning('启用独立存储时 Endpoint 和 Bucket 必填');
    return;
  }
  saving.value = true;
  try {
    const payload = {
      enabled: f.enabled, endpoint: f.endpoint, bucket: f.bucket,
      accessKey: f.accessKey, secretKey: f.secretKey, pathPrefix: f.pathPrefix, region: f.region,
    };
    const resp = await saveTeamStorageBackend(teamId.value, payload);
    if (resp.data?.code === '200') { message.success('存储后端配置已保存'); await load(); }
    else message.error(resp.data?.msg || '保存失败');
  } catch (e) {
    message.error('保存失败：' + (e.response?.data?.message || e.message));
  } finally {
    saving.value = false;
  }
}

async function test() {
  testing.value = true;
  try {
    const f = form.value;
    await testTeamStorageBackend(teamId.value, {
      endpoint: f.endpoint, accessKey: f.accessKey, secretKey: f.secretKey, region: f.region,
    });
    message.success('连接成功');
  } catch (e) {
    message.error('连接失败：' + (e.response?.data?.message || e.message));
  } finally {
    testing.value = false;
  }
}

function restore() {
  Modal.confirm({
    title: '恢复默认存储？',
    content: '将删除本团队的自带存储配置，后续上传回到平台默认存储。已上传的原文不受影响、不会迁移。',
    okText: '确认恢复', okType: 'danger', cancelText: '取消',
    onOk: async () => {
      try {
        await deleteTeamStorageBackend(teamId.value);
        message.success('已恢复默认存储');
        await load();
      } catch (e) {
        message.error('操作失败：' + (e.response?.data?.message || e.message));
      }
    },
  });
}

onMounted(load);
</script>

<style lang="less" scoped>
.sb-page { max-width: 820px; }
.sb-alert { margin-bottom: 16px; }
.sb-card { border-radius: 10px; :deep(.ant-card-body) { padding: 22px 24px; } }
.sb-meta { color: var(--ink-500); font-size: 12px; margin: 6px 0 4px; padding-left: 25%; }
.sb-actions { display: flex; gap: 10px; margin-top: 8px; padding-left: 25%; }
.sb-note { color: var(--ink-500); font-size: 12px; margin-top: 12px; padding-left: 25%; line-height: 1.6; }
@media (max-width: 700px) { .sb-meta, .sb-actions, .sb-note { padding-left: 0; } }
</style>

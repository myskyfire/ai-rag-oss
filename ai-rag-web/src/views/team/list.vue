<template>
  <div class="team-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>团队</a-breadcrumb-item>
      <a-breadcrumb-item>团队管理</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <div>
        <h2>团队管理</h2>
        <span class="page-desc">团队是你自建的空间（项目组 / 兴趣组等），与组织架构无关。团队不对外公开，只能凭成员生成的邀请码加入。</span>
      </div>
      <div class="header-actions">
        <a-button @click="showJoin = true">凭邀请码加入</a-button>
        <a-button type="primary" @click="showCreate = true">+ 创建团队</a-button>
      </div>
    </div>

    <div class="team-hint">
      <a-tag color="gold">创建者</a-tag> 你创建的协作团队
      <span class="th-sep">·</span>
      其余为你加入的团队，管理操作按你在该团队的实际角色显示
      <span class="th-sep">·</span>
      个人空间仅自己可见、不可拉人，在左侧工作空间切换器中使用
    </div>
    <a-spin :spinning="loading">
      <a-table :columns="columns" :data-source="collabTeams" :pagination="false" row-key="id" size="middle">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            <span style="font-weight: 500">{{ record.teamName }}</span>
            <div style="color: #999; font-size: 12px">{{ record.teamCode }}</div>
          </template>
          <template v-if="column.key === 'myRole'">
            <a-tag :color="roleMeta[record.myRole]?.color || 'default'">
              {{ roleMeta[record.myRole]?.label || '—' }}
            </a-tag>
          </template>
          <template v-if="column.key === 'memberCount'">
            {{ record.memberCount }} 人
          </template>
          <template v-if="column.key === 'action'">
            <a-button v-if="isAdminPlus(record.myRole)" type="link" size="small" @click="openInvites(record)">邀请</a-button>
            <a-button type="link" size="small" @click="openMembers(record)">成员</a-button>
            <a-button v-if="isAdminPlus(record.myRole)" type="link" size="small" @click="openReviewSettings(record)">审批</a-button>
            <a-button v-if="isAdminPlus(record.myRole)" type="link" size="small" @click="openStorageSettings(record)">存储</a-button>
            <a-popconfirm
              v-if="record.myRole && record.myRole !== 'owner'"
              title="确定退出该团队？"
              @confirm="handleLeave(record)"
            >
              <a-button type="link" danger size="small">退出</a-button>
            </a-popconfirm>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!loading && collabTeams.length === 0" description="还没有协作团队，创建一个或凭邀请码加入已有团队" style="margin:32px 0" />
    </a-spin>

    <!-- 创建团队 -->
    <a-modal v-model:visible="showCreate" title="创建团队" @ok="handleCreate" :confirm-loading="creating">
      <a-form :label-col="{ span: 4 }" :wrapper-col="{ span: 20 }">
        <a-form-item label="团队名称" required>
          <a-input v-model:value="createForm.teamName" placeholder="如：XX项目组 / XX兴趣小组" :maxlength="128" />
        </a-form-item>
        <a-form-item label="描述">
          <a-textarea v-model:value="createForm.description" placeholder="这个团队是做什么的（可选）" :rows="3" :maxlength="512" />
        </a-form-item>
      </a-form>
      <div style="color:#999;font-size:12px">创建后你将成为团队创建者（owner），可生成邀请码邀请成员加入。</div>
    </a-modal>

    <!-- 凭邀请码加入 -->
    <a-modal v-model:visible="showJoin" title="凭邀请码加入团队" @ok="handleJoin" :confirm-loading="joining">
      <a-form :label-col="{ span: 4 }" :wrapper-col="{ span: 20 }">
        <a-form-item label="邀请码" required>
          <a-input
            v-model:value="joinForm.inviteCode"
            placeholder="输入团队成员发给你的邀请码"
            :maxlength="64"
            @pressEnter="handleJoin"
          />
        </a-form-item>
      </a-form>
      <div style="color:#999;font-size:12px">团队不对外公开，需由团队内成员生成邀请码并发送给你。</div>
    </a-modal>

    <!-- 邀请码管理 -->
    <a-modal v-model:visible="showInvites" :title="`邀请码 - ${currentTeam?.teamName || ''}`" :footer="null" width="720px">
      <div class="invite-create">
        <span class="invite-create-title">生成新邀请码</span>
        <a-input-number v-model:value="inviteForm.maxUses" :min="0" :max="10000" placeholder="次数" style="width:110px" />
        <span class="invite-hint">次使用（0 = 不限）</span>
        <a-input-number v-model:value="inviteForm.expireHours" :min="0" :max="87600" placeholder="有效期" style="width:110px;margin-left:8px" />
        <span class="invite-hint">小时后过期（0 = 永不过期）</span>
        <a-button type="primary" size="small" :loading="creatingInvite" @click="handleCreateInvite">生成</a-button>
        <div class="invite-create" style="margin-top:8px; width:100%">
          <span class="invite-hint">限定邮箱（可选）：</span>
          <a-input v-model:value="inviteForm.allowedEmail" placeholder="精确邮箱，如 zhang@company.com" style="width:220px" allow-clear />
          <span class="invite-hint">或限定域名：</span>
          <a-input v-model:value="inviteForm.allowedEmailDomain" placeholder="如 company.com" style="width:160px" allow-clear />
          <span class="invite-hint">留空则不限制</span>
        </div>
      </div>

      <a-table :columns="inviteColumns" :data-source="invites" :pagination="false" row-key="id" size="small" style="margin-top:16px">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'code'">
            <span class="invite-code">{{ record.inviteCode }}</span>
            <a-button type="link" size="small" @click="copyCode(record.inviteCode)">复制</a-button>
          </template>
          <template v-if="column.key === 'uses'">
            {{ record.usedCount }} / {{ record.maxUses || '不限' }}
          </template>
          <template v-if="column.key === 'expireAt'">
            {{ record.expireAt ? formatTime(record.expireAt) : '永不过期' }}
          </template>
          <template v-if="column.key === 'emailBinding'">
            <a-tag v-if="record.allowedEmail" color="blue">{{ record.allowedEmail }}</a-tag>
            <a-tag v-else-if="record.allowedEmailDomain" color="blue">@{{ record.allowedEmailDomain }}</a-tag>
            <span v-else style="color:#999">不限</span>
          </template>
          <template v-if="column.key === 'status'">
            <a-tag :color="isUsable(record) ? 'green' : 'default'">{{ inviteStatus(record) }}</a-tag>
          </template>
          <template v-if="column.key === 'action'">
            <a-popconfirm
              v-if="record.status === 'active'"
              title="确定停用该邀请码？停用后别人将无法再用它加入。"
              @confirm="handleDisableInvite(record)"
            >
              <a-button type="link" danger size="small">停用</a-button>
            </a-popconfirm>
          </template>
        </template>
      </a-table>
      <a-empty v-if="invites.length === 0" description="还没有邀请码，先生成一个发给别人" />
    </a-modal>

    <!-- 审批设置 -->
    <a-modal v-model:visible="showReviewSettings" :title="`审批设置 - ${currentTeam?.teamName || ''}`"
      @ok="handleSaveReviewRequired" :confirm-loading="savingReview" ok-text="保存" cancel-text="取消">
      <a-alert type="info" show-icon style="margin-bottom: 16px"
        message="开启后，普通成员上传的文档会进入待审，需团队管理员审批通过后才会被检索到；团队管理员/平台管理员上传直接生效并留痕。" />
      <a-form :label-col="{ span: 6 }" :wrapper-col="{ span: 18 }">
        <a-form-item label="上传需审批">
          <a-switch v-model:checked="reviewRequiredValue" :disabled="!canEditReview"
            checked-children="开启" un-checked-children="关闭" />
        </a-form-item>
      </a-form>
      <div v-if="!canEditReview" style="color:#999;font-size:12px">仅团队管理员及以上可修改此设置。</div>
      <div style="color:#999;font-size:12px;margin-top:8px">默认开启；关闭后新上传文档直接发布，回归上传即可用。</div>
    </a-modal>

    <!-- 团队级 S3 存储后端设置 -->
    <a-modal v-model:visible="showStorageSettings" :title="`存储后端 - ${currentTeam?.teamName || ''}`"
      :width="620" @ok="handleSaveStorage" :confirm-loading="savingStorage" ok-text="保存" cancel-text="取消">
      <a-alert type="info" show-icon style="margin-bottom: 16px"
        message="配置后，本团队上传的原文会存入你自己的 S3 存储（兼容 MinIO / RustFS / AWS S3 等），与平台默认存储隔离。留空则使用平台默认存储。" />
      <a-form :label-col="{ span: 6 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="启用独立存储">
          <a-switch v-model:checked="storageForm.enabled" :disabled="!canEditReview"
            checked-children="启用" un-checked-children="用默认" />
        </a-form-item>
        <a-form-item label="Endpoint">
          <a-input v-model:value="storageForm.endpoint" placeholder="http://s3.example.com:9000" :disabled="!canEditReview" />
        </a-form-item>
        <a-form-item label="Bucket">
          <a-input v-model:value="storageForm.bucket" placeholder="my-kb-bucket" :disabled="!canEditReview" />
        </a-form-item>
        <a-form-item label="Access Key">
          <a-input v-model:value="storageForm.accessKey" placeholder="留空则沿用已保存的密钥" :disabled="!canEditReview" autocomplete="off" />
        </a-form-item>
        <a-form-item label="Secret Key">
          <a-input-password v-model:value="storageForm.secretKey" placeholder="留空则沿用已保存的密钥" :disabled="!canEditReview" autocomplete="off" />
        </a-form-item>
        <a-form-item label="路径前缀">
          <a-input v-model:value="storageForm.pathPrefix" placeholder="可选，如 ai-rag/team-a" :disabled="!canEditReview" />
        </a-form-item>
        <a-form-item label="Region">
          <a-input v-model:value="storageForm.region" placeholder="可选，S3 兼容服务一般留空" :disabled="!canEditReview" />
        </a-form-item>
      </a-form>
      <div v-if="storageBackendInfo?.updatedAt" style="color:#999;font-size:12px">
        已保存配置（AK/SK 脱敏）：AK {{ storageBackendInfo.accessKeyMasked || '—' }} / SK {{ storageBackendInfo.secretKeyMasked || '—' }}，更新于 {{ storageBackendInfo.updatedAt }}
      </div>
      <div class="storage-actions">
        <a-button size="small" :loading="testingStorage" @click="handleTestStorage" :disabled="!canEditReview || !storageForm.endpoint">测试连接</a-button>
        <a-button v-if="storageBackendInfo?.configured" size="small" danger @click="handleDeleteStorage" :disabled="!canEditReview">恢复默认存储</a-button>
      </div>
      <div style="color:#999;font-size:12px;margin-top:10px">切换存储后端后，此前已上传的原文仍在原存储中，不会自动迁移；请在确认数据迁移后再切换。</div>
    </a-modal>

    <!-- 成员列表 -->
    <a-modal v-model:visible="showMembers" :title="`成员 - ${currentTeam?.teamName || ''}`" :footer="null">
      <a-table :columns="memberColumns" :data-source="members" :pagination="false" row-key="id" size="small">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'displayName'">
            <span style="font-weight: 500">{{ record.displayName || record.userName || ('用户 #' + record.userId) }}</span>
          </template>
          <template v-if="column.key === 'userName'">
            <span style="font-family: monospace; font-size: 12px; color: #888">{{ record.userName || '—' }}</span>
          </template>
          <template v-if="column.key === 'memberRole'">
            <a-tag :color="roleMeta[record.memberRole]?.color || 'default'">
              {{ roleMeta[record.memberRole]?.label || record.memberRole || '成员' }}
            </a-tag>
          </template>
          <template v-if="column.key === 'status'">
            <a-tag :color="record.status === 'active' ? 'green' : 'default'">
              {{ record.status === 'active' ? '正常' : record.status }}
            </a-tag>
          </template>
          <template v-if="column.key === 'memberAction'">
            <a-space v-if="record.memberRole !== 'owner' && canManageMembers">
              <a-dropdown :trigger="['click']">
                <a @click="e => e.preventDefault()">改角色 ⌄</a>
                <template #overlay>
                  <a-menu @click="({ key }) => handleChangeRole(record, key)">
                    <a-menu-item v-for="opt in assignableRoles" :key="opt.value" :disabled="opt.value === record.memberRole">
                      {{ opt.label }}
                    </a-menu-item>
                  </a-menu>
                </template>
              </a-dropdown>
              <a-popconfirm title="确定移除该成员？" ok-text="移除" cancel-text="取消" @confirm="handleRemoveMember(record)">
                <a style="color:#ff4d4f">移除</a>
              </a-popconfirm>
            </a-space>
            <span v-else style="color:#bbb;font-size:12px">—</span>
          </template>
        </template>
      </a-table>
      <a-empty v-if="members.length === 0" description="暂无成员" />
      <div style="margin-top:14px;padding-top:12px;border-top:1px solid #eee;color:#888;font-size:12px" v-if="isOwner">
        <a @click="openTransfer">转让所有权…</a>
        <span style="margin-left:8px">转让后你将失去创建者权限，请谨慎操作。</span>
      </div>
    </a-modal>

    <!-- 转让所有权 -->
    <a-modal v-model:visible="showTransfer" title="转让所有权"
      @ok="handleTransfer" :confirm-loading="transferring" ok-text="确认转让" cancel-text="取消">
      <a-alert type="warning" show-icon style="margin-bottom:16px"
        message="转让后你将变为普通管理员，创建者权限将移交给对方。此操作不可自行撤销。" />
      <a-form :label-col="{ span: 5 }" :wrapper-col="{ span: 19 }" style="margin-top:8px">
        <a-form-item label="新创建者" required>
          <a-select v-model:value="transferTargetId" placeholder="选择一名成员"
            :options="transferableMembers.map(m => ({ label: (m.displayName || m.userName) + '（' + m.userName + '）', value: m.userId }))" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from "vue";
import { message } from "ant-design-vue";
import {
  createTeam, joinTeamByInvite, leaveTeam, getMyTeams, getTeamMembers,
  createTeamInvite, getTeamInvites, disableTeamInvite,
  getTeamReviewRequired, setTeamReviewRequired,
  getTeamStorageBackend, saveTeamStorageBackend, deleteTeamStorageBackend, testTeamStorageBackend,
  updateMemberRole, removeTeamMember, transferTeamOwner,
} from "@/api";

const loading = ref(false);
const myTeams = ref([]);
// 个人空间（teamCode 以 personal- 开头）不是协作团队，仅自己可见、不可拉人，
// 不进团队管理列表（切换器里有独立入口）；后端 createInvite/joinByInvite 已做硬拦截。
const collabTeams = computed(() =>
  (myTeams.value || []).filter((t) => !String(t.teamCode || "").startsWith("personal-"))
);
const showCreate = ref(false);
const creating = ref(false);
const createForm = ref({ teamName: "", description: "" });

const showJoin = ref(false);
const joining = ref(false);
const joinForm = ref({ inviteCode: "" });

const showMembers = ref(false);
const currentTeam = ref(null);
const members = ref([]);
const showTransfer = ref(false);
const transferring = ref(false);
const transferTargetId = ref(null);

const showReviewSettings = ref(false);
const reviewRequiredValue = ref(true);
const savingReview = ref(false);

// 团队级 S3 存储后端
const showStorageSettings = ref(false);
const savingStorage = ref(false);
const testingStorage = ref(false);
const storageBackendInfo = ref(null);
const storageForm = ref({
  enabled: false, endpoint: "", bucket: "", accessKey: "", secretKey: "", pathPrefix: "", region: "",
});

const showInvites = ref(false);
const invites = ref([]);
const creatingInvite = ref(false);
const inviteForm = ref({ maxUses: 0, expireHours: 72, allowedEmail: "", allowedEmailDomain: "" });

// 团队 OWNER/ADMIN 可改审批开关；普通成员只读（后端仍会二次校验兜底）
const canEditReview = computed(() =>
  ["owner", "admin"].includes(String(currentTeam.value?.myRole || "").toLowerCase())
);

// 与后端 MemberRole 对齐：owner/admin/member/readonly
const roleMeta = {
  owner: { label: "创建者", color: "gold" },
  admin: { label: "管理员", color: "blue" },
  member: { label: "成员", color: "green" },
  readonly: { label: "只读", color: "default" },
};
// 管理操作门槛（与后端 isAdminPlus 一致：ADMIN 及以上）
const isAdminPlus = (role) => ["owner", "admin"].includes(String(role || "").toLowerCase());

// 成员管理：owner 可管理所有非 owner 成员及其角色；admin 也可改成员角色（受后端防提权约束）
const canManageMembers = computed(() => isAdminPlus(currentTeam.value?.myRole));
const isOwner = computed(() => String(currentTeam.value?.myRole || '').toLowerCase() === 'owner');
// 可分配角色：owner 不能通过"改角色"授予（只能转让），故仅 admin/member/readonly
const assignableRoles = [
  { label: '管理员', value: 'admin' },
  { label: '成员', value: 'member' },
  { label: '只读', value: 'readonly' },
];
// 转让目标：除自己（owner）外的其他成员
const transferableMembers = computed(() =>
  (members.value || []).filter(m => m.memberRole !== 'owner')
);

const columns = [
  { title: "团队", key: "name" },
  { title: "我的角色", key: "myRole", width: 100 },
  { title: "成员数", key: "memberCount", width: 90 },
  { title: "操作", key: "action", width: 220 },
];
const memberColumns = [
  { title: "成员", key: "displayName", width: 150 },
  { title: "登录账号", dataIndex: "userName", key: "userName", width: 170 },
  { title: "角色", key: "memberRole", width: 100 },
  { title: "状态", key: "status", width: 90 },
  { title: "操作", key: "memberAction", width: 170 },
];
const inviteColumns = [
  { title: "邀请码", key: "code" },
  { title: "使用次数", key: "uses", width: 110 },
  { title: "过期时间", key: "expireAt", width: 170 },
  { title: "邮箱限制", key: "emailBinding", width: 160 },
  { title: "状态", key: "status", width: 100 },
  { title: "操作", key: "action", width: 80 },
];

function formatTime(value) {
  if (!value) return "";
  return String(value).replace("T", " ").slice(0, 19);
}

function isExpired(record) {
  // 后端 LocalDateTime 序列化为 "yyyy-MM-ddTHH:mm:ss"，JS 直接解析按本地时间处理
  return !!(record.expireAt && new Date(record.expireAt) < new Date());
}

function isUsable(record) {
  if (record.status !== "active") return false;
  if (isExpired(record)) return false;
  return !(record.maxUses > 0 && record.usedCount >= record.maxUses);
}

function inviteStatus(record) {
  if (record.status !== "active") return "已停用";
  if (isExpired(record)) return "已过期";
  if (record.maxUses > 0 && record.usedCount >= record.maxUses) return "次数用尽";
  return "可使用";
}

async function copyCode(code) {
  try {
    await navigator.clipboard.writeText(code);
    message.success("邀请码已复制，发给对方即可加入");
  } catch (e) {
    message.info("请手动复制：" + code);
  }
}

async function load() {
  loading.value = true;
  try {
    const resp = await getMyTeams();
    myTeams.value = resp.data?.data || [];
  } catch (e) {
    message.error("加载团队失败");
  } finally {
    loading.value = false;
  }
}

async function handleCreate() {
  if (!createForm.value.teamName?.trim()) {
    message.warning("请填写团队名称");
    return;
  }
  creating.value = true;
  try {
    await createTeam(createForm.value);
    message.success("团队已创建");
    showCreate.value = false;
    createForm.value = { teamName: "", description: "" };
    await load();
  } catch (e) {
    message.error("创建失败：" + (e.response?.data?.message || e.message));
  } finally {
    creating.value = false;
  }
}

async function handleJoin() {
  const code = joinForm.value.inviteCode?.trim();
  if (!code) {
    message.warning("请输入邀请码");
    return;
  }
  joining.value = true;
  try {
    const resp = await joinTeamByInvite(code);
    message.success(`已加入「${resp.data?.data?.teamName || "团队"}」`);
    showJoin.value = false;
    joinForm.value = { inviteCode: "" };
    await load();
  } catch (e) {
    message.error("加入失败：" + (e.response?.data?.message || e.message));
  } finally {
    joining.value = false;
  }
}

async function handleLeave(team) {
  try {
    await leaveTeam(team.id);
    message.success("已退出团队");
    await load();
  } catch (e) {
    message.error("退出失败：" + (e.response?.data?.message || e.message));
  }
}

async function reloadMembers() {
  try {
    const resp = await getTeamMembers(currentTeam.value.id);
    members.value = resp.data?.data || [];
  } catch (e) {
    message.error("加载成员失败");
    members.value = [];
  }
}

async function openMembers(team) {
  currentTeam.value = team;
  showMembers.value = true;
  await reloadMembers();
}

async function handleChangeRole(record, role) {
  if (!role || role === record.memberRole) return;
  try {
    await updateMemberRole(currentTeam.value.id, record.userId, role);
    message.success(`已将 ${record.displayName || record.userName} 设为${roleMeta[role]?.label || role}`);
    await reloadMembers();
  } catch (e) {
    message.error("修改角色失败：" + (e.response?.data?.msg || e.message));
  }
}

async function handleRemoveMember(record) {
  try {
    await removeTeamMember(currentTeam.value.id, record.userId);
    message.success("成员已移除");
    await reloadMembers();
  } catch (e) {
    message.error("移除失败：" + (e.response?.data?.msg || e.message));
  }
}

function openTransfer() {
  transferTargetId.value = null;
  showTransfer.value = true;
}

async function handleTransfer() {
  if (!transferTargetId.value) {
    message.warning("请选择新创建者");
    return;
  }
  transferring.value = true;
  try {
    await transferTeamOwner(currentTeam.value.id, transferTargetId.value, true);
    message.success("所有权已转让");
    showTransfer.value = false;
    showMembers.value = false;
    await load();
  } catch (e) {
    message.error("转让失败：" + (e.response?.data?.msg || e.message));
  } finally {
    transferring.value = false;
  }
}

async function openReviewSettings(team) {
  if (!isAdminPlus(team.myRole)) {
    message.warning("仅团队管理员及以上可修改审批设置");
    return;
  }
  currentTeam.value = team;
  showReviewSettings.value = true;
  reviewRequiredValue.value = true;
  try {
    const resp = await getTeamReviewRequired(team.id);
    if (resp.data?.code === "200") {
      reviewRequiredValue.value = resp.data.data === true;
    }
  } catch (e) {
    message.error("读取审批设置失败：" + (e.response?.data?.message || e.message));
  }
}

async function handleSaveReviewRequired() {
  if (!canEditReview.value) {
    message.warning("仅团队管理员及以上可修改审批设置");
    return;
  }
  savingReview.value = true;
  try {
    await setTeamReviewRequired(currentTeam.value.id, reviewRequiredValue.value);
    message.success("审批设置已保存");
    showReviewSettings.value = false;
  } catch (e) {
    message.error("保存失败：" + (e.response?.data?.message || e.message));
  } finally {
    savingReview.value = false;
  }
}

async function openStorageSettings(team) {
  if (!isAdminPlus(team.myRole)) {
    message.warning("仅团队管理员及以上可配置存储后端");
    return;
  }
  currentTeam.value = team;
  showStorageSettings.value = true;
  storageForm.value = {
    enabled: false, endpoint: "", bucket: "", accessKey: "", secretKey: "", pathPrefix: "", region: "",
  };
  storageBackendInfo.value = null;
  try {
    const resp = await getTeamStorageBackend(team.id);
    if (resp.data?.code === "200") {
      const info = resp.data.data || {};
      storageBackendInfo.value = info;
      storageForm.value = {
        enabled: !!info.enabled,
        endpoint: info.endpoint || "",
        bucket: info.bucket || "",
        accessKey: info.accessKeyMasked || "",
        secretKey: info.secretKeyMasked || "",
        pathPrefix: info.pathPrefix || "",
        region: info.region || "",
      };
    }
  } catch (e) {
    message.error("读取存储配置失败：" + (e.response?.data?.message || e.message));
  }
}

async function handleSaveStorage() {
  if (!canEditReview.value) {
    message.warning("仅团队管理员及以上可配置存储后端");
    return;
  }
  const f = storageForm.value;
  if (f.enabled && (!f.endpoint || !f.bucket)) {
    message.warning("启用独立存储时 Endpoint 和 Bucket 必填");
    return;
  }
  savingStorage.value = true;
  try {
    const payload = {
      enabled: f.enabled, endpoint: f.endpoint, bucket: f.bucket,
      accessKey: f.accessKey, secretKey: f.secretKey, pathPrefix: f.pathPrefix, region: f.region,
    };
    const resp = await saveTeamStorageBackend(currentTeam.value.id, payload);
    if (resp.data?.code === "200") {
      message.success("存储后端配置已保存");
      showStorageSettings.value = false;
    } else {
      message.error(resp.data?.msg || "保存失败");
    }
  } catch (e) {
    message.error("保存失败：" + (e.response?.data?.message || e.message));
  } finally {
    savingStorage.value = false;
  }
}

async function handleTestStorage() {
  testingStorage.value = true;
  try {
    const f = storageForm.value;
    await testTeamStorageBackend(currentTeam.value.id, {
      endpoint: f.endpoint, accessKey: f.accessKey, secretKey: f.secretKey, region: f.region,
    });
    message.success("连接成功");
  } catch (e) {
    message.error("连接失败：" + (e.response?.data?.message || e.message));
  } finally {
    testingStorage.value = false;
  }
}

async function handleDeleteStorage() {
  try {
    await deleteTeamStorageBackend(currentTeam.value.id);
    message.success("已恢复默认存储");
    showStorageSettings.value = false;
  } catch (e) {
    message.error("操作失败：" + (e.response?.data?.message || e.message));
  }
}

async function openInvites(team) {
  if (!isAdminPlus(team.myRole)) {
    message.warning("仅团队管理员及以上可管理邀请码");
    return;
  }
  currentTeam.value = team;
  showInvites.value = true;
  await loadInvites();
}

async function loadInvites() {
  try {
    const resp = await getTeamInvites(currentTeam.value.id);
    invites.value = resp.data?.data || [];
  } catch (e) {
    message.error("加载邀请码失败：" + (e.response?.data?.message || e.message));
    invites.value = [];
  }
}

async function handleCreateInvite() {
  creatingInvite.value = true;
  try {
    await createTeamInvite(currentTeam.value.id, {
      maxUses: Number(inviteForm.value.maxUses) || 0,
      expireHours: Number(inviteForm.value.expireHours) || 0,
      allowedEmail: inviteForm.value.allowedEmail?.trim() || undefined,
      allowedEmailDomain: inviteForm.value.allowedEmailDomain?.trim() || undefined,
    });
    message.success("邀请码已生成，复制后发给对方即可加入");
    await loadInvites();
  } catch (e) {
    message.error("生成失败：" + (e.response?.data?.message || e.message));
  } finally {
    creatingInvite.value = false;
  }
}

async function handleDisableInvite(record) {
  try {
    await disableTeamInvite(currentTeam.value.id, record.id);
    message.success("邀请码已停用");
    await loadInvites();
  } catch (e) {
    message.error("停用失败：" + (e.response?.data?.message || e.message));
  }
}

onMounted(load);
</script>

<style scoped>
.team-page { max-width: 1100px; }
.team-hint { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-bottom: 12px; padding: 9px 14px; background: #f7f8fa; border: 1px solid #eee; border-radius: 6px; color: #888; font-size: 12.5px; line-height: 1.6; }
.th-sep { color: #ccc; margin: 0 4px; }
.page-header { display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 16px; }
.page-header h2 { margin: 0 0 4px 0; font-size: 20px; }
.page-desc { color: #999; font-size: 13px; }
.header-actions { display: flex; gap: 8px; }
.invite-create { display: flex; align-items: center; flex-wrap: wrap; gap: 4px; }
.invite-create-title { font-weight: 500; margin-right: 8px; }
.invite-hint { color: #999; font-size: 12px; }
.invite-code { font-family: monospace; font-size: 14px; letter-spacing: 1px; }
.storage-actions { display: flex; gap: 8px; margin-top: 8px; padding-left: 25%; }
</style>

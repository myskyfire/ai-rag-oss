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

    <a-spin :spinning="loading">
      <a-table :columns="columns" :data-source="myTeams" :pagination="false" row-key="id" size="middle">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            <span style="font-weight: 500">{{ record.teamName }}</span>
            <div style="color: #999; font-size: 12px">{{ record.teamCode }}</div>
          </template>
          <template v-if="column.key === 'myRole'">
            <a-tag :color="record.myRole === 'owner' ? 'blue' : 'default'">
              {{ record.myRole === 'owner' ? '创建者' : record.myRole === 'member' ? '成员' : '—' }}
            </a-tag>
          </template>
          <template v-if="column.key === 'memberCount'">
            {{ record.memberCount }} 人
          </template>
          <template v-if="column.key === 'action'">
            <a-button type="link" size="small" @click="openInvites(record)">邀请</a-button>
            <a-button type="link" size="small" @click="openMembers(record)">成员</a-button>
            <a-button type="link" size="small" @click="openReviewSettings(record)">审批</a-button>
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
      <a-empty v-if="!loading && myTeams.length === 0" description="还没有团队，创建一个或凭邀请码加入已有团队" style="margin:32px 0" />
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

    <!-- 成员列表 -->
    <a-modal v-model:visible="showMembers" :title="`成员 - ${currentTeam?.teamName || ''}`" :footer="null">
      <a-table :columns="memberColumns" :data-source="members" :pagination="false" row-key="id" size="small">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'memberRole'">
            <a-tag :color="record.memberRole === 'owner' ? 'blue' : 'default'">
              {{ record.memberRole === 'owner' ? '创建者' : '成员' }}
            </a-tag>
          </template>
        </template>
      </a-table>
      <a-empty v-if="members.length === 0" description="暂无成员" />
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
} from "@/api";

const loading = ref(false);
const myTeams = ref([]);
const showCreate = ref(false);
const creating = ref(false);
const createForm = ref({ teamName: "", description: "" });

const showJoin = ref(false);
const joining = ref(false);
const joinForm = ref({ inviteCode: "" });

const showMembers = ref(false);
const currentTeam = ref(null);
const members = ref([]);

const showReviewSettings = ref(false);
const reviewRequiredValue = ref(true);
const savingReview = ref(false);

const showInvites = ref(false);
const invites = ref([]);
const creatingInvite = ref(false);
const inviteForm = ref({ maxUses: 0, expireHours: 72, allowedEmail: "", allowedEmailDomain: "" });

// 团队 OWNER/ADMIN 可改审批开关；普通成员只读（后端仍会二次校验兜底）
const canEditReview = computed(() =>
  ["owner", "admin"].includes(String(currentTeam.value?.myRole || "").toLowerCase())
);

const columns = [
  { title: "团队", key: "name" },
  { title: "我的角色", key: "myRole", width: 100 },
  { title: "成员数", key: "memberCount", width: 90 },
  { title: "操作", key: "action", width: 220 },
];
const memberColumns = [
  { title: "用户 ID", dataIndex: "userId", key: "userId" },
  { title: "角色", key: "memberRole", width: 100 },
  { title: "状态", dataIndex: "status", key: "status", width: 100 },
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

async function openMembers(team) {
  currentTeam.value = team;
  showMembers.value = true;
  try {
    const resp = await getTeamMembers(team.id);
    members.value = resp.data?.data || [];
  } catch (e) {
    message.error("加载成员失败");
    members.value = [];
  }
}

async function openReviewSettings(team) {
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

async function openInvites(team) {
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
.page-header { display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 16px; }
.page-header h2 { margin: 0 0 4px 0; font-size: 20px; }
.page-desc { color: #999; font-size: 13px; }
.header-actions { display: flex; gap: 8px; }
.invite-create { display: flex; align-items: center; flex-wrap: wrap; gap: 4px; }
.invite-create-title { font-weight: 500; margin-right: 8px; }
.invite-hint { color: #999; font-size: 12px; }
.invite-code { font-family: monospace; font-size: 14px; letter-spacing: 1px; }
</style>

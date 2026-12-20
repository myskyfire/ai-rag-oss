<template>
  <div class="members-page">
    <PageBackButton :fallback="`/kb/${kbId}/detail`" />
    <!-- 面包屑 -->
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>
        <router-link :to="`/kb/${kbId}/detail`">{{ kbName || '知识库' }}</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>成员管理</a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 成员列表 -->
    <a-card title="成员列表" :bordered="false" style="margin-bottom: 16px">
      <a-table
        :columns="columns"
        :data-source="members"
        :loading="loading"
        :pagination="false"
        row-key="userId"
        size="middle"
      >
        <template #role="{ text }">
          <a-tag :color="roleColorMap[text]">
            {{ roleLabelMap[text] || text }}
          </a-tag>
        </template>
        <template #action="{ record }">
          <a-popconfirm
            title="确定移除该成员？"
            ok-text="确定"
            cancel-text="取消"
            @confirm="handleRemove(record.userId)"
            :disabled="!canManage"
          >
            <a-button type="link" danger size="small" :disabled="!canManage || record.memberRole === 'owner'">
              移除
            </a-button>
          </a-popconfirm>
        </template>
      </a-table>
      <a-empty v-if="!loading && members.length === 0" description="暂无成员" style="margin: 32px 0" />
    </a-card>

    <!-- 添加成员 -->
    <a-card v-if="canManage" title="添加成员" :bordered="false">
      <a-form :model="addForm" layout="inline" @finish="handleAdd">
        <a-form-item label="用户 ID" name="userId" :rules="[{ required: true, message: '请输入用户ID' }]">
          <a-input-number v-model:value="addForm.userId" placeholder="输入用户ID" style="width: 200px" :min="1" />
        </a-form-item>
        <a-form-item label="角色" name="memberRole">
          <a-select v-model:value="addForm.memberRole" style="width: 140px">
            <a-select-option value="admin">管理员</a-select-option>
            <a-select-option value="member">成员</a-select-option>
            <a-select-option value="readonly">只读</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item>
          <a-button type="primary" html-type="submit" :loading="addLoading">添加</a-button>
        </a-form-item>
      </a-form>
    </a-card>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from "vue";
import { useRoute } from "vue-router";
import { message } from "ant-design-vue";
import { getKbMembers, addKbMember, removeKbMember, getKbDetail } from "@/api";
import PageBackButton from "@/components/PageBackButton.vue";

const route = useRoute();
const kbId = route.params.kbId;

const kbName = ref("");
const loading = ref(false);
const addLoading = ref(false);
const members = ref([]);
const canManage = ref(false);
const addForm = reactive({ userId: null, memberRole: "member" });

const roleLabelMap = {
  owner: "拥有者",
  admin: "管理员",
  member: "成员",
  readonly: "只读",
};
const roleColorMap = {
  owner: "gold",
  admin: "blue",
  member: "green",
  readonly: "default",
};

const columns = [
  { title: "成员", dataIndex: "displayName", key: "displayName", width: 200,
    customRender: ({ record }) => record.displayName || record.userName || `用户 #${record.userId}` },
  { title: "登录名", dataIndex: "userName", key: "userName", width: 160 },
  { title: "用户 ID", dataIndex: "userId", key: "userId", width: 160 },
  { title: "角色", dataIndex: "memberRole", key: "memberRole", slots: { customRender: "role" }, width: 120 },
  { title: "操作", key: "action", slots: { customRender: "action" }, width: 100 },
];

async function loadMembers() {
  loading.value = true;
  try {
    const res = await getKbMembers(kbId);
    if (res.data.code === "200") {
      members.value = res.data.data || [];
    }
  } catch {
    message.error("加载成员列表失败");
  } finally {
    loading.value = false;
  }
}

async function loadKbInfo() {
  try {
    const res = await getKbDetail(kbId);
    if (res.data.code === "200") {
      kbName.value = res.data.data?.kbName || "";
      // 判断当前用户是否为管理员/拥有者（TODO: 需要后端传当前用户角色）
      canManage.value = true; // 暂时放行，后续结合 currentUser 判断
    }
  } catch { /* ignore */ }
}

async function handleAdd() {
  if (!addForm.userId) return;
  addLoading.value = true;
  try {
    const res = await addKbMember(kbId, {
      userId: addForm.userId,
      memberRole: addForm.memberRole,
    });
    if (res.data.code === "200") {
      message.success("成员添加成功");
      addForm.userId = null;
      addForm.memberRole = "member";
      await loadMembers();
    } else {
      message.error(res.data.message || "添加失败");
    }
  } catch {
    message.error("添加成员失败");
  } finally {
    addLoading.value = false;
  }
}

async function handleRemove(userId) {
  try {
    const res = await removeKbMember(kbId, userId);
    if (res.data.code === "200") {
      message.success("成员已移除");
      await loadMembers();
    } else {
      message.error(res.data.message || "移除失败");
    }
  } catch {
    message.error("移除成员失败");
  }
}

onMounted(() => {
  loadKbInfo();
  loadMembers();
});
</script>

<style lang="less" scoped>
.members-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}
</style>

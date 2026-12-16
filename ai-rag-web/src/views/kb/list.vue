<template>
  <div class="kb-list-page">
    <!-- 面包屑 -->
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <a @click="navigateTo(null)">知识库管理</a>
      </a-breadcrumb-item>
      <a-breadcrumb-item v-for="crumb in breadcrumbs" :key="crumb.id">
        <a @click="navigateTo(crumb.id)">{{ crumb.name }}</a>
      </a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 头部操作栏 -->
    <div class="page-header">
      <h2>{{ breadcrumbs.length ? breadcrumbs[breadcrumbs.length - 1].name : '知识库管理' }}</h2>
      <div class="header-actions">
        <a-input-search
          v-model:value="searchKeyword"
          placeholder="搜索知识库名称"
          style="width: 260px"
          @search="onSearch"
          allow-clear
        />
        <a-button @click="showFolderModal">
          <template #icon><folder-outlined /></template>
          新建文件夹
        </a-button>
        <a-button type="primary" @click="showCreateModal">
          + 新建知识库
        </a-button>
      </div>
    </div>

    <!-- 数据表格 -->
    <a-table
      :columns="columns"
      :data-source="list"
      :loading="loading"
      :pagination="pagination"
      row-key="id"
      @change="onTableChange"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'kbName'">
          <template v-if="record.kbType === 'folder'">
            <folder-outlined style="margin-right: 4px; color: #faad14" />
            <a @click="navigateTo(record.id)">{{ record.kbName }}</a>
            <a-tag style="margin-left: 8px" color="orange">文件夹</a-tag>
          </template>
          <template v-else>
            <a @click="goItems(record.id)">{{ record.kbName }}</a>
          </template>
        </template>
        <template v-if="column.key === 'kbType' && record.kbType !== 'folder'">
          <a-tag>{{ typeMap[record.kbType] || record.kbType }}</a-tag>
        </template>
        <template v-if="column.key === 'status'">
          <a-tag :color="statusMap[record.status]?.color">
            {{ statusMap[record.status]?.label || record.status }}
          </a-tag>
        </template>
        <template v-if="column.key === 'sensitivityLevel'">
          <a-tag v-if="record.sensitivityLevel === 'sensitive'" color="orange">敏感</a-tag>
          <a-tag v-else-if="record.sensitivityLevel === 'restricted'" color="red">受限</a-tag>
          <span v-else style="color: #999">普通</span>
        </template>
        <template v-if="column.key === 'updatedAt'">
          {{ formatTime(record.updatedAt) }}
        </template>
        <template v-if="column.key === 'action'">
          <a-space v-if="record.kbType !== 'folder'">
            <a @click="goDetail(record.id)">配置</a>
            <a @click="showEditModal(record)">编辑</a>
            <a @click="goItems(record.id)">文档</a>
            <a @click="goSearch(record.id)">检索</a>
            <a @click="goGraph(record.id)">图谱</a>
            <a @click="goGraphQuery(record.id)">图谱分析</a>
            <a-popconfirm
              title="确定删除该知识库？"
              ok-text="确定"
              cancel-text="取消"
              @confirm="handleDelete(record.id)"
            >
              <a style="color: #ff4d4f">删除</a>
            </a-popconfirm>
          </a-space>
          <a-space v-else>
            <a @click="navigateTo(record.id)">打开</a>
            <a-popconfirm
              title="确定删除该文件夹？子文件夹和知识库不会自动删除"
              ok-text="确定"
              cancel-text="取消"
              @confirm="handleDelete(record.id)"
            >
              <a style="color: #ff4d4f">删除</a>
            </a-popconfirm>
          </a-space>
        </template>
      </template>
    </a-table>

    <!-- 新建/编辑知识库弹窗 -->
    <a-modal
      v-model:visible="modalVisible"
      :title="editingRecord ? '编辑知识库' : '新建知识库'"
      @ok="handleSubmit"
      @cancel="modalVisible = false"
      :confirm-loading="submitLoading"
    >
      <a-form
        ref="formRef"
        :model="formState"
        :rules="formRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
      >
        <a-form-item v-if="!editingRecord" label="知识库编码" name="kbCode">
          <a-input v-model:value="formState.kbCode" placeholder="请输入编码（全局唯一，创建后不可修改）" />
        </a-form-item>
        <a-form-item label="知识库名称" name="kbName">
          <a-input v-model:value="formState.kbName" placeholder="请输入名称" />
        </a-form-item>
        <a-form-item label="知识库类型" name="kbType">
          <a-select v-model:value="formState.kbType" placeholder="请选择类型" @change="onKbTypeChange">
            <a-select-option value="team">团队知识库</a-select-option>
            <a-select-option value="personal">个人知识库</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="formState.kbType === 'team'" label="所属团队" name="teamId">
          <a-select
            v-model:value="formState.teamId"
            placeholder="请选择你所在的团队"
            :loading="teamsLoading"
            show-search
            :filter-option="(i, o) => o.label.toLowerCase().includes(i.toLowerCase())"
          >
            <a-select-option v-for="t in myTeams" :key="t.id" :value="t.id" :label="t.teamName">
              {{ t.teamName }}（{{ t.memberCount }} 人）
            </a-select-option>
          </a-select>
          <div v-if="myTeams.length === 0" style="color:#fa8c16;font-size:12px;margin-top:2px">
            你还没有加入任何团队，请先在「团队管理」中创建或加入团队，再建团队知识库。
          </div>
        </a-form-item>
        <a-form-item label="知识库可见等级" name="sensitivityLevel">
          <a-select v-model:value="formState.sensitivityLevel" placeholder="请选择可见等级">
            <a-select-option value="normal">普通</a-select-option>
            <a-select-option value="sensitive">敏感</a-select-option>
            <a-select-option value="restricted">受限</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="描述" name="description">
          <a-textarea
            v-model:value="formState.description"
            placeholder="请输入描述"
            :rows="3"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 新建文件夹弹窗 -->
    <a-modal
      v-model:visible="folderModalVisible"
      title="新建文件夹"
      @ok="handleFolderSubmit"
      @cancel="folderModalVisible = false"
      :confirm-loading="folderSubmitLoading"
    >
      <a-form
        ref="folderFormRef"
        :model="folderFormState"
        :rules="folderFormRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 16 }"
      >
        <a-form-item label="文件夹名称" name="name">
          <a-input v-model:value="folderFormState.name" placeholder="请输入文件夹名称" />
        </a-form-item>
        <a-form-item label="文件夹编码" name="kbCode">
          <a-input v-model:value="folderFormState.kbCode" placeholder="请输入编码，全局唯一" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from "vue";
import { useRouter, useRoute } from "vue-router";
import { message } from "ant-design-vue";
import { FolderOutlined } from "@ant-design/icons-vue";
import { getKbList, createKb, updateKb, deleteKb, createKbFolder, getKbPaths, getMyTeams } from "@/api";

const router = useRouter();
const route = useRoute();

// 状态映射
const statusMap = {
  active: { color: "green", label: "生效中" },
  draft: { color: "blue", label: "草稿" },
  archived: { color: "default", label: "已归档" },
  deleted: { color: "red", label: "已删除" },
};

const typeMap = {
  team: "团队",
  personal: "个人",
};

// 当前父目录 ID，从路由 query 读取，0 或 undefined 表示根目录
const currentParentId = ref(null);

// 面包屑
const breadcrumbs = ref([]);

// 表格列定义
const columns = [
  { title: "名称", dataIndex: "kbName", key: "kbName" },
  { title: "编码", dataIndex: "kbCode", key: "kbCode", width: 150 },
  { title: "类型", key: "kbType", width: 100 },
  { title: "可见等级", key: "sensitivityLevel", width: 100 },
  { title: "状态", key: "status", width: 100 },
  { title: "更新时间", dataIndex: "updatedAt", key: "updatedAt", width: 180 },
  { title: "操作", key: "action", width: 260, fixed: "right" },
];

// 列表数据
const list = ref([]);
const loading = ref(false);

function formatTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}
const searchKeyword = ref("");

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

// 弹窗相关
const modalVisible = ref(false);
const submitLoading = ref(false);
const editingRecord = ref(null);
const formRef = ref(null);

const formState = reactive({
  kbCode: "",
  kbName: "",
  kbType: "team",
  teamId: undefined,
  parentId: null,
  sensitivityLevel: "normal",
  description: "",
});

// 我所在的团队（团队知识库创建时绑定）
const myTeams = ref([]);
const teamsLoading = ref(false);

async function loadMyTeams() {
  teamsLoading.value = true;
  try {
    const resp = await getMyTeams();
    myTeams.value = resp.data?.data || [];
  } catch (e) {
    myTeams.value = [];
  } finally {
    teamsLoading.value = false;
  }
}

function onKbTypeChange() {
  if (formState.kbType === "team" && myTeams.value.length === 0) {
    loadMyTeams();
  }
  if (formState.kbType === "personal") {
    formState.teamId = undefined;
  }
}

const formRules = {
  kbCode: [{ required: true, message: "请输入知识库编码" }],
  kbName: [{ required: true, message: "请输入知识库名称" }],
  kbType: [{ required: true, message: "请选择知识库类型" }],
  teamId: [{
    validator: async (_rule, value) => {
      if (formState.kbType === "team" && !value) {
        throw new Error("团队知识库必须选择所属团队");
      }
    },
    trigger: "change",
  }],
};

// 编辑时 kbCode 不可改，去掉必填校验
function showEditModal(record) {
  editingRecord.value = record;
  Object.assign(formState, {
    kbCode: "",
    kbName: record.kbName,
    kbType: record.kbType === "project" ? "team" : (record.kbType || "team"),
    teamId: record.teamId || undefined,
    parentId: null,
    sensitivityLevel: record.sensitivityLevel || "normal",
    description: record.description || "",
  });
  if (formState.kbType === "team") loadMyTeams();
  // 编辑时不校验 kbCode
  formRules.kbCode = [];
  modalVisible.value = true;
}

// 加载列表
async function fetchList() {
  loading.value = true;
  try {
    const params = {
      keyword: searchKeyword.value,
      pageNo: pagination.current,
      pageSize: pagination.pageSize,
    };
    // parentId 为 null/undefined 时后端默认查根目录，为 "0" 也查根目录
    if (currentParentId.value) {
      params.parentId = currentParentId.value;
    }
    const res = await getKbList(params);
    if (res && res.data.code === "200") {
      list.value = res.data.data?.list || [];
      pagination.total = Number(res.data.data?.total) || 0;
    }
  } catch {
    // 后端未就绪时静默处理
  } finally {
    loading.value = false;
  }
}

// 加载面包屑路径
async function loadBreadcrumbs(parentId) {
  if (!parentId) {
    breadcrumbs.value = [];
    return;
  }
  try {
    const res = await getKbPaths(parentId);
    if (res && res.data.code === "200" && res.data.data) {
      breadcrumbs.value = (res.data.data || []).map(n => ({ id: n.id, name: n.kbName }));
    }
  } catch {
    breadcrumbs.value = [];
  }
}

// 导航到指定文件夹
function navigateTo(id) {
  currentParentId.value = id || null;
  pagination.current = 1;
  searchKeyword.value = "";
  // 同步更新路由 query，方便外部页面（如 item/list.vue）通过 query 恢复位置
  if (id) {
    router.replace({ query: { parentId: id } });
  } else {
    router.replace({ query: {} });
  }
  loadBreadcrumbs(id);
  fetchList();
}

// 搜索
function onSearch() {
  pagination.current = 1;
  fetchList();
}

// 表格分页变化
function onTableChange(pag) {
  pagination.current = pag.current;
  pagination.pageSize = pag.pageSize;
  fetchList();
}

// 新建
function showCreateModal() {
  editingRecord.value = null;
  Object.assign(formState, {
    kbCode: "",
    kbName: "",
    kbType: "team",
    teamId: undefined,
    parentId: currentParentId.value || null,
    sensitivityLevel: "normal",
    description: "",
  });
  formRules.kbCode = [{ required: true, message: "请输入知识库编码" }];
  loadMyTeams();
  modalVisible.value = true;
}

// 提交表单
async function handleSubmit() {
  try {
    await formRef.value.validate();
  } catch {
    return;
  }
  submitLoading.value = true;
  try {
    const data = { ...formState };
    // parentId 为 null 表示根目录，不传
    if (!data.parentId) {
      delete data.parentId;
    }
    // 个人知识库不绑定团队；团队知识库必须带 teamId
    if (data.kbType === "personal") {
      delete data.teamId;
    } else if (!data.teamId) {
      message.error("请选择所属团队");
      return;
    }
    if (editingRecord.value) {
      await updateKb(editingRecord.value.id, data);
      message.success("更新成功");
    } else {
      await createKb(data);
      message.success("创建成功");
    }
    modalVisible.value = false;
    fetchList();
  } catch {
    message.error("操作失败，请检查后端服务是否正常");
  } finally {
    submitLoading.value = false;
  }
}

// 删除
async function handleDelete(kbId) {
  try {
    await deleteKb(kbId);
    message.success("删除成功");
    fetchList();
  } catch {
    message.error("删除失败，请检查后端服务是否正常");
  }
}

// 页面跳转
function goDetail(kbId) {
  router.push(`/kb/${kbId}/detail`);
}
function goItems(kbId) {
  router.push(`/kb/${kbId}/items`);
}
function goSearch(kbId) {
  router.push(`/kb/${kbId}/search`);
}
function goGraph(kbId) {
  router.push(`/kb/${kbId}/graph`);
}
function goGraphQuery(kbId) {
  router.push(`/kb/${kbId}/graph-query`);
}

// 文件夹弹窗
const folderModalVisible = ref(false);
const folderSubmitLoading = ref(false);
const folderFormRef = ref(null);

const folderFormState = reactive({
  kbCode: "",
  name: "",
  parentId: null,
});

const folderFormRules = {
  kbCode: [{ required: true, message: "请输入文件夹编码" }],
  name: [{ required: true, message: "请输入文件夹名称" }],
};

function showFolderModal() {
  Object.assign(folderFormState, {
    kbCode: "",
    name: "",
    parentId: currentParentId.value || null,
  });
  folderModalVisible.value = true;
}

async function handleFolderSubmit() {
  try {
    await folderFormRef.value.validate();
  } catch {
    return;
  }
  folderSubmitLoading.value = true;
  try {
    const data = {
      kbCode: folderFormState.kbCode.trim(),
      name: folderFormState.name,
      parentId: folderFormState.parentId ? String(folderFormState.parentId) : "0",
    };
    await createKbFolder(data);
    message.success("文件夹创建成功");
    folderModalVisible.value = false;
    fetchList();
  } catch {
    message.error("创建文件夹失败");
  } finally {
    folderSubmitLoading.value = false;
  }
}

onMounted(() => {
  // 从路由 query 恢复导航位置（Snowflake ID 不能转 Number，直接当字符串用）
  const parentId = route.query.parentId;
  if (parentId) {
    currentParentId.value = String(parentId);
    loadBreadcrumbs(currentParentId.value);
  }
  fetchList();
});
</script>

<style lang="less" scoped>
.kb-list-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;

  h2 {
    margin: 0;
    font-size: 20px;
  }

  .header-actions {
    display: flex;
    gap: 12px;
  }
}
</style>

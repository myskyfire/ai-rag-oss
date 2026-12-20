<template>
  <div class="kb-card-page">
    <!-- 目录路径条：业务页自带面包屑被布局层隐藏，这里自建，逐级可点回退 -->
    <div class="path-bar">
      <a @click="navigateTo(null)">知识库</a>
      <template v-for="crumb in breadcrumbs" :key="crumb.id">
        <span class="sep">/</span>
        <a @click="navigateTo(crumb.id)">{{ crumb.name }}</a>
      </template>
      <span v-if="breadcrumbs.length" class="sep">/</span>
      <span v-if="breadcrumbs.length" class="current">{{ breadcrumbs[breadcrumbs.length - 1].name }}</span>
    </div>

    <!-- 操作栏 -->
    <div class="page-header">
      <a-input-search
        v-model:value="searchKeyword"
        placeholder="搜索当前目录下的知识库"
        style="width: 280px"
        @search="onSearch"
      />
      <div class="header-actions">
        <a-button @click="showFolderModal">
          <template #icon><FolderOutlined /></template>
          新建文件夹
        </a-button>
        <a-button type="primary" @click="showCreateModal">+ 新建知识库</a-button>
      </div>
    </div>

    <a-spin :spinning="loading">
      <!-- 文件夹分组 -->
      <template v-if="folderCards.length">
        <div class="group-title">
          <span>文件夹</span>
          <span class="group-count">{{ folderCards.length }}</span>
        </div>
        <div class="card-grid">
          <article
            v-for="record in folderCards"
            :key="record.id"
            class="kb-card folder-card"
            @click="navigateTo(record.id)"
          >
            <div class="card-top">
              <div class="card-icon folder">
                <FolderOutlined />
              </div>
              <div class="card-title-wrap">
                <div class="card-title" :title="record.kbName">{{ record.kbName }}</div>
                <div class="card-sub">文件夹 · {{ record.kbCode }}</div>
              </div>
            </div>
            <div class="card-body">
              <div class="count-line">
                <span class="num">{{ record.childrenCount || 0 }}</span> 个子项
                <span class="dot">·</span>
                <span class="num">{{ record.itemCount || 0 }}</span> 篇文档
              </div>
            </div>
            <div class="card-foot" @click.stop>
              <a @click="navigateTo(record.id)">打开</a>
              <a-popconfirm
                title="确定删除该文件夹？子文件夹和知识库不会自动删除"
                ok-text="确定"
                cancel-text="取消"
                @confirm="handleDelete(record.id)"
              >
                <a class="danger-link">删除</a>
              </a-popconfirm>
              <span class="foot-time">{{ formatTime(record.updatedAt) }}</span>
            </div>
          </article>
        </div>
      </template>

      <!-- 知识库分组 -->
      <template v-if="kbCards.length">
        <div class="group-title">
          <span>知识库</span>
          <span class="group-count">{{ kbCards.length }}</span>
        </div>
        <div class="card-grid">
          <article
            v-for="record in kbCards"
            :key="record.id"
            class="kb-card"
            @click="goItems(record.id)"
          >
            <div class="card-top">
              <div class="card-icon kb">{{ firstChar(record.kbName) }}</div>
              <div class="card-title-wrap">
                <div class="card-title" :title="record.kbName">{{ record.kbName }}</div>
                <div class="card-sub">{{ record.kbCode }}</div>
              </div>
              <a-tag class="status-tag" :color="statusMap[record.status]?.color">
                {{ statusMap[record.status]?.label || record.status }}
              </a-tag>
            </div>
            <div class="card-body">
              <div class="tag-row">
                <a-tag class="type-tag">{{ typeMap[record.kbType] || record.kbType }}</a-tag>
                <a-tag v-if="record.sensitivityLevel === 'sensitive'" color="orange">敏感</a-tag>
                <a-tag v-else-if="record.sensitivityLevel === 'restricted'" color="red">受限</a-tag>
              </div>
              <div class="count-line">
                <span class="num">{{ record.itemCount ?? 0 }}</span> 篇文档
                <span v-if="record.faqCount" class="dot">·</span>
                <span v-if="record.faqCount"><span class="num">{{ record.faqCount }}</span> 条 FAQ</span>
              </div>
            </div>
            <div class="card-foot" @click.stop>
              <a @click="goItems(record.id)">文档</a>
              <a @click="goDetail(record.id)">配置</a>
              <a-dropdown trigger="['click']">
                <a class="more-btn">更多<DownOutlined /></a>
                <template #overlay>
                  <a-menu @click="(e) => onMoreClick(e, record)">
                    <a-menu-item key="edit">编辑信息</a-menu-item>
                    <a-menu-divider />
                    <a-menu-item key="search">检索测试</a-menu-item>
                    <a-menu-item key="graph">图谱可视化</a-menu-item>
                    <a-menu-item key="graphQuery">图谱分析</a-menu-item>
                    <a-menu-divider />
                    <a-menu-item key="delete" class="danger-item">删除知识库</a-menu-item>
                  </a-menu>
                </template>
              </a-dropdown>
              <span class="foot-time">{{ formatTime(record.updatedAt) }}</span>
            </div>
          </article>
        </div>
      </template>

      <!-- 空状态 -->
      <div v-if="!loading && !folderCards.length && !kbCards.length" class="empty-state">
        <FolderOutlined class="empty-icon" />
        <div class="empty-title">这个目录还是空的</div>
        <div class="empty-desc">可以新建文件夹或知识库来组织内容</div>
      </div>
    </a-spin>

    <!-- 分页 -->
    <div v-if="pagination.total > pagination.pageSize" class="pager">
      <a-pagination
        v-model:current="pagination.current"
        v-model:page-size="pagination.pageSize"
        :total="pagination.total"
        :show-size-changer="true"
        :show-total="(t) => `共 ${t} 项`"
        @change="onPageChange"
      />
    </div>

    <!-- 新建/编辑知识库弹窗 -->
    <a-modal
      v-model:visible="modalVisible"
      :title="editingRecord ? '编辑知识库' : '新建知识库'"
      @ok="handleSubmit"
      @cancel="modalVisible = false"
      :confirm-loading="submitLoading"
    >
      <!-- 建库入口按"当前工作空间 owner 是不是我"区分 -->
      <a-alert
        v-if="!editingRecord"
        :type="iOwnWorkspace ? 'info' : 'warning'"
        show-icon
        style="margin-bottom: 16px"
        :message="`当前在「${workspaceLabel}」`"
        :description="iOwnWorkspace
          ? '这个空间属于你，可以创建个人知识库（仅自己可见）或团队知识库（成员共享）。'
          : '你不是这个空间的所有者，在这里只能创建团队知识库，创建后会归到当前空间。需要个人知识库时，请先切换到你自己的个人空间。'"
      />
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
        <!-- 仅本人拥有的空间可选类型；别人的空间锁定为团队库 -->
        <a-form-item v-if="!editingRecord && iOwnWorkspace" label="知识库类型" name="kbType">
          <a-select v-model:value="formState.kbType" placeholder="请选择类型" @change="onKbTypeChange">
            <a-select-option value="personal">个人知识库（仅自己可见，归个人空间）</a-select-option>
            <a-select-option value="team">团队知识库（归属我拥有的团队，成员按角色共享）</a-select-option>
          </a-select>
        </a-form-item>
        <!-- 本人空间 + 团队库：团队下拉只列我 owner 的团队；别人的空间不需要选（后端强制归当前团队） -->
        <a-form-item
          v-if="!editingRecord && iOwnWorkspace && formState.kbType === 'team'"
          label="归属团队"
          name="teamId"
        >
          <a-select
            v-model:value="formState.teamId"
            placeholder="请选择你拥有的团队"
            :loading="teamsLoading"
            show-search
            :filter-option="(i, o) => o.label.toLowerCase().includes(i.toLowerCase())"
          >
            <a-select-option v-for="t in ownedTeams" :key="t.id" :value="t.id" :label="t.teamName">
              {{ t.teamName }}
            </a-select-option>
            <template #notFoundContent>
              <div style="padding:8px;color:#999;font-size:12px">
                没有可选的协作团队。个人空间不能作为团队库归属，如需团队协作请先到「团队」页创建一个团队。
              </div>
            </template>
          </a-select>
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
import { ref, reactive, computed, onMounted } from "vue";
import { useRouter, useRoute } from "vue-router";
import { message, Modal } from "ant-design-vue";
import { FolderOutlined, DownOutlined } from "@ant-design/icons-vue";
import { getKbList, createKb, updateKb, deleteKb, createKbFolder, getKbPaths, getUserInfo, getMyTeams } from "@/api";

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

// 列表数据
const list = ref([]);
const loading = ref(false);

// 卡片分组：文件夹在前，知识库在后
const folderCards = computed(() => list.value.filter((r) => r.kbType === "folder"));
const kbCards = computed(() => list.value.filter((r) => r.kbType !== "folder"));

function firstChar(name) {
  return name ? name.charAt(0) : "库";
}

function formatTime(iso) {
  if (!iso) return "-";
  const d = new Date(iso);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
const searchKeyword = ref("");

const pagination = reactive({
  current: 1,
  pageSize: 12,
  total: 0,
});

// 弹窗相关
const modalVisible = ref(false);
const submitLoading = ref(false);
const editingRecord = ref(null);
const formRef = ref(null);

const formState = reactive({
  kbCode: "",
  kbName: "",
  kbType: "team",   // 仅本人空间可选；别人的空间忽略此值
  teamId: undefined,
  parentId: null,
  sensitivityLevel: "normal",
  description: "",
});

// 当前登录用户 + 我加入的团队（TeamVO 带 ownerId / myRole / teamCode）
const currentWorkspace = ref(null); // 当前登录用户（含 teamId / userId / ...）
const myTeams = ref([]);
const teamsLoading = ref(false);

const currentWorkspaceTeam = computed(() =>
  (myTeams.value || []).find((x) => String(x.id) === String(currentWorkspace.value?.teamId))
);

// 当前工作空间 owner 是不是我——决定建库入口形态
const iOwnWorkspace = computed(() => {
  const uid = currentWorkspace.value?.userId;
  const t = currentWorkspaceTeam.value;
  if (t?.myRole === "owner" || t?.myRole === "OWNER") return true;
  return uid != null && t?.ownerId != null && String(t.ownerId) === String(uid);
});

// 是否个人空间（注册时自动生成，teamCode 以 personal- 开头）：仅自己可见、不可拉人，不能当协作团队用
function isPersonalTeam(t) {
  return !!t && String(t.teamCode || "").startsWith("personal-");
}

// 团队库归属下拉：只列我 owner 的【真实协作团队】。
// 排除两类：① 我只是成员的团队（非 owner）；② 注册时自动生成的个人空间——个人空间不是团队，
// 要团队协作得单独建团队，所以不在这里出现（与 team/list.vue、workbench.vue 口径一致）。
const ownedTeams = computed(() =>
  (myTeams.value || []).filter((t) => {
    if (isPersonalTeam(t)) return false;
    const uid = currentWorkspace.value?.userId;
    return (t.myRole === "owner" || t.myRole === "OWNER")
      || (uid != null && t.ownerId != null && String(t.ownerId) === String(uid));
  })
);

const workspaceLabel = computed(() => {
  const t = currentWorkspaceTeam.value;
  if (t?.teamName) return t.teamName;
  return currentWorkspace.value?.displayName
    ? `${currentWorkspace.value.displayName}的个人空间`
    : "当前工作空间（加载中…）";
});

function onKbTypeChange() {
  if (formState.kbType === "team" && !formState.teamId) {
    // 默认选中当前空间，但仅当它是真实协作团队（个人空间不能作为团队库归属）
    const t = currentWorkspaceTeam.value;
    if (t && !isPersonalTeam(t) && ownedTeams.value.some((x) => String(x.id) === String(t.id))) {
      formState.teamId = t.id;
    }
  }
  if (formState.kbType === "personal") {
    formState.teamId = undefined;
  }
}

async function loadWorkspace() {
  teamsLoading.value = true;
  try {
    const [userResp, teamsResp] = await Promise.all([getUserInfo(), getMyTeams()]);
    currentWorkspace.value = userResp.data?.data || null;
    myTeams.value = teamsResp.data?.data || [];
  } catch {
    currentWorkspace.value = null;
    myTeams.value = [];
  } finally {
    teamsLoading.value = false;
  }
}

const formRules = {
  kbCode: [{ required: true, message: "请输入知识库编码" }],
  kbName: [{ required: true, message: "请输入知识库名称" }],
  teamId: [{
    validator: async (_rule, value) => {
      if (iOwnWorkspace.value && formState.kbType === "team" && !value) {
        throw new Error("请选择归属团队");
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
    kbType: undefined, // 编辑不展示类型选择，避免 teamId 校验误触发
    teamId: undefined,
    parentId: null,
    sensitivityLevel: record.sensitivityLevel || "normal",
    description: record.description || "",
  });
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

// 分页变化
function onPageChange(page, pageSize) {
  pagination.current = page;
  if (pageSize) pagination.pageSize = pageSize;
  fetchList();
}

// 新建
async function showCreateModal() {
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
  modalVisible.value = true;
  await loadWorkspace();
  // 本人空间默认把归属设为当前空间，减少一次选择；但个人空间不能当团队库归属，跳过
  if (iOwnWorkspace.value && formState.kbType === "team") {
    const t = currentWorkspaceTeam.value;
    if (t && !isPersonalTeam(t) && ownedTeams.value.some((x) => String(x.id) === String(t.id))) {
      formState.teamId = t.id;
    }
  }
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
    if (editingRecord.value) {
      // 编辑只改元信息：归属不可变，去掉建库专属字段
      delete data.kbType;
      delete data.teamId;
      await updateKb(editingRecord.value.id, data);
      message.success("更新成功");
    } else {
      // 别人的空间：不传归属，后端强制建团队库并归当前空间
      if (!iOwnWorkspace.value) {
        delete data.kbType;
        delete data.teamId;
      } else if (data.kbType === "personal") {
        // 个人库：不传 teamId，后端归个人空间
        delete data.teamId;
      }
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

// 「更多」下拉分发：低频操作收纳于此，删除保留二次确认
function onMoreClick({ key }, record) {
  const id = record.id;
  if (key === "edit") showEditModal(record);
  else if (key === "search") goSearch(id);
  else if (key === "graph") goGraph(id);
  else if (key === "graphQuery") goGraphQuery(id);
  else if (key === "delete") {
    Modal.confirm({
      title: "确定删除该知识库？",
      content: "删除后该知识库及其配置将不可用，请谨慎操作。",
      okText: "确定删除",
      cancelText: "取消",
      okButtonProps: { danger: true },
      onOk: () => handleDelete(id),
    });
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
.kb-card-page {
  padding: 4px 2px 24px;
}

.path-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #8a94a0;
  margin-bottom: 12px;
  a { color: #5b6b63; }
  a:hover { color: #2f6b52; }
  .sep { color: #d0d7de; }
  .current { color: #1d3028; font-weight: 500; }
}

.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-bottom: 18px;
  .header-actions { display: flex; gap: 10px; }
}

.group-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 500;
  color: #43534b;
  margin: 6px 2px 12px;
  .group-count {
    font-size: 11px;
    font-weight: 400;
    color: #9aa5af;
    background: #f2f5f3;
    border-radius: 10px;
    padding: 1px 8px;
  }
}

.card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(250px, 1fr));
  gap: 14px;
  margin-bottom: 22px;
}

.kb-card {
  background: #fff;
  border: 1px solid #e6ebef;
  border-radius: 10px;
  padding: 16px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  min-height: 158px;
  transition: border-color .15s, box-shadow .15s, transform .15s;
  &:hover {
    border-color: #2f6b52;
    box-shadow: 0 4px 14px rgba(47, 107, 82, .1);
    transform: translateY(-2px);
  }
}

.card-top {
  display: flex;
  align-items: center;
  gap: 11px;
}

.card-icon {
  width: 38px;
  height: 38px;
  flex: 0 0 38px;
  border-radius: 9px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
  font-weight: 500;
  &.folder { background: #fff5e6; color: #d48806; font-size: 18px; }
  &.kb { background: #e7f1eb; color: #2f6b52; }
}

.card-title-wrap { min-width: 0; flex: 1; }
.card-title {
  font-size: 14px;
  font-weight: 500;
  color: #1d3028;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.card-sub {
  font-size: 11px;
  color: #9aa5af;
  margin-top: 3px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.status-tag { margin: 0; flex: 0 0 auto; }

.card-body { margin-top: 14px; flex: 1; }
.tag-row { display: flex; gap: 6px; flex-wrap: wrap; min-height: 22px; }
.type-tag { margin: 0; color: #5b6b63; background: #f2f5f3; border-color: #e6ebef; }
.count-line { font-size: 12px; color: #7a8694; margin-top: 8px; }
.count-line .num { color: #2f6b52; font-weight: 500; }
.count-line .dot { margin: 0 6px; color: #c8d0d8; }

.folder-card .card-body { display: flex; align-items: center; }

.card-foot {
  display: flex;
  align-items: center;
  gap: 16px;
  border-top: 1px solid #f0f3f5;
  margin-top: 12px;
  padding-top: 10px;
  font-size: 12px;
  a { color: #5b6b63; }
  a:hover { color: #2f6b52; }
  .danger-link { color: #ff4d4f; }
  .danger-link:hover { color: #ff7875; }
  .foot-time { margin-left: auto; color: #aeb7c0; font-size: 11px; }
}

.more-btn {
  white-space: nowrap;
  .anticon { margin-left: 2px; font-size: 11px; }
}

.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 64px 0;
  color: #9aa5af;
  .empty-icon { font-size: 40px; color: #c8d6cd; margin-bottom: 12px; }
  .empty-title { font-size: 14px; color: #5b6b63; }
  .empty-desc { font-size: 12px; margin-top: 6px; }
}

.pager { display: flex; justify-content: center; margin-top: 8px; }
</style>

<style lang="less">
/* 下拉菜单渲染在 body，删除项需全局样式 */
.ant-dropdown-menu-item-danger-item,
.ant-dropdown-menu-item .danger-item,
.ant-dropdown-menu-item.danger-item {
  color: #ff4d4f !important;
}
</style>

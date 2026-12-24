<template>
  <a-card title="消息中心" :bordered="false">
    <template #extra>
      <a-space>
        <a-switch v-model:checked="unreadOnly" checked-children="仅未读" un-checked-children="全部" @change="reload" />
        <a-button size="small" @click="markAllRead">全部标为已读</a-button>
        <a-button size="small" @click="reload">刷新</a-button>
      </a-space>
    </template>

    <a-list :data-source="items" :loading="loading" item-layout="horizontal" pagination="false">
      <template #renderItem="{ item }">
        <a-list-item :class="{ 'unread': item.isRead === 0 }">
          <a-list-item-meta>
            <template #title>
              <span class="title-text" @click="openItem(item)">{{ item.title }}</span>
              <a-tag v-if="item.isRead === 0" color="red" style="margin-left: 8px">未读</a-tag>
            </template>
            <template #description>
              <div class="content-text">{{ item.content }}</div>
              <div class="meta-text">{{ formatTime(item.createdAt) }} · {{ typeLabel(item.type) }}</div>
            </template>
          </a-list-item-meta>
          <template #actions>
            <a v-if="item.isRead === 0" @click="markRead(item)">标为已读</a>
          </template>
        </a-list-item>
      </template>
      <template #empty>
        <a-empty description="暂无通知" />
      </template>
    </a-list>

    <div style="display: flex; justify-content: flex-end; margin-top: 16px" v-if="total > pageSize">
      <a-pagination
        v-model:current="pageNo"
        :page-size="pageSize"
        :total="total"
        show-size-changer
        @change="load"
      />
    </div>
  </a-card>
</template>

<script setup>
import { ref, onMounted } from "vue";
import { useRouter } from "vue-router";
import { message } from "ant-design-vue";
import API from "@/api/request/platform";

const router = useRouter();
const items = ref([]);
const loading = ref(false);
const unreadOnly = ref(false);
const pageNo = ref(1);
const pageSize = ref(20);
const total = ref(0);

const TYPE_LABELS = {
  review_submitted: "待审批",
  review_approved: "审批通过",
  review_rejected: "审批驳回",
  review_delete_requested: "删除待审",
  knowledge_stale: "知识已过期",
  knowledge_aging: "知识待更新",
  knowledge_conflict: "内容冲突待核对",
  knowledge_incorrect: "知识错误待核对",
  knowledge_unsafe: "不安全内容待处理",
};

function typeLabel(type) {
  return TYPE_LABELS[type] || type || "通知";
}

function formatTime(value) {
  if (!value) return "";
  return String(value).replace("T", " ").slice(0, 19);
}

async function load() {
  loading.value = true;
  try {
    const resp = await API.get("/rag/notifications", {
      params: { unreadOnly: unreadOnly.value, pageNo: pageNo.value, pageSize: pageSize.value },
    });
    const data = resp.data;
    if (data && data.code === "200" && data.data) {
      items.value = data.data.records || data.data.list || [];
      total.value = data.data.total || 0;
    }
  } finally {
    loading.value = false;
  }
}

function reload() {
  pageNo.value = 1;
  load();
}

async function markRead(item) {
  try {
    await API.post(`/rag/notifications/${item.id}/read`);
    item.isRead = 1;
  } catch (e) {
    // 拦截器已提示
  }
}

async function markAllRead() {
  try {
    await API.post("/rag/notifications/read-all");
    message.success("已全部标为已读");
    load();
  } catch (e) {
    // ignore
  }
}

function openItem(item) {
  if (item.link) {
    router.push(item.link);
  }
  if (item.isRead === 0) {
    markRead(item);
  }
}

onMounted(load);
</script>

<style scoped>
.unread {
  background: #fff7e6;
}
.title-text {
  cursor: pointer;
  font-weight: 500;
}
.title-text:hover {
  color: #1677ff;
}
.content-text {
  color: #555;
  font-size: 13px;
}
.meta-text {
  color: #999;
  font-size: 12px;
  margin-top: 2px;
}
</style>

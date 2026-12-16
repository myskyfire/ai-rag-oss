<template>
  <div class="dashboard-page">
    <a-breadcrumb style="margin-bottom:16px">
      <a-breadcrumb-item>系统管理</a-breadcrumb-item>
      <a-breadcrumb-item>仪表盘</a-breadcrumb-item>
    </a-breadcrumb>

    <a-row :gutter="16">
      <a-col :span="6"><a-statistic title="知识库总数" :value="stats.kbCount" /></a-col>
      <a-col :span="6"><a-statistic title="文档总数" :value="stats.itemCount" /></a-col>
      <a-col :span="6"><a-statistic title="FAQ 总数" :value="stats.faqCount" /></a-col>
      <a-col :span="6"><a-statistic title="查询总数" :value="stats.queryCount" /></a-col>
    </a-row>

    <a-row :gutter="16" style="margin-top:16px">
      <a-col :span="12">
        <a-card title="Top 知识库（按文档数）" :bordered="false" size="small">
          <a-table :columns="kbCols" :data-source="stats.topKbs" :pagination="false" row-key="name" size="small" />
        </a-card>
      </a-col>
      <a-col :span="12">
        <a-card title="知识类型分布" :bordered="false" size="small">
          <a-table :columns="typeCols" :data-source="stats.typeDist" :pagination="false" row-key="type" size="small" />
        </a-card>
      </a-col>
    </a-row>

    <a-card title="快速操作" :bordered="false" style="margin-top:16px">
      <a-space>
        <a-button @click="goImport">📤 导入文档</a-button>
        <a-button @click="$router.push('/kb/list')">📚 知识库管理</a-button>
        <a-button @click="$router.push('/admin/apikeys')">🔑 API Key</a-button>
      </a-space>
    </a-card>
  </div>
</template>

<script setup>
import { ref, onMounted } from "vue";
import API from "@/api/request/platform";

const stats = ref({ kbCount: 0, itemCount: 0, faqCount: 0, queryCount: 0, topKbs: [], typeDist: [] });
const kbCols = [{ title:"知识库", dataIndex:"name" }, { title:"文档数", dataIndex:"count", width:80 }];
const typeCols = [{ title:"类型", dataIndex:"type" }, { title:"数量", dataIndex:"count", width:80 }];

function goImport() { window.location.href = "/kb/items?import=1"; }

onMounted(async () => {
  try {
    const res = await API.get("/rag/kbs", { params: { pageSize: 200 } });
    if (res.data.code === "200") {
      const kbs = res.data.data?.list || [];
      stats.value = {
        kbCount: kbs.length,
        itemCount: kbs.reduce((s, k) => s + (k.itemCount || 0), 0),
        faqCount: kbs.reduce((s, k) => s + (k.faqCount || 0), 0),
        queryCount: 0,
        topKbs: kbs.sort((a, b) => (b.itemCount || 0) - (a.itemCount || 0)).slice(0, 10)
          .map(k => ({ name: k.kbName, count: k.itemCount || 0 })),
        typeDist: [{ type: "文档", count: kbs.reduce((s, k) => s + (k.itemCount || 0), 0) },
                    { type: "FAQ", count: kbs.reduce((s, k) => s + (k.faqCount || 0), 0) }],
      };
    }
  } catch { /* ignore */ }
});
</script>

<style lang="less" scoped>
.dashboard-page { background:#fff; border-radius:4px; padding:24px; min-height:calc(100vh - 96px); }
</style>

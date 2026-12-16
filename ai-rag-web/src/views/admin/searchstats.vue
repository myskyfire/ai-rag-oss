<template>
  <div class="stats-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>系统管理</a-breadcrumb-item>
      <a-breadcrumb-item>搜索统计</a-breadcrumb-item>
    </a-breadcrumb>

    <a-row :gutter="16">
      <a-col :span="8">
        <a-statistic title="总搜索次数" :value="stats.totalSearches" />
      </a-col>
      <a-col :span="8">
        <a-statistic title="无结果搜索" :value="stats.zeroResultSearches" :value-style="{ color: '#ff4d4f' }" />
      </a-col>
      <a-col :span="8">
        <a-statistic title="命中率" :value="hitRate" suffix="%" :precision="1" />
      </a-col>
    </a-row>

    <a-card title="高频无结果搜索词 (需要补充知识)" :bordered="false" style="margin-top:16px">
      <a-table :columns="missColumns" :data-source="stats.missedQueries" :pagination="false" row-key="query" size="middle">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'count'">
            <a-tag color="red">{{ record.count }} 次</a-tag>
          </template>
          <template v-if="column.key === 'action'">
            <a-button size="small" @click="searchQuery(record.query)">🔍 搜一下</a-button>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!stats.missedQueries?.length" description="暂无无结果搜索记录" style="margin:24px 0" />
    </a-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from "vue";
import { useRouter } from "vue-router";
import API from "@/api/request/platform";

const router = useRouter();
const stats = ref({ totalSearches: 0, zeroResultSearches: 0, missedQueries: [] });

const hitRate = computed(() => {
  if (!stats.value.totalSearches) return 100;
  return ((1 - stats.value.zeroResultSearches / stats.value.totalSearches) * 100);
});

const missColumns = [
  { title: "搜索词", dataIndex: "query", key: "query" },
  { title: "次数", key: "count", width: 100 },
  { title: "操作", key: "action", width: 100 },
];

function searchQuery(q) { router.push(`/kb/1/search?q=${encodeURIComponent(q)}`); }

onMounted(async () => {
  try {
    const res = await API.get("/rag/system/search-stats");
    if (res.data.code === "200") stats.value = res.data.data;
  } catch { /* ignore */ }
});
</script>

<style lang="less" scoped>
.stats-page { background:#fff; border-radius:4px; padding:24px; min-height:calc(100vh - 96px); }
</style>

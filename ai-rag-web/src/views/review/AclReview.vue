<template>
  <div class="acl-review">
    <a-card :bordered="false" class="review-card">
      <div class="card-head">
        <div>
          <h3>授权定期复核</h3>
          <span class="sub-hint">生成授权清单与过期规则统计，供定期复核与回收决策参考（只生成清单，不自动回收）。</span>
        </div>
        <a-button @click="loadReview" :loading="reviewLoading">生成清单</a-button>
      </div>
      <template v-if="report">
        <a-row :gutter="16" class="stat-row">
          <a-col :span="8"><a-statistic title="授权总数" :value="report.total" /></a-col>
          <a-col :span="8"><a-statistic title="待复核（过期）" :value="report.staleCount" :value-style="{ color: '#fa8c16' }" /></a-col>
          <a-col :span="8"><a-statistic title="生成时间" :value="formatTime(report.generatedAt)" style="font-size: 18px" /></a-col>
        </a-row>
        <a-table :columns="reportColumns" :data-source="report.items || []" row-key="id" size="small"
          :pagination="{ pageSize: 10 }" style="margin-top: 12px">
          <template #emptyText><a-empty description="无授权规则" /></template>
        </a-table>
      </template>
      <a-empty v-else-if="!reviewLoading" description="点击“生成清单”查看授权复核结果" />
    </a-card>

    <a-card :bordered="false" class="review-card" style="margin-top: 16px">
      <div class="card-head">
        <div>
          <h3>权限可视化</h3>
          <span class="sub-hint">查询"谁能看这个知识库/文档"，只展示显式授权，不推导继承权限。</span>
        </div>
      </div>
      <a-form layout="inline" style="margin-bottom: 12px">
        <a-form-item label="资源类型">
          <a-select v-model:value="visibility.resourceType" style="width: 140px">
            <a-select-option value="kb">知识库</a-select-option>
            <a-select-option value="item">文档</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="资源 ID">
          <a-input-number v-model:value="visibility.resourceId" :controls="false" style="width: 180px" placeholder="资源 ID" />
        </a-form-item>
        <a-form-item>
          <a-button type="primary" @click="loadGrantees" :loading="granteeLoading">查询</a-button>
        </a-form-item>
      </a-form>
      <a-table :columns="granteeColumns" :data-source="grantees" row-key="id" size="small" :pagination="false">
        <template #emptyText><a-empty description="输入资源后查询" /></template>
      </a-table>
    </a-card>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue';
import { message } from 'ant-design-vue';
import { exportAclReview, listAclGrantees } from '@/api';

const reviewLoading = ref(false);
const report = ref(null);
const reportColumns = [
  { title: '资源', dataIndex: 'resourceType', key: 'resourceType', width: 120 },
  { title: '授权对象', dataIndex: 'subjectType', key: 'subjectType', width: 120 },
  { title: '权限', dataIndex: 'permissionType', key: 'permissionType', width: 120 },
  { title: '生效', dataIndex: 'effectType', key: 'effectType', width: 90 },
  { title: '更新时间', dataIndex: 'updatedAt', key: 'updatedAt', width: 160 },
];
async function loadReview() {
  reviewLoading.value = true;
  try {
    const res = await exportAclReview();
    report.value = res.data?.data || null;
  } catch (e) {
    message.error('生成复核清单失败：' + (e.response?.data?.message || e.message));
    report.value = null;
  } finally { reviewLoading.value = false; }
}

const granteeLoading = ref(false);
const grantees = ref([]);
const visibility = reactive({ resourceType: 'kb', resourceId: undefined });
const granteeColumns = [
  { title: '对象类型', dataIndex: 'subjectType', key: 'subjectType', width: 140 },
  { title: '对象', dataIndex: 'subjectName', key: 'subjectName', width: 180 },
  { title: '权限', dataIndex: 'permissionType', key: 'permissionType', width: 140 },
  { title: '生效', dataIndex: 'effectType', key: 'effectType', width: 100 },
];
async function loadGrantees() {
  if (!visibility.resourceId) { message.warning('请填写资源 ID'); return; }
  granteeLoading.value = true;
  try {
    const res = await listAclGrantees(visibility.resourceType, visibility.resourceId);
    grantees.value = res.data?.data || [];
  } catch (e) {
    message.error('查询权限失败：' + (e.response?.data?.message || e.message));
    grantees.value = [];
  } finally { granteeLoading.value = false; }
}

function formatTime(v) { return v ? String(v).replace('T', ' ').slice(0, 19) : '-'; }
onMounted(loadReview);
</script>

<style scoped>
.review-card { border: 1px solid #f0f0f0; }
.card-head { display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 12px; }
.card-head h3 { margin: 0 0 4px; font-size: 16px; }
.sub-hint { color: #999; font-size: 12px; }
.stat-row { margin: 12px 0; }
</style>

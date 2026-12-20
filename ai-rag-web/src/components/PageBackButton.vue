<template>
  <div class="page-back-row">
    <a-button type="link" size="small" class="page-back-btn" @click="goBack">
      <LeftOutlined /> 返回上一级
    </a-button>
  </div>
</template>

<script setup>
// 下钻页统一返回入口：有浏览器历史就回来源页，直接打开链接（无历史）时回 fallback 指定的上级。
// 之所以不用页面内 a-breadcrumb：workbench 布局全局把 .ant-breadcrumb display:none 了，
// 面包屑实际不可见也点不到，故以显式按钮兜底。
import { LeftOutlined } from "@ant-design/icons-vue";
import { useRouter } from "vue-router";

const props = defineProps({
  fallback: { type: String, default: "/kb/list" },
});

const router = useRouter();

function goBack() {
  if (window.history.state?.back) {
    router.back();
  } else {
    router.push(props.fallback);
  }
}
</script>

<style scoped>
.page-back-row {
  margin-bottom: 8px;
}
.page-back-btn {
  padding-left: 0;
  color: #1677ff;
}
</style>

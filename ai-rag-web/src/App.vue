<template>
  <a-config-provider :theme="theme">
    <router-view />
  </a-config-provider>
</template>

<script setup>
// 沉稳专业工具风：全局主题 token 收敛一处，避免各页面散落亮蓝与炫色
const theme = {
  token: {
    colorPrimary: '#2f5c8f',
    colorPrimaryHover: '#3a6da6',
    colorPrimaryActive: '#264c78',
    colorInfo: '#2f5c8f',
    colorLink: '#2f5c8f',
    colorText: '#1f2733',
    colorTextSecondary: '#4a5568',
    colorTextTertiary: '#7a869a',
    colorBorder: '#e4e8ee',
    colorBorderSecondary: '#eef1f5',
    colorBgLayout: '#f5f7fa',
    borderRadius: 6,
    borderRadiusLG: 8,
    fontSize: 14,
    fontFamily:
      '-apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif',
  },
  components: {
    Menu: {
      itemSelectedBg: '#264c78',
      itemHoverBg: '#2f5c8f',
      darkItemBg: '#1f2733',
      darkSubMenuItemBg: '#1a212b',
      darkItemSelectedBg: '#2f5c8f',
    },
    Button: {
      primaryShadow: 'none',
      defaultShadow: 'none',
      dangerShadow: 'none',
    },
  },
};
</script>

<style lang="less">
@import "./styles/common.less";

#app {
  height: 100%;
}
body {
  margin: 0;
  padding: 0;
}
</style>

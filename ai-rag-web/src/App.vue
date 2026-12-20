<template>
  <a-config-provider :theme="theme">
    <router-view />
  </a-config-provider>
</template>

<script setup>
// 知源品牌风：全局主题 token 收敛一处，与登录/注册页墨绿主色保持一致
const theme = {
  token: {
    colorPrimary: '#2f6b52',
    colorPrimaryHover: '#275a44',
    colorPrimaryActive: '#1f4937',
    colorInfo: '#2f6b52',
    colorLink: '#2f6b52',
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
      itemSelectedBg: '#eaf3ee',
      itemHoverBg: '#f0f6f2',
      darkItemBg: '#1f2733',
      darkSubMenuItemBg: '#1a212b',
      darkItemSelectedBg: '#2f6b52',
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

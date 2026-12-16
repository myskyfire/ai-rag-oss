import { createApp } from "vue";
import App from "./App.vue";
import router from "./router";
import Antd from "ant-design-vue";
import * as Icons from "@ant-design/icons-vue";
import "ant-design-vue/dist/reset.css";
import zhCN from "ant-design-vue/es/locale/zh_CN";
import { setupPermissions } from "./libs/permission";
import { setupPermissionInterceptors } from "./api/permission";
import axios from "axios";
import API from "./api/request/platform";

const app = createApp(App);

// 全局注册图标，组件内可直接 <dashboard-outlined /> 使用
for (const [key, component] of Object.entries(Icons)) {
  app.component(key, component);
}

app.use(router);
app.use(Antd, { locale: zhCN });

// 注册权限系统
setupPermissions(app);

// 设置API权限拦截器（自动添加权限相关headers）
setupPermissionInterceptors(axios);

app.mount("#app");

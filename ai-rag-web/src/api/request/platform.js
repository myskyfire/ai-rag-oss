import { message } from "ant-design-vue";
import serviceFactory from "./service";

const API = serviceFactory(
  {
    baseURL: (window._env_ && window._env_.BASE_API) || "",
    withCredentials: true,
    headers: {
      "Content-Type": "application/json",
    },
  },
  function (res, body) {
    if (body) {
      message.error(body.message || body.err || "请求失败");
    } else {
      message.error("连接服务器失败");
    }
  }
);

export default API;

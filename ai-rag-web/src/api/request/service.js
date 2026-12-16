import axios from "axios";

const serviceFactory = function (opt, errCallBack) {
  let API = axios.create(opt);

  API.interceptors.request.use(
    (config) => {
      if (config.method === "get") {
        if (config.params) {
          config.params._v = Math.random();
        } else {
          config.params = { _v: Math.random() };
        }
      }
      return config;
    },
    (error) => Promise.reject(error)
  );

  // 响应拦截器：统一处理业务错误码
  API.interceptors.response.use(
    (res) => {
      const body = res.data;
      if (body.code !== "200") {
        errCallBack(res, body);
      }
      return res;
    },
    (error) => {
      errCallBack(error);
      return error;
    }
  );
  return API;
};

export default serviceFactory;

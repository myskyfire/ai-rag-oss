# AI-RAG Web

AI-RAG 企业知识库平台前端（Vue 3 + Vite + Ant Design Vue）。

## 环境要求

- Node.js >= 18
- npm >= 9 或 yarn >= 1.22

## 安装依赖

```bash
npm install
# 或
yarn install
```

如需使用国内镜像加速：

```bash
npm config set registry https://registry.npmmirror.com
```

## 本地开发

```bash
npm run dev
```

默认开发服务器端口见 `vite.config.js`，接口请求通过 `VITE_API_BASE_URL` 指向后端 Java 服务（默认 `http://127.0.0.1:8080`）。

在项目根目录创建 `.env.local`：

```dotenv
VITE_API_BASE_URL=http://127.0.0.1:8080
```

## 构建

```bash
npm run build
```

产物输出到 `dist/`。

## 单元测试

```bash
npm run test:unit
```

## 目录结构

```
src/
├── api/          # 接口封装
├── assets/       # 静态资源
├── components/   # 通用组件
├── router/       # 路由
├── store/        # 状态
├── utils/        # 工具函数
└── views/        # 页面
```

## 登录说明

默认使用本地账号登录，账号与密码在 Java 服务的 `application.properties` 中通过
`RAG_ADMIN_USERNAME` / `RAG_ADMIN_PASSWORD` 配置（默认 `admin` / `admin123456`）。

## 许可证

Apache License 2.0

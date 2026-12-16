import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
import { createHtmlPlugin } from "vite-plugin-html";
import { resolve } from "path";
import viteCompression from "vite-plugin-compression";

import getEnv from "./getEnv.js";

export default defineConfig({
  plugins: [
    vue(),
    createHtmlPlugin({
      inject: {
        data: {
          injectScript: getEnv(),
        },
      },
      minify: false,
    }),
    viteCompression({
      verbose: true,
      disable: false,
      threshold: 10240,
      algorithm: "gzip",
      ext: ".gz",
    }),
  ],
  esbuild: { pure: ["console.log"], minify: true },
  build: {
    outDir: "html",
    assetsDir: "assets",
    assetsInlineLimit: "4096",
    cssCodeSplit: true,
    sourcemap: false,
    manifest: false,
    minify: true,
  },
  test: {
    environment: "jsdom",
    globals: true,
    setupFiles: [resolve(__dirname, "src/test/setup.js")],
    include: ["src/**/*.spec.js"],
  },
  resolve: {
    alias: [
      { find: "@", replacement: resolve(__dirname, "src") },
      { find: "~", replacement: resolve(__dirname, "src") },
    ],
  },
  server: {
    host: "0.0.0.0",
    cors: true,
    proxy: {
      // 后端 context-path 为 /ai-rag-service-java，转发时保留该前缀
      "/rag": {
        target: "http://127.0.0.1:8080/ai-rag-service-java",
        changeOrigin: true,
      },
      "/internal": {
        target: "http://127.0.0.1:8080/ai-rag-service-java",
        changeOrigin: true,
      },
    },
  },
});

<!--
  ⚠️ DEPRECATED / 已废弃（2026-12-18 核实）
  本组件是「右下角浮窗 + 抽屉面板」方案的入口，已不再使用：
  全项目源码中本组件零引用，未挂载到 App.vue / layout/main.vue / workbench.vue，
  其监听的 open-chat 事件也无任何发送方。当前在用入口为 /chat 路由的 views/chat/index.vue
  （侧边栏「会话」菜单，全页聊天，调用同一套 /rag/chatbot API）。
  本文件仅为历史留档保留，请勿在其上新增功能；新需求一律改 views/chat/index.vue。
-->
<template>
  <!-- 浮动按钮 -->
  <div
    v-if="!visible"
    class="chat-floating-btn"
    @click="open"
    title="知识问答"
  >
    <message-outlined class="btn-icon" />
    <span class="btn-label">知识问答</span>
  </div>

  <!-- 遮罩层 -->
  <transition name="fade">
    <div v-if="visible" class="chat-overlay" @click="close" />
  </transition>

  <!-- 聊天面板 -->
  <transition name="slide-right">
    <div v-if="visible" class="chat-panel">
      <div class="chat-panel-inner">
        <ChatWidget ref="chatWidgetRef" lazy @title-change="onTitleChange" />
      </div>
    </div>
  </transition>
</template>

<script setup>
import { ref, onMounted, onUnmounted } from "vue";
import ChatWidget from "@/components/ChatWidget.vue";

const visible = ref(false);
const chatWidgetRef = ref(null);

function open() {
  visible.value = true;
  // 首次打开时触发 ChatWidget 初始化
  if (chatWidgetRef.value) {
    chatWidgetRef.value.initIfNeeded();
  }
}

/** 响应侧栏「新建对话」与知识门户提问入口 */
function onOpenChat(event) {
  open();
  const question = event && event.detail && event.detail.question;
  if (question && chatWidgetRef.value) {
    chatWidgetRef.value.prefill(question);
  }
}

onMounted(() => window.addEventListener("open-chat", onOpenChat));
onUnmounted(() => window.removeEventListener("open-chat", onOpenChat));

function close() {
  visible.value = false;
}

function onTitleChange(title) {
  // 标题变更回调（预留）
}
</script>

<style lang="less" scoped>
// ── 浮动按钮 ──

.chat-floating-btn {
  position: fixed;
  right: 28px;
  bottom: 28px;
  z-index: 1000;
  display: flex;
  align-items: center;
  gap: 10px;
  height: 48px;
  padding: 0 20px;
  background: var(--brand-primary);
  color: #fff;
  border-radius: 999px; // 胶囊形，饱满不生硬
  cursor: pointer;
  // 细腻双层阴影：近层定型 + 远层抬升，不发光
  box-shadow: 0 1px 2px rgba(31, 39, 51, 0.12), 0 6px 16px rgba(47, 92, 143, 0.22);
  transition: background 0.2s, transform 0.2s, box-shadow 0.2s;
  user-select: none;

  &:hover {
    background: var(--brand-primary-hover);
    transform: translateY(-2px);
    box-shadow: 0 2px 4px rgba(31, 39, 51, 0.14), 0 10px 24px rgba(47, 92, 143, 0.28);
  }

  &:active {
    background: var(--brand-primary-active);
    transform: translateY(0);
  }
}

.btn-icon {
  font-size: 18px;
  line-height: 1;
  display: flex;
  align-items: center;
}

.btn-label {
  font-size: 14px;
  font-weight: 500;
  white-space: nowrap;
  letter-spacing: 0.3px;
}

// ── 遮罩层 ──

.chat-overlay {
  position: fixed;
  inset: 0;
  z-index: 1001;
  background: rgba(0, 0, 0, 0.3);
}

// ── 聊天面板 ──

.chat-panel {
  position: fixed;
  top: 0;
  right: 0;
  bottom: 0;
  z-index: 1002;
  width: 820px;
  max-width: 100vw;
  background: #fff;
  box-shadow: -4px 0 24px rgba(0, 0, 0, 0.12);
}

.chat-panel-inner {
  width: 100%;
  height: 100%;
}

// ── 过渡动画 ──

.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.25s ease;
}
.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

.slide-right-enter-active,
.slide-right-leave-active {
  transition: transform 0.3s cubic-bezier(0.4, 0, 0.2, 1);
}
.slide-right-enter-from,
.slide-right-leave-to {
  transform: translateX(100%);
}
</style>

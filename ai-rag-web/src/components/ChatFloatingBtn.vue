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
import { ref } from "vue";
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

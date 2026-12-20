<template>
  <div class="portal">
    <!-- 欢迎区：唯一的提问入口，明确说明面向公共知识库 -->
    <section class="hero">
      <div class="hero-copy">
        <div class="eyebrow"> enterprise knowledge portal </div>
        <h1>向组织知识提问</h1>
        <p>基于公共知识库与你有权限的团队知识库检索，答案附来源出处。</p>
      </div>
      <div class="ask-box">
        <input
          v-model="question"
          class="ask-input"
          type="text"
          placeholder="输入问题，例如：差旅报销标准是什么？"
          aria-label="向知识库提问"
          @keyup.enter="ask"
        />
        <button class="ask-btn" @click="ask">提问</button>
      </div>
      <div class="ask-hint">提问将使用你当前可访问的公共知识库与团队知识库，不会跨团队泄露内容。</div>
    </section>

    <!-- 公共知识库：门户主体，静态栏目（一期） -->
    <section class="block">
      <div class="block-head">
        <div>
          <h2>公共知识库</h2>
          <p>由平台指定维护人统一维护，面向全员开放检索</p>
        </div>
        <span class="tag">平台维护</span>
      </div>
      <div class="card-grid">
        <article
          v-for="kb in publicKbs"
          :key="kb.id"
          class="kb-card"
          @click="openKb(kb)"
        >
          <div class="kb-icon">{{ kb.icon }}</div>
          <div class="kb-body">
            <div class="kb-title">{{ kb.name }}</div>
            <div class="kb-desc">{{ kb.desc }}</div>
            <div class="kb-meta">{{ kb.docs }} 篇文档 · 维护人 {{ kb.owner }}</div>
          </div>
          <span class="kb-enter">›</span>
        </article>
      </div>
    </section>

    <!-- 场景分区：把知识按使用目的组织 -->
    <section class="block">
      <div class="block-head">
        <div>
          <h2>按场景找知识</h2>
          <p>从常见问题出发，快速定位对应知识库</p>
        </div>
      </div>
      <div class="scene-grid">
        <button v-for="s in scenes" :key="s.name" class="scene" @click="askScene(s)">
          <span class="scene-emoji">{{ s.icon }}</span>
          <span class="scene-name">{{ s.name }}</span>
          <span class="scene-desc">{{ s.desc }}</span>
        </button>
      </div>
    </section>

    <!-- 我的团队知识库 -->
    <section class="block">
      <div class="block-head">
        <div>
          <h2>我的团队知识库</h2>
          <p>仅你和同团队成员可见，由团队自行维护</p>
        </div>
      </div>
      <div class="empty-team">
        <span class="empty-icon">▤</span>
        <div>
          <div class="empty-title">暂无可展示的团队知识库</div>
          <div class="empty-desc">加入团队后，团队知识库会出现在这里</div>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup>
import { ref } from 'vue';
import { useRouter } from 'vue-router';
import { message } from 'ant-design-vue';

const router = useRouter();
const question = ref('');

// 一期静态栏目：公共知识库由平台维护，真实检索走提问入口
const publicKbs = [
  { id: '制度规范', icon: '规', name: '制度与流程规范', desc: '人事、行政、财务制度及办事流程', docs: 128, owner: '平台知识运营' },
  { id: '产品手册', icon: '产', name: '产品使用手册', desc: '产品功能说明、操作指引与版本变更', docs: 96, owner: '产品文档组' },
  { id: '常见问题', icon: '答', name: '常见问题 FAQ', desc: '高频问题标准答案与处理口径', docs: 64, owner: '客户支持组' },
];

const scenes = [
  { icon: '💼', name: '行政办事', desc: '报销、请假、用章、采购', q: '行政办事流程是什么？' },
  { icon: '📘', name: '产品使用', desc: '功能说明与操作步骤', q: '这个功能怎么使用？' },
  { icon: '🛠️', name: '故障处理', desc: '常见问题排查与升级', q: '遇到故障应该怎么处理？' },
  { icon: '📋', name: '制度查询', desc: '查找公司制度条款', q: '公司相关制度是怎么规定的？' },
];

function ask() {
  const q = question.value.trim();
  if (!q) {
    message.info('请先输入要提问的问题');
    return;
  }
  router.push({ path: '/chat', query: { q } });
}

function askScene(s) {
  question.value = s.q;
  ask();
}

function openKb(kb) {
  message.info(`「${kb.name}」为公共知识库，可直接提问；知识库管理入口仅对维护人开放。`);
}
</script>

<style scoped>
.portal { max-width: 1080px; margin: 0 auto; padding-bottom: 40px; }
.hero {
  background: linear-gradient(135deg, #eef5f1 0%, #f7faf8 100%);
  border: 1px solid #dceae2;
  border-radius: 14px;
  padding: 30px 32px 24px;
  margin-bottom: 26px;
}
.eyebrow { font-size: 10px; letter-spacing: 2px; color: #6b8f7d; text-transform: uppercase; }
.hero h1 { font-size: 24px; font-weight: 600; color: #1d3028; margin: 8px 0 6px; }
.hero p { font-size: 13px; color: #5b6b63; margin: 0 0 20px; }
.ask-box { display: flex; gap: 10px; max-width: 720px; }
.ask-input {
  flex: 1; height: 42px; padding: 0 14px;
  border: 1px solid #cddcd3; border-radius: 8px;
  font-size: 13px; color: #1d3028; background: #fff;
  outline: none;
}
.ask-input:focus { border-color: #2f6b52; box-shadow: 0 0 0 2px rgba(47,107,82,.12); }
.ask-btn {
  height: 42px; padding: 0 24px; border: none; border-radius: 8px;
  background: #2f6b52; color: #fff; font-size: 13px; cursor: pointer;
}
.ask-btn:hover { background: #285c46; }
.ask-hint { font-size: 11px; color: #809289; margin-top: 10px; }

.block { margin-bottom: 28px; }
.block-head { display: flex; align-items: flex-start; justify-content: space-between; margin-bottom: 14px; }
.block-head h2 { font-size: 16px; font-weight: 600; color: #1d3028; margin: 0 0 4px; }
.block-head p { font-size: 12px; color: #7a8694; margin: 0; }
.tag { font-size: 11px; color: #2f6b52; background: #e7f1eb; border-radius: 12px; padding: 4px 10px; }

.card-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px; }
.kb-card {
  display: flex; align-items: center; gap: 12px;
  background: #fff; border: 1px solid #e6ebef; border-radius: 10px;
  padding: 16px; cursor: pointer; transition: border-color .15s, transform .15s;
}
.kb-card:hover { border-color: #2f6b52; transform: translateY(-1px); }
.kb-icon {
  width: 38px; height: 38px; flex: 0 0 38px; border-radius: 9px;
  background: #e7f1eb; color: #2f6b52;
  display: flex; align-items: center; justify-content: center; font-size: 15px; font-weight: 600;
}
.kb-body { min-width: 0; }
.kb-title { font-size: 13px; font-weight: 600; color: #1d3028; }
.kb-desc { font-size: 11px; color: #7a8694; margin-top: 4px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.kb-meta { font-size: 10px; color: #9aa5af; margin-top: 6px; }
.kb-enter { margin-left: auto; color: #b6c0c8; font-size: 18px; }

.scene-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; }
.scene {
  display: flex; flex-direction: column; align-items: flex-start; gap: 4px;
  background: #fff; border: 1px solid #e6ebef; border-radius: 10px;
  padding: 16px; cursor: pointer; text-align: left; font-family: inherit;
}
.scene:hover { border-color: #2f6b52; }
.scene-emoji { font-size: 20px; }
.scene-name { font-size: 13px; font-weight: 600; color: #1d3028; }
.scene-desc { font-size: 11px; color: #7a8694; }

.empty-team {
  display: flex; align-items: center; gap: 14px;
  background: #fff; border: 1px dashed #d8e1dc; border-radius: 10px; padding: 22px;
}
.empty-icon { font-size: 22px; color: #a9bcb2; }
.empty-title { font-size: 13px; color: #43534b; }
.empty-desc { font-size: 11px; color: #9aa5af; margin-top: 4px; }
</style>

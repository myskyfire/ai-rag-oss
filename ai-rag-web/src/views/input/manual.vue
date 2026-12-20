<template>
  <div class="manual-input-page">
    <PageBackButton :fallback="`/kb/${kbId}/items`" />
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>
        <router-link :to="`/kb/${kbId}/items`">文档列表</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>人工录入</a-breadcrumb-item>
    </a-breadcrumb>

    <a-card :bordered="false" style="max-width: 1000px">
      <template #title>
        <span style="font-size: 16px">人工录入</span>
        <a-tag v-if="kbName" color="blue" style="margin-left: 12px">{{ kbName }}</a-tag>
      </template>

      <a-form
        :label-col="{ span: 3 }"
        :wrapper-col="{ span: 21 }"
        :model="form"
        :rules="rules"
        ref="formRef"
      >
        <!-- 基本信息 -->
        <a-divider orientation="left" style="font-size: 13px; color: #999">基本信息</a-divider>

        <a-form-item label="标题" name="itemTitle">
          <a-input v-model:value="form.itemTitle" placeholder="知识对象名称" maxlength="128" />
        </a-form-item>

        <a-form-item label="录入模式">
          <a-radio-group v-model:value="inputMode">
            <a-radio-button value="text">
              <span style="padding: 0 4px">纯文本 / Markdown</span>
            </a-radio-button>
            <a-radio-button value="faq">
              <span style="padding: 0 4px">FAQ 问答对</span>
            </a-radio-button>
          </a-radio-group>
        </a-form-item>

        <a-form-item label="知识类型" name="knowledgeType">
          <a-select v-model:value="form.knowledgeType" style="width: 140px">
            <a-select-option value="document">文档</a-select-option>
            <a-select-option value="faq">问答对</a-select-option>
          </a-select>
        </a-form-item>

        <a-form-item label="标签">
          <a-select
            mode="tags"
            v-model:value="form.tags"
            placeholder="输入后回车添加标签"
            style="width: 100%"
            :max-tag-count="8"
          />
        </a-form-item>

        <a-form-item label="描述" name="description">
          <a-input v-model:value="form.description" placeholder="可选，补充说明" maxlength="512" />
        </a-form-item>

        <!-- 内容区 -->
        <a-divider orientation="left" style="font-size: 13px; color: #999">内容</a-divider>

        <a-form-item label="内容" name="content" :wrapper-col="{ span: 24 }" :label-col="{ span: 3 }">
          <template v-if="inputMode === 'text'">
            <div class="content-editor">
              <div class="content-toolbar">
                <a-space>
                  <a-radio-group v-model:value="contentViewMode" size="small" button-style="solid">
                    <a-radio-button value="edit">编辑</a-radio-button>
                    <a-radio-button value="preview">预览</a-radio-button>
                  </a-radio-group>
                  <span class="char-count">{{ form.content.length }} 字</span>
                </a-space>
              </div>
              <a-textarea
                v-show="contentViewMode === 'edit'"
                v-model:value="form.content"
                :rows="18"
                placeholder="在此输入 Markdown 格式文本内容&#10;&#10;支持标题、列表、代码块、表格等 Markdown 语法&#10;&#10;示例：&#10;# 标题&#10;## 章节&#10;正文内容...&#10;&#10;```java&#10;代码示例&#10;```"
                style="font-family: 'Consolas', 'Courier New', monospace"
              />
              <div v-show="contentViewMode === 'preview'" class="content-preview">
                <div v-if="form.content" v-html="renderedMarkdown" class="markdown-body"></div>
                <a-empty v-else description="暂无内容" />
              </div>
            </div>
          </template>
          <template v-else>
            <div class="faq-editor">
              <div v-for="(qa, idx) in faqList" :key="idx" class="faq-row">
                <div class="faq-index">{{ idx + 1 }}</div>
                <div class="faq-fields">
                  <a-input
                    v-model:value="qa.q"
                    placeholder="问题"
                    style="margin-bottom: 6px"
                  />
                  <a-textarea
                    v-model:value="qa.a"
                    :rows="3"
                    placeholder="答案"
                  />
                </div>
                <a-button type="link" danger @click="removeFaq(idx)" :disabled="faqList.length <= 1">
                  删除
                </a-button>
              </div>
              <a-button type="dashed" block @click="addFaq" style="margin-top: 8px">
                + 添加问答对
              </a-button>
            </div>
          </template>
        </a-form-item>

        <!-- 预设模版 -->
        <a-divider orientation="left" style="font-size: 13px; color: #999">
          高级设置
          <span style="font-weight: normal; font-size: 12px; color: #bbb">（可选）</span>
        </a-divider>

        <a-form-item label="分块模版">
          <div class="preset-grid">
            <div
              v-for="tpl in presets"
              :key="tpl.key"
              class="preset-card"
              :class="{ active: selectedPreset === tpl.key }"
              @click="selectedPreset = selectedPreset === tpl.key ? '' : tpl.key"
            >
              <div class="preset-card-header">
                <span class="preset-card-icon">{{ tpl.icon || '📄' }}</span>
                <span class="preset-card-name">{{ tpl.name }}</span>
                <a-checkbox v-if="selectedPreset === tpl.key" :checked="true" class="preset-card-check" />
              </div>
              <p class="preset-card-desc">{{ tpl.description }}</p>
            </div>
          </div>
          <div style="margin-top: 6px; color: #999; font-size: 12px">
            <template v-if="selectedPreset">
              已选「{{ selectedPresetName }}」— 分块参数将按该模版处理
            </template>
            <template v-else>
              未选择 — 将使用知识库默认分块参数
            </template>
          </div>
        </a-form-item>

        <!-- 提交 -->
        <a-divider style="margin-bottom: 16px" />
        <a-form-item :wrapper-col="{ offset: 3, span: 21 }">
          <a-space>
            <a-button type="primary" size="large" @click="onSubmit" :loading="submitting">
              {{ submitting ? '提交中...' : '提交录入' }}
            </a-button>
            <a-button size="large" @click="router.back()">取消</a-button>
          </a-space>
        </a-form-item>
      </a-form>

      <!-- 提交结果 -->
      <a-alert
        v-if="submitResult"
        :type="submitResult.success ? 'success' : 'error'"
        style="margin-top: 16px"
        closable
      >
        <template #message>
          <span v-if="submitResult.success">
            录入成功！任务已提交，taskCode: {{ submitResult.taskCode }}
          </span>
          <span v-else>{{ submitResult.message }}</span>
        </template>
      </a-alert>
    </a-card>
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted } from 'vue';
import { useRouter, useRoute } from 'vue-router';
import { createManualItem, getPresets, getKbDetail } from '@/api/index';
import PageBackButton from '@/components/PageBackButton.vue';
import { useModelConfigGuard } from '@/composables/useModelConfigGuard';
import { message } from 'ant-design-vue';

const router = useRouter();
const route = useRoute();
const kbId = computed(() => route.params.kbId);

// 创建文档前强制校验模型配置（Embedding + LLM 必须已配置密钥）
const { checkModelReadiness, handleMissing } = useModelConfigGuard();

const formRef = ref(null);
const submitting = ref(false);
const submitResult = ref(null);
const inputMode = ref('text');
const contentViewMode = ref('edit');
const kbName = ref('');

// 预设模版
const presets = ref([]);
const selectedPreset = ref('');

const form = reactive({
  itemTitle: '',
  knowledgeType: 'document',
  description: '',
  content: '',
  tags: [],
});

const rules = {
  itemTitle: [{ required: true, message: '请输入标题', trigger: 'blur' }],
  knowledgeType: [{ required: true, message: '请选择知识类型', trigger: 'change' }],
};

const faqList = reactive([{ q: '', a: '' }]);

const selectedPresetName = computed(() => {
  const tpl = presets.value.find(p => p.key === selectedPreset.value);
  return tpl ? tpl.name : '';
});

const renderedMarkdown = computed(() => {
  if (!form.content) return '';
  return form.content
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/\n/g, '<br>');
});

watch(inputMode, (mode) => {
  if (mode === 'faq') {
    form.content = '';
  } else {
    faqList.length = 0;
    faqList.push({ q: '', a: '' });
  }
});

function addFaq() {
  faqList.push({ q: '', a: '' });
}

function removeFaq(idx) {
  if (faqList.length > 1) {
    faqList.splice(idx, 1);
  }
}

async function loadPresets() {
  try {
    const res = await getPresets();
    if (res.data.code === "200" && res.data.data) {
      presets.value = Array.isArray(res.data.data) ? res.data.data : [];
    }
  } catch { /* 降级 */ }
}

async function loadKbName() {
  try {
    const res = await getKbDetail(kbId.value);
    if (res.data.code === "200" && res.data.data) {
      kbName.value = res.data.data.kbName || '';
    }
  } catch { /* ignore */ }
}

async function onSubmit() {
  if (!(await checkModelReadiness())) {
    await handleMissing(router, kbId.value, { from: 'manual' });
    return;
  }
  try {
    await formRef.value.validate();
  } catch {
    return;
  }

  let content;
  if (inputMode.value === 'faq') {
    const validFaqs = faqList.filter(qa => qa.q.trim());
    if (validFaqs.length === 0) {
      message.error('请至少填写一个完整的问题');
      return;
    }
    content = JSON.stringify(validFaqs.map(qa => ({
      q: qa.q.trim(),
      a: (qa.a || '').trim(),
    })));
  } else {
    if (!form.content.trim()) {
      message.error('请输入内容');
      return;
    }
    content = form.content.trim();
  }

  submitting.value = true;
  submitResult.value = null;
  try {
    const payload = {
      kbId: kbId.value,
      itemTitle: form.itemTitle.trim(),
      knowledgeType: inputMode.value === 'faq' ? 'faq' : form.knowledgeType,
      sourceType: 'manual_input',
      description: form.description.trim(),
      content,
      tags: form.tags,
    };
    if (selectedPreset.value) {
      payload.presetTemplate = selectedPreset.value;
    }
    const res = await createManualItem(payload);
    submitResult.value = { success: true, taskCode: res.data.taskCode || '--' };
    form.itemTitle = '';
    form.content = '';
    form.description = '';
    form.tags = [];
    selectedPreset.value = '';
    if (inputMode.value === 'faq') {
      faqList.length = 0;
      faqList.push({ q: '', a: '' });
    }
  } catch (e) {
    submitResult.value = { success: false, message: e.response?.data?.message || e.message || '录入失败' };
  } finally {
    submitting.value = false;
  }
}

onMounted(() => {
  loadPresets();
  loadKbName();
});
</script>

<style lang="less" scoped>
.manual-input-page {
  .content-editor {
    width: 100%;
  }
  .content-toolbar {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 8px;
  }
  .char-count {
    font-size: 12px;
    color: #999;
  }
  .content-preview {
    min-height: 400px;
    padding: 16px;
    border: 1px solid #d9d9d9;
    border-radius: 6px;
    background: #fff;
    overflow-y: auto;
    .markdown-body {
      line-height: 1.8;
      color: #333;
    }
  }

  .faq-editor {
    width: 100%;
  }
  .faq-row {
    display: flex;
    align-items: flex-start;
    gap: 8px;
    margin-bottom: 8px;
  }
  .faq-index {
    width: 24px;
    height: 24px;
    line-height: 24px;
    text-align: center;
    background: #1890ff;
    color: #fff;
    border-radius: 50%;
    font-size: 12px;
    flex-shrink: 0;
    margin-top: 6px;
  }
  .faq-fields {
    flex: 1;
    min-width: 0;
  }

  // 预设模版卡片
  .preset-grid {
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    width: 100%;
  }
  .preset-card {
    width: 220px;
    padding: 12px 14px;
    border: 1px solid #d9d9d9;
    border-radius: 8px;
    cursor: pointer;
    transition: all 0.2s;
    &:hover {
      border-color: #1890ff;
      box-shadow: 0 2px 8px rgba(24, 144, 255, 0.15);
    }
    &.active {
      border-color: #1890ff;
      background: #e6f7ff;
      box-shadow: 0 0 0 2px rgba(24, 144, 255, 0.2);
    }
  }
  .preset-card-header {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 6px;
  }
  .preset-card-icon {
    font-size: 18px;
  }
  .preset-card-name {
    font-weight: 600;
    font-size: 14px;
    flex: 1;
  }
  .preset-card-check {
    flex-shrink: 0;
  }
  .preset-card-desc {
    margin: 0;
    font-size: 12px;
    color: #666;
    line-height: 1.5;
  }
}
</style>

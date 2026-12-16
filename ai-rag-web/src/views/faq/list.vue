<template>
  <div class="faq-page">
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>FAQ 管理</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header">
      <h2>FAQ 问答对管理</h2>
      <div>
        <a-select v-model:value="kbFilter" placeholder="筛选知识库" style="width: 180px" allow-clear @change="fetchList">
          <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">{{ kb.kbName }}</a-select-option>
        </a-select>
        <a-upload
          :before-upload="handleImport"
          :show-upload-list="false"
          accept=".xlsx,.xls,.csv"
        >
          <a-button style="margin-right: 12px">📥 批量导入</a-button>
        </a-upload>
        <a-button style="margin-right: 12px" :loading="exporting" @click="handleExport">📤 批量导出</a-button>
        <a-button type="primary" @click="showCreateModal">+ 新增 FAQ</a-button>
      </div>
    </div>

    <!-- 两级分组：productLine → faqCategory -->
    <a-spin :spinning="loading">
      <a-collapse v-if="grouped.length > 0" accordion>
        <a-collapse-panel v-for="pl in grouped" :key="pl.productLine" :header="`${pl.productLine || '未分类'} (${pl.count} 条)`">
          <a-collapse v-if="pl.categories.length > 0">
            <a-collapse-panel v-for="cat in pl.categories" :key="cat.faqCategory" :header="`${cat.faqCategory || '未分类'} (${cat.count} 条)`">
              <a-table :columns="columns" :data-source="cat.items" :pagination="false" row-key="id" size="small">
                <template #bodyCell="{ column, record }">
                  <template v-if="column.key === 'question'">
                    <strong>{{ record.question }}</strong>
                    <div v-if="record.questionAlias" style="font-size:12px;color:#999;margin-top:2px">
                      相似：{{ formatList(record.questionAlias) }}
                    </div>
                    <div v-if="record.negativeQuestions" style="font-size:12px;color:#bf8f00;margin-top:2px">
                      反例：{{ formatList(record.negativeQuestions) }}
                    </div>
                  </template>
                  <template v-if="column.key === 'answer'">
                    <span class="answer-preview">{{ truncate(record.answer, 60) }}</span>
                  </template>
                  <template v-if="column.key === 'reviewStatus'">
                    <a-tag :color="['published','approved'].includes(record.reviewStatus) ? 'green' : ['draft','rejected'].includes(record.reviewStatus) ? 'red' : 'orange'">
                      {{ reviewLabel(record.reviewStatus) }}
                    </a-tag>
                  </template>
                  <template v-if="column.key === 'action'">
                    <a-space>
                      <a @click="showEditModal(record)">编辑</a>
                      <a-popconfirm title="确定删除？" @confirm="handleDelete(record.id)">
                        <a style="color: #ff4d4f">删除</a>
                      </a-popconfirm>
                    </a-space>
                  </template>
                </template>
              </a-table>
            </a-collapse-panel>
          </a-collapse>
          <a-empty v-else description="该产品线下无 FAQ" style="margin:16px 0" />
        </a-collapse-panel>
      </a-collapse>
      <a-empty v-if="!loading && grouped.length === 0" description="暂无 FAQ 数据" style="margin: 48px 0" />
    </a-spin>

    <!-- 新增/编辑弹窗 -->
    <a-modal v-model:visible="modalVisible" :title="editing ? '编辑 FAQ' : '新增 FAQ'" @ok="handleSubmit" @cancel="modalVisible = false" width="640px">
      <a-form :model="form" :label-col="{ span: 5 }" :wrapper-col="{ span: 17 }">
        <a-form-item label="知识库">
          <a-select v-model:value="form.kbId" placeholder="选择知识库">
            <a-select-option v-for="kb in kbList" :key="kb.id" :value="kb.id">{{ kb.kbName }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="产品线">
          <a-input v-model:value="form.productLine" placeholder="如 CES/ECP/SMB" />
        </a-form-item>
        <a-form-item label="分类">
          <a-select v-model:value="form.faqCategory" placeholder="选择分类" allow-clear>
            <a-select-option value="功能咨询">功能咨询</a-select-option>
            <a-select-option value="故障排查">故障排查</a-select-option>
            <a-select-option value="流程指引">流程指引</a-select-option>
            <a-select-option value="其他">其他</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="问题">
          <a-input v-model:value="form.question" placeholder="FAQ 问题" />
        </a-form-item>
        <a-form-item label="相似问">
          <div style="display:flex;gap:8px;align-items:flex-start">
            <a-select
              mode="tags"
              style="flex:1"
              :value="aliasTags"
              @change="onAliasTagsChange"
              placeholder="同一意图的不同问法，输入后回车添加（可多条）"
              :tokenSeparators="[';', '；']"
              :options="aliasTags.map(t => ({ value: t, label: t }))"
            />
            <a-button :loading="generatingAliases" @click="generateAliases">
              <span>✨ AI 生成</span>
            </a-button>
          </div>
          <span style="font-size:12px;color:#999">用户用不同说法问同一问题时命中本条。AI 生成仅作候选，请人工确认。</span>
        </a-form-item>
        <a-form-item label="反例问">
          <div style="display:flex;gap:8px;align-items:flex-start">
            <a-select
              mode="tags"
              style="flex:1"
              :value="negativeTags"
              @change="onNegativeTagsChange"
              placeholder="命中则剔除本条，输入后回车添加（可多条）"
              :tokenSeparators="[';', '；']"
              :options="negativeTags.map(t => ({ value: t, label: t }))"
            />
            <a-button :loading="generatingNegatives" @click="generateNegatives">
              <span>✨ AI 生成</span>
            </a-button>
          </div>
          <span style="font-size:12px;color:#999">用户提问包含任一反例问时，本条 FAQ 不参与匹配。AI 生成仅作候选，请人工确认。</span>
        </a-form-item>
        <a-form-item label="答案">
          <a-textarea v-model:value="form.answer" :rows="5" placeholder="FAQ 答案" />
        </a-form-item>
        <a-form-item label="操作步骤">
          <a-textarea v-model:value="form.answerSteps" :rows="3" placeholder="步骤说明（可选）" />
        </a-form-item>
        <a-form-item label="审核状态">
          <a-select v-model:value="form.reviewStatus" placeholder="选择状态">
            <a-select-option value="published">已发布（参与检索）</a-select-option>
            <a-select-option value="in_review">待审核（不参与检索）</a-select-option>
            <a-select-option value="draft">草稿/已驳回（不参与检索）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="生效时间">
          <a-range-picker
            v-model:value="effectiveRange"
            style="width: 100%"
            :show-time="true"
            format="YYYY-MM-DD HH:mm:ss"
          />
          <span style="font-size:12px;color:#999">留空表示长期有效</span>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from "vue";
import { message } from "ant-design-vue";
import { getFaqList, createFaq, updateFaq, deleteFaq, getKbList, batchImportFaqs, suggestFaqNegatives, suggestFaqAliases } from "@/api";
import * as XLSX from "xlsx";

const list = ref([]);
const loading = ref(false);
const kbList = ref([]);
const kbFilter = ref(undefined);
const modalVisible = ref(false);
const editing = ref(false);
const form = reactive({
  id: null, kbId: null, productLine: "", faqCategory: "",
  question: "", questionAlias: "", negativeQuestions: "", answer: "", answerSteps: "",
  reviewStatus: "published", effectiveFrom: null, effectiveTo: null,
});
const effectiveRange = ref([]);
const aliasTags = ref([]);
const negativeTags = ref([]);
const generatingAliases = ref(false);
const generatingNegatives = ref(false);
const exporting = ref(false);

/** 解析后端返回的字符串（JSON 数组或分号分隔）为标签数组，相似问/反例问通用 */
function parseStringList(raw) {
  if (!raw) return [];
  const s = String(raw).trim();
  if (s.startsWith("[")) {
    try { return JSON.parse(s).filter(Boolean).map(String); } catch { /* fallthrough */ }
  }
  return s.split(/[;；]/).map(x => x.trim()).filter(Boolean);
}

/** tags 变化同步回表单字符串（分号分隔，兼容后端 JSON 列归一化） */
function onAliasTagsChange(vals) {
  aliasTags.value = vals || [];
  form.questionAlias = (vals || []).join(";");
}
function onNegativeTagsChange(vals) {
  negativeTags.value = vals || [];
  form.negativeQuestions = (vals || []).join(";");
}

/** AI 生成相似问候选 */
async function generateAliases() {
  if (!form.question || !form.question.trim()) {
    message.warning("请先填写标准问");
    return;
  }
  generatingAliases.value = true;
  try {
    const res = await suggestFaqAliases({
      kbId: form.kbId,
      question: form.question,
      answer: form.answer,
    });
    const data = res.data?.data;
    if (data?.status === "llm_generated" && Array.isArray(data.aliases) && data.aliases.length) {
      const merged = Array.from(new Set([...aliasTags.value, ...data.aliases]));
      onAliasTagsChange(merged);
      message.success(`已生成 ${data.aliases.length} 条相似问候选，请人工确认`);
    } else {
      message.warning(data?.warning || "未生成有效相似问，请手工填写");
    }
  } catch {
    message.error("AI 生成失败，请稍后重试");
  } finally {
    generatingAliases.value = false;
  }
}

/** AI 生成反例问候选 */
async function generateNegatives() {
  if (!form.question || !form.question.trim()) {
    message.warning("请先填写标准问");
    return;
  }
  generatingNegatives.value = true;
  try {
    const res = await suggestFaqNegatives({
      kbId: form.kbId,
      question: form.question,
      questionAlias: form.questionAlias,
      answer: form.answer,
    });
    const data = res.data?.data;
    if (data?.status === "llm_generated" && Array.isArray(data.negatives) && data.negatives.length) {
      // 合并已有反例，去重
      const merged = Array.from(new Set([...negativeTags.value, ...data.negatives]));
      onNegativeTagsChange(merged);
      message.success(`已生成 ${data.negatives.length} 条反例候选，请人工确认`);
    } else {
      message.warning(data?.warning || "未生成有效反例，请手工填写");
    }
  } catch {
    message.error("AI 生成失败，请稍后重试");
  } finally {
    generatingNegatives.value = false;
  }
}

function formatList(raw) {
  if (!raw) return "";
  if (raw.trim().startsWith("[")) {
    try { return JSON.parse(raw).join(" ｜ "); } catch { /* fallthrough */ }
  }
  return raw.replace(/;/g, " ｜ ");
}
// 统一审批态词表 published/in_review/draft，兼容存量旧值 approved/pending/rejected
const REVIEW_LABELS = {
  published: "已发布", in_review: "待审核", draft: "草稿/已驳回",
  approved: "已发布", pending: "待审核", rejected: "已驳回",
};
function reviewLabel(status) {
  return REVIEW_LABELS[status] || status || "-";
}

const columns = [
  { title: "问题 / 相似 / 反例", dataIndex: "question", key: "question", width: 260 },
  { title: "答案", dataIndex: "answer", key: "answer" },
  { title: "审核", key: "reviewStatus", width: 90 },
  { title: "操作", key: "action", width: 120 },
];

// 两级分组 computed
const grouped = computed(() => {
  const map = {};
  for (const item of list.value) {
    const pl = item.productLine || "未分类";
    const cat = item.faqCategory || "未分类";
    if (!map[pl]) map[pl] = {};
    if (!map[pl][cat]) map[pl][cat] = [];
    map[pl][cat].push(item);
  }
  const result = [];
  for (const [pl, cats] of Object.entries(map)) {
    const plTotal = Object.values(cats).reduce((s, arr) => s + arr.length, 0);
    const categories = Object.entries(cats).map(([cat, items]) => ({
      faqCategory: cat,
      count: items.length,
      items,
    }));
    categories.sort((a, b) => a.faqCategory.localeCompare(b.faqCategory));
    result.push({ productLine: pl, count: plTotal, categories });
  }
  result.sort((a, b) => a.productLine.localeCompare(b.productLine));
  return result;
});

function truncate(str, len) {
  if (!str) return "";
  return str.length > len ? str.slice(0, len) + "..." : str;
}

async function fetchList() {
  loading.value = true;
  try {
    const res = await getFaqList({ kbId: kbFilter.value || undefined });
    if (res.data.code === "200") {
      list.value = res.data.data || [];
    }
  } catch {
    message.error("加载 FAQ 列表失败");
  } finally {
    loading.value = false;
  }
}

async function fetchKbList() {
  try {
    const res = await getKbList({ pageSize: 200 });
    if (res.data.code === "200") {
      kbList.value = res.data.data?.list || [];
    }
  } catch { /* ignore */ }
}

function showCreateModal() {
  editing.value = false;
  form.id = null;
  form.kbId = kbFilter.value || null;
  form.productLine = "";
  form.faqCategory = "";
  form.question = "";
  form.questionAlias = "";
  aliasTags.value = [];
  form.negativeQuestions = "";
  negativeTags.value = [];
  form.answer = "";
  form.answerSteps = "";
  form.reviewStatus = "published";
  form.effectiveFrom = null;
  form.effectiveTo = null;
  effectiveRange.value = [];
  modalVisible.value = true;
}

function showEditModal(record) {
  editing.value = true;
  form.id = record.id;
  form.kbId = record.kbId;
  form.productLine = record.productLine || "";
  form.faqCategory = record.faqCategory || "";
  form.question = record.question || "";
  form.questionAlias = record.questionAlias || "";
  aliasTags.value = parseStringList(record.questionAlias);
  form.negativeQuestions = record.negativeQuestions || "";
  negativeTags.value = parseStringList(record.negativeQuestions);
  form.answer = record.answer || "";
  form.answerSteps = record.answerSteps || "";
  // 存量旧值归一到统一词表，保证下拉能正确回显
  form.reviewStatus = ({ approved: "published", pending: "in_review", rejected: "draft" })[record.reviewStatus] || record.reviewStatus || "published";
  form.effectiveFrom = record.effectiveFrom || null;
  form.effectiveTo = record.effectiveTo || null;
  effectiveRange.value = form.effectiveFrom && form.effectiveTo
    ? [form.effectiveFrom, form.effectiveTo] : [];
  modalVisible.value = true;
}

function syncEffectiveRange() {
  const r = effectiveRange.value || [];
  form.effectiveFrom = r[0] ? r[0].format("YYYY-MM-DD HH:mm:ss") : null;
  form.effectiveTo = r[1] ? r[1].format("YYYY-MM-DD HH:mm:ss") : null;
}

async function handleSubmit() {
  syncEffectiveRange();
  form.questionAlias = (aliasTags.value || []).join(";");
  form.negativeQuestions = (negativeTags.value || []).join(";");
  try {
    if (editing.value) {
      await updateFaq(form.id, form);
      message.success("更新成功");
    } else {
      await createFaq(form);
      message.success("创建成功");
    }
    modalVisible.value = false;
    fetchList();
  } catch {
    message.error("操作失败");
  }
}

async function handleDelete(faqId) {
  try {
    await deleteFaq(faqId);
    message.success("已删除");
    fetchList();
  } catch {
    message.error("删除失败");
  }
}

async function handleImport(file) {
  if (!kbFilter.value) {
    message.warning("请先选择知识库");
    return false;
  }
  try {
    const data = await file.arrayBuffer();
    const workbook = XLSX.read(data, { type: "array" });
    const sheet = workbook.Sheets[workbook.SheetNames[0]];
    const rows = XLSX.utils.sheet_to_json(sheet);
    const requests = rows.map((row) => ({
      kbId: kbFilter.value,
      productLine: row["产品线"] || row["productLine"] || "",
      faqCategory: row["分类"] || row["faqCategory"] || "",
      question: row["问题"] || row["question"] || "",
      questionAlias: row["问题别名"] || row["questionAlias"] || "",
      negativeQuestions: row["反例问"] || row["negativeQuestions"] || "",
      answer: row["答案"] || row["answer"] || "",
      answerSteps: row["操作步骤"] || row["answerSteps"] || "",
      visibilityScope: "public",
      sourceType: "import",
    })).filter((r) => r.question && r.answer);
    if (requests.length === 0) {
      message.warning("未找到有效数据，请检查列名：产品线/分类/问题/答案（可选列：问题别名/反例问/操作步骤）");
      return false;
    }
    const res = await batchImportFaqs(requests);
    if (res.data.code === "200") {
      const r = res.data.data;
      message.success(`导入完成：成功 ${r.success} 条，失败 ${r.fail} 条`);
    }
    fetchList();
  } catch {
    message.error("导入失败，请检查文件格式");
  }
  return false;
}

/** 多值字段序列化成分号分隔文本，与导入模板一致，保证导出可再导入 */
function toSemicolonList(raw) {
  return parseStringList(raw).join(";");
}

/** 批量导出：把当前筛选结果导出为 Excel，列名与导入模板对齐，可直接再导入 */
function handleExport() {
  if (!list.value || list.value.length === 0) {
    message.warning("当前没有可导出的 FAQ");
    return;
  }
  exporting.value = true;
  try {
    const rows = list.value.map((r) => ({
      "产品线": r.productLine || "",
      "分类": r.faqCategory || "",
      "问题": r.question || "",
      "问题别名": toSemicolonList(r.questionAlias),
      "反例问": toSemicolonList(r.negativeQuestions),
      "答案": r.answer || "",
      "操作步骤": r.answerSteps || "",
      "审核状态": reviewLabel(r.reviewStatus),
      "生效时间": r.effectiveFrom || "",
      "失效时间": r.effectiveTo || "",
      "知识库": r.kbName || "",
    }));
    const sheet = XLSX.utils.json_to_sheet(rows);
    const workbook = XLSX.utils.book_new();
    XLSX.utils.book_append_sheet(workbook, sheet, "FAQ");
    const kbName = kbList.value.find((k) => k.id === kbFilter.value)?.kbName;
    const prefix = kbName ? `${kbName}-` : "";
    XLSX.writeFile(workbook, `${prefix}FAQ-${new Date().toISOString().slice(0, 10)}.xlsx`);
    message.success(`已导出 ${rows.length} 条 FAQ`);
  } catch {
    message.error("导出失败，请稍后重试");
  } finally {
    exporting.value = false;
  }
}

onMounted(() => {
  fetchKbList();
  fetchList();
});
</script>

<style lang="less" scoped>
.faq-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;

  h2 {
    margin: 0;
    font-size: 18px;
  }
}

.answer-preview {
  color: #666;
  font-size: 13px;
}
</style>

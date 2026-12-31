<template>
  <div class="search-test-page">
    <PageBackButton fallback="/kb/list" />
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>检索测试</a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 检索输入面板 -->
    <a-card :bordered="false" style="margin-bottom: 16px">
      <a-row :gutter="16">
        <a-col :span="24">
          <a-input-search
            v-model:value="queryText"
            placeholder="输入检索 Query，测试知识库召回效果"
            size="large"
            enter-button="检索"
            @search="handleSearch"
            :loading="searching"
          />
        </a-col>
      </a-row>
      <a-row :gutter="16" style="margin-top: 12px; align-items: center">
        <a-col :span="4">
          <span style="margin-right: 6px">搜索模式</span>
          <a-select v-model:value="searchMode" style="width: 130px">
            <a-select-option value="hybrid">混合召回</a-select-option>
            <a-select-option value="vector">向量召回</a-select-option>
            <a-select-option value="keyword">BM25 关键词</a-select-option>
            <a-select-option value="title_tag">标题召回</a-select-option>
          </a-select>
        </a-col>
        <a-col :span="3">
          <a-space>
            <span>Rerank</span>
            <a-switch v-model:checked="needRerank" size="small" />
          </a-space>
        </a-col>
        <a-col :span="3">
          <a-space>
            <span>Ask</span>
            <a-switch v-model:checked="askMode" size="small" />
          </a-space>
        </a-col>
        <a-col :span="4" v-if="askMode">
          <a-space>
            <a-tooltip title="开启后同一会话的多轮对话会带入历史上下文；需服务端开启多轮开关">
              <span>多轮</span>
            </a-tooltip>
            <a-switch v-model:checked="multiTurnMode" size="small" />
            <a-button v-if="multiTurnMode" size="small" type="link" @click="newConversation">新会话</a-button>
          </a-space>
        </a-col>
        <a-col :span="3">
          <a-space>
            <span>TopK</span>
            <a-input-number v-model:value="topK" :min="1" :max="50" style="width:70px" />
          </a-space>
        </a-col>
        <a-col :span="3">
          <a-space>
            <span>阈值</span>
            <a-input-number v-model:value="threshold" :min="0" :max="1" :step="0.01" style="width:75px" />
          </a-space>
        </a-col>
        <a-col :span="5">
          <a-space>
            <span>限定文档</span>
            <a-button size="small" :disabled="askMode" @click="openItemSelector">选择文档</a-button>
            <a-badge v-if="selectedItems.length" :count="selectedItems.length" show-zero />
          </a-space>
        </a-col>
        <a-col :span="4" style="text-align: right" v-if="kbConfig">
          <a-button type="link" @click="loadKbDefaults">
            加载知识库默认值
          </a-button>
        </a-col>
      </a-row>

      <a-alert v-if="askMode && selectedItems.length" type="info" show-icon message="限定文档仅对检索模式生效；Ask 模式将检索整个知识库。" style="margin-top: 12px" />

      <!-- 高级参数折叠面板 -->
      <a-collapse
        :active-key="advancedOpen ? ['1'] : []"
        style="margin-top: 12px"
        @change="(keys) => advancedOpen = keys.length > 0"
      >
        <a-collapse-panel key="1" header="高级参数（多路召回 TopK / 融合权重 / RerankTopN）">
          <a-row :gutter="24">
            <a-col :span="8">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">向量召回 TopK</span>
                <a-input-number v-model:value="vectorTopK" :min="5" :max="100" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="8">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">BM25 召回 TopK</span>
                <a-input-number v-model:value="bm25TopK" :min="5" :max="100" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="8">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">标题召回 TopK</span>
                <a-input-number v-model:value="titleTopK" :min="0" :max="50" style="width:100%" />
              </a-space>
            </a-col>
          </a-row>

          <a-divider style="margin: 12px 0; font-size:12px; color:#999">融合权重</a-divider>

          <a-row :gutter="24">
            <a-col :span="8">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">向量权重</span>
                <a-input-number v-model:value="vectorWeight" :min="0" :max="1" :step="0.05" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="8">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">BM25 权重</span>
                <a-input-number v-model:value="bm25Weight" :min="0" :max="1" :step="0.05" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="8">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">标题权重</span>
                <a-input-number v-model:value="titleWeight" :min="0" :max="1" :step="0.05" style="width:100%" />
              </a-space>
            </a-col>
          </a-row>

          <a-row :gutter="24" style="margin-top: 12px">
            <a-col :span="8">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">Rerank TopN</span>
                <a-input-number v-model:value="rerankTopN" :min="3" :max="50" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="8">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">检索得分阈值</span>
                <a-input-number v-model:value="scoreThreshold" :min="0" :max="1" :step="0.01" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="8">
              <a-button @click="resetAdvancedParams" size="small">重置为知识库默认</a-button>
            </a-col>
          </a-row>

          <a-divider style="margin: 16px 0 12px; font-size:12px; color:#999">声明式关系增强（高级，默认关闭；检索/问答均支持）</a-divider>
          <a-alert
            v-if="askMode"
            type="info"
            show-icon
            message="关系增强会额外调用图检索并做基线去重，失败时自动降级保留基线结果；与「知识图谱」页面 ragGraphQuery 的图谱分析不同。"
            style="margin-bottom: 12px"
          />
          <a-row :gutter="24" align="middle">
            <a-col :span="6">
              <a-space>
                <span>启用关系增强</span>
                <a-switch v-model:checked="relationshipEnabled" />
              </a-space>
            </a-col>
            <a-col :span="9">
              <a-input v-model:value="relationshipNamespace" :disabled="!relationshipEnabled"
                       placeholder="来源命名空间，例如 points-prd" />
            </a-col>
            <a-col :span="9">
              <a-input v-model:value="relationshipAnchors" :disabled="!relationshipEnabled"
                       placeholder="锚点实体 ID，逗号分隔，例如 story-3" />
            </a-col>
          </a-row>
          <a-row :gutter="24" style="margin-top: 12px">
            <a-col :span="6">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">最大跳数</span>
                <a-input-number v-model:value="relationshipMaxHops" :min="1" :max="2" :disabled="!relationshipEnabled" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="6">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">邻居上限</span>
                <a-input-number v-model:value="relationshipNeighborLimit" :min="1" :max="200" :disabled="!relationshipEnabled" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="6">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">正文候选上限</span>
                <a-input-number v-model:value="relationshipChunkLimit" :min="1" :max="200" :disabled="!relationshipEnabled" style="width:100%" />
              </a-space>
            </a-col>
            <a-col :span="6">
              <a-space direction="vertical" style="width: 100%">
                <span style="font-size:12px;color:#999">关系白名单（逗号分隔，可选）</span>
                <a-input v-model:value="relationshipRelations" :disabled="!relationshipEnabled" placeholder="dependsOn, implements" />
              </a-space>
            </a-col>
          </a-row>
        </a-collapse-panel>
      </a-collapse>
    </a-card>

    <!-- Ask 模式：LLM 生成失败告警（答案为空时也要能看到原因） -->
    <a-alert
      v-if="askError"
      type="error"
      show-icon
      banner
      style="margin-bottom: 16px"
      message="AI 回答未能生成"
      :description="askError"
    />

    <!-- Ask 模式：LLM 回答卡片 -->
    <a-card
      v-if="answer"
      :title="answerSource === 'faq_direct' ? 'FAQ 标准答案' : 'AI 回答'"
      :bordered="false"
      :style="`margin-bottom: 16px; border-left: 4px solid ${answerSource === 'faq_direct' ? '#52c41a' : '#1677ff'}`"
    >
      <div class="answer-text">{{ answer }}</div>
      <!-- 答案级可信度（证据支撑度启发式估计，非事实验证） -->
      <div v-if="answerConfidence !== null && answerConfidence !== undefined" class="answer-confidence">
        <a-tooltip title="基于检索证据的相关性与充分度估计，仅表示证据支撑度，不代表答案内容已通过事实验证。">
          <span>可信度：</span>
        </a-tooltip>
        <a-tag :color="confidenceColor(answerConfidenceLevel)" size="small">
          {{ (answerConfidence * 100).toFixed(0) }}% · {{ confidenceLabel(answerConfidenceLevel) }}
        </a-tag>
        <span class="confidence-note">（证据支撑度估计，非事实验证）</span>
      </div>
      <a-alert
        v-if="groundingStatus && groundingStatus !== 'disabled'"
        :type="(groundingStatus === 'grounded' || groundingStatus === 'faq_direct') ? 'success' : 'warning'"
        show-icon
        style="margin-top: 12px"
        :message="groundingMessage(groundingStatus)"
      />
      <div v-if="citations.length > 0" class="answer-refs">
        <div class="refs-title">🔗 已链接证据：</div>
        <div v-for="citation in citations" :key="citation.citationKey" class="ref-item">
          <a-tag color="blue">[{{ citation.citationKey }}]</a-tag>
          <span class="ref-title">{{ citation.title || '无标题' }}</span>
          <a-tag :color="getScoreColor(citation.score)" size="small">{{ ((citation.score || 0) * 100).toFixed(0) }}%</a-tag>
        </div>
      </div>
      <div v-if="references.length > 0" class="answer-refs">
        <div class="refs-title">📚 参考来源：</div>
        <div v-for="(ref, i) in references" :key="i" class="ref-item">
          <span class="ref-index">{{ i + 1 }}.</span>
          <span class="ref-title">{{ ref.title || '无标题' }}</span>
          <a-tag :color="getScoreColor(ref.score)" size="small">{{ ((ref.score || 0) * 100).toFixed(0) }}%</a-tag>
        </div>
      </div>
    </a-card>

    <!-- 结果列表 -->
    <a-card :title="`检索结果 (${results.length} 条)`" :bordered="false">
      <a-empty v-if="!results.length && !searching" description="输入查询内容进行检索测试" />

      <a-list
        v-else
        :data-source="results"
        item-layout="vertical"
        :loading="searching"
      >
        <template #renderItem="{ item, index }">
          <a-list-item>
            <a-card hoverable size="small" style="width: 100%">
              <!-- 标题行 -->
              <div class="result-header">
                <div class="result-title">
                  <span class="result-rank">#{{ index + 1 }}</span>
                  <strong>{{ item.title || "无标题" }}</strong>
                  <a-tag v-if="item.knowledgeType" style="margin-left: 8px">
                    {{ item.knowledgeType === "faq" ? "FAQ" : item.knowledgeType === "image" ? "图片" : "文档" }}
                  </a-tag>
                  <a-tag v-if="item.chunkType && item.chunkType !== 'text'" color="purple" style="margin-left:4px">
                    {{ item.chunkType === 'image' ? '图片块' : item.chunkType === 'table' ? '表格块' : item.chunkType }}
                  </a-tag>
                </div>
                <div class="result-score">
                  <!-- 得分（含召回来源 tooltip） -->
                  <a-tooltip v-if="item.recallSource">
                    <template #title>{{ item.recallSource }}</template>
                    <a-tag :color="getScoreColor(item.score)">
                      融合:{{ (item.score * 100).toFixed(1) }}%
                    </a-tag>
                  </a-tooltip>
                  <a-tag v-else :color="getScoreColor(item.score)">
                    得分:{{ (item.score * 100).toFixed(1) }}%
                  </a-tag>
                  <!-- Rerank 得分 -->
                  <a-tag v-if="item.rerankScore != null" color="purple" style="margin-left:4px">
                    Rerank:{{ (item.rerankScore * 100).toFixed(1) }}%
                  </a-tag>
                  <!-- 新鲜度 -->
                  <a-tag v-if="item.freshness != null" :color="getFreshColor(item.freshness)" style="margin-left:4px">
                    新鲜度:{{ (item.freshness * 100).toFixed(0) }}%
                  </a-tag>
                  <!-- 陈旧告警 -->
                  <a-tag v-if="item.stalenessWarning" color="red" style="margin-left:4px">⚠ 内容陈旧</a-tag>
                </div>
              </div>

              <!-- 文档标题（与切片标题不同时展示） -->
              <div v-if="item.itemTitle && item.itemTitle !== item.title" class="result-item-title">
                📄 {{ item.itemTitle }}
              </div>

              <!-- 图片缩略图（整图文件 / 文档内嵌图） -->
              <div v-if="item.imageUrl" class="result-image">
                <div v-if="item.sourcePage" class="image-page-tag">第 {{ item.sourcePage }} 页图片</div>
                <a-image :src="item.imageUrl" :width="200" style="border-radius: 4px; cursor: pointer" />
              </div>

              <!-- 切片文本展示 -->
              <div class="result-chunk">
                <template v-if="item.highlights && item.highlights.length">
                  <span
                    v-for="(seg, si) in highlightText(item.snippet, item.highlights)"
                    :key="si"
                    :class="{ highlight: seg.highlight }"
                  >{{ seg.text }}</span>
                </template>
                <span v-else>{{ item.snippet }}</span>
              </div>

              <div v-if="item.relationship" class="relationship-evidence">
                <a-tag color="purple">关系增强</a-tag>
                <span v-if="item.relationship.anchor">锚点：{{ item.relationship.anchor }}</span>
                <span v-if="item.relationship.relation?.length">路径：{{ item.relationship.relation.join(' → ') }}</span>
                <span v-if="item.relationship.hop != null">{{ item.relationship.hop }} 跳</span>
                <span v-if="item.relationship.path?.length">实体：{{ item.relationship.path.join(' → ') }}</span>
              </div>

              <!-- 底部信息 -->
              <div class="result-footer">
                <div class="footer-row">
                  <!-- 切片定位 -->
                  <span v-if="item.chunkNo != null">
                    切片 {{ item.chunkNo }}<span v-if="item.totalChunksInDoc">/{{ item.totalChunksInDoc }}</span>
                  </span>
                  <a-divider type="vertical" v-if="item.chunkNo != null && (item.sourceType || item.sourceUrl)" />
                  <!-- 来源 -->
                  <span v-if="item.sourceUrl && item.sourceUrl !== item.sourceType">
                    来源: <a :href="item.sourceUrl" target="_blank">{{ item.sourceType || item.sourceUrl }}</a>
                  </span>
                  <span v-else-if="item.sourceType">来源: {{ item.sourceType }}</span>
                  <a-divider type="vertical" v-if="(item.sourceType || item.sourceUrl) && item.sourceRef" />
                  <span v-if="item.sourceRef" :title="item.sourceRef">引用: {{ item.sourceRef }}</span>
                  <a-divider type="vertical" v-if="item.sectionTitle" />
                  <span v-if="item.sectionTitle">章节: {{ item.sectionTitle }}</span>
                  <a-divider type="vertical" v-if="item.createdAt || item.ageDays != null" />
                  <!-- 时间/年龄 -->
                  <span v-if="item.ageDays != null">创建 {{ item.ageDays }} 天前</span>
                  <span v-else-if="item.createdAt">{{ item.createdAt }}</span>
                </div>
                <div class="footer-row footer-actions">
                  <a-space>
                    <a @click="openDetail(item)">查看原文</a>
                    <a-divider type="vertical" />
                    <span v-if="item.itemId" style="color:#ccc;font-size:11px">ID:{{ item.itemId }}</span>
                    <a-divider type="vertical" v-if="item.itemId" />
                    <a-tooltip title="有用">
                      <a-button size="small" type="text" @click="submitFeedback(item, 'like')" :disabled="item._feedback === 'like'">
                        <template #icon><ThumbUpOutlined /></template>
                      </a-button>
                    </a-tooltip>
                    <a-tooltip title="无用">
                      <a-button size="small" type="text" @click="openFeedbackModal(item, 'dislike')" :disabled="item._feedback === 'dislike'">
                        <template #icon><ThumbDownOutlined /></template>
                      </a-button>
                    </a-tooltip>
                    <a-tag v-if="item._feedback" color="green" style="margin: 0; font-size: 11px">已反馈·待处理</a-tag>
                  </a-space>
                </div>
              </div>
            </a-card>
          </a-list-item>
        </template>
      </a-list>
    </a-card>

    <a-modal v-model:visible="itemSelectorVisible" title="选择限定文档" width="760px" @ok="confirmItemSelection">
      <a-input-search v-model:value="itemKeyword" placeholder="按文档标题搜索" style="margin-bottom: 12px" @search="() => fetchSelectableItems(1)" />
      <a-table :columns="itemColumns" :data-source="selectableItems" :row-key="record => record.itemId" :row-selection="itemRowSelection" :pagination="itemPagination" :loading="itemLoading" @change="handleItemTableChange" size="small" />
      <template #footer>
        <a-button @click="itemSelectorVisible = false">取消</a-button>
        <a-button v-if="selectedItems.length" @click="clearSelectedItems">清空已选</a-button>
        <a-button type="primary" @click="confirmItemSelection">确定（{{ selectedItems.length }}）</a-button>
      </template>
    </a-modal>

    <!-- 原文弹窗 -->
    <a-modal
      v-model:visible="detailVisible"
      title="原文片段"
      width="720px"
      :footer="null"
    >
      <a-descriptions :column="2" size="small" style="margin-bottom: 16px">
        <a-descriptions-item label="文档">{{ currentItem?.title || "-" }}</a-descriptions-item>
        <a-descriptions-item label="章节">{{ currentItem?.sectionTitle || "-" }}</a-descriptions-item>
        <a-descriptions-item label="融合得分">
          {{ currentItem?.score ? (currentItem.score * 100).toFixed(1) + "%" : "-" }}
        </a-descriptions-item>
        <a-descriptions-item label="Rerank 得分">
          {{ currentItem?.rerankScore ? (currentItem.rerankScore * 100).toFixed(1) + "%" : "-" }}
        </a-descriptions-item>
        <a-descriptions-item label="页码">{{ currentItem?.sourcePage || "-" }}</a-descriptions-item>
        <a-descriptions-item label="切片">{{ currentItem?.chunkNo != null ? currentItem.chunkNo + (currentItem.totalChunksInDoc ? '/' + currentItem.totalChunksInDoc : '') : "-" }}</a-descriptions-item>
        <a-descriptions-item label="新鲜度">
          {{ currentItem?.freshness != null ? (currentItem.freshness * 100).toFixed(0) + "%" : "-" }}
        </a-descriptions-item>
        <a-descriptions-item label="陈旧告警">{{ currentItem?.stalenessWarning ? "⚠ 是" : "否" }}</a-descriptions-item>
        <a-descriptions-item label="来源">{{ currentItem?.sourceType || "-" }}</a-descriptions-item>
        <a-descriptions-item label="来源 URL">
          <a v-if="currentItem?.sourceUrl" :href="currentItem.sourceUrl" target="_blank">{{ currentItem.sourceUrl }}</a>
          <span v-else>-</span>
        </a-descriptions-item>
        <a-descriptions-item label="来源引用">{{ currentItem?.sourceRef || "-" }}</a-descriptions-item>
        <a-descriptions-item label="知识类型">{{ currentItem?.knowledgeType || "-" }}</a-descriptions-item>
        <a-descriptions-item label="切片类型">{{ currentItem?.chunkType || "text" }}</a-descriptions-item>
        <a-descriptions-item label="创建时间">{{ currentItem?.createdAt || "-" }}</a-descriptions-item>
        <a-descriptions-item label="已存在天数">{{ currentItem?.ageDays != null ? currentItem.ageDays + " 天" : "-" }}</a-descriptions-item>
        <a-descriptions-item label="知识对象 ID" :span="2">{{ currentItem?.itemId || "-" }}</a-descriptions-item>
      </a-descriptions>
      <div class="origin-text">{{ currentItem?.snippet }}</div>
    </a-modal>

    <!-- 反馈分类弹窗：点「无用/举报」时让用户说明原因，便于按类型分流处理 -->
    <a-modal
      v-model:visible="feedbackModalVisible"
      title="反馈这条结果"
      :confirm-loading="feedbackSubmitting"
      @ok="confirmFeedback"
      @cancel="feedbackModalVisible = false"
      ok-text="提交"
      cancel-text="取消"
    >
      <p style="color: #666; margin-bottom: 12px">请选择问题类型，我们会转给对应负责人处理：</p>
      <a-radio-group v-model:value="feedbackCategory" style="display: flex; flex-direction: column; gap: 10px">
        <a-radio value="incorrect">回答错误 — 内容与事实不符</a-radio>
        <a-radio value="irrelevant">结果不相关 — 与问题无关</a-radio>
        <a-radio value="stale">内容过时 — 信息已失效</a-radio>
        <a-radio value="missing">信息缺失 — 应有内容没有</a-radio>
        <a-radio value="source_issue">来源问题 — 链接/出处有误</a-radio>
        <a-radio value="unsafe">不安全内容 — 违规或敏感</a-radio>
      </a-radio-group>
      <a-textarea
        v-model:value="feedbackText"
        placeholder="补充说明（可选）"
        :rows="2"
        style="margin-top: 14px"
      />
    </a-modal>
  </div>
</template>

<script setup>
import { ref, onMounted } from "vue";
import { useRoute } from "vue-router";
import { message } from "ant-design-vue";
import { searchData, askData, getKbConfig, getItemList, submitFeedback as submitFeedbackApi } from "@/api";
import PageBackButton from "@/components/PageBackButton.vue";

const route = useRoute();
const kbId = ref(route.params.kbId || "");
const queryText = ref("");
const topK = ref(10);
const threshold = ref(0.7);
const searchMode = ref("hybrid");
const needRerank = ref(false);
const askMode = ref(false);
const searching = ref(false);
const results = ref([]);
const answer = ref("");
const askError = ref("");
const references = ref([]);
const citations = ref([]);
const groundingStatus = ref("");
const answerSource = ref("");
const answerConfidence = ref(null);
const answerConfidenceLevel = ref(null);
const queryLogId = ref(null);
const multiTurnMode = ref(false);
const conversationId = ref(null);
const advancedOpen = ref(false);
const kbConfig = ref(null);
const itemSelectorVisible = ref(false);
const itemLoading = ref(false);
const itemKeyword = ref("");
const selectableItems = ref([]);
const selectedItems = ref([]);
const selectedItemKeys = ref([]);
const itemPagination = ref({ current: 1, pageSize: 10, total: 0 });
const itemColumns = [
  { title: "文档名称", dataIndex: "itemTitle", key: "itemTitle" },
  { title: "状态", dataIndex: "status", key: "status", width: 100 },
];
const itemRowSelection = {
  selectedRowKeys: selectedItemKeys,
  onChange: (keys, rows) => {
    selectedItemKeys.value = keys;
    const selectedById = new Map(selectedItems.value.map(item => [item.itemId, item]));
    rows.forEach(item => selectedById.set(item.itemId, item));
    selectedItems.value = [...selectedById.values()].filter(item => keys.includes(item.itemId));
  },
};

// 高级参数（覆盖知识库默认值，null 表示不覆盖）
const vectorTopK = ref(null);
const bm25TopK = ref(null);
const titleTopK = ref(null);
const vectorWeight = ref(null);
const bm25Weight = ref(null);
const titleWeight = ref(null);
const rerankTopN = ref(null);
const scoreThreshold = ref(null);

// 声明式关系增强：默认关闭，只有显式开启且字段完整时才随普通检索发送。
const relationshipEnabled = ref(false);
const relationshipNamespace = ref("");
const relationshipAnchors = ref("");
const relationshipMaxHops = ref(1);
const relationshipNeighborLimit = ref(50);
const relationshipChunkLimit = ref(50);
const relationshipRelations = ref("");

// 详情弹窗
const detailVisible = ref(false);
const currentItem = ref(null);

/** 加载知识库配置作为默认值 */
async function loadKbConfigData() {
  try {
    const res = await getKbConfig(kbId.value);
    if (res.data.code === "200" && res.data.data) {
      kbConfig.value = res.data.data;
      loadKbDefaults();
    }
  } catch { /* 降级 */ }
}

/** 从知识库配置载入高级参数默认值 */
function loadKbDefaults() {
  const c = kbConfig.value;
  if (!c) return;
  vectorTopK.value = c.vectorTopK ?? 30;
  bm25TopK.value = c.bm25TopK ?? 30;
  titleTopK.value = c.titleTopK ?? 10;
  vectorWeight.value = c.vectorWeight ?? 0.45;
  bm25Weight.value = c.bm25Weight ?? 0.40;
  titleWeight.value = c.titleWeight ?? 0.15;
  rerankTopN.value = c.rerankTopN ?? 15;
  scoreThreshold.value = c.scoreThreshold ?? 0.30;
  topK.value = c.topN ?? 10;
  threshold.value = c.similarityThreshold ?? 0.7;
  searchMode.value = "hybrid";
  message.success("已加载知识库默认参数");
}

function resetAdvancedParams() {
  loadKbDefaults();
}

async function openItemSelector() {
  itemSelectorVisible.value = true;
  await fetchSelectableItems(1);
}

async function fetchSelectableItems(pageNo = itemPagination.value.current) {
  itemLoading.value = true;
  try {
    const res = await getItemList({
      kbId: kbId.value,
      knowledgeType: "document",
      keyword: itemKeyword.value.trim() || undefined,
      pageNo,
      pageSize: itemPagination.value.pageSize,
    });
    if (res.data.code === "200") {
      const data = res.data.data || {};
      selectableItems.value = data.list || [];
      itemPagination.value = { ...itemPagination.value, current: pageNo, total: data.total || 0 };
    }
  } catch {
    message.error("加载文档列表失败");
  } finally {
    itemLoading.value = false;
  }
}

function handleItemTableChange(pagination) {
  itemPagination.value = { ...itemPagination.value, current: pagination.current, pageSize: pagination.pageSize };
  fetchSelectableItems(pagination.current);
}

function confirmItemSelection() {
  itemSelectorVisible.value = false;
}

function clearSelectedItems() {
  selectedItems.value = [];
  selectedItemKeys.value = [];
}

function parseRelationshipExpansion() {
  if (!relationshipEnabled.value) return null;
  const sourceNamespace = relationshipNamespace.value.trim();
  const anchorEntityIds = relationshipAnchors.value.split(",").map(value => value.trim()).filter(Boolean);
  const allowedRelations = relationshipRelations.value.split(",").map(value => value.trim()).filter(Boolean);
  if (!sourceNamespace || !anchorEntityIds.length) {
    message.warning("启用关系增强时必须填写来源命名空间和至少一个锚点实体 ID");
    return undefined;
  }
  return {
    enabled: true,
    sourceNamespace,
    anchorEntityIds,
    maxHops: relationshipMaxHops.value,
    neighborLimit: relationshipNeighborLimit.value,
    chunkLimit: relationshipChunkLimit.value,
    allowedRelations,
  };
}

function toDisplayHit(hit) {
  const metadata = hit.metadata || {};
  const relationship = metadata.source === "relationship" ? {
    anchor: metadata.anchor,
    relation: Array.isArray(metadata.relation) ? metadata.relation : [],
    hop: metadata.hop,
    path: Array.isArray(metadata.path) ? metadata.path : [],
  } : null;
  return relationship ? { ...hit, relationship } : hit;
}

async function handleSearch() {
  if (!queryText.value.trim()) {
    message.warning("请输入检索内容");
    return;
  }

  searching.value = true;
  answer.value = "";
  askError.value = "";
  references.value = [];
  citations.value = [];
  groundingStatus.value = "";
  answerSource.value = "";
  answerConfidence.value = null;
  answerConfidenceLevel.value = null;
  queryLogId.value = null;
  try {
    if (askMode.value) {
      // Ask 模式：走 LLM 问答接口
      const body = {
        query: queryText.value,
        kbIds: [kbId.value],
        topK: topK.value,
        needReferences: true,
      };
      // 多轮：生成/复用 conversationId（客户端生成 UUID，服务端归属校验）
      if (multiTurnMode.value) {
        if (!conversationId.value) {
          conversationId.value = (crypto.randomUUID && crypto.randomUUID())
            || ('conv-' + Date.now() + '-' + Math.random().toString(36).slice(2));
        }
        body.conversationId = conversationId.value;
      } else {
        conversationId.value = null;
      }
      // 将检索参数通过 searchOverrides 传入
      const overrides = {};
      overrides.searchMode = searchMode.value;
      overrides.needRerank = needRerank.value;
      if (vectorTopK.value !== null) overrides.vectorTopK = vectorTopK.value;
      if (bm25TopK.value !== null) overrides.bm25TopK = bm25TopK.value;
      if (titleTopK.value !== null) overrides.titleTopK = titleTopK.value;
      if (vectorWeight.value !== null) overrides.vectorWeight = vectorWeight.value;
      if (bm25Weight.value !== null) overrides.bm25Weight = bm25Weight.value;
      if (titleWeight.value !== null) overrides.titleWeight = titleWeight.value;
      if (rerankTopN.value !== null) overrides.rerankTopN = rerankTopN.value;
      if (scoreThreshold.value !== null) overrides.scoreThreshold = scoreThreshold.value;
      const askRelationshipExpansion = parseRelationshipExpansion();
      if (askRelationshipExpansion === undefined) return;
      if (askRelationshipExpansion) overrides.relationshipExpansion = askRelationshipExpansion;
      if (Object.keys(overrides).length > 0) body.searchOverrides = overrides;
      const res = await askData(body);
      if (res.data.code === "200") {
        const data = res.data.data;
        answer.value = data.answer || "";
        // LLM 未成功生成时，明确提示原因，避免"空答案 + 只剩检索结果"被误认为检索模式
        askError.value = data.llmSuccess === false ? (data.errorMessage || "AI 回答生成失败，请检查模型配置") : "";
        references.value = data.references || [];
        citations.value = data.citations || [];
        groundingStatus.value = data.groundingStatus || "";
        answerSource.value = data.answerSource || "";
        answerConfidence.value = data.answerConfidence ?? null;
        answerConfidenceLevel.value = data.answerConfidenceLevel || null;
        results.value = data.searchResults || [];
        queryLogId.value = data.queryLogId || null;
      }
    } else {
      // Search 模式：仅检索
      const body = {
        query: queryText.value,
        knowledgeBaseIds: [kbId.value],
        limit: topK.value,
        searchMode: searchMode.value,
        needRerank: needRerank.value,
      };
      if (vectorTopK.value !== null) body.vectorTopK = vectorTopK.value;
      if (bm25TopK.value !== null) body.bm25TopK = bm25TopK.value;
      if (titleTopK.value !== null) body.titleTopK = titleTopK.value;
      if (vectorWeight.value !== null) body.vectorWeight = vectorWeight.value;
      if (bm25Weight.value !== null) body.bm25Weight = bm25Weight.value;
      if (titleWeight.value !== null) body.titleWeight = titleWeight.value;
      if (rerankTopN.value !== null) body.rerankTopN = rerankTopN.value;
      if (scoreThreshold.value !== null) body.scoreThreshold = scoreThreshold.value;
      if (selectedItemKeys.value.length) body.itemIds = selectedItemKeys.value.map(String);
      const relationshipExpansion = parseRelationshipExpansion();
      if (relationshipExpansion === undefined) return;
      if (relationshipExpansion) {
        body.relationshipExpansion = relationshipExpansion;
        // 路径证据只在结构化结果中返回，普通测试请求保持原 snippet 视图。
        body.resultView = "structured";
      }

      const res = await searchData(body);
      if (res.data.code === "200") {
        results.value = (res.data.data?.hits || []).map(toDisplayHit);
        queryLogId.value = res.data.data?.queryLogId || null;
      }
    }
  } catch {
    message.error(askMode.value ? "问答失败" : "检索失败");
  } finally {
    searching.value = false;
  }
}

function groundingMessage(status) {
  const messages = {
    grounded: "回答已链接到本次检索证据；链接不等同于事实已被语义验证。",
    partially_grounded: "回答仅部分链接到本次检索证据，请结合参考来源核验。",
    ungrounded: "回答未生成可验证的证据链接，请谨慎核验。",
    faq_direct: "命中 FAQ 标准口径，直接返回人工维护的标准答案（未经 AI 改写）。",
  };
  return messages[status] || "回答证据状态暂不可用。";
}

function getScoreColor(score) {
  if (score >= 0.9) return "green";
  if (score >= 0.7) return "blue";
  if (score >= 0.5) return "orange";
  return "red";
}

function confidenceColor(level) {
  if (level === "high") return "green";
  if (level === "medium") return "orange";
  return "red";
}

function confidenceLabel(level) {
  if (level === "high") return "高";
  if (level === "medium") return "中";
  if (level === "low") return "低";
  return "未知";
}

function newConversation() {
  conversationId.value = null;
  answer.value = "";
  references.value = [];
  citations.value = [];
}

function getFreshColor(f) {
  if (f >= 0.6) return "green";
  if (f >= 0.2) return "orange";
  return "red";
}

function highlightText(text, highlights) {
  if (!highlights?.length || !text) return [{ text, highlight: false }];

  const segments = [];
  let remaining = text;

  for (const hl of highlights) {
    const idx = remaining.toLowerCase().indexOf(hl.toLowerCase());
    if (idx >= 0) {
      if (idx > 0) segments.push({ text: remaining.substring(0, idx), highlight: false });
      segments.push({ text: remaining.substring(idx, idx + hl.length), highlight: true });
      remaining = remaining.substring(idx + hl.length);
    }
  }

  if (remaining) segments.push({ text: remaining, highlight: false });
  return segments.length > 0 ? segments : [{ text, highlight: false }];
}

function openDetail(item) {
  currentItem.value = item;
  detailVisible.value = true;
}

// 反馈分类弹窗状态
const feedbackModalVisible = ref(false);
const feedbackSubmitting = ref(false);
const feedbackCategory = ref("incorrect");
const feedbackText = ref("");
const pendingFeedback = ref(null);

function openFeedbackModal(item, type) {
  if (!queryLogId.value) {
    message.warning("缺少查询记录，请先执行一次检索/问答");
    return;
  }
  pendingFeedback.value = { item, type };
  feedbackCategory.value = "incorrect";
  feedbackText.value = "";
  feedbackModalVisible.value = true;
}

async function doSubmitFeedback(item, type, category, text) {
  if (!queryLogId.value) {
    message.warning("缺少查询记录，请先执行一次检索/问答");
    return false;
  }
  try {
    await submitFeedbackApi({
      queryLogId: queryLogId.value,
      feedbackType: type,
      category,
      feedbackText: text || "",
      relatedItemId: item?.itemId != null ? Number(item.itemId) : null,
    });
    item._feedback = type;
    return true;
  } catch {
    message.error("反馈提交失败");
    return false;
  }
}

async function submitFeedback(item, type) {
  // 点赞无需分类，直接提交
  const ok = await doSubmitFeedback(item, type, "helpful", "");
  if (ok) message.success("感谢反馈！");
}

async function confirmFeedback() {
  if (!pendingFeedback.value) return;
  feedbackSubmitting.value = true;
  const { item, type } = pendingFeedback.value;
  const ok = await doSubmitFeedback(item, type, feedbackCategory.value, feedbackText.value);
  feedbackSubmitting.value = false;
  if (ok) {
    feedbackModalVisible.value = false;
    pendingFeedback.value = null;
    message.success("已记录，我们会转给对应负责人处理");
  }
}

onMounted(() => {
  loadKbConfigData();
});
</script>

<style lang="less" scoped>
.search-test-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.answer-text {
  white-space: pre-wrap;
  line-height: 1.8;
  font-size: 14px;
  color: #333;
}

.answer-confidence {
  margin-top: 10px;
  font-size: 13px;
  color: #555;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;

  .confidence-note {
    color: #999;
    font-size: 12px;
  }
}

.answer-refs {
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid #f0f0f0;

  .refs-title {
    font-size: 13px;
    font-weight: bold;
    color: #555;
    margin-bottom: 8px;
  }

  .ref-item {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 4px 0;
    font-size: 13px;

    .ref-index {
      color: #999;
      flex-shrink: 0;
    }

    .ref-title {
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      color: #333;
    }
  }
}

.result-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;

  .result-title {
    display: flex;
    align-items: center;
    gap: 8px;

    .result-rank {
      color: #1677ff;
      font-weight: bold;
      font-size: 16px;
      min-width: 28px;
    }
  }
}

.result-image {
  margin-bottom: 8px;

  :deep(.ant-image-img) {
    max-height: 200px;
    object-fit: cover;
  }
}

.image-page-tag {
  font-size: 12px;
  color: #1890ff;
  margin-bottom: 4px;
}

.result-chunk {
  color: #333;
  line-height: 1.8;
  font-size: 14px;
  margin-bottom: 8px;
  max-height: 120px;
  overflow-y: auto;
  white-space: pre-wrap;
  word-break: break-all;

  .highlight {
    background: #ffd54f;
    padding: 0 2px;
    border-radius: 2px;
  }
}

.result-item-title {
  color: #666;
  font-size: 12px;
  margin-bottom: 8px;
  padding-left: 36px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.result-footer {
  color: #999;
  font-size: 12px;

  .footer-row {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 0;
  }

  .footer-actions {
    margin-top: 4px;
  }
}

.origin-text {
  padding: 16px;
  background: #f5f5f5;
  border-radius: 4px;
  white-space: pre-wrap;
  line-height: 1.8;
  max-height: 400px;
  overflow-y: auto;
}
</style>

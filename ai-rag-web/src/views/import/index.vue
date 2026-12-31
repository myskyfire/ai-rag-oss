<template>
  <div class="import-wizard">
    <PageBackButton :fallback="`/kb/${kbId}/items`" />
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>
        <router-link :to="`/kb/${kbId}/items`">文档列表</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>文档导入</a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 模型配置前置校验：未配置 Embedding / LLM 时禁止导入文档 -->
    <a-alert
      v-if="!modelReady"
      type="warning"
      show-icon
      style="margin-bottom: 16px"
    >
      <template #message>{{ readinessMessage }}</template>
      <template #description>
        <span>{{ readinessDescription }}</span>
        <a-button
          size="small"
          style="margin-left: 8px"
          :loading="modelReadinessLoading"
          @click="checkModelReadiness"
        >重新检查</a-button>
        <a-button
          v-if="isAdmin"
          type="link"
          size="small"
          @click="goModelConfig"
        >前往模型配置</a-button>
      </template>
    </a-alert>

    <!-- 步骤条 -->
    <a-steps :current="step" style="margin-bottom: 24px; max-width: 800px">
      <a-step title="选择文件" description="上传待处理的文档" />
      <a-step title="处理设置" description="配置分块和预处理规则" />
      <a-step title="确认导入" description="预览并开始处理" />
    </a-steps>

    <!-- Step 0: 选择文件 -->
    <div v-show="step === 0" class="step-content">
      <a-card title="导入来源" :bordered="false" style="margin-bottom: 16px">
        <a-radio-group v-model:value="importMode" button-style="solid" style="margin-bottom: 16px">
          <a-radio-button value="file">文件上传</a-radio-button>
          <a-radio-button value="url">URL 导入</a-radio-button>
        </a-radio-group>
        <a-alert v-if="importMode === 'url'" type="info" show-icon style="margin-bottom: 16px"
          message="仅支持公开可访问的 HTTP/HTTPS 单页文本或 HTML；系统会校验地址安全性、跳转、类型、超时与大小。" />
        <a-form v-if="importMode === 'url'" layout="vertical">
          <a-form-item label="URL" required>
            <a-input v-model:value="urlForm.url" placeholder="https://example.com/article" />
          </a-form-item>
          <a-form-item label="文档标题（可选）">
            <a-input v-model:value="urlForm.itemTitle" placeholder="留空时根据 URL 自动生成" />
          </a-form-item>
          <a-form-item label="描述（可选）">
            <a-textarea v-model:value="urlForm.description" :rows="2" />
          </a-form-item>
        </a-form>
        <a-upload-dragger
          v-if="importMode === 'file'"
          :disabled="!modelReady"
          v-model:fileList="fileList"
          name="file"
          :multiple="true"
          :accept="acceptTypes"
          :before-upload="onAddFile"
          :show-upload-list="false"
        >
          <p class="upload-icon">📥</p>
          <p class="upload-text">点击或拖拽文件到此区域</p>
          <p class="upload-hint">
            支持 PDF、Word、TXT、Markdown、CSV、图片（PNG/JPG/BMP/TIFF），单文件最大 20MB
          </p>
        </a-upload-dragger>

        <!-- 文件预览列表 -->
        <div v-if="importMode === 'file' && fileList.length > 0" class="file-preview-list">
          <div v-for="file in fileList" :key="file.uid" class="file-preview-item">
            <div class="file-info">
              <span class="file-icon">{{ getFileIcon(file.name) }}</span>
              <span class="file-name">{{ file.name }}</span>
              <span class="file-size">{{ formatFileSize(file.size || 0) }}</span>
            </div>
            <a-tag v-if="file.status === 'done'" color="green">已上传</a-tag>
            <a-tag v-else-if="file.status === 'error'" color="red">失败</a-tag>
            <a-tag v-else>待上传</a-tag>
            <a-button type="link" danger size="small" @click="onRemove(file)">移除</a-button>
          </div>
        </div>
      </a-card>

      <div class="step-footer">
        <a-button @click="router.back()">取消</a-button>
        <a-button
          type="primary"
          :disabled="!modelReady || (importMode === 'file' ? !fileList.length : !urlForm.url.trim())"
          @click="step = 1"
        >
          下一步：处理设置 ({{ importMode === 'file' ? fileList.length + ' 个文件' : 'URL' }})
        </a-button>
      </div>
    </div>

    <!-- Step 1: 处理设置 -->
    <div v-show="step === 1" class="step-content">
      <!-- 预设模版选择 -->
      <a-card title="选择文档处理模版" :bordered="false" style="margin-bottom: 16px">
        <a-alert
          v-if="showPresetAlert"
          type="info"
          show-icon
          closable
          style="margin-bottom: 16px"
          @close="showPresetAlert = false"
        >
          <template #message>
            根据文档类型选择对应的预设模版，系统会自动应用最合适的分块策略和检索参数。一个知识库中不同文档可选用不同模版，无需创建多个知识库。
          </template>
        </a-alert>

        <div class="preset-grid">
          <div
            v-for="tpl in presets"
            :key="tpl.key"
            class="preset-card"
            :class="{ selected: selectedPreset === tpl.key }"
            @click="selectPreset(tpl)"
          >
            <div class="preset-card-header">
              <span class="preset-card-icon">{{ tpl.icon }}</span>
              <span class="preset-card-name">{{ tpl.name }}</span>
              <a-checkbox
                :checked="selectedPreset === tpl.key"
                class="preset-card-check"
                @click.stop
              />
            </div>
            <div class="preset-card-body">
              <p class="preset-card-desc">{{ tpl.description }}</p>
              <div class="preset-card-tags" v-if="tpl.fileTypes && tpl.fileTypes.length">
                <a-tag v-for="ext in tpl.fileTypes" :key="ext" size="small" class="preset-file-tag">
                  .{{ ext }}
                </a-tag>
              </div>
            </div>
            <div class="preset-card-footer" v-if="tpl.params">
              <a-space :size="4" wrap>
                <a-tag size="small" color="blue">分块 {{ tpl.params.chunkSize }}字符</a-tag>
                <a-tag size="small" color="purple">{{ chunkStrategyLabels[tpl.params.chunkStrategy] || tpl.params.chunkStrategy }}</a-tag>
                <a-tag size="small" color="orange">{{ searchModeLabels[tpl.params.searchMode] || tpl.params.searchMode }}</a-tag>
              </a-space>
            </div>
          </div>
        </div>

        <div class="preset-status-bar">
          <template v-if="selectedPreset">
            <a-tag color="blue" size="small">
              <template #icon>✅</template>
              已选择「{{ selectedPresetName }}」
            </a-tag>
            <span style="margin-left: 8px; color: #666; font-size: 12px;">
              分块策略与检索参数将从该模版自动加载，下方"参数预览"可查看详情
            </span>
          </template>
          <template v-else>
            <a-tag size="small" style="border: 1px dashed #d9d9d9; background: #fafafa; color: #999;">
              未选择模版 — 将使用知识库默认参数
            </a-tag>
          </template>
        </div>
      </a-card>

      <!-- 参数预览卡片（选中模版后展示详细参数） -->
      <template v-if="selectedPreset">
        <a-card title="模版参数预览" :bordered="false" style="margin-bottom: 16px">
          <template #extra>
            <a-tag color="blue" size="small">{{ selectedPresetName }}</a-tag>
          </template>
          <a-row :gutter="[16, 12]">
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">分块策略</span>
                <span class="param-value">{{ chunkStrategyLabels[effectiveParams.chunkStrategy] || effectiveParams.chunkStrategy || '-' }}</span>
              </div>
            </a-col>
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">分块大小</span>
                <span class="param-value">{{ effectiveParams.chunkSize || '-' }} 字符</span>
              </div>
            </a-col>
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">重叠度</span>
                <span class="param-value">{{ effectiveParams.chunkOverlap || '-' }} 字符</span>
              </div>
            </a-col>
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">清洗程度</span>
                <span class="param-value">{{ cleanLevelLabels[effectiveParams.cleanLevel] || effectiveParams.cleanLevel || '-' }}</span>
              </div>
            </a-col>
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">检索模式</span>
                <span class="param-value">{{ searchModeLabels[effectiveParams.searchMode] || effectiveParams.searchMode || '-' }}</span>
              </div>
            </a-col>
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">候选集 / Rerank TopN</span>
                <span class="param-value">v{{ effectiveParams.vectorTopK || '-' }} + bm{{ effectiveParams.bm25TopK || '-' }} → {{ effectiveParams.rerankTopN || '-' }}</span>
              </div>
            </a-col>
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">融合权重</span>
                <span class="param-value">
                  v:{{ (effectiveParams.vectorWeight || 0).toFixed(2) }}
                  | b:{{ (effectiveParams.bm25Weight || 0).toFixed(2) }}
                  | t:{{ (effectiveParams.titleWeight || 0).toFixed(2) }}
                </span>
              </div>
            </a-col>
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">得分阈值 / 回答温度</span>
                <span class="param-value">{{ effectiveParams.scoreThreshold || '-' }} / {{ effectiveParams.temperature || '-' }}</span>
              </div>
            </a-col>
            <a-col :span="8">
              <div class="param-item">
                <span class="param-label">上下文窗口</span>
                <span class="param-value">Top{{ effectiveParams.contextLimit || '-' }} / {{ effectiveParams.contextMaxTokens || '-' }} tokens</span>
              </div>
            </a-col>
          </a-row>
          <!-- 是否有自定义修改的标记 -->
          <div v-if="hasOverrides" style="margin-top: 12px">
            <a-tag color="orange" size="small">
              <template #icon>⚙️</template>
              已自定义 {{ overrideCount }} 项参数
            </a-tag>
          </div>
        </a-card>

        <!-- 高级参数微调（可折叠） -->
        <a-card :bordered="false" style="margin-bottom: 16px" class="advanced-card">
          <div class="advanced-toggle" @click="advancedOpen = !advancedOpen">
            <span class="advanced-toggle-icon">{{ advancedOpen ? '▼' : '▶' }}</span>
            <span class="advanced-toggle-text">高级参数微调</span>
            <span class="advanced-toggle-hint">基于「{{ selectedPresetName }}」模版，可手动覆盖默认值</span>
            <a-tag v-if="hasOverrides" color="orange" size="small" style="margin-left: 8px">{{ overrideCount }} 项已修改</a-tag>
          </div>

          <div v-show="advancedOpen" class="advanced-body">
            <a-alert
              type="info"
              show-icon
              style="margin-bottom: 16px"
              message="修改项将覆盖模版默认值，未修改的项保持模版默认。修改仅在本次导入生效。"
            />

            <!-- 分块参数 -->
            <div class="advanced-group">
              <div class="advanced-group-title">📦 分块参数</div>
              <div v-if="overrideParams.chunkStrategy === 'semantic'" style="margin-bottom: 10px; font-size: 12px; color: #faad14;">
                语义分块由知识库配置中的「文件处理模型」判定话题边界；未开启或模型不可用时自动降级为段落分块。
              </div>
              <a-row :gutter="[16, 12]">
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">分块策略</label>
                    <a-select
                      v-model:value="overrideParams.chunkStrategy"
                      size="small"
                      style="width: 100%"
                      :options="chunkStrategyOptions"
                    />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">分块大小（字符）</label>
                    <a-input-number v-model:value="overrideParams.chunkSize" size="small" :min="100" :max="10000" :step="100" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">重叠度（字符）</label>
                    <a-input-number v-model:value="overrideParams.chunkOverlap" size="small" :min="0" :max="2000" :step="50" style="width: 100%" />
                  </div>
                </a-col>
              </a-row>
            </div>

            <!-- 清洗参数 -->
            <div class="advanced-group">
              <div class="advanced-group-title">🧹 清洗参数</div>
              <a-row :gutter="[16, 8]">
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">清洗程度</label>
                    <a-select
                      v-model:value="overrideParams.cleanLevel"
                      size="small"
                      style="width: 100%"
                      :options="cleanLevelOptions"
                    />
                  </div>
                </a-col>
                <a-col :span="16">
                  <div class="advanced-field">
                    <label class="advanced-label">清洗开关</label>
                    <a-space wrap :size="4">
                      <a-checkbox v-model:checked="overrideParams.removeHeadersFooters">去页眉页脚</a-checkbox>
                      <a-checkbox v-model:checked="overrideParams.removeTocNoise">去目录噪音</a-checkbox>
                      <a-checkbox v-model:checked="overrideParams.fixBrokenLines">修复断行</a-checkbox>
                      <a-checkbox v-model:checked="overrideParams.unifyFullwidthChars">统一全角字符</a-checkbox>
                      <a-checkbox v-model:checked="overrideParams.removeDuplicateParagraphs">去除重复段落</a-checkbox>
                      <a-checkbox v-model:checked="overrideParams.normalizeListMarkers">规范化列表标记</a-checkbox>
                      <a-checkbox v-model:checked="overrideParams.removeSpecialSymbols">去除特殊符号</a-checkbox>
                      <a-checkbox v-model:checked="overrideParams.titlePriorityEnabled">标题优先</a-checkbox>
                    </a-space>
                  </div>
                </a-col>
              </a-row>
            </div>

            <!-- 检索参数 -->
            <div class="advanced-group">
              <div class="advanced-group-title">🔍 检索参数</div>
              <a-row :gutter="[16, 12]">
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">检索模式</label>
                    <a-select
                      v-model:value="overrideParams.searchMode"
                      size="small"
                      style="width: 100%"
                      :options="searchModeOptions"
                    />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">Vector TopK</label>
                    <a-input-number v-model:value="overrideParams.vectorTopK" size="small" :min="1" :max="100" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">BM25 TopK</label>
                    <a-input-number v-model:value="overrideParams.bm25TopK" size="small" :min="1" :max="100" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">标题 TopK</label>
                    <a-input-number v-model:value="overrideParams.titleTopK" size="small" :min="0" :max="50" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">Rerank TopN</label>
                    <a-input-number v-model:value="overrideParams.rerankTopN" size="small" :min="1" :max="50" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">多命中加权</label>
                    <a-input-number v-model:value="overrideParams.multiHitBonus" size="small" :min="0" :max="1" :step="0.05" style="width: 100%" />
                  </div>
                </a-col>
              </a-row>
              <a-row :gutter="[16, 12]" style="margin-top: 8px">
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">向量权重</label>
                    <a-input-number v-model:value="overrideParams.vectorWeight" size="small" :min="0" :max="1" :step="0.05" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">BM25 权重</label>
                    <a-input-number v-model:value="overrideParams.bm25Weight" size="small" :min="0" :max="1" :step="0.05" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">标题权重</label>
                    <a-input-number v-model:value="overrideParams.titleWeight" size="small" :min="0" :max="1" :step="0.05" style="width: 100%" />
                  </div>
                </a-col>
              </a-row>
            </div>

            <!-- 回答参数 -->
            <div class="advanced-group">
              <div class="advanced-group-title">💬 回答参数</div>
              <a-row :gutter="[16, 12]">
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">得分阈值</label>
                    <a-input-number v-model:value="overrideParams.scoreThreshold" size="small" :min="0" :max="1" :step="0.05" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">回答温度</label>
                    <a-input-number v-model:value="overrideParams.temperature" size="small" :min="0" :max="2" :step="0.05" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">拒答阈值</label>
                    <a-input-number v-model:value="overrideParams.refuseThreshold" size="small" :min="0" :max="1" :step="0.05" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">上下文条数限制</label>
                    <a-input-number v-model:value="overrideParams.contextLimit" size="small" :min="1" :max="50" style="width: 100%" />
                  </div>
                </a-col>
                <a-col :span="8">
                  <div class="advanced-field">
                    <label class="advanced-label">上下文最大 Token</label>
                    <a-input-number v-model:value="overrideParams.contextMaxTokens" size="small" :min="256" :max="32768" :step="512" style="width: 100%" />
                  </div>
                </a-col>
              </a-row>
            </div>

            <!-- 操作栏 -->
            <div class="advanced-actions">
              <a-button size="small" @click="resetOverrides" :disabled="!hasOverrides">
                ↻ 重置为「{{ selectedPresetName }}」默认值
              </a-button>
              <span v-if="hasOverrides" class="advanced-note">
                共修改 {{ overrideCount }} 项，未修改项保持模版默认
              </span>
            </div>
          </div>
        </a-card>
      </template>

      <div class="step-footer">
        <a-button @click="step = 0">上一步</a-button>
        <a-button type="primary" :loading="previewLoading" :disabled="!modelReady" @click="runPreview">
          {{ previewLoading ? '正在解析预览…' : '下一步：确认导入' }}
        </a-button>
      </div>
    </div>

    <!-- Step 2: 确认导入 -->
    <div v-show="step === 2" class="step-content">
      <!-- 真实解析预览结果 -->
      <a-card title="真实解析预览" :bordered="false" style="margin-bottom: 16px">
        <template #extra>
          <a-tag v-if="previewDecision === 'pass'" color="green">通过</a-tag>
          <a-tag v-else-if="previewDecision === 'warn'" color="orange">有告警</a-tag>
          <a-tag v-else-if="previewDecision === 'block'" color="red">被阻断</a-tag>
          <a-tag v-else color="default">预览中</a-tag>
        </template>
        <a-spin :spinning="previewLoading">
          <a-alert v-if="previewError" type="error" show-icon style="margin-bottom: 16px" :message="previewError" />
          <template v-if="previewSummary">
            <a-descriptions :column="2" size="small" style="margin-bottom: 16px">
              <a-descriptions-item label="解析器">{{ previewSummary.parser?.name || '-' }}</a-descriptions-item>
              <a-descriptions-item label="正文长度">{{ previewContent.charCount ?? '-' }} 字符</a-descriptions-item>
              <a-descriptions-item label="页数 / 章节">{{ previewContent.pageCount ?? 0 }} / {{ previewContent.sectionCount ?? 0 }}</a-descriptions-item>
              <a-descriptions-item label="表格 / 图片">{{ previewContent.tableCount ?? 0 }} / {{ previewContent.imageCount ?? 0 }}</a-descriptions-item>
              <a-descriptions-item label="预计分块数">{{ previewChunks.estimatedCount ?? '-' }}</a-descriptions-item>
              <a-descriptions-item label="质量分">{{ previewQuality.score ?? '-' }}</a-descriptions-item>
            </a-descriptions>

            <div v-if="previewWarnings.length" style="margin-bottom: 12px">
              <div class="advanced-group-title">⚠️ 质量告警</div>
              <a-list size="small" :data-source="previewWarnings" bordered>
                <template #renderItem="{ item }">
                  <a-list-item>
                    <a-tag :color="item.severity === 'error' ? 'red' : 'orange'" size="small">{{ item.ruleId }}</a-tag>
                    {{ item.message }}
                  </a-list-item>
                </template>
              </a-list>
            </div>

            <div v-if="previewChunks.samples && previewChunks.samples.length">
              <div class="advanced-group-title">📄 分块样例</div>
              <div v-for="sample in previewChunks.samples" :key="sample.chunkNo" class="preview-chunk-sample">
                <span class="preview-chunk-no">#{{ sample.chunkNo }}</span>
                <span class="preview-chunk-meta">{{ sample.charCount }} 字符</span>
                <p class="preview-chunk-text">{{ sample.text }}</p>
              </div>
            </div>
          </template>
          <a-empty v-else-if="!previewLoading" description="暂无预览结果" />
        </a-spin>
      </a-card>

      <a-card title="导入信息" :bordered="false" style="margin-bottom: 16px">
        <a-descriptions :column="2" size="small" style="margin-bottom: 16px">
          <a-descriptions-item label="知识库">{{ kbCode }}</a-descriptions-item>
          <a-descriptions-item label="文件数">{{ fileList.length }}</a-descriptions-item>
          <a-descriptions-item label="处理模版">
            <a-tag v-if="selectedPreset" color="blue">{{ selectedPresetName }}</a-tag>
            <span v-else style="color:#999">未选择（使用 KB 默认参数）</span>
          </a-descriptions-item>
          <a-descriptions-item label="分块策略">
            {{ effectiveParams.chunkStrategy || ' 默认' }}
          </a-descriptions-item>
          <template v-if="hasOverrides">
            <a-descriptions-item label="自定义参数" :span="2">
              <a-tag color="orange" size="small">⚙️ {{ overrideCount }} 项已覆盖</a-tag>
              <span style="margin-left: 8px; font-size: 12px; color: #999;">
                自定义值优先于模版默认值
              </span>
            </a-descriptions-item>
          </template>
        </a-descriptions>

        <a-table
          :columns="previewColumns"
          :data-source="fileList"
          :pagination="false"
          size="small"
          row-key="uid"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'name'">
              <span>{{ getFileIcon(record.name) }} {{ record.name }}</span>
            </template>
            <template v-if="column.key === 'size'">
              {{ formatFileSize(record.size || 0) }}
            </template>
            <template v-if="column.key === 'preset'">
              <span v-if="selectedPreset">
                <a-tag color="blue" size="small">{{ selectedPresetName }}</a-tag>
                <a-tag v-if="hasOverrides" color="orange" size="small" style="margin-left: 4px">⚙{{ overrideCount }}</a-tag>
              </span>
              <span v-else style="color:#999;font-size:12px">默认参数</span>
            </template>
          </template>
        </a-table>
      </a-card>

      <div class="step-footer">
        <a-button @click="step = 1">上一步</a-button>
        <a-button
          type="primary"
          :loading="confirmLoading"
          :disabled="!modelReady || previewDecision === 'block'"
          @click="handleConfirm"
        >
          {{ previewDecision === 'block' ? '预览被阻断，需管理员授权' : `开始导入 (${importMode === 'file' ? fileList.length + ' 个文件' : 'URL'})` }}
        </a-button>
      </div>
    </div>

    <!-- 上传任务面板：实时展示各文档的解析阶段进度 -->
    <UploadProgressPanel ref="progressPanelRef" :item-ids="uploadedItemIds" />

    <!-- 方案乙：上传后预审确认卡（命中扫描问题时弹出） -->
    <ScanConfirmModal
      :visible="scanConfirmVisible"
      :report="scanConfirmReport"
      :file-name="scanConfirmFileName"
      :loading="scanConfirmLoading"
      @confirm="onScanContinue"
      @cancel="onScanCancel"
    />
  </div>
</template>

<script setup>
import { ref, reactive, computed, watch, onMounted } from "vue";
import UploadProgressPanel from "@/components/UploadProgressPanel.vue";
import PageBackButton from "@/components/PageBackButton.vue";
import { useRoute, useRouter } from "vue-router";
import { message } from "ant-design-vue";
import SparkMD5 from "spark-md5";
import ScanConfirmModal from "@/components/ScanConfirmModal.vue";
import { uploadFile, getPresets, importUrlItem, previewFile, previewUrl, previewText, commitImportPreview, checkDuplicate, confirmScan } from "@/api";
import { useModelConfigGuard } from "@/composables/useModelConfigGuard";

const route = useRoute();
const router = useRouter();
const kbId = route.params.kbId;
const parentId = route.query.parentId;

// 文档格式对齐 WeKnora（44 种），后端 FileSecurityValidator 白名单与 Python 解析器均已覆盖
const acceptTypes = ".pdf,.doc,.docx,.docm,.odt,.rtf,.epub,.txt,.md,.markdown,.html,.htm,.mhtml,.xmind,.png,.jpg,.jpeg,.gif,.bmp,.tiff,.tif,.webp,.csv,.xlsx,.xls,.xlsm,.ods,.pptx,.ppt,.pptm,.odp,.json,.mp3,.wav,.m4a,.flac,.ogg,.aac";
const step = ref(0);
const importMode = ref("file");
const urlForm = reactive({ url: "", itemTitle: "", description: "" });
const fileList = ref([]);
const confirmLoading = ref(false);
const progressPanelRef = ref(null);
const uploadedItemIds = ref([]);

// ===== 方案乙：上传后预审确认卡状态 =====
const scanConfirmVisible = ref(false);
const scanConfirmReport = ref(null);
const scanConfirmFileName = ref("");
const scanConfirmLoading = ref(false);

/** 计算文件 MD5（与后端 contentHash 对齐），用于上传前重复硬卡。 */
function computeFileMd5(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = (e) => {
      try { resolve(SparkMD5.hashBinary(e.target.result)); }
      catch (err) { reject(err); }
    };
    reader.onerror = reject;
    reader.readAsBinaryString(file);
  });
}

/** 确认卡「继续」：调后端 confirmScan(continue)，落库条目按角色进入入库或审批。 */
async function onScanContinue() {
  const itemId = scanConfirmReport.value?.itemId;
  if (!itemId) { scanConfirmVisible.value = false; return; }
  scanConfirmLoading.value = true;
  try {
    await confirmScan(itemId, "continue");
    message.success("已确认继续，文档将按流程处理");
    uploadedItemIds.value.push(Number(itemId));
    progressPanelRef.value?.open();
    scanConfirmVisible.value = false;
  } catch (error) {
    message.error("确认失败：" + (error.response?.data?.message || error.message));
  } finally {
    scanConfirmLoading.value = false;
  }
}

/** 确认卡「取消上传」：调后端 confirmScan(cancel)，退回草稿并清理对象。 */
async function onScanCancel() {
  const itemId = scanConfirmReport.value?.itemId;
  if (!itemId) { scanConfirmVisible.value = false; return; }
  scanConfirmLoading.value = true;
  try {
    await confirmScan(itemId, "cancel");
    message.info("已取消，文档退回草稿并清理已上传文件");
    scanConfirmVisible.value = false;
  } catch (error) {
    message.error("取消失败：" + (error.response?.data?.message || error.message));
  } finally {
    scanConfirmLoading.value = false;
  }
}

// 模型配置前置校验：导入文档前必须已配置 Embedding 与 LLM 模型
const {
  loading: modelReadinessLoading,
  checked: modelReadinessChecked,
  checkError: modelReadinessError,
  missingLabels: modelMissingLabels,
  ready: modelReady,
  checkModelReadiness,
  isAdmin,
  handleMissing,
  checkAndHandle,
} = useModelConfigGuard();

function goModelConfig() {
  handleMissing(router, kbId, { from: "import" });
}

const readinessMessage = computed(() => {
  if (modelReadinessLoading.value && !modelReadinessChecked.value) return "正在检查模型配置…";
  return "模型配置未完成，暂不能导入文档";
});

const readinessDescription = computed(() => {
  if (modelReadinessError.value) {
    return `模型配置读取失败：${modelReadinessError.value}。请确认后端服务正常后重试。`;
  }
  if (!modelReadinessChecked.value) return "正在从系统设置读取模型状态，请稍候…";
  const missing = modelMissingLabels.value;
  if (!missing) return "";
  const tip = isAdmin.value
    ? "请在「系统设置 → 模型配置」中完成配置后再导入。"
    : "请联系管理员在「系统设置 → 模型配置」中完成配置后再导入。";
  return `缺少已配置密钥的模型：${missing}。${tip}`;
});

// 真实解析预览状态
const previewLoading = ref(false);
const preview = ref(null);       // { previewId, status, resultSummary, ... }
const previewError = ref("");

// 预览结果解析
const previewSummary = computed(() => {
  if (!preview.value || !preview.value.resultSummaryJson) return null;
  try {
    return typeof preview.value.resultSummaryJson === "string"
      ? JSON.parse(preview.value.resultSummaryJson)
      : preview.value.resultSummaryJson;
  } catch {
    return null;
  }
});
const previewDecision = computed(() => previewSummary.value?.decision || "");
const previewChunks = computed(() => previewSummary.value?.chunks || {});
const previewQuality = computed(() => previewSummary.value?.quality || {});
const previewContent = computed(() => previewSummary.value?.content || {});
const previewWarnings = computed(() => previewQuality.value?.warnings || []);
const previewErrors = computed(() => previewQuality.value?.errors || []);

const presets = ref([]);
const selectedPreset = ref("");
const selectedPresetName = ref("");
const showPresetAlert = ref(true);
const advancedOpen = ref(false);

// 模版原始参数快照（用于对比是否修改），选中模版时快照
const presetOriginalParams = ref({});

// 用户手动覆盖的参数（选中模版时自动填充模版默认值）
// 值与 presetOriginalParams 不同的 = 用户修改过
const overrideParams = reactive({
  chunkStrategy: null,
  chunkSize: null,
  chunkOverlap: null,
  cleanLevel: null,
  removeHeadersFooters: null,
  removeTocNoise: null,
  fixBrokenLines: null,
  unifyFullwidthChars: null,
  removeDuplicateParagraphs: null,
  normalizeListMarkers: null,
  removeSpecialSymbols: null,
  titlePriorityEnabled: null,
  searchMode: null,
  vectorTopK: null,
  bm25TopK: null,
  titleTopK: null,
  vectorWeight: null,
  bm25Weight: null,
  titleWeight: null,
  multiHitBonus: null,
  rerankTopN: null,
  scoreThreshold: null,
  contextLimit: null,
  contextMaxTokens: null,
  temperature: null,
  refuseThreshold: null,
});

// 标签映射
const chunkStrategyLabels = {
  title: "标题优先分块", paragraph: "段落分块", faq: "FAQ 分块",
  table_first: "表格优先", general: "通用分块", semantic: "语义分块",
};
const searchModeLabels = {
  hybrid: "混合检索", keyword: "关键词优先", vector: "向量优先",
};
const cleanLevelLabels = {
  strict: "严格清洗", standard: "标准清洗", light: "轻度清洗",
};

// 下拉框选项
const chunkStrategyOptions = [
  { value: "title", label: "标题优先分块" },
  { value: "paragraph", label: "段落分块" },
  { value: "faq", label: "FAQ 分块" },
  { value: "table_first", label: "表格优先" },
  { value: "general", label: "通用分块" },
  { value: "semantic", label: "语义分块（需开启语义分块并配置模型）" },
];
const searchModeOptions = [
  { value: "hybrid", label: "混合检索" },
  { value: "keyword", label: "关键词优先" },
  { value: "vector", label: "向量优先" },
];
const cleanLevelOptions = [
  { value: "strict", label: "严格清洗" },
  { value: "standard", label: "标准清洗" },
  { value: "light", label: "轻度清洗" },
];

// 当前选中的预设参数
const activePresetParams = computed(() => {
  const tpl = presets.value.find(p => p.key === selectedPreset.value);
  return tpl ? tpl.params : null;
});

// 合并预设默认值和用户覆盖的最终参数（用于预览显示）
const effectiveParams = computed(() => {
  const preset = activePresetParams.value || {};
  const result = { ...preset };
  for (const key of Object.keys(overrideParams)) {
    if (overrideParams[key] != null) {
      result[key] = overrideParams[key];
    }
  }
  return result;
});

// 统计用户修改了多少项（与模版原始值不同的非 null 项）
const overrideCount = computed(() => {
  const orig = presetOriginalParams.value || {};
  let count = 0;
  for (const key of Object.keys(overrideParams)) {
    const val = overrideParams[key];
    if (val == null) continue;
    if (!(key in orig) || val !== orig[key]) {
      count++;
    }
  }
  return count;
});

const hasOverrides = computed(() => overrideCount.value > 0);

// 只提取用户真正覆盖的参数（与模版原始值不同且非 null 的）
function getOverrideSnapshot() {
  const orig = presetOriginalParams.value || {};
  const snapshot = {};
  for (const key of Object.keys(overrideParams)) {
    const val = overrideParams[key];
    if (val == null) continue;
    if (!(key in orig) || val !== orig[key]) {
      snapshot[key] = val;
    }
  }
  return Object.keys(snapshot).length > 0 ? snapshot : null;
}

function resetOverrides() {
  // 重置为模版原始值
  const orig = presetOriginalParams.value || {};
  for (const key of Object.keys(overrideParams)) {
    overrideParams[key] = key in orig ? orig[key] : null;
  }
}

// 选中模版时自动填充模版参数到高级编辑区
watch(selectedPreset, (newVal) => {
  if (newVal && activePresetParams.value) {
    const params = activePresetParams.value;
    // 快照原始值
    presetOriginalParams.value = { ...params };
    // 填充到编辑器
    for (const key of Object.keys(overrideParams)) {
      overrideParams[key] = key in params ? params[key] : null;
    }
    advancedOpen.value = false;
  } else {
    presetOriginalParams.value = {};
    advancedOpen.value = false;
    // 清空编辑器
    for (const key of Object.keys(overrideParams)) {
      overrideParams[key] = null;
    }
  }
});

const previewColumns = [
  { title: "文件名", key: "name", dataIndex: "name" },
  { title: "大小", key: "size" },
  { title: "处理模版", key: "preset" },
];

const MAX_UPLOAD_MB = 300;

function onAddFile(file) {
  if (file.size / 1024 / 1024 > MAX_UPLOAD_MB) {
    message.error(`文件大小不能超过 ${MAX_UPLOAD_MB}MB`);
    return false;
  }
  fileList.value.push({
    uid: file.uid,
    name: file.name,
    size: file.size,
    status: "pending",
    originFileObj: file,
  });
  return false;
}

function onRemove(file) {
  const idx = fileList.value.findIndex((f) => f.uid === file.uid);
  if (idx > -1) fileList.value.splice(idx, 1);
}

function getFileIcon(name) {
  const ext = (name || "").split(".").pop().toLowerCase();
  const icons = {
    pdf: "📄", doc: "📄", docx: "📄",
    txt: "📃", md: "📃", csv: "📊",
    png: "🖼️", jpg: "🖼️", jpeg: "🖼️",
    bmp: "🖼️", tiff: "🖼️", tif: "🖼️",
  };
  return icons[ext] || "📄";
}

function selectPreset(tpl) {
  if (selectedPreset.value === tpl.key) {
    selectedPreset.value = "";
    selectedPresetName.value = "";
  } else {
    selectedPreset.value = tpl.key;
    selectedPresetName.value = tpl.name;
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

function isImageFile(file) {
  const ext = (file.name || "").split(".").pop()?.toLowerCase();
  return ["png", "jpg", "jpeg", "gif", "bmp", "tiff", "tif", "webp"].includes(ext);
}

function formatFileSize(bytes) {
  if (bytes === 0) return "0 B";
  const k = 1024;
  const sizes = ["B", "KB", "MB", "GB"];
  const i = Math.floor(Math.log(bytes) / Math.log(k));
  return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + " " + sizes[i];
}

async function runPreview() {
  previewLoading.value = true;
  previewError.value = "";
  preview.value = null;
  try {
    if (importMode.value === "url") {
      const res = await previewUrl({
        kbId: Number(kbId),
        url: urlForm.url.trim(),
        configSnapshotJson: buildConfigSnapshot(),
      });
      preview.value = res.data?.data;
    } else {
      const file = fileList.value[0]?.originFileObj;
      if (!file) {
        previewError.value = "请先选择文件";
        previewLoading.value = false;
        return;
      }
      if (file.size > 20 * 1024 * 1024) {
        previewError.value = "解析预览仅支持 20MB 以内文件，大文件请直接导入（跳过预览）";
        previewLoading.value = false;
        return;
      }
      const formData = new FormData();
      formData.append("file", file);
      formData.append("kbId", String(kbId));
      formData.append("parseMode", isImageFile(file) ? "mixed" : "text");
      formData.append("configSnapshotJson", buildConfigSnapshot());
      const res = await previewFile(formData);
      preview.value = res.data?.data;
    }
    if (preview.value?.status === "failed") {
      previewError.value = "解析预览失败，请调整文件或重试";
    }
    step.value = 2;
  } catch (error) {
    previewError.value = error.response?.data?.message || "解析预览失败";
  } finally {
    previewLoading.value = false;
  }
}

function buildConfigSnapshot() {
  const snapshot = { ...effectiveParams.value };
  // 仅保留 Python 预览识别的分块关键字段，避免无关参数透传
  // 必须返回 JSON 字符串：FormData.append(object) 会被浏览器转成 "[object Object]"，
  // 写进后端 MySQL JSON 列会报 Invalid JSON text，导致 500。
  return JSON.stringify({
    chunkStrategy: snapshot.chunkStrategy,
    chunkSize: snapshot.chunkSize,
    overlapSize: snapshot.chunkOverlap,
    chunkSeparator: snapshot.chunkSeparator,
    tableChunkStrategy: snapshot.tableChunkStrategy,
    faqChunkStrategy: snapshot.faqChunkStrategy,
    titlePriorityEnabled: snapshot.titlePriorityEnabled,
    // 清洗开关：模板 light/standard/strict 的取值随 effectiveParams 下发，
    // Python cleaner_service 按这些布尔值决定是否执行对应清洗步骤。
    cleanLevel: snapshot.cleanLevel,
    removeHeadersFooters: snapshot.removeHeadersFooters,
    removeTocNoise: snapshot.removeTocNoise,
    fixBrokenLines: snapshot.fixBrokenLines,
    unifyFullwidthChars: snapshot.unifyFullwidthChars,
    removeSpecialSymbols: snapshot.removeSpecialSymbols,
    normalizeListMarkers: snapshot.normalizeListMarkers,
    removeDuplicateParagraphs: snapshot.removeDuplicateParagraphs,
  });
}

async function handleConfirm() {
  // 提交前再次校验，避免页面停留期间模型配置被禁用或删除
  const readyNow = await checkModelReadiness();
  if (!readyNow) {
    await handleMissing(router, kbId, { from: "import" });
    return;
  }
  confirmLoading.value = true;
  // 存在真实预览草稿时，走 preview → commit 链路
  if (preview.value && preview.value.id && preview.value.status !== "blocked") {
    try {
      const commitRes = await commitImportPreview(preview.value.id, {
        itemTitle: importMode.value === "url" ? (urlForm.itemTitle.trim() || undefined) : fileList.value[0]?.name,
        description: importMode.value === "url" ? (urlForm.description.trim() || undefined) : undefined,
        knowledgeType: importMode.value === "url" ? "document" : (isImageFile(fileList.value[0]) ? "image" : "document"),
        parentId: parentId ? Number(parentId) : undefined,
      });
      const commitItemId = commitRes?.data?.data?.resourceId || commitRes?.data?.data?.task?.taskId;
      if (commitItemId) uploadedItemIds.value.push(Number(commitItemId));
      message.success("已受理导入，正在后台处理");
      progressPanelRef.value?.open();
    } catch (error) {
      message.error(error.response?.data?.message || "导入失败");
    } finally {
      confirmLoading.value = false;
    }
    return;
  }
  if (importMode.value === "url") {
    try {
      const urlRes = await importUrlItem({
        kbId: Number(kbId),
        url: urlForm.url.trim(),
        itemTitle: urlForm.itemTitle.trim() || undefined,
        description: urlForm.description.trim() || undefined,
        knowledgeType: "document",
        parentId: parentId ? Number(parentId) : undefined,
      });
      const urlItemId = urlRes?.data?.data?.resourceId || urlRes?.data?.data?.task?.taskId;
      if (urlItemId) uploadedItemIds.value.push(Number(urlItemId));
      message.success("URL 已受理导入，正在后台处理");
      progressPanelRef.value?.open();
    } catch (error) {
      message.error(error.response?.data?.message || "URL 导入失败");
    } finally {
      confirmLoading.value = false;
    }
    return;
  }
  let successCount = 0;
  let duplicateCount = 0;
  const pendingConfirmations = [];
  for (const item of fileList.value) {
    const file = item.originFileObj;
    if (!file) { item.status = "error"; continue; }
    item.status = "uploading";
    try {
      // 方案乙前置硬卡：先算 MD5 查重，命中则不传文件（fail-open：查重失败照常上传）。
      try {
        const md5 = await computeFileMd5(file);
        const dupRes = await checkDuplicate(Number(kbId), md5);
        if (dupRes?.data?.data?.duplicate) {
          item.status = "error";
          duplicateCount++;
          message.warning(`${file.name} 已存在相同文档，已跳过上传`);
          continue;
        }
      } catch (dupErr) {
        // 查重是体验优化，失败不阻断上传
      }

      const formData = new FormData();
      formData.append("file", file);
      formData.append("kbId", String(kbId));
      formData.append("itemTitle", file.name);
      formData.append("knowledgeType", isImageFile(file) ? "image" : "document");
      formData.append("sourceType", "upload");
      if (parentId) {
        formData.append("parentId", String(parentId));
      }
      if (selectedPreset.value) {
        formData.append("presetTemplate", selectedPreset.value);
      }
      const overrides = getOverrideSnapshot();
      if (overrides) {
        formData.append("presetOverrides", JSON.stringify(overrides));
      }

      const uploadRes = await uploadFile(formData, (e) => {
        if (e.total) item.percent = Math.round((e.loaded / e.total) * 100);
      });
      // 上传受理成功 ≠ 解析完成。取 resourceId(itemId) 加入进度面板追踪真实阶段进度。
      const payload = uploadRes?.data?.data;
      const newItemId = payload?.resourceId || payload?.task?.taskId;
      const scan = payload?.scanReport;
      if (scan?.needsConfirm && scan?.itemId) {
        // 命中预审问题：先不进进度面板（此时未入库），弹确认卡由用户决定。
        pendingConfirmations.push({ report: scan, fileName: file.name });
        item.status = "done";
        item.percent = 100;
        successCount++;
        continue;
      }
      if (newItemId) {
        uploadedItemIds.value.push(Number(newItemId));
      }
      item.status = "done";
      item.percent = 100;
      successCount++;
    } catch {
      item.status = "error";
      message.error(`${file.name} 导入失败`);
    }
  }
  confirmLoading.value = false;

  if (pendingConfirmations.length > 0) {
    const first = pendingConfirmations[0];
    scanConfirmReport.value = first.report;
    scanConfirmFileName.value = first.fileName;
    scanConfirmVisible.value = true;
    // 其余命中问题项提示：确认卡一次处理一个，用户可在文档列表继续处理
    if (pendingConfirmations.length > 1) {
      message.info(`另有 ${pendingConfirmations.length - 1} 个文档存在预审问题，请在文档列表确认`);
    }
  } else if (successCount > 0) {
    progressPanelRef.value?.open();
    message.success(`${successCount} 个文件已提交，正在后台处理，可在进度面板查看实时状态`);
  }
  if (successCount === 0 && duplicateCount === 0) {
    message.error("全部导入失败");
  }
}

onMounted(() => {
  loadPresets();
  // 未配置模型时：管理员/KB owner 跳转配置页，其他用户弹框提示联系管理员
  checkAndHandle(router, kbId, { from: "import" });
});
</script>

<style lang="less" scoped>
.import-wizard {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.step-content {
  max-width: 900px;
  margin: 0 auto;
}

.upload-icon {
  font-size: 48px;
  color: #1677ff;
}

.upload-text {
  font-size: 16px;
  margin: 8px 0 4px;
}

.upload-hint {
  color: #999;
  font-size: 13px;
}

.file-preview-list {
  margin-top: 16px;
}

.file-preview-item {
  display: flex;
  align-items: center;
  padding: 12px;
  border: 1px solid #e8e8e8;
  border-radius: 4px;
  margin-bottom: 8px;

  .file-info {
    flex: 1;
    display: flex;
    align-items: center;
    overflow: hidden;

    .file-icon { font-size: 20px; margin-right: 8px; }
    .file-name {
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .file-size {
      color: #999;
      margin: 0 12px;
      white-space: nowrap;
    }
  }
}

// ==================== 预设模版卡片 ====================

.preset-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 16px;
  margin-bottom: 16px;

  @media (max-width: 768px) {
    grid-template-columns: repeat(2, 1fr);
  }
  @media (max-width: 480px) {
    grid-template-columns: 1fr;
  }
}

.preset-card {
  border: 2px solid #e8e8e8;
  border-radius: 8px;
  padding: 16px;
  cursor: pointer;
  transition: all 0.25s ease;
  background: #fafafa;
  display: flex;
  flex-direction: column;
  gap: 10px;

  &:hover {
    border-color: #91caff;
    background: #f0f7ff;
    box-shadow: 0 2px 8px rgba(22, 119, 255, 0.12);
  }

  &.selected {
    border-color: #1677ff;
    background: #e6f4ff;
    box-shadow: 0 0 0 3px rgba(22, 119, 255, 0.15), 0 4px 12px rgba(22, 119, 255, 0.18);
  }
}

.preset-card-header {
  display: flex;
  align-items: center;
  gap: 8px;
}

.preset-card-icon {
  font-size: 28px;
  line-height: 1;
  flex-shrink: 0;
}

.preset-card-name {
  font-size: 15px;
  font-weight: 600;
  color: #1a1a1a;
  flex: 1;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.preset-card-check {
  flex-shrink: 0;

  .selected & {
    :deep(.ant-checkbox-inner) {
      border-color: #1677ff;
      background-color: #1677ff;
    }
  }
}

.preset-card-body {
  flex: 1;
}

.preset-card-desc {
  font-size: 12px;
  color: #666;
  line-height: 1.6;
  margin: 0 0 8px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.preset-card-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.preset-file-tag {
  font-size: 10px;
  font-family: monospace;
  background: #f5f5f5;
  border: 1px solid #e0e0e0;
  color: #666;
}

.preset-card-footer {
  padding-top: 8px;
  border-top: 1px dashed #e0e0e0;
}

// ==================== 状态栏 ====================

.preset-status-bar {
  display: flex;
  align-items: center;
  padding: 10px 14px;
  background: #fafafa;
  border-radius: 6px;
  border: 1px solid #f0f0f0;
}

// ==================== 参数预览 ====================

.param-item {
  background: #f7f9fc;
  border: 1px solid #edf1f7;
  border-radius: 6px;
  padding: 10px 12px;
  height: 100%;

  .param-label {
    display: block;
    font-size: 11px;
    color: #999;
    margin-bottom: 4px;
  }

  .param-value {
    display: block;
    font-size: 13px;
    color: #333;
    font-weight: 500;
    word-break: break-all;
  }
}

// ==================== 高级参数微调 ====================

.advanced-card {
  :deep(.ant-card-body) {
    padding: 0;
  }
}

.advanced-toggle {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  cursor: pointer;
  user-select: none;
  transition: background 0.15s;
  border-radius: 4px;

  &:hover {
    background: #f5f7fa;
  }
}

.advanced-toggle-icon {
  font-size: 11px;
  color: #999;
  width: 14px;
  flex-shrink: 0;
}

.advanced-toggle-text {
  font-size: 14px;
  font-weight: 600;
  color: #333;
  flex-shrink: 0;
}

.advanced-toggle-hint {
  font-size: 12px;
  color: #999;
  flex: 1;
}

.advanced-body {
  padding: 0 16px 16px;
  border-top: 1px solid #f0f0f0;
  padding-top: 16px;
}

.advanced-group {
  margin-bottom: 16px;

  &:last-of-type {
    margin-bottom: 0;
  }
}

.advanced-group-title {
  font-size: 13px;
  font-weight: 600;
  color: #555;
  margin-bottom: 10px;
  padding-bottom: 6px;
  border-bottom: 1px solid #f0f0f0;
}

.advanced-field {
  .advanced-label {
    display: block;
    font-size: 11px;
    color: #999;
    margin-bottom: 4px;
    line-height: 1.5;
  }
}

.advanced-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px solid #f0f0f0;
}

.advanced-note {
  font-size: 12px;
  color: #999;
}

// ==================== 其余 ====================

.file-summary {
  max-height: 120px;
  overflow-y: auto;
}

.preview-chunk-sample {
  padding: 8px 10px;
  border: 1px solid #f0f0f0;
  border-radius: 4px;
  margin-bottom: 8px;
  background: #fafafa;

  .preview-chunk-no {
    display: inline-block;
    font-weight: 600;
    color: #1677ff;
    margin-right: 8px;
    font-size: 12px;
  }
  .preview-chunk-meta {
    color: #999;
    font-size: 12px;
  }
  .preview-chunk-text {
    margin: 6px 0 0;
    font-size: 12px;
    color: #555;
    line-height: 1.6;
    word-break: break-all;
    max-height: 120px;
    overflow-y: auto;
  }
}

.step-footer {
  text-align: center;
  padding: 24px 0;

  .ant-btn + .ant-btn {
    margin-left: 16px;
  }
}
</style>

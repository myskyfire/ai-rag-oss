<template>
  <div class="kb-config-page">
    <PageBackButton fallback="/kb/list" />
    <a-breadcrumb class="page-breadcrumb">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>知识库配置</a-breadcrumb-item>
    </a-breadcrumb>

    <div class="page-header" v-if="kbInfo">
      <div class="page-header-main">
        <div class="kb-avatar"><database-outlined /></div>
        <div class="page-header-text">
          <div class="page-title-row">
            <h2 class="page-title">{{ kbInfo.kbName }}</h2>
            <a-tag :color="statusMap[kbInfo.status]?.color">{{ statusMap[kbInfo.status]?.label || kbInfo.status }}</a-tag>
            <a-tag v-if="kbInfo.sensitivityLevel === 'sensitive'" color="orange">敏感</a-tag>
            <a-tag v-else-if="kbInfo.sensitivityLevel === 'restricted'" color="red">受限</a-tag>
            <a-tag v-else>普通</a-tag>
          </div>
          <div class="page-subtitle">
            <span>编码 {{ kbInfo.kbCode }}</span>
            <span class="dot">·</span>
            <span>{{ kbInfo.kbType }}</span>
            <span class="dot">·</span>
            <span>共 {{ kbInfo.itemCount || 0 }} 条内容</span>
          </div>
        </div>
      </div>
      <div class="page-header-actions">
        <a-button @click="router.back()"><left-outlined /> 返回</a-button>
        <a-button type="primary" :loading="saveLoading" @click="handleSave"><save-outlined /> 保存配置</a-button>
      </div>
    </div>

    <a-tabs v-model:activeKey="activeTab" class="config-tabs">
      <a-tab-pane key="overview" tab="概览">
        <div class="tab-intro">
          <h3>概览</h3>
          <p>知识库基本信息与常用操作入口。</p>
        </div>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><info-circle-outlined /> 基本信息</span></template>
          <a-descriptions :column="2" v-if="kbInfo">
            <a-descriptions-item label="知识库名称">{{ kbInfo.kbName }}</a-descriptions-item>
            <a-descriptions-item label="编码">{{ kbInfo.kbCode }}</a-descriptions-item>
            <a-descriptions-item label="类型">{{ kbInfo.kbType }}</a-descriptions-item>
            <a-descriptions-item label="状态">
              <a-tag :color="statusMap[kbInfo.status]?.color">{{ statusMap[kbInfo.status]?.label || kbInfo.status }}</a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="知识库可见等级">
              <a-tag v-if="kbInfo.sensitivityLevel === 'sensitive'" color="orange">敏感</a-tag>
              <a-tag v-else-if="kbInfo.sensitivityLevel === 'restricted'" color="red">受限</a-tag>
              <span v-else>普通</span>
            </a-descriptions-item>
            <a-descriptions-item label="内容数量">{{ kbInfo.itemCount || 0 }} 条</a-descriptions-item>
          </a-descriptions>
        </a-card>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><appstore-outlined /> 快捷操作</span></template>
          <div class="quick-grid">
            <div class="quick-card" @click="goMembers">
              <div class="quick-icon quick-icon-blue"><team-outlined /></div>
              <div class="quick-label">成员管理</div>
              <div class="quick-desc">管理可访问成员</div>
            </div>
            <div class="quick-card" @click="goSearch">
              <div class="quick-icon quick-icon-green"><search-outlined /></div>
              <div class="quick-label">检索测试</div>
              <div class="quick-desc">验证召回效果</div>
            </div>
            <div class="quick-card" @click="goGraph">
              <div class="quick-icon quick-icon-purple"><share-alt-outlined /></div>
              <div class="quick-label">知识图谱</div>
              <div class="quick-desc">关系分析与图谱视图</div>
            </div>
            <a-dropdown trigger="['click']">
              <div class="quick-card">
                <div class="quick-icon quick-icon-amber"><download-outlined /></div>
                <div class="quick-label">导出数据 <down-outlined /></div>
                <div class="quick-desc">文档 / FAQ</div>
              </div>
              <template #overlay>
                <a-menu @click="handleExportMenu">
                  <a-menu-item key="md">Markdown（文档）</a-menu-item>
                  <a-menu-item key="json">JSON（文档，结构化）</a-menu-item>
                  <a-menu-item key="csv">CSV（文档，结构化）</a-menu-item>
                  <a-menu-item key="faq-json">JSON（FAQ，结构化）</a-menu-item>
                </a-menu>
              </template>
            </a-dropdown>
          </div>
        </a-card>
      </a-tab-pane>

      <a-tab-pane key="models" tab="模型与检索">
        <div class="tab-intro">
          <h3>模型与检索</h3>
          <p>知识库级模型配置与 FAQ 直答策略，保存后对本库所有内容生效。</p>
        </div>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><api-outlined /> 核心模型</span></template>
          <a-alert type="info" show-icon class="section-alert"
            message="分块策略、清洗规则、检索权重等参数已移至文档上传时按预设模版选择，每个文档可选不同方案。此处仅配置知识库级模型。" />
          <a-form :model="configForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 14 }"
            :rules="configRules" ref="configFormRef">
            <a-form-item label="Embedding 模型" name="embeddingModel">
              <a-select v-model:value="configForm.embeddingModel" placeholder="请选择向量模型" @change="onEmbeddingModelChange">
                <a-select-option v-for="m in modelOptions.embedding" :key="m.value" :value="m.value">{{ m.label }}{{ m.defaultDimension ? `（${m.defaultDimension} 维）` : "" }}</a-select-option>
              </a-select>
              <div class="field-hint" v-if="!modelOptions.embedding.length" style="color: #cf1322">
                暂无可用 Embedding 模型，请先到「系统管理 → 模型管理」注册并启用（需填写向量维度）
              </div>
            </a-form-item>
            <a-form-item label="向量维度">
              <a-tag :color="selectedEmbeddingDimension ? 'blue' : 'red'">{{ selectedEmbeddingDimension ? `${selectedEmbeddingDimension} 维` : "未配置" }}</a-tag>
              <div class="field-hint">
                以模型管理页该 Embedding 模型的「向量维度」为准，切换模型保存时自动同步；已有内容的库切换模型或维度后会提示重建索引（reindex）
              </div>
            </a-form-item>
            <a-form-item label="LLM 模型">
              <a-select v-model:value="configForm.llmModel" placeholder="使用系统默认" allow-clear>
                <a-select-option value="">使用系统默认</a-select-option>
                <a-select-option v-for="m in modelOptions.llm" :key="m.value" :value="m.value">{{ m.label }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item label="Reranker 模型">
              <a-select v-model:value="configForm.rerankerModel" placeholder="不使用 Reranker" allow-clear>
                <a-select-option value="">不使用 Reranker</a-select-option>
                <a-select-option v-for="m in modelOptions.reranker" :key="m.value" :value="m.value">{{ m.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-form>
        </a-card>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><experiment-outlined /> 多模态与扩展 <a-tag color="default" size="small">可选</a-tag></span></template>
          <a-form :model="configForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 14 }">
            <a-form-item label="多模态模型">
              <a-select v-model:value="configForm.multimodalModel" placeholder="未启用多模态" allow-clear>
                <a-select-option value="">未启用多模态</a-select-option>
                <a-select-option v-for="m in modelOptions.multimodal" :key="m.value" :value="m.value">{{ m.label }}</a-select-option>
              </a-select>
              <div class="field-hint">用于图片 OCR 后的语义描述增强</div>
            </a-form-item>
            <a-form-item label="多模态 Embedding">
              <a-select v-model:value="configForm.multimodalEmbeddingModel" placeholder="未启用" allow-clear>
                <a-select-option value="">未启用</a-select-option>
                <a-select-option v-for="m in modelOptions.multimodalEmbedding" :key="m.value" :value="m.value">{{ m.label }}</a-select-option>
              </a-select>
              <div class="field-hint">图片向量化使用的模型，与文本 Embedding 共用同一向量空间</div>
            </a-form-item>
            <a-form-item label="图片向量化">
              <a-switch v-model:checked="configForm.enableImageEmbedding" />
              <div class="field-hint">开启后图片与文本写入同一向量空间，文本 query 可直接召回图片；需先选择上方多模态 Embedding 模型（未选时回退多模态模型）。默认关，仅影响后续导入。</div>
            </a-form-item>
            <a-form-item label="文件处理模型">
              <a-select v-model:value="configForm.fileProcessingModel" placeholder="未启用语义分块" allow-clear>
                <a-select-option value="">未启用语义分块</a-select-option>
                <a-select-option v-for="m in modelOptions.fileProcessing" :key="m.value" :value="m.value">{{ m.label }}</a-select-option>
              </a-select>
              <div class="field-hint">语义分块用模型，团队可在模型管理中配置自己的 OpenAI 兼容服务</div>
            </a-form-item>
            <a-form-item label="语义分块">
              <a-switch v-model:checked="configForm.enableSemanticChunk" />
              <div class="field-hint">开启后导入时可选「语义分块」，由文件处理模型判定话题边界；需先选择上方模型，未配置时自动降级为段落分块。仅影响后续导入。</div>
            </a-form-item>
            <a-form-item label="内嵌图片增强">
              <a-switch v-model:checked="configForm.enableEmbeddedImageVlm" />
              <div class="field-hint">PDF/PPT 内嵌图片调用多模态模型做语义描述或文字提取；需先选择上方多模态模型，默认关，仅影响后续导入。</div>
            </a-form-item>
            <a-form-item v-if="configForm.enableEmbeddedImageVlm" label="增强模式">
              <a-select v-model:value="configForm.embeddedImageVlmMode" style="width: 160px">
                <a-select-option value="describe">语义描述</a-select-option>
                <a-select-option value="ocr">OCR 文字提取</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item v-if="configForm.enableEmbeddedImageVlm" label="单文档图片上限">
              <a-input-number v-model:value="configForm.embeddedImageVlmMaxImages" :min="0" :max="100" style="width: 160px" />
              <div class="field-hint">单文档最多调用视觉模型的内嵌图片数，默认 20，防止调用量爆炸。</div>
            </a-form-item>
            <a-form-item label="ASR 模型">
              <a-select v-model:value="configForm.asrModel" placeholder="未启用音频转写" allow-clear>
                <a-select-option value="">未启用音频转写</a-select-option>
                <a-select-option v-for="m in modelOptions.asr" :key="m.value" :value="m.value">{{ m.label }}</a-select-option>
              </a-select>
              <div class="field-hint">音频转写用模型，团队可在模型管理中配置自己的 OpenAI whisper 兼容服务</div>
            </a-form-item>
            <a-form-item label="音频转写（ASR）">
              <a-switch v-model:checked="configForm.enableAsr" />
              <div class="field-hint">开启后 mp3/wav/m4a/flac/ogg/aac 经所选 ASR 模型转写为文本入库；需先选择上方模型，默认关，仅影响后续导入。</div>
            </a-form-item>
          </a-form>
        </a-card>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><thunderbolt-outlined /> FAQ 优先策略</span></template>
          <a-form :model="configForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 14 }">
            <a-form-item label="直答阈值">
              <a-input-number v-model:value="configForm.faqPriorityThreshold"
                :min="6" :max="10" :step="0.5" :precision="1" style="width: 160px" />
              <div class="field-hint">命中 FAQ 达到此分数时直接用标准答案回答（跳过 AI 生成）。默认 9.0：仅标准问完全匹配触发；调低到 6 则相似问也直接回答。匹配分：精确=10 / 包含=7 / 相似问=6。</div>
            </a-form-item>
          </a-form>
        </a-card>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><bulb-outlined /> LLM 思考模式</span></template>
          <a-form :model="configForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 14 }">
            <a-form-item label="问答">
              <a-switch v-model:checked="configForm.llmThinkingQa" />
              <div class="field-hint">开启深度推理（默认开，答案更周全但更慢）；关闭后更快。用户可在问答页临时覆盖。</div>
            </a-form-item>
            <a-form-item label="富化任务">
              <a-switch v-model:checked="configForm.llmThinkingEnrichment" />
              <div class="field-hint">摘要 / chunk 问题 / 图谱抽取等后台任务是否深度推理。默认关：数量多、关 think 显著提速，质量通常够用。</div>
            </a-form-item>
          </a-form>
        </a-card>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><bulb-outlined /> chunk 问题生成</span></template>
          <a-form :model="configForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 14 }">
            <a-form-item label="索引期生成">
              <a-switch v-model:checked="configForm.enableFaqGeneration" />
              <div class="field-hint">
                索引完成后为每个 chunk 自动生成候选问句，用于 FAQ-first 检索。默认关（有 LLM 成本）；开启后每 chunk 最多生成
                <a-input-number v-model:value="configForm.faqMaxQuestions" :min="1" :max="5" size="small" style="width: 56px; margin: 0 4px" />
                条。生成失败不影响文档可查。
              </div>
            </a-form-item>
          </a-form>
        </a-card>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><bulb-outlined /> 检索融合策略</span></template>
          <a-form :model="configForm" :label-col="{ span: 6 }" :wrapper-col="{ span: 14 }">
            <a-form-item label="多路融合">
              <a-select v-model:value="configForm.fusionStrategy" style="width: 220px">
                <a-select-option value="weighted">加权融合（默认）</a-select-option>
                <a-select-option value="rrf">RRF 按排名融合</a-select-option>
              </a-select>
              <div class="field-hint">
                加权融合按各路分数归一化后加权（现行默认）；RRF 只看各路排名、免疫分数尺度差异，适合多源分数不可比的场景。单次检索也可通过 API 参数 fusionStrategy 覆盖。
              </div>
            </a-form-item>
          </a-form>
        </a-card>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><appstore-outlined /> 自定义元数据 Schema</span></template>
          <div class="field-hint" style="margin-bottom: 12px">
            定义文档可填写的结构化字段（如密级、作者、有效期、合同编号）。元数据用于精确过滤与生命周期管理，与标签（分类检索）分工不同。字段保存后可在文档详情中按 schema 录入。
          </div>
          <a-button type="dashed" block @click="addMetadataField" style="margin-bottom: 12px">+ 添加字段</a-button>
          <div v-if="metadataSchemaFields.length === 0" class="field-hint">尚未定义字段。元数据仍可通过 API 自由写入 ext_attrs.metadata。</div>
          <div v-for="(field, idx) in metadataSchemaFields" :key="idx"
               style="border: 1px solid #f0f0f0; border-radius: 6px; padding: 12px; margin-bottom: 10px">
            <a-space wrap>
              <a-input v-model:value="field.name" placeholder="字段名(英文, 如 project)" style="width: 180px" />
              <a-input v-model:value="field.label" placeholder="显示名(如 所属项目)" style="width: 160px" />
              <a-select v-model:value="field.type" style="width: 110px">
                <a-select-option v-for="t in metadataFieldTypes" :key="t" :value="t">{{ t }}</a-select-option>
              </a-select>
              <a-checkbox v-model:checked="field.required">必填</a-checkbox>
              <a-checkbox v-model:checked="field.filterable">参与过滤</a-checkbox>
              <a-button danger type="text" @click="removeMetadataField(idx)">删除</a-button>
            </a-space>
            <div style="margin-top: 8px">
              <a-input v-if="field.type === 'enum'" :value="splitEnumOptions(field)"
                @change="e => setEnumOptions(field, e.target.value)"
                placeholder="枚举值，用逗号分隔（如 公开, 内部, 机密）" style="width: 360px" />
              <a-input v-model:value="field.description" placeholder="字段说明(可选)" style="width: 360px; margin-left: 8px" />
            </div>
          </div>
        </a-card>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><tags-outlined /> 标签集合</span></template>
          <div class="field-hint" style="margin-bottom: 12px">标签用于分类与批量检索；在文档列表可批量打标。已删除的标签不影响历史文档检索。</div>
          <a-space style="margin-bottom: 12px">
            <a-input v-model:value="newTagName" placeholder="新标签名称" style="width: 180px" @pressEnter="handleCreateTag" />
            <a-input v-model:value="newTagColor" placeholder="颜色(可选)" style="width: 120px" />
            <a-button type="primary" @click="handleCreateTag">添加标签</a-button>
            <a-button @click="loadKbTags">刷新</a-button>
          </a-space>
          <a-table :columns="tagColumns" :data-source="kbTags" row-key="id" size="small" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'color'">
                <a-tag :color="record.color || 'blue'">{{ record.name }}</a-tag>
              </template>
              <template v-if="column.key === 'action'">
                <a-popconfirm title="删除该标签？" @confirm="handleDeleteTag(record.id)">
                  <a style="color: #ff4d4f">删除</a>
                </a-popconfirm>
              </template>
            </template>
          </a-table>
        </a-card>
      </a-tab-pane>

      <a-tab-pane key="graph" tab="知识图谱">
        <div class="tab-intro">
          <h3>关系增强</h3>
          <p>打开一个开关即可：上传文档时自动抽取实体关系，聊天问答时自动补充「关系依据」，可点回原文。</p>
        </div>

        <a-card :bordered="false" class="section-card">
          <template #title><span class="section-title"><share-alt-outlined /> 关系增强</span></template>

          <div class="graph-toggle" :class="{ 'graph-toggle-on': graphEnabled }">
            <div class="graph-toggle-main">
              <div>
                <div class="graph-toggle-title">启用关系增强</div>
                <div class="graph-toggle-desc">打开后自动抽取文档中的实体与关系，问答时补充关系依据并支持点回原文；关闭后不产生图谱读写与额外 LLM 开销，历史数据保留，重开即恢复。</div>
              </div>
              <a-switch v-model:checked="graphEnabled" @change="onGraphToggle" />
            </div>
            <div v-if="graphEnabled" class="graph-toggle-note">
              <info-circle-outlined /> 默认使用「代码基础设施」抽取模版；需部署环境启用 Neo4j（NEO4J_ENABLED）与图谱抽取（ENABLE_GRAPH_RAG）。
            </div>
          </div>

          <a-collapse v-if="graphEnabled" v-model:activeKey="graphAdvancedKeys" :bordered="false" style="margin-top: 16px">
            <a-collapse-panel key="advanced" header="高级配置（抽取模版与规则，可选）">
              <div class="graph-routes" style="margin-bottom: 16px; padding: 12px; border: 1px solid #f0f0f0; border-radius: 6px">
                <div class="sub-section-title">图谱路线</div>
                <div class="field-hint" style="margin-bottom: 10px">默认开启反向增强（问答注入关系依据）；声明式关系用于集成侧导入权威事实，其余按需开启。</div>
                <a-row :gutter="16">
                  <a-col :span="8">
                    <div style="display:flex; align-items:center; gap:8px">
                      <a-switch v-model:checked="graphConfig.declaredGraphEnabled" size="small" />
                      <span><b>声明式关系</b></span>
                    </div>
                    <div class="field-hint">通过 manifest 导入可信实体/关系（来源命名空间锚定）。</div>
                  </a-col>
                  <a-col :span="8">
                    <div style="display:flex; align-items:center; gap:8px">
                      <a-switch v-model:checked="graphConfig.queryMaterializationEnabled" size="small" />
                      <span><b>查询具象化</b></span>
                    </div>
                    <div class="field-hint">把自然语言问题落到具体图谱路径，提供固定问法模板。</div>
                  </a-col>
                  <a-col :span="8">
                    <div style="display:flex; align-items:center; gap:8px">
                      <a-switch v-model:checked="graphConfig.reverseEnhancementEnabled" size="small" />
                      <span><b>关系依据注入问答</b></span>
                    </div>
                    <div class="field-hint">把图谱命中的线索作为关系依据注入问答；失败自动回退。</div>
                  </a-col>
                </a-row>
              </div>

              <div class="sub-section-title">预设模版</div>
              <div class="preset-grid" v-if="graphPresets.length > 0">
                <div v-for="p in graphPresets" :key="p.key" class="preset-card"
                  :class="{ selected: selectedGraphPresetKey === p.key }" @click="selectGraphPreset(p)">
                  <div class="preset-card-header">
                    <span class="preset-card-icon">{{ p.icon }}</span>
                    <span class="preset-card-name">{{ p.name }}</span>
                    <a-checkbox :checked="selectedGraphPresetKey === p.key" class="preset-card-check" @click.stop />
                  </div>
                  <div class="preset-card-body">
                    <p class="preset-card-desc">{{ p.description }}</p>
                    <div class="preset-card-tags" v-if="p.entityCount > 0">
                      <a-tag color="blue" size="small">{{ p.entityCount }} 种实体</a-tag>
                      <a-tag color="green" size="small">{{ p.relationCount }} 种关系</a-tag>
                    </div>
                  </div>
                </div>
              </div>

              <div class="sub-section-title">抽取规则</div>
              <a-collapse v-model:activeKey="graphActiveKeys" :bordered="false" class="graph-collapse">
                <a-collapse-panel key="entityTypes" header="实体类型（Entity Types）">
                  <template #extra><a-tag color="blue">{{ graphConfig.entityTypes.length }} 个</a-tag></template>
                  <div v-for="(et, idx) in graphConfig.entityTypes" :key="idx" style="margin-bottom: 8px; display: flex; gap: 8px; align-items: center">
                    <a-input v-model:value="et.type" placeholder="类型标识（如 story）" style="width: 140px" size="small" />
                    <a-input v-model:value="et.displayName" placeholder="显示名称（如 用户故事）" style="width: 140px" size="small" />
                    <a-input v-model:value="et.description" placeholder="描述（LLM 提取依据）" style="flex: 1" size="small" />
                    <a-button type="link" danger size="small" @click="graphConfig.entityTypes.splice(idx, 1)">删除</a-button>
                  </div>
                  <a-button type="dashed" size="small" @click="graphConfig.entityTypes.push({ type: '', displayName: '', description: '' })" style="margin-top: 4px">+ 添加实体类型</a-button>
                </a-collapse-panel>

                <a-collapse-panel key="relationTypes" header="关系类型（Relation Types）">
                  <template #extra><a-tag color="green">{{ graphConfig.relationTypes.length }} 个</a-tag></template>
                  <div v-for="(rt, idx) in graphConfig.relationTypes" :key="idx" style="margin-bottom: 12px; padding: 8px; background: #fafafa; border-radius: 4px">
                    <div style="display: flex; gap: 8px; align-items: center; margin-bottom: 6px">
                      <a-input v-model:value="rt.relation" placeholder="关系名（如 dependsOn）" style="width: 160px" size="small" />
                      <a-input v-model:value="rt.description" placeholder="关系描述（LLM 提取依据）" style="flex: 1" size="small" />
                      <a-button type="link" danger size="small" @click="graphConfig.relationTypes.splice(idx, 1)">删除</a-button>
                    </div>
                    <div style="display: flex; gap: 8px; align-items: center">
                      <span style="font-size: 12px; color: #999; white-space: nowrap">源类型:</span>
                      <a-select v-model:value="rt.sourceTypes" mode="tags" placeholder="可选实体类型" style="flex: 1" size="small" :options="entityTypeOptions" />
                      <span style="font-size: 12px; color: #999; white-space: nowrap">目标类型:</span>
                      <a-select v-model:value="rt.targetTypes" mode="tags" placeholder="可选实体类型" style="flex: 1" size="small" :options="entityTypeOptions" />
                    </div>
                  </div>
                  <a-button type="dashed" size="small" @click="graphConfig.relationTypes.push({ relation: '', description: '', sourceTypes: [], targetTypes: [] })" style="margin-top: 4px">+ 添加关系类型</a-button>
                </a-collapse-panel>

                <a-collapse-panel key="impactRules" header="影响分析规则（Impact Rules）">
                  <template #extra><a-tag color="orange">{{ graphConfig.impactRules.length }} 条</a-tag></template>
                  <a-alert type="info" show-icon style="margin-bottom: 8px" message="定义关系 → 影响等级的映射。未匹配的关系默认：一阶 MEDIUM / 二阶 LOW。* 表示匹配任意类型。" />
                  <div v-for="(rule, idx) in graphConfig.impactRules" :key="idx" style="margin-bottom: 6px; display: flex; gap: 8px; align-items: center">
                    <a-input v-model:value="rule.relation" placeholder="关系名" style="width: 140px" size="small" />
                    <a-input v-model:value="rule.sourceType" placeholder="源类型" style="width: 120px" size="small" />
                    <a-input v-model:value="rule.targetType" placeholder="目标类型" style="width: 120px" size="small" />
                    <a-select v-model:value="rule.impactLevel" placeholder="影响等级" style="width: 110px" size="small">
                      <a-select-option value="DIRECT">DIRECT</a-select-option>
                      <a-select-option value="HIGH">HIGH</a-select-option>
                      <a-select-option value="MEDIUM">MEDIUM</a-select-option>
                      <a-select-option value="LOW">LOW</a-select-option>
                    </a-select>
                    <a-button type="link" danger size="small" @click="graphConfig.impactRules.splice(idx, 1)">删除</a-button>
                  </div>
                  <a-button type="dashed" size="small" @click="graphConfig.impactRules.push({ relation: '', sourceType: '*', targetType: '*', impactLevel: 'MEDIUM' })" style="margin-top: 4px">+ 添加规则</a-button>
                </a-collapse-panel>
              </a-collapse>

              <div class="sub-section-title" style="margin-top: 12px">额外提取提示</div>
              <a-textarea v-model:value="graphConfig.extractionPromptExtra"
                placeholder="可选的额外提示词，附加到 LLM 实体提取的 System Prompt 中"
                :rows="3" :maxlength="2000" show-count />
            </a-collapse-panel>
          </a-collapse>
        </a-card>
      </a-tab-pane>

      <a-tab-pane key="prompt" tab="问答 Prompt">
        <div class="tab-intro">
          <h3>问答 Prompt</h3>
          <p>当前知识库问答使用的 Prompt 模板与版本。仅对本库生效，新增版本后需激活。</p>
        </div>
        <PromptPanel :kb-id="kbId" />
      </a-tab-pane>

      <a-tab-pane key="acl" tab="访问权限">
        <div class="tab-intro">
          <h3>访问权限</h3>
          <p>资源级 ACL 通过显式 allow / deny 控制谁能访问哪些内容，deny 优先于 allow。</p>
        </div>

        <a-card :bordered="false" class="section-card acl-picker-card">
          <template #title><span class="section-title"><safety-certificate-outlined /> 选择资源</span></template>
          <div class="acl-picker">
            <div class="acl-picker-field">
              <label>资源类型</label>
              <a-radio-group v-model:value="aclForm.resourceType" option-type="button" size="small"
                @change="onAclResourceTypeChange">
                <a-radio-button value="item">文档</a-radio-button>
                <a-radio-button value="faq">FAQ</a-radio-button>
                <a-radio-button value="kb">知识库</a-radio-button>
              </a-radio-group>
            </div>
            <div class="acl-picker-field acl-picker-field-grow">
              <label>目标资源</label>
              <a-select v-model:value="aclForm.resourceId" show-search placeholder="请选择要配置的资源"
                :filter-option="(input, option) => (option.label || '').toLowerCase().includes(input.toLowerCase())"
                @change="loadAclRules">
                <a-select-option v-for="opt in aclResourceOptions" :key="opt.value" :value="opt.value" :label="opt.label">{{ opt.label }}</a-select-option>
              </a-select>
            </div>
          </div>
          <div class="acl-picker-tip">先选中一个资源，下方将展示它的规则列表。无规则时表示继承知识库级权限。</div>
        </a-card>

        <a-card :bordered="false" class="section-card acl-rules-card">
          <template #title>
            <span class="section-title"><key-outlined /> 权限规则</span>
          </template>
          <template #extra>
            <a-button type="primary" size="small" :disabled="!aclForm.resourceId" @click="openAclModal">
              <plus-outlined /> 添加规则
            </a-button>
          </template>

          <template v-if="aclForm.resourceId">
            <div class="acl-rules-meta">
              <span>当前资源：<strong>{{ currentAclResourceLabel }}</strong></span>
              <span class="acl-rule-summary">
                <a-tag color="green">允许 {{ aclAllowCount }}</a-tag>
                <a-tag color="red">拒绝 {{ aclDenyCount }}</a-tag>
              </span>
            </div>
            <a-table :dataSource="aclRules" :columns="aclColumns" :pagination="false" size="small" rowKey="id" class="acl-table">
              <template #bodyCell="{ column, record, text }">
                <template v-if="column.key === 'effectType'">
                  <a-tag :color="text === 'deny' ? 'red' : 'green'">{{ text === 'deny' ? '拒绝' : '允许' }}</a-tag>
                </template>
                <template v-if="column.key === 'subject'">
                  {{ aclSubjectLabel(record.subjectType, record.subjectId) }}
                </template>
                <template v-if="column.key === 'permissionType'">
                  {{ record.effectType === 'deny' ? '—（全部拒绝）' : (text || '读取') }}
                </template>
                <template v-if="column.key === 'action'">
                  <a-popconfirm title="确认删除该规则？" @confirm="handleDeleteAcl(record.id)">
                    <a-button type="link" danger size="small">删除</a-button>
                  </a-popconfirm>
                </template>
              </template>
              <template #emptyText><span class="empty-text">该资源暂无规则，继承知识库级权限。点击右上角「添加规则」创建第一条。</span></template>
            </a-table>
          </template>

          <div v-else class="acl-placeholder">
            <div class="acl-placeholder-icon"><key-outlined /></div>
            <div class="acl-placeholder-title">尚未选择资源</div>
            <div class="acl-placeholder-desc">请在上方选择文档、FAQ 或知识库，查看并管理其访问规则</div>
          </div>
        </a-card>
      </a-tab-pane>
    </a-tabs>

    <a-modal v-model:visible="showModelChangeModal" title="修改向量模型确认"
      @ok="confirmModelChange" @cancel="cancelModelChange" ok-text="确认修改" cancel-text="取消">
      <p>当前知识库已有 <strong>{{ kbInfo?.itemCount || 0 }}</strong> 条数据。</p>
      <p>修改向量模型后，所有已生成的向量数据将失效，系统将<strong>异步重建全部向量</strong>。</p>
      <p style="color: #ff4d4f">此操作不可撤销，确定要继续吗？</p>
    </a-modal>

    <a-modal v-model:visible="showGraphPresetModal" title="应用图谱预设模版"
      @ok="applyGraphPreset" @cancel="cancelGraphPreset" ok-text="确认应用" cancel-text="取消">
      <p v-if="pendingGraphPreset?.key === 'custom'">
        选择「自定义」将<strong>清空所有已配置的</strong>实体类型、关系类型和影响分析规则，您需要从零开始手动输入。
      </p>
      <p v-else>
        选择预设模版「<strong>{{ pendingGraphPreset?.name }}</strong>」将<strong>覆盖</strong>当前已配置的实体类型、关系类型和影响分析规则，是否继续？
      </p>
      <p style="color: #ff4d4f">此操作不可撤销，请确认。</p>
    </a-modal>

    <a-modal v-model:visible="aclModalVisible" title="添加 ACL 规则"
      @ok="handleCreateAcl" ok-text="添加规则" cancel-text="取消" destroy-on-close>
      <a-alert type="info" show-icon class="section-alert"
        message="规则添加后立即生效。命中 deny 的用户无法检索到该内容，问答引用也不会包含。" />
      <div class="acl-modal-target">作用资源：<strong>{{ currentAclResourceLabel }}</strong></div>
      <a-form :model="aclNew" layout="vertical">
        <a-form-item label="主体类型">
          <a-select v-model:value="aclNew.subjectType">
            <a-select-option value="user">用户</a-select-option>
            <a-select-option value="team">团队</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item :label="aclNew.subjectType === 'team' ? '团队' : '用户'">
          <a-select v-model:value="aclNew.subjectId" show-search
            :placeholder="aclNew.subjectType === 'team' ? '请选择团队' : '请选择知识库成员'"
            :filter-option="(input, option) => (option.label || '').toLowerCase().includes(input.toLowerCase())"
            :not-found-content="aclSubjectOptions.length ? null : '暂无可选项'"
            style="width: 100%">
            <a-select-option v-for="opt in aclSubjectOptions" :key="opt.value" :value="opt.value" :label="opt.label">{{ opt.label }}</a-select-option>
          </a-select>
          <div class="acl-subject-tip">
            {{ aclNew.subjectType === 'team' ? '可选项为你已加入的团队' : '可选项为该知识库的成员；如需添加其他用户，请先在「成员管理」中添加' }}
          </div>
        </a-form-item>
        <a-form-item label="效果">
          <a-select v-model:value="aclNew.effectType">
            <a-select-option value="deny">拒绝（deny，优先）</a-select-option>
            <a-select-option value="allow">允许（allow）</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="aclNew.effectType === 'allow'" label="权限">
          <a-select v-model:value="aclNew.permissionType">
            <a-select-option value="read">读取</a-select-option>
            <a-select-option value="edit">编辑</a-select-option>
            <a-select-option value="manage">管理</a-select-option>
          </a-select>
        </a-form-item>
        <div v-else class="acl-subject-tip">deny 对该主体的全部权限生效，无需选择权限类型。</div>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { message } from "ant-design-vue";
import { getKbDetail, getKbConfig, updateKbConfig, getModelRegistry, getItemList, getGraphConfigPresets, getAclRules, createAclRule, deleteAclRule, exportKnowledge, getKbMembers, getMyTeams, listKbTags, createKbTag, updateKbTag, deleteKbTag } from "@/api";
import PageBackButton from "@/components/PageBackButton.vue";
import PromptPanel from "@/views/prompt/list.vue";

const route = useRoute();
const router = useRouter();
const kbId = route.params.kbId;

function goMembers() {
  router.push(`/kb/${kbId}/members`);
}

// ===== 资源级 ACL 规则 =====
const aclForm = reactive({ resourceType: "item", resourceId: undefined });
const aclNew = reactive({ subjectType: "user", subjectId: undefined, effectType: "deny", permissionType: "read" });
const aclRules = ref([]);
const aclItems = ref([]);
const aclModalVisible = ref(false);
const aclUsers = ref([]);
const aclTeams = ref([]);
const aclColumns = [
  { title: "效果", key: "effectType", dataIndex: "effectType" },
  { title: "主体", key: "subject" },
  { title: "权限", key: "permissionType", dataIndex: "permissionType" },
  { title: "操作", key: "action" },
];

const aclResourceOptions = computed(() => {
  if (aclForm.resourceType === "kb") {
    return [{ value: Number(kbId), label: kbInfo.value?.kbName || `知识库 #${kbId}` }];
  }
  if (aclForm.resourceType === "item") {
    return aclItems.value.map((it) => ({ value: Number(it.id || it.itemId), label: it.itemTitle || it.title || `文档 #${it.id || it.itemId}` }));
  }
  // FAQ：复用 item 列表里的 faq 类型（若有），否则提示到 FAQ 页配置
  return aclItems.value
    .filter((it) => it.knowledgeType === "faq")
    .map((it) => ({ value: Number(it.id || it.itemId), label: it.itemTitle || it.title || `FAQ #${it.id || it.itemId}` }));
});

const currentAclResourceLabel = computed(() => {
  if (!aclForm.resourceId) return "";
  const opt = aclResourceOptions.value.find((o) => o.value === Number(aclForm.resourceId));
  return opt?.label || `资源 #${aclForm.resourceId}`;
});

const aclAllowCount = computed(() => aclRules.value.filter((r) => r.effectType === "allow").length);
const aclDenyCount = computed(() => aclRules.value.filter((r) => r.effectType === "deny").length);

const aclRoleLabelMap = { owner: "拥有者", admin: "管理员", member: "成员", readonly: "只读" };

// 后端 subjectId 即 sys_user.id（subjectType=user）或 team.id（subjectType=team），
// 与登录用户 / 知识库成员 / 团队保持同一套 ID，不是另造的编号。
const aclSubjectOptions = computed(() => {
  if (aclNew.subjectType === "team") {
    return aclTeams.value;
  }
  return aclUsers.value;
});

function aclSubjectLabel(subjectType, subjectId) {
  const id = Number(subjectId);
  const list = subjectType === "team" ? aclTeams.value : aclUsers.value;
  const hit = list.find((x) => x.value === id);
  if (hit) return hit.label;
  const kind = subjectType === "team" ? "团队" : "用户";
  return `${kind} #${subjectId}（可选范围外）`;
}

async function loadAclSubjects() {
  const [membersRes, teamsRes] = await Promise.allSettled([getKbMembers(kbId), getMyTeams()]);
  if (membersRes.status === "fulfilled" && membersRes.value.data?.code === "200") {
    aclUsers.value = (membersRes.value.data.data || []).map((m) => ({
      value: Number(m.userId),
      label: `${m.displayName || m.userName || `用户 #${m.userId}`}${m.userName && m.displayName ? `（${m.userName}）` : ""}${m.memberRole ? ` · ${aclRoleLabelMap[m.memberRole] || m.memberRole}` : ""}`,
    }));
  }
  if (teamsRes.status === "fulfilled" && teamsRes.value.data?.code === "200") {
    aclTeams.value = (teamsRes.value.data.data || []).map((t) => {
      const id = Number(t.id || t.teamId);
      return { value: id, label: `${t.teamName || t.name || "团队"} (#${id})` };
    });
  }
}

function openAclModal() {
  if (!aclForm.resourceId) {
    message.warning("请先选择资源");
    return;
  }
  aclNew.subjectId = undefined;
  aclModalVisible.value = true;
}

async function loadAclResources() {
  try {
    const res = await getItemList({ kbId, pageSize: 500 });
    if (res.data?.code === "200") {
      aclItems.value = res.data.data?.list || [];
    }
  } catch { /* 忽略，下拉为空时展示空选项 */ }
}

function onAclResourceTypeChange() {
  aclForm.resourceId = undefined;
  aclRules.value = [];
}

async function loadAclRules() {
  if (!aclForm.resourceId) {
    message.warning("请选择资源");
    return;
  }
  try {
    const res = await getAclRules(aclForm.resourceType, aclForm.resourceId);
    if (res.data?.code === "200") {
      aclRules.value = res.data.data || [];
    } else {
      message.error(res.data?.message || "查询失败");
    }
  } catch (e) {
    message.error("查询 ACL 规则失败");
  }
}

async function handleCreateAcl() {
  if (!aclForm.resourceId || !aclNew.subjectId) {
    message.warning("请选择资源和主体");
    return;
  }
  try {
    const res = await createAclRule({
      resourceType: aclForm.resourceType,
      resourceId: aclForm.resourceId,
      subjectType: aclNew.subjectType,
      subjectId: aclNew.subjectId,
      effectType: aclNew.effectType,
      // deny 是整体拒绝，权限类型没有语义；统一落 read 占位，避免误导。
      permissionType: aclNew.effectType === "deny" ? "read" : aclNew.permissionType,
    });
    if (res.data?.code === "200") {
      message.success("规则已添加");
      aclModalVisible.value = false;
      await loadAclRules();
    } else {
      message.error(res.data?.message || "添加失败");
    }
  } catch (e) {
    message.error(e.response?.data?.message || "添加 ACL 规则失败");
  }
}

async function handleDeleteAcl(ruleId) {
  try {
    const res = await deleteAclRule(ruleId);
    if (res.data?.code === "200") {
      message.success("规则已删除");
      await loadAclRules();
    } else {
      message.error(res.data?.message || "删除失败");
    }
  } catch (e) {
    message.error("删除 ACL 规则失败");
  }
}

function goSearch() {
  router.push(`/kb/${kbId}/search`);
}

function goGraph() {
  router.push(`/kb/${kbId}/graph-query`);
}

function goRelationshipSources() {
  router.push(`/kb/${kbId}/relationship-sources`);
}

function handleExportMenu({ key }) {
  if (key === "md") {
    handleExport();
    return;
  }
  const category = key === "faq-json" ? "faq" : "item";
  const format = key === "csv" ? "csv" : "json";
  exportStructured(category, format);
}

async function exportStructured(category, format) {
  try {
    message.loading("正在导出...");
    const res = await exportKnowledge({ kbId, category, format });
    // 后端返回 blob；从响应头解析文件名，出错时后端统一 JSON 也按 blob 透传
    const disposition = res.headers?.["content-disposition"] || "";
    const match = disposition.match(/filename="([^"]+)"/);
    const fileName = match ? match[1] : `kb-${kbId}-${category}.${format}`;
    const blob = new Blob([res.data], { type: res.headers?.["content-type"] || "application/octet-stream" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url; a.download = fileName;
    a.click(); URL.revokeObjectURL(url);
    message.success("导出完成");
  } catch { message.error("导出失败，请确认有该知识库权限"); }
}

async function handleExport() {
  try {
    message.loading("正在导出...");
    const res = await getItemList({ kbId, pageSize: 500 });
    if (res.data.code !== "200") return message.error("获取列表失败");
    const items = res.data.data?.list || [];
    let md = `# ${kbInfo.value?.kbName || "知识库"} 导出\n\n导出时间: ${new Date().toLocaleString()}\n\n---\n\n`;
    for (const item of items) {
      if (item.knowledgeType === "folder") continue;
      md += `## ${item.itemTitle}\n\n`;
      md += `> 类型: ${item.knowledgeType} | 状态: ${item.itemStatus} | 更新: ${item.updatedAt || ""}\n\n`;
      md += item.contentText || item.summary || "(暂无内容)\n\n---\n\n";
    }
    const blob = new Blob([md], { type: "text/markdown" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url; a.download = `${kbInfo.value?.kbName || "export"}.md`;
    a.click(); URL.revokeObjectURL(url);
    message.success("导出完成");
  } catch { message.error("导出失败"); }
}

const saveLoading = ref(false);
const configFormRef = ref(null);
const showModelChangeModal = ref(false);
const originalEmbeddingModel = ref("");
const modelOptions = reactive({ embedding: [], reranker: [], fileProcessing: [], llm: [], multimodal: [], multimodalEmbedding: [], asr: [] });

// 向量维度只读展示：以模型管理页该 Embedding 模型的 defaultDimension 为准（A 方案）
const selectedEmbeddingOption = computed(() =>
  modelOptions.embedding.find((m) => m.value === configForm.embeddingModel) || null
);
const selectedEmbeddingDimension = computed(() => {
  const fromModel = selectedEmbeddingOption.value?.defaultDimension;
  return fromModel || configForm.embeddingDimension || null;
});
function onEmbeddingModelChange(value) {
  const opt = modelOptions.embedding.find((m) => m.value === value);
  configForm.embeddingDimension = opt?.defaultDimension ?? null;
}

const statusMap = {
  active: { color: "green", label: "生效中" },
  draft: { color: "blue", label: "草稿" },
};

const kbInfo = ref(null);
const activeTab = ref("overview");

const configForm = reactive({
  // KB 级模型配置
  embeddingModel: "",
  embeddingDimension: null,
  rerankerModel: "",
  llmModel: "",
  fileProcessingModel: null,
  enableSemanticChunk: false,
  multimodalModel: null,
  multimodalEmbeddingModel: null,
  enableImageEmbedding: false,
  enableEmbeddedImageVlm: false,
  embeddedImageVlmMode: "describe",
  embeddedImageVlmMaxImages: 20,
  asrModel: null,
  enableAsr: false,
  faqPriorityThreshold: 9.0,
  // LLM 思考模式（默认：问答开、富化关）
  llmThinkingQa: true,
  llmThinkingEnrichment: false,
  // chunk 问题生成（默认关）
  enableFaqGeneration: false,
  faqMaxQuestions: 3,
  // 检索融合策略（默认 weighted）
  fusionStrategy: "weighted",
});

// 自定义元数据 schema（结构化编辑，保存时序列化为 JSON 字符串提交）
const metadataSchemaFields = ref([]);
const metadataFieldTypes = ["string", "number", "enum", "date", "boolean"];
function addMetadataField() {
  metadataSchemaFields.value.push({
    name: "", label: "", type: "string", options: [], required: false, filterable: false, description: ""
  });
}
function removeMetadataField(index) {
  metadataSchemaFields.value.splice(index, 1);
}
function splitEnumOptions(field) {
  if (Array.isArray(field.options)) return field.options.join(", ");
  return "";
}
function setEnumOptions(field, text) {
  field.options = String(text || "").split(/[,，]/).map(s => s.trim()).filter(Boolean);
}

const graphActiveKeys = ref([]);
const graphAdvancedKeys = ref([]);
const graphPresets = ref([]);
const selectedGraphPresetKey = ref("");
const showGraphPresetModal = ref(false);
const pendingGraphPreset = ref(null);

// 守卫标志：预设应用期间跳过 watch 自动切换为 custom
const isApplyingPreset = ref(false);

// KB 级图谱开关（与 ext_attrs.enableGraph 同步，默认关闭）
const graphEnabled = ref(false);
const originalGraphEnabled = ref(false);

// 标签集合管理
const kbTags = ref([]);
const newTagName = ref("");
const newTagColor = ref("");
const tagColumns = [
  { title: "标签", key: "color", width: 160 },
  { title: "说明", dataIndex: "description", key: "description" },
  { title: "文档数", dataIndex: "docCount", key: "docCount", width: 100 },
  { title: "操作", key: "action", width: 80 },
];
// 打开关系增强时固化默认预设（代码基础设施），无需用户手填实体/关系规则
function applyDefaultGraphPreset() {
  if (!graphEnabled.value || selectedGraphPresetKey.value || !graphPresets.value.length) return;
  const preset = graphPresets.value.find(p => p.key === "code_infra") || graphPresets.value.find(p => p.key !== "custom");
  if (!preset?.graphConfig) return;
  const gc = preset.graphConfig;
  isApplyingPreset.value = true;
  try {
    graphConfig.entityTypes = (gc.entityTypes || []).map(et => ({ ...et }));
    graphConfig.relationTypes = (gc.relationTypes || []).map(rt => ({
      ...rt, sourceTypes: [...(rt.sourceTypes || [])], targetTypes: [...(rt.targetTypes || [])],
    }));
    graphConfig.impactRules = (gc.impactRules || []).map(r => ({ ...r }));
    graphConfig.extractionPromptExtra = gc.extractionPromptExtra || "";
    graphConfig.reverseEnhancementEnabled = true;
    selectedGraphPresetKey.value = preset.key;
  } finally {
    setTimeout(() => { isApplyingPreset.value = false; }, 0);
  }
}

function onGraphToggle() {
  // 开关切换仅标记变更，实际持久化在保存配置时一起提交
  if (graphEnabled.value) applyDefaultGraphPreset();
}

// 图谱配置（与 ext_attrs.graphConfig 双向同步）
const graphConfig = reactive({
  entityTypes: [],
  relationTypes: [],
  impactRules: [],
  extractionPromptExtra: "",
  // 图谱三路线开关（默认全关）
  declaredGraphEnabled: false,       // 声明式 / 半自动图谱（manifest 导入）
  queryMaterializationEnabled: false, // 查询具象化（实体/邻居/子图 guided 查询）
  reverseEnhancementEnabled: false,   // 反向增强（图谱线索注入检索/问答）
});

// 从 entityTypes 推导可选的类型选项（供 relationTypes 的 sourceTypes/targetTypes 使用）
const entityTypeOptions = computed(() =>
  graphConfig.entityTypes
    .filter(et => et.type)
    .map(et => ({ label: et.displayName ? `${et.displayName} (${et.type})` : et.type, value: et.type }))
);

const configRules = {
  embeddingModel: [{ required: true, message: "请选择向量模型" }],
};

async function loadKbInfo() {
  try {
    const res = await getKbDetail(kbId);
    if (res.data.code === "200") kbInfo.value = res.data.data;
  } catch {
    message.error("加载知识库信息失败");
  }
}

async function loadModelRegistry() {
  try {
    const res = await getModelRegistry();
    if (res.data.code === "200" && res.data.data) {
      modelOptions.embedding = res.data.data.embedding || [];
      modelOptions.reranker = res.data.data.reranker || [];
      modelOptions.fileProcessing = res.data.data.fileProcessing || [];
      modelOptions.llm = res.data.data.llm || [];
      modelOptions.multimodal = res.data.data.multimodal || [];
      modelOptions.multimodalEmbedding = res.data.data.multimodalEmbedding || [];
      modelOptions.asr = res.data.data.asr || [];
    }
  } catch { /* 降级 */ }
}

function safeJsonParse(str) {
  if (!str || typeof str !== "string") return null;
  try {
    return JSON.parse(str);
  } catch {
    return null;
  }
}

async function loadKbTags() {
  try {
    const res = await listKbTags(kbId);
    kbTags.value = res?.data?.data?.list || [];
  } catch (e) {
    kbTags.value = [];
  }
}

async function handleCreateTag() {
  const name = (newTagName.value || "").trim();
  if (!name) {
    message.warning("请输入标签名称");
    return;
  }
  try {
    await createKbTag(kbId, { name, color: newTagColor.value || null });
    message.success("标签已添加");
    newTagName.value = "";
    newTagColor.value = "";
    loadKbTags();
  } catch (e) {
    message.error("添加失败：" + (e?.response?.data?.message || e?.msg || "标签可能已存在"));
  }
}

async function handleDeleteTag(tagId) {
  try {
    await deleteKbTag(kbId, tagId);
    message.success("标签已删除");
    loadKbTags();
  } catch (e) {
    message.error("删除失败");
  }
}

async function loadConfig() {
  try {
    const res = await getKbConfig(kbId);
    if (res.data.code === "200" && res.data.data) {
      const data = res.data.data;
      if (data.embeddingModel) configForm.embeddingModel = data.embeddingModel;
      if (data.embeddingDimension) configForm.embeddingDimension = data.embeddingDimension;
      if (data.rerankerModel !== undefined) configForm.rerankerModel = data.rerankerModel || "";
      if (data.llmModel !== undefined) configForm.llmModel = data.llmModel || "";
      if (data.fileProcessingModel !== undefined) configForm.fileProcessingModel = data.fileProcessingModel;
      configForm.enableSemanticChunk = data.enableSemanticChunk === true;
      if (data.multimodalModel !== undefined) configForm.multimodalModel = data.multimodalModel;
      if (data.multimodalEmbeddingModel !== undefined) configForm.multimodalEmbeddingModel = data.multimodalEmbeddingModel;
      // 存量 KB 无显式开关时按已配模型回退，避免打开配置页保存后误关既有图片向量化
      configForm.enableImageEmbedding = data.enableImageEmbedding !== undefined
        ? data.enableImageEmbedding === true
        : !!data.multimodalEmbeddingModel;
      configForm.enableEmbeddedImageVlm = data.enableEmbeddedImageVlm === true;
      configForm.embeddedImageVlmMode = data.embeddedImageVlmMode || "describe";
      configForm.embeddedImageVlmMaxImages = data.embeddedImageVlmMaxImages ?? 20;
      if (data.asrModel !== undefined) configForm.asrModel = data.asrModel;
      configForm.enableAsr = data.enableAsr === true;
      configForm.faqPriorityThreshold = (data.faqPriorityThreshold !== undefined && data.faqPriorityThreshold !== null)
        ? data.faqPriorityThreshold : 9.0;
      // LLM 思考模式：后端 null 表示未配置，前端按默认值展示
      configForm.llmThinkingQa = data.llmThinkingQa !== undefined && data.llmThinkingQa !== null
        ? data.llmThinkingQa : true;
      configForm.llmThinkingEnrichment = data.llmThinkingEnrichment !== undefined && data.llmThinkingEnrichment !== null
        ? data.llmThinkingEnrichment : false;
      // chunk 问题生成：默认关
      configForm.enableFaqGeneration = data.enableFaqGeneration !== undefined && data.enableFaqGeneration !== null
        ? data.enableFaqGeneration : false;
      configForm.faqMaxQuestions = data.faqMaxQuestions || 3;
      // 检索融合策略：默认加权
      configForm.fusionStrategy = data.fusionStrategy || "weighted";
      // 自定义元数据 schema：兼容后端返回字符串或数组
      let schema = data.metadataSchema;
      if (typeof schema === "string") schema = safeJsonParse(schema);
      metadataSchemaFields.value = Array.isArray(schema)
        ? schema.map(f => ({
            name: f.name || "", label: f.label || "", type: f.type || "string",
            options: Array.isArray(f.options) ? f.options : [],
            required: !!f.required, filterable: !!f.filterable, description: f.description || ""
          }))
        : [];
      originalEmbeddingModel.value = data.embeddingModel || "";
      // 加载 KB 级图谱开关（缺省视为关闭）
      graphEnabled.value = data.enableGraph === true;
      originalGraphEnabled.value = graphEnabled.value;
      // 加载 graphConfig
      const gc = safeJsonParse(data.graphConfig);
      if (gc) {
        graphConfig.entityTypes = gc.entityTypes || [];
        graphConfig.relationTypes = gc.relationTypes || [];
        graphConfig.impactRules = gc.impactRules || [];
        graphConfig.extractionPromptExtra = gc.extractionPromptExtra || "";
        graphConfig.declaredGraphEnabled = gc.declaredGraphEnabled === true;
        graphConfig.queryMaterializationEnabled = gc.queryMaterializationEnabled === true;
        graphConfig.reverseEnhancementEnabled = gc.reverseEnhancementEnabled === true;
        // 根据已保存的配置推断预设选中状态
        selectedGraphPresetKey.value = detectGraphPreset(gc);
      }
    }
  } catch { /* 首次无配置 */ }
}

function detectGraphPreset(gc) {
  // 空配置 → custom
  if (!gc || (!gc.entityTypes?.length && !gc.relationTypes?.length && !gc.impactRules?.length && !gc.extractionPromptExtra)) {
    return "";
  }
  // 遍历预设，检查是否匹配
  for (const p of graphPresets.value) {
    if (p.key === "custom") continue;
    const pgc = p.graphConfig;
    if (!pgc) continue;
    if (
      deepEqualEntityTypes(gc.entityTypes || [], pgc.entityTypes || []) &&
      deepEqualRelationTypes(gc.relationTypes || [], pgc.relationTypes || []) &&
      deepEqualImpactRules(gc.impactRules || [], pgc.impactRules || []) &&
      (gc.extractionPromptExtra || "") === (pgc.extractionPromptExtra || "")
    ) {
      return p.key;
    }
  }
  // 有内容但不匹配任何预设 → custom
  return "custom";
}

function deepEqualEntityTypes(a, b) {
  if (a.length !== b.length) return false;
  return a.every((et, i) => et.type === b[i].type && et.displayName === b[i].displayName && et.description === b[i].description);
}

function deepEqualRelationTypes(a, b) {
  if (a.length !== b.length) return false;
  return a.every((rt, i) =>
    rt.relation === b[i].relation &&
    rt.description === b[i].description &&
    arraysEqual(rt.sourceTypes || [], b[i].sourceTypes || []) &&
    arraysEqual(rt.targetTypes || [], b[i].targetTypes || [])
  );
}

function deepEqualImpactRules(a, b) {
  if (a.length !== b.length) return false;
  return a.every((r, i) =>
    r.relation === b[i].relation &&
    (r.sourceType || "*") === (b[i].sourceType || "*") &&
    (r.targetType || "*") === (b[i].targetType || "*") &&
    (r.impactLevel || "MEDIUM") === (b[i].impactLevel || "MEDIUM")
  );
}

function arraysEqual(a, b) {
  if (a.length !== b.length) return false;
  const sa = [...a].sort();
  const sb = [...b].sort();
  return sa.every((v, i) => v === sb[i]);
}

async function handleSave() {
  try {
    await configFormRef.value?.validate();
  } catch { return; }

  // 保存前按所选模型的 defaultDimension 同步维度（后端保存时也会以 kb_model.defaultDimension 强制同步）
  if (selectedEmbeddingOption.value?.defaultDimension) {
    configForm.embeddingDimension = selectedEmbeddingOption.value.defaultDimension;
  }

  if (
    originalEmbeddingModel.value &&
    configForm.embeddingModel !== originalEmbeddingModel.value &&
    kbInfo.value?.itemCount > 0
  ) {
    showModelChangeModal.value = true;
    return;
  }
  await doSave();
}

async function confirmModelChange() {
  showModelChangeModal.value = false;
  await doSave();
}

function cancelModelChange() {
  showModelChangeModal.value = false;
}

function buildGraphConfigJson() {
  // 如果所有字段都为空，返回 null（不传 graphConfig）
  const hasContent =
    graphConfig.entityTypes.length > 0 ||
    graphConfig.relationTypes.length > 0 ||
    graphConfig.impactRules.length > 0 ||
    (graphConfig.extractionPromptExtra && graphConfig.extractionPromptExtra.trim().length > 0) ||
    graphConfig.declaredGraphEnabled ||
    graphConfig.queryMaterializationEnabled ||
    graphConfig.reverseEnhancementEnabled;
  if (!hasContent) return null;

  const gc = {
    entityTypes: graphConfig.entityTypes.filter(et => et.type),
    relationTypes: graphConfig.relationTypes.filter(rt => rt.relation),
    impactRules: graphConfig.impactRules.filter(r => r.relation),
    extractionPromptExtra: graphConfig.extractionPromptExtra || "",
    declaredGraphEnabled: graphConfig.declaredGraphEnabled === true,
    queryMaterializationEnabled: graphConfig.queryMaterializationEnabled === true,
    reverseEnhancementEnabled: graphConfig.reverseEnhancementEnabled === true,
  };
  return JSON.stringify(gc);
}

async function doSave() {
  saveLoading.value = true;
  try {
    const payload = {
      embeddingModel: configForm.embeddingModel,
      embeddingDimension: configForm.embeddingDimension,
      rerankerModel: configForm.rerankerModel || "",
      llmModel: configForm.llmModel || "",
      fileProcessingModel: configForm.fileProcessingModel || null,
      enableSemanticChunk: configForm.enableSemanticChunk,
      multimodalModel: configForm.multimodalModel || null,
      multimodalEmbeddingModel: configForm.multimodalEmbeddingModel || null,
      enableImageEmbedding: configForm.enableImageEmbedding,
      enableEmbeddedImageVlm: configForm.enableEmbeddedImageVlm,
      embeddedImageVlmMode: configForm.embeddedImageVlmMode,
      embeddedImageVlmMaxImages: configForm.embeddedImageVlmMaxImages,
      asrModel: configForm.asrModel || null,
      enableAsr: configForm.enableAsr,
      enableGraph: graphEnabled.value,
      graphConfig: buildGraphConfigJson(),
      faqPriorityThreshold: configForm.faqPriorityThreshold,
      llmThinkingQa: configForm.llmThinkingQa,
      llmThinkingEnrichment: configForm.llmThinkingEnrichment,
      enableFaqGeneration: configForm.enableFaqGeneration,
      faqMaxQuestions: configForm.faqMaxQuestions,
      fusionStrategy: configForm.fusionStrategy,
      // 过滤掉未填 name 的空行；序列化为 JSON 数组字符串
      metadataSchema: JSON.stringify(
        metadataSchemaFields.value
          .filter(f => f.name && f.name.trim())
          .map(f => ({
            name: f.name.trim(), label: (f.label || f.name).trim(), type: f.type,
            options: f.type === "enum" ? (f.options || []) : [],
            required: !!f.required, filterable: !!f.filterable, description: f.description || ""
          }))
      ),
    };
    await updateKbConfig(kbId, payload);
    originalEmbeddingModel.value = configForm.embeddingModel;
    originalGraphEnabled.value = graphEnabled.value;
    message.success("配置保存成功");
  } catch {
    message.error("保存失败");
  } finally {
    saveLoading.value = false;
  }
}

onMounted(() => {
  loadModelRegistry();
  loadKbInfo();
  loadConfig();
  loadGraphPresets();
  loadAclResources();
  loadAclSubjects();
  loadKbTags();
});

async function loadGraphPresets() {
  try {
    const res = await getGraphConfigPresets();
    if (res.data.code === "200" && res.data.data) {
      graphPresets.value = res.data.data;
      applyDefaultGraphPreset();
    }
  } catch { /* 降级，无预设不影响使用 */ }
}

function selectGraphPreset(preset) {
  if (preset.key === "custom") {
    // 自定义：清空所有配置
    pendingGraphPreset.value = preset;
    showGraphPresetModal.value = true;
    return;
  }
  pendingGraphPreset.value = preset;
  showGraphPresetModal.value = true;
}

function applyGraphPreset() {
  const p = pendingGraphPreset.value;
  if (!p) return;
  const gc = p.graphConfig;
  isApplyingPreset.value = true;
  try {
    if (!gc || p.key === "custom") {
      // 自定义：清空
      graphConfig.entityTypes = [];
      graphConfig.relationTypes = [];
      graphConfig.impactRules = [];
      graphConfig.extractionPromptExtra = "";
      graphActiveKeys.value = [];
      selectedGraphPresetKey.value = p.key;
    } else {
      // 深拷贝预设数据
      graphConfig.entityTypes = (gc.entityTypes || []).map(et => ({ ...et }));
      graphConfig.relationTypes = (gc.relationTypes || []).map(rt => ({
        ...rt,
        sourceTypes: [...(rt.sourceTypes || [])],
        targetTypes: [...(rt.targetTypes || [])],
      }));
      graphConfig.impactRules = (gc.impactRules || []).map(r => ({ ...r }));
      graphConfig.extractionPromptExtra = gc.extractionPromptExtra || "";
      // 自动展开所有折叠面板
      graphActiveKeys.value = ["entityTypes", "relationTypes", "impactRules"];
      selectedGraphPresetKey.value = p.key;
    }
  } finally {
    showGraphPresetModal.value = false;
    pendingGraphPreset.value = null;
    // 延迟清除守卫，确保 deep watch 回调已执行完
    setTimeout(() => { isApplyingPreset.value = false; }, 0);
  }
}

function cancelGraphPreset() {
  showGraphPresetModal.value = false;
  pendingGraphPreset.value = null;
}

// 监听 graphConfig 变动，手动修改后自动切换到 custom
function watchGraphConfigChange() {
  if (isApplyingPreset.value) return;
  if (selectedGraphPresetKey.value && selectedGraphPresetKey.value !== "custom") {
    selectedGraphPresetKey.value = "custom";
  }
}

// 深度监视 graphConfig 的所有字段变化
watch(
  () => [
    graphConfig.entityTypes,
    graphConfig.relationTypes,
    graphConfig.impactRules,
    graphConfig.extractionPromptExtra,
    graphConfig.declaredGraphEnabled,
    graphConfig.queryMaterializationEnabled,
    graphConfig.reverseEnhancementEnabled,
  ],
  () => {
    watchGraphConfigChange();
  },
  { deep: true }
);
</script>

<style lang="less" scoped>
.kb-config-page {
  padding: 24px 28px 48px;
  min-height: calc(100vh - 96px);
  max-width: 1280px;
  margin: 0 auto;
}

.page-breadcrumb { margin-bottom: 20px; }

.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 24px 28px;
  margin-bottom: 8px;
  background: linear-gradient(120deg, #f0f7ff 0%, #fafbff 60%, #fff 100%);
  border: 1px solid #e6efff;
  border-radius: 14px;
}

.page-header-main { display: flex; align-items: center; gap: 18px; min-width: 0; }

.kb-avatar {
  flex-shrink: 0;
  width: 60px;
  height: 60px;
  border-radius: 14px;
  background: linear-gradient(135deg, #1677ff, #4096ff);
  color: #fff;
  font-size: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6px 16px rgba(22, 119, 255, 0.25);
}

.page-header-text { min-width: 0; }
.page-title-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.page-title { margin: 0; font-size: 22px; font-weight: 600; color: #1f2329; line-height: 1.3; }

.page-subtitle {
  margin-top: 8px;
  color: #8c8c8c;
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  .dot { color: #d9d9d9; }
}

.page-header-actions { display: flex; gap: 10px; flex-shrink: 0; }

.config-tabs {
  :deep(.ant-tabs-nav) { margin-bottom: 20px; }
  :deep(.ant-tabs-tab) { font-size: 14px; padding: 10px 4px; }
  :deep(.ant-tabs-content) { padding-top: 4px; }
}

.tab-intro {
  margin-bottom: 20px;
  h3 { margin: 0 0 6px; font-size: 17px; font-weight: 600; color: #1f2329; }
  p { margin: 0; color: #8c8c8c; font-size: 13px; }
}

.section-card {
  margin-bottom: 16px;
  border-radius: 12px;
  border: 1px solid #f0f0f0;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.03);
  :deep(.ant-card-head) { border-bottom: 1px solid #f5f5f5; padding: 0 24px; min-height: 52px; }
  :deep(.ant-card-body) { padding: 24px; }
}

.section-title {
  font-size: 15px;
  font-weight: 600;
  color: #262626;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  .anticon { color: #1677ff; font-size: 16px; }
}

.section-alert { margin-bottom: 24px; }

.sub-section-title {
  font-size: 14px;
  font-weight: 600;
  color: #434343;
  margin: 20px 0 14px;
  padding-left: 10px;
  border-left: 3px solid #1677ff;
  line-height: 1.4;
  &:first-child { margin-top: 0; }
}

.field-hint { margin-top: 4px; color: #8c8c8c; font-size: 12px; line-height: 1.6; }
.field-hint-warn { color: #d48806; }

.quick-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 14px;
  @media (max-width: 768px) { grid-template-columns: repeat(2, 1fr); }
  @media (max-width: 480px) { grid-template-columns: 1fr; }
}

.quick-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  padding: 18px;
  border: 1px solid #e8ecf2;
  border-radius: 10px;
  background: #fff;
  cursor: pointer;
  transition: all 0.2s ease;
  &:hover {
    border-color: #91caff;
    background: #f7fbff;
    box-shadow: 0 6px 16px rgba(22, 119, 255, 0.08);
    transform: translateY(-2px);
  }
}

.quick-icon {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 19px;
}
.quick-icon-blue { background: #e6f4ff; color: #1677ff; }
.quick-icon-green { background: #e8ffea; color: #389e0d; }
.quick-icon-purple { background: #f3e8ff; color: #722ed1; }
.quick-icon-cyan { background: #e6fffb; color: #08979c; }
.quick-icon-amber { background: #fff7e6; color: #d48806; }

.quick-label { font-size: 14px; font-weight: 600; color: #262626; display: flex; align-items: center; gap: 4px; }
.quick-desc { font-size: 12px; color: #8c8c8c; }

.graph-toggle {
  padding: 16px 18px;
  border: 1px solid #e8ecf2;
  border-radius: 10px;
  background: #fafbfc;
  transition: all 0.2s ease;
  &.graph-toggle-on { border-color: #91caff; background: #f5faff; }
}
.graph-toggle-main { display: flex; align-items: center; justify-content: space-between; gap: 24px; }
.graph-toggle-title { font-weight: 600; color: #262626; font-size: 14px; }
.graph-toggle-desc { color: #8c8c8c; font-size: 12px; margin-top: 4px; line-height: 1.6; }
.graph-toggle-note {
  margin-top: 12px;
  padding: 8px 12px;
  border-radius: 6px;
  background: #fffbe6;
  border: 1px solid #ffe58f;
  color: #ad6800;
  font-size: 12px;
  display: flex;
  align-items: center;
  gap: 6px;
}

.preset-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
  @media (max-width: 1100px) { grid-template-columns: repeat(2, 1fr); }
  @media (max-width: 768px) { grid-template-columns: 1fr; }
}

.preset-card {
  border: 1px solid #e8ecf2;
  border-radius: 10px;
  padding: 14px 16px;
  cursor: pointer;
  transition: all 0.2s ease;
  background: #fff;
  display: flex;
  flex-direction: column;
  gap: 10px;
  &:hover { border-color: #91caff; background: #f7fbff; box-shadow: 0 4px 12px rgba(22, 119, 255, 0.08); }
  &.selected {
    border-color: #1677ff;
    background: #e6f4ff;
    box-shadow: 0 0 0 2px rgba(22, 119, 255, 0.12);
  }
}
.preset-card-header { display: flex; align-items: center; gap: 8px; }
.preset-card-icon { font-size: 26px; line-height: 1; flex-shrink: 0; }
.preset-card-name { font-size: 14px; font-weight: 600; color: #1a1a1a; flex: 1; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.preset-card-check {
  flex-shrink: 0;
  .selected & :deep(.ant-checkbox-inner) { border-color: #1677ff; background-color: #1677ff; }
}
.preset-card-body { flex: 1; }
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
.preset-card-tags { display: flex; flex-wrap: wrap; gap: 4px; }

.acl-picker-card { margin-bottom: 16px; }
.acl-picker { display: flex; align-items: flex-end; gap: 28px; flex-wrap: wrap; }
.acl-picker-field { display: flex; flex-direction: column; gap: 8px; }
.acl-picker-field > label { font-size: 13px; font-weight: 500; color: #595959; }
.acl-picker-field-grow { flex: 1; min-width: 240px; max-width: 460px; }
.acl-picker-field-grow :deep(.ant-select) { width: 100%; }
.acl-picker-tip { margin-top: 14px; color: #8c8c8c; font-size: 12px; }

.acl-rules-card :deep(.ant-card-head) { min-height: 56px; }
.acl-rules-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 16px;
  margin-bottom: 16px;
  background: #fafbfc;
  border: 1px solid #f0f0f0;
  border-radius: 8px;
  font-size: 13px;
  color: #595959;
  strong { color: #262626; }
}
.acl-rule-summary { display: inline-flex; gap: 6px; }
.acl-table { margin-bottom: 8px; }
.empty-text { color: #bfbfbf; font-size: 12px; }

.acl-placeholder {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 60px 16px;
  text-align: center;
}
.acl-placeholder-icon {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  background: #f5f7fa;
  color: #bfbfbf;
  font-size: 26px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 14px;
}
.acl-placeholder-title { font-size: 14px; font-weight: 600; color: #595959; }
.acl-placeholder-desc { margin-top: 6px; font-size: 12px; color: #bfbfbf; }

.acl-subject-tip { margin-top: 6px; font-size: 12px; color: #8c8c8c; line-height: 1.5; }
.acl-modal-target {
  padding: 10px 12px;
  margin-bottom: 20px;
  background: #f7fbff;
  border: 1px solid #e6efff;
  border-radius: 6px;
  font-size: 13px;
  color: #595959;
  strong { color: #1677ff; }
}
</style>

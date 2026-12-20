<template>
  <div class="item-list-page">
    <PageBackButton fallback="/kb/list" />
    <!-- 面包屑 -->
    <a-breadcrumb style="margin-bottom: 16px">
      <a-breadcrumb-item>
        <router-link to="/kb/list">知识库管理</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item v-for="crumb in kbPathChain" :key="crumb.id">
        <router-link :to="`/kb/list?parentId=${crumb.id}`">{{ crumb.name }}</router-link>
      </a-breadcrumb-item>
      <a-breadcrumb-item>{{ kbName || '知识对象列表' }}</a-breadcrumb-item>
    </a-breadcrumb>

    <a-row :gutter="16">
      <!-- 右侧文档列表（全宽） -->
      <a-col :span="24">
        <div class="content-area">
          <!-- 操作栏 -->
          <div class="toolbar">
            <a-space>
              <a-input-search
                v-model:value="searchKeyword"
                placeholder="搜索文档名称"
                style="width: 220px"
                @search="onSearch"
                allow-clear
              />
              <a-select
                v-model:value="statusFilter"
                placeholder="状态筛选"
                style="width: 120px"
                allow-clear
                @change="onSearch"
              >
                <a-select-option value="active">生效中</a-select-option>
                <a-select-option value="draft">草稿</a-select-option>
                <a-select-option value="archived">已归档</a-select-option>
                <a-select-option value="deleted">已删除</a-select-option>
              </a-select>
            </a-space>

            <a-space>
              <a-button :disabled="!selectedRowKeys.length" @click="openBatchTag">
                &#127775; 批量打标
              </a-button>
              <a-popconfirm
                :title="`确定删除选中的 ${selectedRowKeys.length} 个文档？`"
                ok-text="确定"
                cancel-text="取消"
                @confirm="handleBatchDelete"
              >
                <a-button
                  type="primary"
                  danger
                  :disabled="!selectedRowKeys.length"
                >
                  批量删除
                </a-button>
              </a-popconfirm>
              <a-button @click="showFolderModal = true">
                &#128193; 新建文件夹
              </a-button>
              <a-button type="primary" @click="goImport">
                &#8682; 导入文档
              </a-button>
              <a-button @click="goManualInput">
                &#9997; 人工录入
              </a-button>
            </a-space>
          </div>

          <!-- 文件夹路径 -->
          <div class="path-bar" v-if="parentId">
            <a-button type="link" @click="goToPath('')">
              &#128194; 根目录
            </a-button>
            <span v-for="(p, idx) in pathNames" :key="idx">
              <span style="margin: 0 4px">/</span>
              <a-button type="link" @click="goToPath(p.id)">{{ p.name }}</a-button>
            </span>
          </div>

          <!-- 表格 -->
          <a-table
            :columns="columns"
            :data-source="list"
            :loading="loading"
            :pagination="pagination"
            :row-selection="rowSelection"
            row-key="itemId"
            @change="onTableChange"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'title'">
                <a-space>
                  <span v-if="record.knowledgeType !== 'folder'">&#128196;</span>
                  <span v-else style="color: #faad14">&#128193;</span>
                  <a v-if="record.knowledgeType !== 'folder'" @click="goChunks(record.itemId)">
                    {{ record.itemTitle }}
                  </a>
                  <a v-else @click="parentId = record.itemId">{{ record.name || record.itemTitle }}</a>
                </a-space>
              </template>

              <template v-if="column.key === 'status'">
                <a-tag :color="statusMap[record.itemStatus]?.color">
                  {{ statusMap[record.itemStatus]?.label || record.itemStatus }}
                </a-tag>
              </template>

              <template v-if="column.key === 'knowledgeType'">
                <a-tag v-if="record.knowledgeType === 'folder'" color="orange">文件夹</a-tag>
                <a-tag v-else-if="record.knowledgeType === 'document'" color="blue">文档</a-tag>
                <a-tag v-else>{{ record.knowledgeType }}</a-tag>
              </template>

              <template v-if="column.key === 'tags'">
                <a-space :size="4" wrap>
                  <a-tag v-for="t in (record.tags || [])" :key="t" color="blue">{{ t }}</a-tag>
                  <span v-if="!record.tags || !record.tags.length" style="color: #999">-</span>
                </a-space>
              </template>

              <template v-if="column.key === 'classificationLevel'">
                <a-tag v-if="record.classificationLevel === 'restricted'" color="red">受限</a-tag>
                <a-tag v-else-if="record.classificationLevel === 'sensitive'" color="orange">敏感</a-tag>
                <span v-else style="color: #999">普通</span>
              </template>

              <template v-if="column.key === 'action'">
                <a-space v-if="record.knowledgeType !== 'folder'" :size="2">
                  <a-tooltip :title="favoriteMap[record.itemId] ? '取消收藏' : '收藏'">
                    <a-button type="text" size="small" :style="{ color: favoriteMap[record.itemId] ? '#faad14' : undefined }" @click="toggleFav(record)">
                      <template #icon><StarOutlined /></template>
                    </a-button>
                  </a-tooltip>
                  <a-tooltip title="分享">
                    <a-button type="text" size="small" @click="openShare(record)">
                      <template #icon><ShareAltOutlined /></template>
                    </a-button>
                  </a-tooltip>
                  <a-tooltip title="预览原文">
                    <a-button type="text" size="small" @click="previewItem(record)">
                      <template #icon><EyeOutlined /></template>
                    </a-button>
                  </a-tooltip>
                  <a-tooltip title="文档详情与管理">
                    <a-button type="text" size="small" @click="openDetail(record)">
                      <template #icon><UnorderedListOutlined /></template>
                    </a-button>
                  </a-tooltip>
                  <a-popconfirm
                    title="确定删除该文档？"
                    @confirm="handleDeleteOne(record.itemId)"
                  >
                    <a-button type="text" size="small" danger>
                      <template #icon><DeleteOutlined /></template>
                    </a-button>
                  </a-popconfirm>
                </a-space>
                <a-space v-else :size="2">
                  <a-tooltip title="重命名">
                    <a-button type="text" size="small" @click="openRename(record)">
                      <template #icon><EditOutlined /></template>
                    </a-button>
                  </a-tooltip>
                  <a-popconfirm
                    title="确定删除该文件夹？"
                    @confirm="handleDeleteOne(record.itemId)"
                  >
                    <a-button type="text" size="small" danger>
                      <template #icon><DeleteOutlined /></template>
                    </a-button>
                  </a-popconfirm>
                </a-space>
              </template>
            </template>
          </a-table>
        </div>
      </a-col>
    </a-row>

    <!-- 分享管理弹窗 -->
    <a-modal v-model:visible="shareVisible" :title="'分享 · ' + (shareItem?.itemTitle || '')" :footer="null" width="680px">
      <div class="share-bar">
        <a-input-number v-model:value="shareTtl" :min="1" placeholder="有效期（小时）" style="width: 170px" addon-after="小时" />
        <a-button type="primary" :loading="shareLoading" @click="doCreateShare">生成分享</a-button>
        <span class="share-hint">不填有效期则按系统默认；留空的分享长期有效。</span>
      </div>
      <a-table :columns="shareColumns" :data-source="shareList" row-key="id" :pagination="false" size="small">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'token'">
            <code>{{ record.shareToken }}</code>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="record.revoked ? 'default' : 'green'">{{ record.revoked ? '已撤回' : '有效' }}</a-tag>
          </template>
          <template v-else-if="column.key === 'action'">
            <a-space :size="4">
              <a @click="copyShare(record)">复制口令</a>
              <a @click="doResolve(record)">查看内容</a>
              <a-popconfirm v-if="!record.revoked" title="撤回该分享？" @confirm="doRevoke(record)">
                <a>撤回</a>
              </a-popconfirm>
            </a-space>
          </template>
        </template>
      </a-table>
      <a-empty v-if="!shareList.length" description="暂无分享记录" style="margin:20px 0" />
      <a-alert v-if="resolveText" type="info" show-icon class="share-resolve" message="分享内容" :description="resolveText" />
    </a-modal>

    <!-- 新建文件夹弹窗 -->
    <a-modal
      v-model:visible="showFolderModal"
      title="新建文件夹"
      @ok="handleCreateFolder"
      @cancel="showFolderModal = false"
      ok-text="创建"
      cancel-text="取消"
    >
      <a-form :model="folderForm" layout="vertical">
        <a-form-item label="文件夹名称" required>
          <a-input
            v-model:value="folderForm.name"
            placeholder="请输入文件夹名称"
            :maxlength="128"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 原文预览弹窗 -->
    <a-modal
      v-model:visible="rawVisible"
      :title="rawTitle"
      width="800px"
      :footer="null"
    >
      <a-spin :spinning="rawLoading">
        <div class="raw-viewer">
          <!-- PDF：浏览器内嵌查看器真正渲染原件（文字+图片+版式） -->
          <iframe
            v-if="rawRenderType === 'pdf' && rawSourceUrl"
            :src="rawSourceUrl"
            class="raw-pdf-frame"
          />
          <!-- 图片：直接显示原图 -->
          <div v-else-if="rawRenderType === 'image' && rawSourceUrl" class="raw-image-wrap">
            <img :src="rawSourceUrl" :alt="rawTitle" class="raw-image" />
          </div>
          <!-- Office（PPT/Word/Excel）：无 LibreOffice，按 [Slide N] 分页展示图文 + 下载原件 -->
          <div v-else-if="rawRenderType === 'office'" class="raw-office">
            <div v-if="rawSourceUrl" class="raw-download-bar">
              <a :href="rawSourceUrl" target="_blank" download>下载原件查看完整版式</a>
              <span>（当前环境未安装文档转换服务，以下为解析后的分页图文）</span>
            </div>
            <div
              v-for="(slide, si) in rawSlides"
              :key="si"
              class="raw-slide"
            >
              <div class="raw-slide-title">{{ slide.title }}</div>
              <div v-if="slide.images && slide.images.length" class="raw-slide-images">
                <img
                  v-for="(img, ii) in slide.images"
                  :key="ii"
                  :src="img.url"
                  :alt="img.caption || ('图 ' + (ii + 1))"
                  class="raw-slide-image"
                />
              </div>
              <pre class="raw-slide-text">{{ slide.text }}</pre>
            </div>
            <div v-if="!rawSlides.length" class="raw-content">{{ rawContent }}</div>
          </div>
          <!-- 纯文本/Markdown 兜底 -->
          <div v-else class="raw-content">{{ rawContent }}</div>
        </div>
      </a-spin>
    </a-modal>

    <!-- 重新上传弹窗 -->
    <a-modal
      v-model:visible="reuploadVisible"
      title="重新上传文档"
      width="480px"
      :confirm-loading="reuploadLoading"
      @ok="handleReupload"
      @cancel="reuploadVisible = false"
      ok-text="确认上传"
      cancel-text="取消"
    >
      <a-form layout="vertical">
        <a-form-item label="目标文档">
          <a-input :value="reuploadTarget?.itemTitle" disabled />
        </a-form-item>
        <a-form-item label="选择新文件" required>
          <a-upload-dragger
            :file-list="reuploadFileList"
            :max-count="1"
            :accept="acceptTypes"
            :before-upload="onReuploadFile"
            @remove="reuploadFileList = []"
          >
            <p class="upload-icon">📥</p>
            <p class="upload-text">点击或拖拽新文件到此区域</p>
            <p class="upload-hint">
              支持 PDF、Word、TXT、Markdown、CSV、图片，单文件最大 20MB
            </p>
          </a-upload-dragger>
        </a-form-item>
        <a-form-item label="定时生效（可选）">
          <a-date-picker
            v-model:value="reuploadEffectiveAt"
            style="width: 100%"
            :show-time="true"
            format="YYYY-MM-DD HH:mm:ss"
            :disabled-date="disabledEffectiveDate"
            placeholder="留空则上传后立即生效"
          />
          <span style="font-size: 12px; color: #999">
            设置未来时间后，新版本会先解析入库但不生效，到点自动切换；留空或仅作者/管理员可设置。
          </span>
        </a-form-item>
        <a-alert
          type="info"
          show-icon
          :message="reuploadEffectiveAt
            ? '已设置定时生效：新版本将在指定时刻自动切换，到点前仍由当前版本对外服务，旧版本保留在版本历史中。'
            : '重新上传将替换原文件并重新解析、分块、向量化，旧版本会保留在版本历史中。'"
        />
      </a-form>
    </a-modal>

    <!-- 重命名弹窗 -->
    <a-modal
      v-model:visible="renameVisible"
      title="重命名"
      :confirm-loading="renameLoading"
      @ok="handleRename"
      @cancel="renameVisible = false"
      ok-text="确认"
      cancel-text="取消"
    >
      <a-form layout="vertical">
        <a-form-item label="当前名称">
          <a-input :value="renameTarget?.itemTitle" disabled />
        </a-form-item>
        <a-form-item label="新名称" required>
          <a-input
            v-model:value="renameNewName"
            placeholder="请输入新名称"
            :maxlength="128"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 移动弹窗 -->
    <a-modal
      v-model:visible="moveVisible"
      title="移动到..."
      :confirm-loading="moveLoading"
      @ok="handleMove"
      @cancel="moveVisible = false"
      ok-text="确认移动"
      cancel-text="取消"
    >
      <a-form layout="vertical">
        <a-form-item label="当前文档">
          <a-input :value="moveTarget?.itemTitle" disabled />
        </a-form-item>
        <a-form-item label="目标文件夹">
          <a-radio-group v-model:value="moveTargetParentId" style="width: 100%">
            <div style="max-height: 300px; overflow-y: auto">
              <div style="padding: 4px 0">
                <a-radio :value="0">📁 根目录</a-radio>
              </div>
              <div
                v-for="f in folderTree"
                :key="f.itemId"
                style="padding: 4px 0"
              >
                <a-radio :value="Number(f.itemId)">📁 {{ f.itemTitle || f.name }}</a-radio>
              </div>
            </div>
          </a-radio-group>
          <span v-if="!folderTree.length" style="color: #999">无可选文件夹，将移到根目录</span>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 处理进度时间线抽屉：默认挂载到 body，由 antd 统一分配递增 z-index。
         若沿用详情抽屉的 get-container=false + absolute，会与详情抽屉同层且 DOM 在前，
         导致从详情里点开时被详情抽屉盖住（必须关掉详情才看得见）。 -->
    <a-drawer
      v-model:open="progressVisible"
      :title="`处理进度 · ${progressTitle}`"
      width="520"
    >
      <a-spin :spinning="progressLoading">
        <DocumentProgressTimeline :progress="currentProgress" />
      </a-spin>
    </a-drawer>

    <!-- 文档详情与管理抽屉：把原先堆在操作列的操作按职责分区承载 -->
    <a-drawer
      v-model:open="detailVisible"
      :title="detailTitle"
      width="560"
      :get-container="false"
      :style="{ position: 'absolute' }"
    >
      <div v-if="detailRecord" class="detail-drawer">
        <!-- 文档概要 -->
        <div class="detail-summary">
          <div class="ds-title">{{ detailRecord.itemTitle || detailRecord.name }}</div>
          <div class="ds-meta">
            <a-tag :color="statusMap[detailRecord.itemStatus]?.color">
              {{ statusMap[detailRecord.itemStatus]?.label || detailRecord.itemStatus }}
            </a-tag>
            <a-tag>{{ detailRecord.contentType || '文档' }}</a-tag>
            <span v-if="detailRecord.itemVersion">v{{ detailRecord.itemVersion }}</span>
          </div>
        </div>

        <a-tabs v-model:activeKey="detailTab" class="detail-tabs">
          <!-- 内容：查看类操作 -->
          <a-tab-pane key="content" tab="内容">
            <div class="op-list">
              <button class="op-row" @click="previewItem(detailRecord)">
                <span class="op-ico"><EyeOutlined /></span>
                <span class="op-text"><b>预览原文</b><small>查看解析后的完整原文内容</small></span>
                <RightOutlined class="op-arrow" />
              </button>
              <button class="op-row" @click="openProgress(detailRecord)">
                <span class="op-ico"><PlayCircleOutlined /></span>
                <span class="op-text"><b>处理进度</b><small>查看解析、分块、向量化各阶段状态</small></span>
                <RightOutlined class="op-arrow" />
              </button>
              <button class="op-row" @click="goChunks(detailRecord.itemId)">
                <span class="op-ico"><FileSearchOutlined /></span>
                <span class="op-text"><b>切片管理</b><small>查看并管理分块结果</small></span>
                <RightOutlined class="op-arrow" />
              </button>
              <button class="op-row" @click="openSummary(detailRecord)">
                <span class="op-ico"><InfoCircleOutlined /></span>
                <span class="op-text"><b>文档摘要</b><small>查看或重新生成摘要</small></span>
                <RightOutlined class="op-arrow" />
              </button>
            </div>
          </a-tab-pane>

          <!-- 版本：内容维护类操作 -->
          <a-tab-pane key="version" tab="版本与索引">
            <div class="op-list">
              <button class="op-row" @click="openVersionHistory(detailRecord)">
                <span class="op-ico"><HistoryOutlined /></span>
                <span class="op-text"><b>版本历史</b><small>对比、回滚、管理定时生效版本</small></span>
                <RightOutlined class="op-arrow" />
              </button>
              <button class="op-row" @click="openReupload(detailRecord)">
                <span class="op-ico"><CloudUploadOutlined /></span>
                <span class="op-text"><b>重新上传</b><small>替换文件并生成新版本</small></span>
                <RightOutlined class="op-arrow" />
              </button>
              <a-popconfirm
                title="确定重建索引？将重新分块并向量化该文档。"
                @confirm="handleReindex(detailRecord.itemId)"
              >
                <button class="op-row">
                  <span class="op-ico"><ReloadOutlined /></span>
                  <span class="op-text"><b>重建索引</b><small>重新分块并向量化，不更换文件</small></span>
                  <RightOutlined class="op-arrow" />
                </button>
              </a-popconfirm>
            </div>
          </a-tab-pane>

          <!-- 属性：元数据与位置类操作 -->
          <a-tab-pane key="property" tab="属性与位置">
            <div class="op-list">
              <button class="op-row" @click="openRename(detailRecord)">
                <span class="op-ico"><EditOutlined /></span>
                <span class="op-text"><b>重命名</b><small>修改文档显示名称</small></span>
                <RightOutlined class="op-arrow" />
              </button>
              <button class="op-row" @click="openSingleTag(detailRecord)">
                <span class="op-ico"><TagOutlined /></span>
                <span class="op-text"><b>打标签</b><small>为文档添加或管理标签</small></span>
                <RightOutlined class="op-arrow" />
              </button>
              <button class="op-row" @click="openMetadata(detailRecord)">
                <span class="op-ico"><SettingOutlined /></span>
                <span class="op-text"><b>元数据与密级</b><small>设置密级及自定义元数据</small></span>
                <RightOutlined class="op-arrow" />
              </button>
              <button class="op-row" @click="openMove(detailRecord)">
                <span class="op-ico"><SwapOutlined /></span>
                <span class="op-text"><b>移动</b><small>移动到其他文件夹或根目录</small></span>
                <RightOutlined class="op-arrow" />
              </button>
            </div>
          </a-tab-pane>
        </a-tabs>
      </div>
    </a-drawer>

    <!-- 版本历史弹窗 -->
    <a-modal
      v-model:visible="versionVisible"
      title="版本历史"
      width="900px"
      :footer="null"
      destroy-on-close
    >
      <a-spin :spinning="versionLoading">
        <div v-if="!versionList.length && !versionLoading" style="text-align: center; color: #999; padding: 24px">
          暂无版本记录
        </div>
        <a-table
          v-if="versionList.length"
          :columns="versionColumns"
          :data-source="versionList"
          :pagination="{ pageSize: 10, showTotal: (total) => `共 ${total} 条版本` }"
          row-key="id"
          size="small"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'versionNo'">
              <a-tag color="blue">{{ record.versionNo }}</a-tag>
            </template>
            <template v-if="column.key === 'schedule'">
              <template v-if="effectiveStateMap[record.effectiveState]">
                <a-tooltip v-if="record.effectiveState === 'scheduled' && record.effectiveAt" :title="'计划生效：' + record.effectiveAt">
                  <a-tag :color="effectiveStateMap[record.effectiveState].color">
                    {{ effectiveStateMap[record.effectiveState].label }} · {{ record.effectiveAt }}
                  </a-tag>
                </a-tooltip>
                <a-tag v-else :color="effectiveStateMap[record.effectiveState].color">
                  {{ effectiveStateMap[record.effectiveState].label }}
                </a-tag>
              </template>
              <span v-else style="color: #999">立即生效</span>
            </template>
            <template v-if="column.key === 'changeDesc'">
              <span>{{ record.changeDesc || '-' }}</span>
            </template>
            <template v-if="column.key === 'publishedAt'">
              <span>{{ record.publishedAt || record.createdAt || '-' }}</span>
            </template>
            <template v-if="column.key === 'compare'">
              <a-checkbox
                :checked="compareVersions.includes(record)"
                :disabled="compareVersions.length >= 2 && !compareVersions.includes(record)"
                @change="(e) => toggleCompareVersion(record, e.target.checked)"
              >
                选择对比
              </a-checkbox>
            </template>
            <template v-if="column.key === 'actions'">
              <a-space>
                <a @click="viewVersionRaw(record)">查看内容</a>
                <a-popconfirm
                  v-if="record.effectiveState === 'scheduled'"
                  title="取消后该版本不再到点自动生效，确定取消排期？"
                  ok-text="确定"
                  cancel-text="返回"
                  @confirm="handleCancelSchedule(record)"
                >
                  <a style="color: #fa541c">取消排期</a>
                </a-popconfirm>
                <a-popconfirm
                  v-else
                  title="确定回滚到该版本？回滚将用该版本的文件重新分块与向量化。"
                  ok-text="确定"
                  cancel-text="取消"
                  @confirm="handleRollback(record)"
                >
                  <a style="color: #fa8c16">回滚</a>
                </a-popconfirm>
              </a-space>
            </template>
          </template>
        </a-table>
        <div v-if="versionList.length" style="margin-top: 12px; text-align: right">
          <a-space>
            <span v-if="compareVersions.length > 0" style="color: #666">
              已选 {{ compareVersions.length }}/2 个版本
            </span>
            <a-button
              type="primary"
              size="small"
              :disabled="compareVersions.length !== 2"
              @click="openDiff"
            >
              对比所选版本
            </a-button>
          </a-space>
        </div>
      </a-spin>
    </a-modal>

    <!-- Diff 对比弹窗 -->
    <a-modal
      v-model:visible="diffVisible"
      title="版本对比"
      width="1000px"
      :footer="null"
      destroy-on-close
    >
      <a-spin :spinning="diffLoading">
        <div v-if="diffContent" class="diff-container">
          <a-row :gutter="16">
            <a-col :span="12">
              <div class="diff-header">
                <a-tag color="blue">{{ diffLeftLabel }}</a-tag>
              </div>
              <div class="diff-pane">{{ diffLeftContent }}</div>
            </a-col>
            <a-col :span="12">
              <div class="diff-header">
                <a-tag color="orange">{{ diffRightLabel }}</a-tag>
              </div>
              <div class="diff-pane">{{ diffRightContent }}</div>
            </a-col>
          </a-row>
          <a-divider style="margin: 12px 0">逐行差异</a-divider>
          <div class="diff-unified">
            <div
              v-for="(line, idx) in diffLines"
              :key="idx"
              :class="['diff-line', `diff-${line.type}`]"
            >
              <span class="diff-sign">{{ line.sign }}</span>
              <span>{{ line.text }}</span>
            </div>
          </div>
        </div>
        <div v-else-if="!diffLoading" style="text-align: center; color: #999; padding: 24px">
          请先在版本历史中选择两个版本进行对比
        </div>
      </a-spin>
    </a-modal>

    <!-- 文档摘要弹窗 -->
    <a-modal
      v-model:visible="summaryVisible"
      title="文档摘要"
      width="760px"
      :footer="null"
      destroy-on-close
    >
      <a-spin :spinning="summaryLoading">
        <template v-if="summary">
          <a-descriptions :column="3" size="small" bordered style="margin-bottom: 16px">
            <a-descriptions-item label="状态">
              <a-tag :color="summaryStatusColor(summary.status)">{{ summaryStatusLabel(summary.status) }}</a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="版本">{{ summary.itemVersion || '-' }}</a-descriptions-item>
            <a-descriptions-item label="内容哈希" :span="1">
              <span style="font-size: 12px" :title="summary.contentHash">{{ shortHash(summary.contentHash) }}</span>
            </a-descriptions-item>
            <a-descriptions-item label="生成时间" :span="1">{{ formatTime(summary.generatedAt) }}</a-descriptions-item>
            <a-descriptions-item label="确认时间" :span="1">{{ formatTime(summary.confirmedAt) }}</a-descriptions-item>
            <a-descriptions-item label="告警" :span="1">
              <a-tag v-if="summary.warningCode" color="orange">{{ summary.warningCode }}</a-tag>
              <span v-else>-</span>
            </a-descriptions-item>
            <a-descriptions-item label="错误" :span="3">
              <span v-if="summary.errorSummary" style="color: #ff4d4f">{{ summary.errorSummary }}</span>
              <span v-else>-</span>
            </a-descriptions-item>
          </a-descriptions>

          <a-divider style="margin: 12px 0">摘要内容</a-divider>
          <pre v-if="summaryText" class="summary-json">{{ summaryText }}</pre>
          <a-empty v-else description="暂无摘要内容（可能仍在生成中）" />
        </template>
        <a-empty v-else-if="!summaryLoading" description="该文档暂无摘要记录" />
      </a-spin>

      <template v-if="summary && ['success', 'confirmed'].includes(summary.status)" #footer>
        <a-space>
          <a-button v-if="summary.status !== 'confirmed'" type="primary" @click="handleConfirmSummary">确认摘要</a-button>
          <a-button @click="handleRegenerateSummary">重新生成</a-button>
        </a-space>
      </template>
    </a-modal>

    <!-- 批量打标 -->
    <a-modal v-model:open="batchTagVisible" title="批量打标" :confirm-loading="batchTagLoading" @ok="handleBatchTag">
      <div style="margin-bottom: 8px; color: #666">已选中 {{ selectedRowKeys.length }} 个文档，选择要添加的标签（追加，不覆盖已有标签）。</div>
      <a-select
        v-model:value="batchTagSelected"
        mode="multiple"
        style="width: 100%"
        placeholder="选择标签，可搜索/输入新标签"
        :options="batchTagOptions"
        allow-clear
      />
    </a-modal>

    <!-- 元数据与密级编辑 -->
    <a-modal v-model:open="metadataVisible" title="元数据与密级" :confirm-loading="metadataLoading" @ok="handleSaveMetadata" width="620px">
      <div style="margin-bottom: 12px; color: #666">{{ metadataTarget?.itemTitle }}</div>
      <a-form :label-col="{ span: 4 }" :wrapper-col="{ span: 20 }">
        <a-form-item label="文档密级">
          <a-select v-model:value="metadataForm.classificationLevel" style="width: 200px">
            <a-select-option value="normal">普通</a-select-option>
            <a-select-option value="sensitive">敏感</a-select-option>
            <a-select-option value="restricted">受限</a-select-option>
          </a-select>
          <div style="color: #999; font-size: 12px; margin-top: 4px">
            检索强制过滤开启后（配置在知识库设置），用户可见等级 ≥ 文档密级才可检索到。
          </div>
        </a-form-item>
        <a-form-item label="自定义元数据">
          <a-textarea v-model:value="metadataForm.metadataJson" :rows="10"
            placeholder='JSON 对象，例如：{"project": "支付重构", "author": "张三", "expireDate": "2027-01-01"}' />
          <div style="color: #999; font-size: 12px; margin-top: 4px">
            按知识库 Schema 填写（配置在知识库设置 → 自定义元数据 Schema）。留空数组/对象表示清空。
          </div>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup>
import { ref, reactive, watch, onMounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { message } from "ant-design-vue";
import { EyeOutlined, DeleteOutlined, EditOutlined, UnorderedListOutlined, PlayCircleOutlined, FileSearchOutlined, FileTextOutlined, TagOutlined, InfoCircleOutlined, SwapOutlined, HistoryOutlined, CloudUploadOutlined, ReloadOutlined, RightOutlined, SettingOutlined } from "@ant-design/icons-vue";
import { getItemList, deleteItem, getRawContent, createFolder, getKbDetail, getKbPaths, replaceFile, getItemVersions, rollbackItem, getVersionRawContent, moveItem, renameItem, reindexItem, getItemSummary, confirmSummary, regenerateSummary, getDocumentProgress, updateItem, listKbTags, cancelSchedule, toggleFavorite, isFavorited, createShare, listShares, revokeShare, resolveShare } from "@/api";
import DocumentProgressTimeline from "@/components/DocumentProgressTimeline.vue";
import PageBackButton from "@/components/PageBackButton.vue";
import { useModelConfigGuard } from "@/composables/useModelConfigGuard";

const route = useRoute();
const router = useRouter();

// 上传/重新上传文档前强制校验模型配置（Embedding + LLM 必须已配置密钥）
const { checkModelReadiness, handleMissing } = useModelConfigGuard();

async function ensureModelsReady() {
  if (await checkModelReadiness()) return true;
  await handleMissing(router, route.params.kbId, { from: "items" });
  return false;
}
const kbId = route.params.kbId;
const kbName = ref("");
const kbPathChain = ref([]);

const statusMap = {
  active: { color: "green", label: "生效中" },
  draft: { color: "blue", label: "草稿" },
  archived: { color: "default", label: "已归档" },
  deleted: { color: "red", label: "已删除" },
};

const list = ref([]);
const loading = ref(false);
const searchKeyword = ref("");
const statusFilter = ref(undefined);
const parentId = ref("");
const selectedRowKeys = ref([]);
const pathNames = ref([]);

// 个人级：收藏与分享（仅知识对象，文件夹不参与）
const favoriteMap = ref({});
const shareVisible = ref(false);
const shareItem = ref(null);
const shareList = ref([]);
const shareTtl = ref(null);
const shareLoading = ref(false);
const resolveText = ref('');
const shareColumns = [
  { title: '口令', key: 'token' },
  { title: '有效期至', dataIndex: 'expiresAt', key: 'expiresAt' },
  { title: '状态', key: 'status', width: 90 },
  { title: '操作', key: 'action', width: 180 },
];

// 批量打标
const batchTagVisible = ref(false);
const batchTagLoading = ref(false);
const batchTagSelected = ref([]);
const batchTagOptions = ref([]);

// 元数据与密级编辑
const metadataVisible = ref(false);
const metadataLoading = ref(false);
const metadataTarget = ref(null);
const metadataForm = reactive({
  classificationLevel: "normal",
  metadataJson: "{}",
});

// 源文件预览
const rawVisible = ref(false);
const rawLoading = ref(false);
const rawTitle = ref("");
const rawContent = ref("");
const rawRenderType = ref("text");
const rawSourceUrl = ref("");
const rawSlides = ref([]);

// 文档详情与管理抽屉
const detailVisible = ref(false);
const detailRecord = ref(null);
const detailTab = ref("content");
const detailTitle = ref("");
function openDetail(record) {
  detailRecord.value = record;
  detailTitle.value = `文档详情 · ${record.itemTitle || record.name || ""}`;
  detailTab.value = "content";
  detailVisible.value = true;
}

// 处理进度时间线
const progressVisible = ref(false);
const progressTitle = ref("");
const progressLoading = ref(false);
const currentProgress = ref(null);
let progressTimer = null;

async function loadProgress(itemId) {
  try {
    const res = await getDocumentProgress(itemId);
    if (res.data.code === "200") currentProgress.value = res.data.data || null;
  } catch {
    message.error("加载处理进度失败");
  }
}

async function openProgress(record) {
  progressTitle.value = record.itemTitle || "";
  currentProgress.value = null;
  progressVisible.value = true;
  progressLoading.value = true;
  await loadProgress(record.itemId);
  progressLoading.value = false;
  // 处理中时轮询刷新
  if (progressTimer) clearInterval(progressTimer);
  progressTimer = setInterval(() => {
    if (!progressVisible.value) {
      clearInterval(progressTimer);
      progressTimer = null;
      return;
    }
    if (["success", "failed", "cancelled"].includes(currentProgress.value?.taskStatus)) {
      clearInterval(progressTimer);
      progressTimer = null;
      return;
    }
    loadProgress(record.itemId);
  }, 2000);
}

// 将解析文本按 [Slide N] 切成「页」，供 PPT 分页图文预览
function buildRawSlides(text, imageRefs) {
  if (!text || !String(text).includes("[Slide")) return [];
  const parts = String(text).split(/\[Slide\s+\d+\]/i).filter(s => s && s.trim());
  const refs = Array.isArray(imageRefs) ? imageRefs : [];
  return parts.map((part, idx) => ({
    title: `第 ${idx + 1} 页`,
    text: part.trim(),
    images: refs.filter(img => !img.page || Number(img.page) === idx + 1),
  }));
}

// 文件夹
const showFolderModal = ref(false);
const folderForm = reactive({ name: "" });

// 重新上传
const reuploadVisible = ref(false);
const reuploadLoading = ref(false);
const reuploadTarget = ref(null);
const reuploadFileList = ref([]);
const reuploadEffectiveAt = ref(null);
// 定时生效：禁止选择今天之前的日期（时刻由后端强校验必须严格晚于当前）
function disabledEffectiveDate(date) {
  return date && date.valueOf() < Date.now() - 24 * 60 * 60 * 1000;
}
// 文档格式对齐 WeKnora（44 种），与导入页保持同一份清单
const acceptTypes = ".pdf,.doc,.docx,.docm,.odt,.rtf,.epub,.txt,.md,.markdown,.html,.htm,.mhtml,.xmind,.png,.jpg,.jpeg,.gif,.bmp,.tiff,.tif,.webp,.csv,.xlsx,.xls,.xlsm,.ods,.pptx,.ppt,.pptm,.odp,.json,.mp3,.wav,.m4a,.flac,.ogg,.aac";

// 重命名
const renameVisible = ref(false);
const renameLoading = ref(false);
const renameTarget = ref(null);
const renameNewName = ref("");

// 移动
const moveVisible = ref(false);
const moveLoading = ref(false);
const moveTarget = ref(null);
const moveTargetParentId = ref(0);
const folderTree = ref([]);

// 版本历史
const versionVisible = ref(false);
const versionLoading = ref(false);
const versionList = ref([]);
const versionTarget = ref(null);
const compareVersions = ref([]);

// Diff 对比
const diffVisible = ref(false);
const diffLoading = ref(false);
const diffContent = ref(false);
const diffLeftLabel = ref("");
const diffRightLabel = ref("");
const diffLeftContent = ref("");
const diffRightContent = ref("");
const diffLines = ref([]);

// 文档摘要
const summaryVisible = ref(false);
const summaryLoading = ref(false);
const summary = ref(null);
const summaryText = ref("");

const versionColumns = [
  { title: "版本号", key: "versionNo", width: 100 },
  { title: "生效计划", key: "schedule", width: 170 },
  { title: "变更说明", key: "changeDesc", ellipsis: true },
  { title: "发布时间", key: "publishedAt", width: 180 },
  { title: "对比", key: "compare", width: 100 },
  { title: "操作", key: "actions", width: 200 },
];

const effectiveStateMap = {
  scheduled: { color: "orange", label: "待生效" },
  fired: { color: "green", label: "已生效" },
  canceled: { color: "default", label: "已取消" },
};

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  showTotal: (total) => `共 ${total} 条`,
});

const rowSelection = {
  selectedRowKeys: selectedRowKeys,
  onChange: (keys) => (selectedRowKeys.value = keys),
  getCheckboxProps: (record) => ({
    disabled: record.knowledgeType === "folder",
  }),
};

const columns = [
  { title: "名称", dataIndex: "itemTitle", key: "title" },
  { title: "类型", key: "knowledgeType", width: 100 },
  {
    title: "状态",
    key: "status",
    width: 100,
    filters: [
      { text: "生效中", value: "active" },
      { text: "草稿", value: "draft" },
      { text: "已归档", value: "archived" },
    ],
  },
  { title: "来源", dataIndex: "sourceType", key: "sourceType", width: 100 },
  { title: "文件类型", dataIndex: "contentType", key: "contentType", width: 120 },
  { title: "标签", key: "tags", width: 160 },
  { title: "密级", key: "classificationLevel", width: 80 },
  { title: "操作", key: "action", width: 110 },
];

async function fetchList() {
  loading.value = true;
  try {
    const res = await getItemList({
      kbId,
      keyword: searchKeyword.value,
      status: statusFilter.value,
      parentId: parentId.value || 0,
      pageNo: pagination.current,
      pageSize: pagination.pageSize,
    });
    if (res.data.code === "200") {
      list.value = res.data.data?.list || [];
      pagination.total = Number(res.data.data?.total) || 0;
      loadFavoriteFlags(list.value);
    }
  } finally {
    loading.value = false;
  }
}

async function loadFavoriteFlags(rows) {
  const items = (rows || []).filter((r) => r.knowledgeType !== "folder");
  const flags = { ...favoriteMap.value };
  await Promise.all(items.map(async (r) => {
    try {
      const res = await isFavorited(r.itemId);
      if (res.data?.code === "200") flags[r.itemId] = !!res.data.data?.favorited;
    } catch { /* 静默：收藏状态加载失败不影响列表 */ }
  }));
  favoriteMap.value = flags;
}

async function toggleFav(record) {
  try {
    const res = await toggleFavorite(record.itemId);
    if (res.data?.code === "200") {
      favoriteMap.value = { ...favoriteMap.value, [record.itemId]: !!res.data.data?.favorited };
      message.success(res.data.data?.favorited ? "已收藏" : "已取消收藏");
    } else {
      message.error(res.data?.msg || "操作失败");
    }
  } catch {
    message.error("操作失败");
  }
}

async function openShare(record) {
  shareItem.value = record;
  shareTtl.value = null;
  resolveText.value = "";
  shareList.value = [];
  shareVisible.value = true;
  await loadShares();
}

async function loadShares() {
  if (!shareItem.value) return;
  try {
    const res = await listShares(shareItem.value.itemId);
    if (res.data?.code === "200") shareList.value = res.data.data || [];
  } catch { /* 静默 */ }
}

async function doCreateShare() {
  shareLoading.value = true;
  try {
    const data = shareTtl.value ? { ttlHours: shareTtl.value } : {};
    const res = await createShare(shareItem.value.itemId, data);
    if (res.data?.code === "200") {
      message.success("分享已生成");
      await loadShares();
    } else {
      message.error(res.data?.msg || "生成失败");
    }
  } catch (e) {
    message.error(e?.response?.data?.message || "生成失败");
  } finally {
    shareLoading.value = false;
  }
}

async function doRevoke(record) {
  try {
    const res = await revokeShare(record.id);
    if (res.data?.code === "200") {
      message.success("已撤回");
      await loadShares();
    } else {
      message.error(res.data?.msg || "撤回失败");
    }
  } catch {
    message.error("撤回失败");
  }
}

async function copyShare(record) {
  const link = `${window.location.origin}/?shareToken=${encodeURIComponent(record.shareToken)}`;
  try {
    await navigator.clipboard.writeText(link);
    message.success("链接已复制（访问仍需在平台内登录）");
  } catch {
    message.info("口令：" + record.shareToken);
  }
}

async function doResolve(record) {
  try {
    const res = await resolveShare(record.shareToken);
    if (res.data?.code === "200") {
      const d = res.data.data || {};
      resolveText.value = `${d.itemTitle || d.title || "（无标题）"}${
        d.itemId ? " · ID " + d.itemId : ""
      }`;
    } else {
      resolveText.value = res.data?.msg || "解析失败";
    }
  } catch (e) {
    resolveText.value = e?.response?.data?.message || "解析失败";
  }
}

function onSearch() {
  pagination.current = 1;
  fetchList();
}

function onTableChange(pag) {
  pagination.current = pag.current;
  pagination.pageSize = pag.pageSize;
  fetchList();
}

async function loadPathNames(itemId) {
  try {
    const res = await getPathChain(itemId);
    if (res.data.code === "200") {
      pathNames.value = (res.data.data || []).map((p) => ({
        id: p.itemId,
        name: p.itemTitle,
      }));
    }
  } catch {
    pathNames.value = [];
  }
}

/** 点击路径节点导航 */
function goToPath(id) {
  parentId.value = id;
  pagination.current = 1;
  fetchList();
  loadPathNames(id);
}

async function handleCreateFolder() {
  const name = folderForm.name?.trim();
  if (!name) {
    message.warning("请输入文件夹名称");
    return;
  }
  // 使用当前浏览的目录作为父文件夹
  const folderParentId = parentId.value || "0";
  try {
    await createFolder({ kbId: String(kbId), name, parentId: folderParentId });
    message.success("文件夹创建成功");
    showFolderModal.value = false;
    folderForm.name = "";
    fetchList();
  } catch {
    message.error("创建文件夹失败");
  }
}

async function handleDeleteOne(id) {
  try {
    await deleteItem(id);
    message.success("删除成功");
    fetchList();
  } catch {
    message.error("删除失败");
  }
}

async function handleBatchDelete() {
  for (const id of selectedRowKeys.value) {
    await deleteItem(id);
  }
  message.success("批量删除成功");
  selectedRowKeys.value = [];
  fetchList();
}

// 单个文档打标：复用批量打标弹窗，仅选中当前条目
async function openSingleTag(record) {
  selectedRowKeys.value = [record.itemId];
  await openBatchTag();
  batchTagSelected.value = [...(record.tags || [])];
}

// 打开批量打标：加载标签字典作为候选
async function openBatchTag() {
  batchTagSelected.value = [];
  try {
    const res = await listKbTags(kbId);
    const rows = res?.data?.data?.list || [];
    batchTagOptions.value = rows.filter(r => r.name).map(r => ({ label: r.name, value: r.name }));
  } catch {
    batchTagOptions.value = [];
  }
  batchTagVisible.value = true;
}

// 批量打标：对每个选中条目，读取当前 tags 后追加（不覆盖）
async function handleBatchTag() {
  if (!batchTagSelected.value.length) {
    message.warning("请至少选择一个标签");
    return;
  }
  batchTagLoading.value = true;
  let ok = 0;
  try {
    for (const id of selectedRowKeys.value) {
      const current = list.value.find(x => String(x.itemId) === String(id));
      const merged = Array.from(new Set([...(current?.tags || []), ...batchTagSelected.value]));
      await updateItem(id, { tags: merged });
      ok++;
    }
    message.success(`已为 ${ok} 个文档打标`);
    batchTagVisible.value = false;
    selectedRowKeys.value = [];
    fetchList();
  } catch (e) {
    message.error("批量打标失败：" + (e?.msg || e?.message || "未知错误"));
  } finally {
    batchTagLoading.value = false;
  }
}

// 打开元数据与密级编辑：用列表行携带的 tags/metadata/classificationLevel 回填
function openMetadata(record) {
  metadataTarget.value = record;
  metadataForm.classificationLevel = record.classificationLevel || "normal";
  let meta = record.metadata || {};
  if (typeof meta === "string") {
    try { meta = JSON.parse(meta); } catch { meta = {}; }
  }
  metadataForm.metadataJson = JSON.stringify(meta, null, 2);
  metadataVisible.value = true;
}

// 保存元数据与密级：密级单独提交，元数据整体替换
async function handleSaveMetadata() {
  let metadata;
  try {
    metadata = JSON.parse(metadataForm.metadataJson || "{}");
    if (metadata === null || typeof metadata !== "object" || Array.isArray(metadata)) {
      throw new Error("元数据必须是 JSON 对象");
    }
  } catch (e) {
    message.error("元数据 JSON 格式错误：" + (e?.message || ""));
    return;
  }
  metadataLoading.value = true;
  try {
    await updateItem(metadataTarget.value.itemId, {
      classificationLevel: metadataForm.classificationLevel,
      metadata,
    });
    message.success("元数据已保存");
    metadataVisible.value = false;
    fetchList();
  } catch (e) {
    message.error("保存失败：" + (e?.msg || e?.message || "未知错误"));
  } finally {
    metadataLoading.value = false;
  }
}

async function goImport() {
  if (!(await ensureModelsReady())) return;
  router.push(`/kb/${kbId}/import?parentId=${parentId.value || 0}`);
}

function goManualInput() {
  router.push(`/kb/${kbId}/input`);
}

function goChunks(itemId) {
  router.push(`/kb/${kbId}/chunks/${itemId}`);
}

async function openReupload(record) {
  if (!(await ensureModelsReady())) return;
  reuploadTarget.value = record;
  reuploadFileList.value = [];
  reuploadEffectiveAt.value = null;
  reuploadVisible.value = true;
}

function onReuploadFile(file) {
  const isLt20M = file.size / 1024 / 1024 < 20;
  if (!isLt20M) {
    message.error("文件大小不能超过 20MB");
    return false;
  }
  reuploadFileList.value = [{
    uid: file.uid,
    name: file.name,
    size: file.size,
    originFileObj: file,
  }];
  return false;
}

async function handleReupload() {
  if (!(await ensureModelsReady())) return;
  if (!reuploadFileList.value.length) {
    message.warning("请先选择文件");
    return;
  }
  const file = reuploadFileList.value[0].originFileObj;
  if (!file || !reuploadTarget.value) return;
  reuploadLoading.value = true;
  try {
    const formData = new FormData();
    formData.append("file", file);
    const scheduled = reuploadEffectiveAt.value;
    if (scheduled) {
      formData.append("effectiveAt", scheduled.format("YYYY-MM-DD HH:mm:ss"));
    }
    await replaceFile(reuploadTarget.value.itemId, formData);
    message.success(scheduled
      ? "已提交定时生效，新版本将在指定时刻自动切换"
      : "文档更新成功，正在后台重新处理");
    reuploadVisible.value = false;
    reuploadFileList.value = [];
    reuploadEffectiveAt.value = null;
    reuploadTarget.value = null;
    fetchList();
  } catch {
    message.error("文档更新失败");
  } finally {
    reuploadLoading.value = false;
  }
}

async function viewRaw(itemId) {
  rawVisible.value = true;
  rawLoading.value = true;
  rawTitle.value = "加载中...";
  rawContent.value = "";
  rawRenderType.value = "text";
  rawSourceUrl.value = "";
  rawSlides.value = [];
  try {
    const res = await getRawContent(itemId);
    if (res.data.code === "200") {
      const data = res.data.data;
      rawTitle.value = data.fileName || data.itemTitle || "原文";
      rawContent.value = data.content || "";
      rawRenderType.value = data.renderType || "text";
      rawSourceUrl.value = data.sourceUrl || "";
      if (rawRenderType.value === "office") {
        rawSlides.value = buildRawSlides(rawContent.value, data.imageRefs || []);
      }
    }
  } catch {
    rawContent.value = "加载失败";
  } finally {
    rawLoading.value = false;
  }
}

function previewItem(record) { viewRaw(record.itemId); }

// ========== 文档摘要 ==========
function summaryStatusLabel(status) {
  return ({
    pending: "待生成",
    generating: "生成中",
    success: "已生成",
    failed: "失败",
    stale: "已过期",
    confirmed: "已确认",
  })[status] || status || "-";
}

function summaryStatusColor(status) {
  return ({
    pending: "default",
    generating: "processing",
    success: "blue",
    failed: "red",
    stale: "orange",
    confirmed: "green",
  })[status] || "default";
}

function shortHash(hash) {
  return hash && hash.length > 16 ? hash.substring(0, 16) + "…" : hash || "-";
}

async function openSummary(record) {
  summaryVisible.value = true;
  summaryLoading.value = true;
  summary.value = null;
  summaryText.value = "";
  try {
    const res = await getItemSummary(record.itemId);
    if (res && res.data.code === "200") {
      summary.value = res.data.data || null;
      summaryText.value = formatSummaryJson(summary.value);
    }
  } catch {
    message.error("加载摘要失败");
  } finally {
    summaryLoading.value = false;
  }
}

function formatSummaryJson(data) {
  if (!data) return "";
  const json = data.confirmedSummaryJson || data.generatedSummaryJson;
  if (!json) return "";
  try {
    return JSON.stringify(JSON.parse(json), null, 2);
  } catch {
    return json;
  }
}

async function handleConfirmSummary() {
  if (!summary.value?.id) return;
  try {
    const res = await confirmSummary(summary.value.id, {});
    if (res && res.data.code === "200") {
      summary.value = res.data.data || null;
      summaryText.value = formatSummaryJson(summary.value);
      message.success("摘要已确认");
    }
  } catch {
    message.error("确认摘要失败");
  }
}

async function handleRegenerateSummary() {
  if (!summary.value?.id) return;
  try {
    const res = await regenerateSummary(summary.value.id);
    if (res && res.data.code === "200") {
      summary.value = res.data.data || null;
      summaryText.value = formatSummaryJson(summary.value);
      message.success("已请求重新生成");
    }
  } catch {
    message.error("重新生成请求失败");
  }
}

// ========== 重命名 ==========
function openRename(record) {
  renameTarget.value = record;
  renameNewName.value = record.itemTitle || record.name || "";
  renameVisible.value = true;
}

async function handleRename() {
  const name = renameNewName.value?.trim();
  if (!name) {
    message.warning("请输入新名称");
    return;
  }
  if (!renameTarget.value) return;
  renameLoading.value = true;
  try {
    await renameItem(renameTarget.value.itemId, { itemTitle: name });
    message.success("重命名成功");
    renameVisible.value = false;
    renameTarget.value = null;
    fetchList();
  } catch {
    message.error("重命名失败");
  } finally {
    renameLoading.value = false;
  }
}

// ========== 移动 ==========
async function openMove(record) {
  moveTarget.value = record;
  moveTargetParentId.value = record.parentId ? Number(record.parentId) : 0;
  moveVisible.value = true;
  // 加载文件夹列表
  try {
    const res = await getItemList({ kbId, knowledgeType: "folder", pageSize: 500 });
    if (res.data.code === "200") {
      folderTree.value = res.data.data?.list || [];
    }
  } catch {
    folderTree.value = [];
  }
}

async function handleMove() {
  if (!moveTarget.value) return;
  moveLoading.value = true;
  try {
    const targetParentId = moveTargetParentId.value || 0;
    await moveItem(moveTarget.value.itemId, { parentId: targetParentId });
    message.success("移动成功");
    moveVisible.value = false;
    moveTarget.value = null;
    fetchList();
  } catch {
    message.error("移动失败");
  } finally {
    moveLoading.value = false;
  }
}

// ========== 重建索引 ==========
async function handleReindex(itemId) {
  try {
    await reindexItem(itemId);
    message.success("重建索引已提交，后台处理中");
  } catch {
    message.error("重建索引提交失败");
  }
}

// ========== 版本历史 ==========
async function openVersionHistory(record) {
  versionVisible.value = true;
  versionLoading.value = true;
  versionList.value = [];
  compareVersions.value = [];
  versionTarget.value = record;
  try {
    const res = await getItemVersions(record.itemId);
    if (res.data.code === "200") {
      versionList.value = res.data.data || [];
    }
  } catch {
    message.error("加载版本历史失败");
  } finally {
    versionLoading.value = false;
  }
}

function toggleCompareVersion(record, checked) {
  if (checked) {
    if (compareVersions.value.length >= 2) return;
    compareVersions.value.push(record);
  } else {
    compareVersions.value = compareVersions.value.filter((v) => v.id !== record.id);
  }
}

async function viewVersionRaw(record) {
  rawVisible.value = true;
  rawLoading.value = true;
  rawTitle.value = "加载中...";
  rawContent.value = "";
  try {
    const res = await getVersionRawContent(record.itemId, record.versionNo);
    if (res.data.code === "200") {
      const data = res.data.data;
      rawTitle.value = `版本 ${data.versionNo || record.versionNo} 原文`;
      rawContent.value = data.content || "";
    }
  } catch {
    rawContent.value = "加载失败";
  } finally {
    rawLoading.value = false;
  }
}

async function handleCancelSchedule(record) {
  try {
    const res = await cancelSchedule(record.itemId, record.versionNo);
    if (res.data.code === "200") {
      message.success(`已取消版本 ${record.versionNo} 的定时生效排期`);
    } else {
      message.error(res.data.message || "取消排期失败");
      return;
    }
    await openVersionHistory(versionTarget.value);
  } catch {
    message.error("取消排期失败");
  }
}

async function handleRollback(record) {
  try {
    await rollbackItem(record.itemId, { versionNo: record.versionNo });
    message.success(`已提交回滚到版本 ${record.versionNo}，后台处理中`);
    versionVisible.value = false;
    fetchList();
  } catch {
    message.error("回滚失败");
  }
}

// ========== Diff 对比 ==========
async function openDiff() {
  if (compareVersions.value.length !== 2) return;
  const [a, b] = compareVersions.value;
  diffVisible.value = true;
  diffLoading.value = true;
  diffContent.value = false;
  diffLeftLabel.value = `版本 ${a.versionNo}`;
  diffRightLabel.value = `版本 ${b.versionNo}`;

  try {
    const [resA, resB] = await Promise.all([
      getVersionRawContent(a.itemId, a.versionNo),
      getVersionRawContent(b.itemId, b.versionNo),
    ]);
    const textA = resA.data.code === "200" ? (resA.data.data?.content || "") : "";
    const textB = resB.data.code === "200" ? (resB.data.data?.content || "") : "";
    diffLeftContent.value = textA;
    diffRightContent.value = textB;
    diffLines.value = computeDiff(textA, textB);
    diffContent.value = true;
  } catch {
    message.error("加载版本内容失败");
  } finally {
    diffLoading.value = false;
  }
}

/** 简单的逐行 LCS diff 算法 */
function computeDiff(textA, textB) {
  const linesA = textA.split("\n");
  const linesB = textB.split("\n");

  // Build LCS table
  const m = linesA.length;
  const n = linesB.length;
  const dp = Array.from({ length: m + 1 }, () => new Array(n + 1).fill(0));
  for (let i = 1; i <= m; i++) {
    for (let j = 1; j <= n; j++) {
      if (linesA[i - 1] === linesB[j - 1]) {
        dp[i][j] = dp[i - 1][j - 1] + 1;
      } else {
        dp[i][j] = Math.max(dp[i - 1][j], dp[i][j - 1]);
      }
    }
  }

  // Backtrack to build diff
  let i = m, j = n;
  const stack = [];
  while (i > 0 || j > 0) {
    if (i > 0 && j > 0 && linesA[i - 1] === linesB[j - 1]) {
      stack.push({ type: "same", sign: " ", text: linesA[i - 1] });
      i--;
      j--;
    } else if (j > 0 && (i === 0 || dp[i][j - 1] >= dp[i - 1][j])) {
      stack.push({ type: "add", sign: "+", text: linesB[j - 1] });
      j--;
    } else {
      stack.push({ type: "del", sign: "-", text: linesA[i - 1] });
      i--;
    }
  }

  const raw = stack.reverse();

  // Truncate: show changed lines + 3 surrounding context lines, skip others
  const ctx = 3;
  const keep = new Set();
  for (let k = 0; k < raw.length; k++) {
    if (raw[k].type !== "same") {
      for (let t = Math.max(0, k - ctx); t <= Math.min(raw.length - 1, k + ctx); t++) {
        keep.add(t);
      }
    }
  }

  const result = [];
  let skipped = 0;
  for (let k = 0; k < raw.length; k++) {
    if (keep.has(k)) {
      if (skipped > 0) {
        result.push({ type: "skip", sign: "…", text: `（省略 ${skipped} 行相同内容）` });
        skipped = 0;
      }
      result.push(raw[k]);
    } else {
      skipped++;
    }
  }
  if (skipped > 0) {
    result.push({ type: "skip", sign: "…", text: `（省略 ${skipped} 行相同内容）` });
  }

  return result;
}

watch(parentId, () => fetchList());
async function loadKbName() {
  try {
    const res = await getKbDetail(kbId);
    if (res.data.code === "200") {
      kbName.value = res.data.data?.kbName || "";
    }
  } catch (e) {
    console.error("加载知识库名称失败", e);
  }
}

async function loadKbPathChain() {
  try {
    const res = await getKbPaths(kbId);
    if (res.data.code === "200" && res.data.data) {
      // getKbPaths 返回从根到当前节点的完整链，最后一项是 KB 自身
      // 面包屑最后一项由 kbName 显示，这里只取祖先文件夹
      const chain = res.data.data.map(n => ({ id: n.id, name: n.kbName }));
      kbPathChain.value = chain.slice(0, -1);
    }
  } catch {
    kbPathChain.value = [];
  }
}

onMounted(() => {
  fetchList();
  loadKbName();
  loadKbPathChain();
});
</script>

<style lang="less" scoped>
.item-list-page {
  background: #fff;
  border-radius: 4px;
  padding: 24px;
  min-height: calc(100vh - 96px);
}

.content-area {
  .toolbar {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 12px;
  }

  .path-bar {
    margin-bottom: 12px;
    padding: 6px 12px;
    background: #fafafa;
    border-radius: 4px;
    display: flex;
    align-items: center;
    flex-wrap: wrap;
  }
}

.raw-content {
  max-height: 500px;
  overflow-y: auto;
  background: #f5f5f5;
  padding: 16px;
  border-radius: 4px;
  white-space: pre-wrap;
  font-family: Consolas, Monaco, monospace;
  font-size: 13px;
  line-height: 1.8;
  word-break: break-all;
}

.raw-pdf-frame {
  width: 100%;
  height: 70vh;
  min-height: 500px;
  border: 1px solid #e8e8e8;
  border-radius: 4px;
}

.raw-image-wrap {
  max-height: 70vh;
  overflow: auto;
  text-align: center;
  background: #fafafa;
  border-radius: 4px;
  padding: 12px;
}

.raw-image {
  max-width: 100%;
  max-height: 66vh;
  object-fit: contain;
}

.raw-office {
  max-height: 70vh;
  overflow-y: auto;
}

.raw-download-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  margin-bottom: 12px;
  background: #e6f7ff;
  border: 1px solid #91d5ff;
  border-radius: 4px;
  font-size: 13px;
}

.raw-download-bar span {
  color: #666;
}

.raw-slide {
  border: 1px solid #e8e8e8;
  border-radius: 4px;
  margin-bottom: 12px;
  padding: 14px 16px;
  background: #fff;
}

.raw-slide-title {
  font-weight: 500;
  font-size: 14px;
  color: #333;
  margin-bottom: 10px;
  padding-bottom: 8px;
  border-bottom: 1px solid #f0f0f0;
}

.raw-slide-images {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 10px;
}

.raw-slide-image {
  max-width: 100%;
  max-height: 320px;
  object-fit: contain;
  border: 1px solid #eee;
  border-radius: 4px;
}

.raw-slide-text {
  white-space: pre-wrap;
  font-family: Consolas, Monaco, monospace;
  font-size: 13px;
  line-height: 1.7;
  margin: 0;
  word-break: break-word;
}

.summary-json {
  background: #f5f5f5;
  border-radius: 4px;
  padding: 12px;
  max-height: 360px;
  overflow-y: auto;
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 12px;
}

.upload-icon {
  font-size: 36px;
  color: #1677ff;
}

.upload-text {
  font-size: 14px;
  margin: 4px 0 2px;
}

.upload-hint {
  color: #999;
  font-size: 12px;
}

// Diff styles
.diff-container {
  .diff-header {
    margin-bottom: 8px;
    font-weight: 500;
  }
  .diff-pane {
    max-height: 400px;
    overflow-y: auto;
    background: #fafafa;
    border: 1px solid #e8e8e8;
    border-radius: 4px;
    padding: 8px;
    font-family: Consolas, Monaco, monospace;
    font-size: 12px;
    line-height: 1.6;
    white-space: pre-wrap;
    word-break: break-all;
  }
}

.diff-unified {
  max-height: 400px;
  overflow-y: auto;
  background: #fafafa;
  border: 1px solid #e8e8e8;
  border-radius: 4px;
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  line-height: 1.6;
}

.diff-line {
  padding: 0 8px;
  white-space: pre-wrap;
  word-break: break-all;

  &.diff-add {
    background: #e6ffed;
    color: #52c41a;
  }

  &.diff-del {
    background: #ffeef0;
    color: #f5222d;
  }

  &.diff-same {
    background: #fff;
    color: #595959;
  }

  &.diff-skip {
    background: #f0f0f0;
    color: #999;
    font-style: italic;
    text-align: center;
  }
}

.diff-sign {
  display: inline-block;
  width: 16px;
  font-weight: bold;
  user-select: none;
}

// 文档详情与管理抽屉
.detail-drawer {
  .detail-summary {
    padding-bottom: 16px;
    border-bottom: 1px solid #f0f0f0;
    margin-bottom: 8px;
    .ds-title { font-size: 16px; font-weight: 600; color: #1d3028; }
    .ds-meta {
      display: flex; align-items: center; gap: 8px;
      margin-top: 10px; font-size: 12px; color: #8a94a0;
    }
  }
  .detail-tabs { margin-top: 4px; }
  .op-list { display: flex; flex-direction: column; gap: 4px; padding-top: 12px; }
  .op-row {
    display: flex; align-items: center; gap: 12px;
    width: 100%; text-align: left; font-family: inherit;
    background: #fff; border: 1px solid #eef1f3; border-radius: 8px;
    padding: 11px 14px; cursor: pointer; transition: border-color .15s, background .15s;
    &:hover { border-color: #2f6b52; background: #f7faf8; }
    .op-ico {
      width: 34px; height: 34px; flex: 0 0 34px; border-radius: 8px;
      background: #e7f1eb; color: #2f6b52;
      display: flex; align-items: center; justify-content: center; font-size: 15px;
    }
    .op-text { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
    .op-text b { font-size: 13px; font-weight: 500; color: #1d3028; }
    .op-text small { font-size: 11px; color: #9aa5af; }
    .op-arrow { margin-left: auto; color: #c8d0d8; font-size: 11px; }
  }
}
.share-bar { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.share-hint { font-size: 11px; color: #9aa5af; }
.share-resolve { margin-top: 14px; }
</style>

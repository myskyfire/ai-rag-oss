-- =====================================================
-- 分块修订快照表（MySQL 8.0+）
--
-- 用途：
--   切片编辑后的一键回滚。每次编辑 chunk 前，把上一版 chunk_text
--   存成一条快照，回滚时按 revisionId 取回并覆盖当前分块。
--   对应 ChunkRevisionEntity + ChunkRevisionMapper
--   + KnowledgeItemDomainService#listChunkRevisions / rollbackChunk。
--
-- 说明：
--   原仓库也漏了这个建表脚本（只在 ai-rag-doc/RAG数据库DDL与初始化
--   设计文档.md 附录 18 里有 DDL），特此补入基线，避免切片修订功能
--   在全新部署时抛 Table doesn't exist。
--
--   主键策略：实体用 @TableId(type = IdType.ASSIGN_ID) 雪花ID，
--   因此这里不加 AUTO_INCREMENT（与 kb_api_key 保持一致）。
--
-- 外键：不创建，由应用层保证引用完整性。
-- =====================================================

CREATE TABLE IF NOT EXISTS `kb_item_chunk_revision` (
  `id` bigint NOT NULL COMMENT '主键（雪花ID）',
  `chunk_id` bigint NOT NULL COMMENT '关联 kb_item_chunk.id',
  `item_id` bigint NOT NULL COMMENT '所属知识对象 kb_item.id',
  `kb_id` bigint NOT NULL COMMENT '所属知识库 kb_knowledge_base.id',
  `chunk_no` int DEFAULT NULL COMMENT '快照时的分块序号',
  `chunk_text` text NOT NULL COMMENT '快照文本（上一版）',
  `revised_by` bigint DEFAULT NULL COMMENT '操作人 userId（可空）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '快照时间',
  PRIMARY KEY (`id`),
  KEY `idx_chunk_revision_chunk_id` (`chunk_id`),
  KEY `idx_chunk_revision_item_id` (`item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='分块修订快照，支持切片回滚';

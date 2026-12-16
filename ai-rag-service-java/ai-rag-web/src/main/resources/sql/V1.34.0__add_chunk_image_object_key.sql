-- ============================================================
-- V1.34.0 文档内嵌图片支持
-- 为分块表增加图片对象存储 key，保证 reindex/re-embed 后仍能找回图片。
-- 存稳定 object_key 而非预签名 URL（URL 会过期），查询时由 Java 动态签名。
-- ============================================================

ALTER TABLE kb_item_chunk
    ADD COLUMN image_object_key VARCHAR(512) NULL COMMENT '内嵌图片在 MinIO 的 object_key（稳定，非预签名URL）'
    AFTER source_page;

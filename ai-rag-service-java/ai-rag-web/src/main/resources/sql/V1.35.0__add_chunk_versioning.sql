-- ============================================================
-- V1.35.0 文档多版本管理
--
-- 背景：
--   原设计里 kb_item 有 current_version / effective_version，
--   kb_item_chunk 有 version_no，kb_item_version 有版本表，
--   但主链路从不递增版本号，chunk 恒写 version_no=1，检索也不按版本隔离，
--   导致"重传同一文档"只能靠软删除 + 重建，历史版本无法保留与回滚。
--
-- 本迁移引入的语义（item 单行 + 多版本 chunk 共存 + 生效标记）：
--   1. 一个逻辑文档 = kb_item 一行（唯一索引 source_type+source_ref+is_deleted 不动）。
--   2. 每次内容更新递增 current_version，新 chunk 以 version_no=current_version 写入，
--      历史版本 chunk 保留（同一 item 下 version_no 不同，唯一键 item_id+version_no+chunk_no 已支持）。
--   3. kb_item_chunk.is_effective 标记该 chunk 所属版本是否为当前生效版本。
--      检索只召回 is_effective != 0 的 chunk；切换/回滚=翻转标记 + 更新 item.effective_version。
--   4. kb_item_version 记录每次发布的版本元数据（快照/变更说明/发布人）。
--
-- 兼容性（关键）：
--   is_effective 默认 0，然后把存量全部回填为 1，保证现有 chunk 全部生效、零行为变化。
--   检索侧采用 "is_effective != 0"（而非 == 1）作为过滤，未带该字段的老索引点也不会被误杀。
--
-- 幂等说明：全部 DDL 先做存在性判断，可安全重复执行；baseline V1.0.0 已含 version_no 字段。
-- 写法说明：不用 BEGIN...END 过程体（initdb 按分号切分会截断），用 SET @ddl + PREPARE。
-- ============================================================

-- 列：kb_item_chunk.is_effective
-- 先以 NULL 加入作为"待回填"哨兵，回填后再收紧为 NOT NULL DEFAULT 0。
-- 为什么不用 NOT NULL DEFAULT 0 然后 UPDATE WHERE=0：脚本重跑时会把运行期产生的
-- 历史版本（is_effective=0）误回填成生效。NULL 哨兵让回填天然只作用于存量、可重复执行。
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_chunk'
      AND COLUMN_NAME = 'is_effective'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item_chunk ADD COLUMN is_effective TINYINT(1) NULL DEFAULT NULL COMMENT '是否当前生效版本：1=生效（检索召回），0=历史版本' AFTER version_no",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 存量回填：现有 chunk 全部视为生效（只认 NULL；重复执行无副作用）
UPDATE kb_item_chunk SET is_effective = 1 WHERE is_effective IS NULL;

-- 收紧为 NOT NULL DEFAULT 0（后续新版本 chunk 默认历史态，由切换逻辑显式置 1）
SET @ddl = "ALTER TABLE kb_item_chunk MODIFY COLUMN is_effective TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否当前生效版本：1=生效（检索召回），0=历史版本'";
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 索引：按 item + 生效标记 + 版本，支撑切换/回滚时批量翻转与检索过滤
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_chunk'
      AND INDEX_NAME = 'idx_chunk_item_effective'
);
SET @ddl = IF(@idx_exists = 0,
    "ALTER TABLE kb_item_chunk ADD INDEX idx_chunk_item_effective (item_id, is_effective, version_no)",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- kb_item_version 增加 int 版本序号，与 kb_item_chunk.version_no / item.effective_version 对齐
-- 原 version_no 是 varchar(64)（外部版本串，如飞书 revision），两者语义不同，不复用。
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_version'
      AND COLUMN_NAME = 'version_seq'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item_version ADD COLUMN version_seq INT NOT NULL DEFAULT 0 COMMENT '整数版本序号，对齐 kb_item_chunk.version_no 与 item.effective_version' AFTER item_id",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 存量 kb_item_version 回填：从 version_no（"v3" 形式）解析整数序号，
-- 解析失败回退为 id，保证同一 item 下多条版本记录不会都变成 1 而撞唯一键。
UPDATE kb_item_version
SET version_seq = CASE
    WHEN version_no REGEXP '^[vV]?[0-9]+$'
        THEN CAST(TRIM(LEADING 'v' FROM LOWER(version_no)) AS UNSIGNED)
    ELSE id
END
WHERE version_seq = 0;

-- 唯一索引：同一 item 的整数版本序号唯一。
-- version_no 带 vN 前缀且同 item 内递增，解析后天然唯一；非标准记录用 id 兜底，也不会冲突。
SET @idx_exists = (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_version'
      AND INDEX_NAME = 'uk_item_version_seq'
);
SET @ddl = IF(@idx_exists = 0,
    "ALTER TABLE kb_item_version ADD UNIQUE KEY uk_item_version_seq (item_id, version_seq)",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

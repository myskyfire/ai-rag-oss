-- ============================================================
-- V1.36.0 版本指纹补全
--
-- 背景：
--   kb_item_version 只记录版本号 / 变更说明，缺少"这一版是用什么原文、什么
--   解析/切分/embedding 配置生成的"指纹。导致调整切分策略或换了 embedding
--   模型后，无法从版本记录判断新旧版本差异，版本管理形同虚设。
--
-- 本迁移给版本表增加三个 Java 侧可产出的指纹字段：
--   1. raw_hash           原文内容 hash（MD5/hex），标识"这一版的原文是什么"。
--   2. config_fingerprint 运行时配置快照的 SHA256，涵盖解析模式、切分策略、
--                         embedding 模型等全部配置。配置一变指纹就变，
--                         用于识别"正文没变但生成配置变了"的新版本。
--   3. embedding_model    该版本使用的 embedding 模型 code，便于展示与筛选。
--
-- 说明：normalized_hash（解析规范化正文 hash）需 Python 解析后回传，
--       本迁移不涉及，留待后续 Python 链路补齐。
--
-- 幂等说明：全部 DDL 先做存在性判断，可安全重复执行；baseline V1.0.0 已含这些列。
-- 写法说明：不用 BEGIN...END 过程体（initdb 按分号切分会截断），用 SET @ddl + PREPARE。
-- ============================================================

-- 列：kb_item_version.raw_hash
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_version'
      AND COLUMN_NAME = 'raw_hash'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item_version ADD COLUMN raw_hash varchar(64) DEFAULT NULL COMMENT '原文内容hash（hex），标识该版本原文' AFTER file_id",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 列：kb_item_version.config_fingerprint
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_version'
      AND COLUMN_NAME = 'config_fingerprint'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item_version ADD COLUMN config_fingerprint varchar(64) DEFAULT NULL COMMENT '运行时配置快照SHA256，涵盖解析/切分/embedding配置' AFTER raw_hash",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 列：kb_item_version.embedding_model
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'kb_item_version'
      AND COLUMN_NAME = 'embedding_model'
);
SET @ddl = IF(@col_exists = 0,
    "ALTER TABLE kb_item_version ADD COLUMN embedding_model varchar(128) DEFAULT NULL COMMENT '该版本使用的embedding模型code' AFTER config_fingerprint",
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

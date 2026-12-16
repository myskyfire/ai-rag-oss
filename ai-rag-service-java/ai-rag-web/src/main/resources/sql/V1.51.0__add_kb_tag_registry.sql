-- 标签集合注册表（元数据体系与失败处理改造方案 §5.4，标签 = 封闭集合）
-- 关键决策：
--   1. 标签在 kb_item.ext_attrs.tags 以「名称数组」存储（检索/写入已通，不迁移）；
--      本表是 KB 级标签字典：稳定 ID、颜色、描述、排序，供 UI 管理页与 API/MCP 发现。
--   2. name 在 (kb_id, name) 内唯一；删除标签不级联改历史文档（ext_attrs 保留名称，
--      检索仍可用），仅从候选集合移除，避免破坏既有数据。
--   3. 自动打标（P2，默认关）从本表候选分类，skip_if_tagged 跳过已打标文档。

CREATE TABLE IF NOT EXISTS kb_tag (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键（标签稳定ID）',
    kb_id BIGINT NOT NULL COMMENT '所属知识库ID',
    name VARCHAR(64) NOT NULL COMMENT '标签名（与 ext_attrs.tags 中的字符串一致）',
    color VARCHAR(32) DEFAULT NULL COMMENT '展示颜色（如 #1677ff / red）',
    description VARCHAR(255) DEFAULT NULL COMMENT '标签说明',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '排序值，升序',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_kb_tag_kb_name (kb_id, name),
    KEY idx_kb_tag_kb_id (kb_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库标签字典';

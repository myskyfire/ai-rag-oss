-- 用户收藏 + 文档分享外链（P2-14 可运行骨架）
-- 收藏：按用户 + 条目唯一，支持 toggle 与分页列表。
-- 分享：带 token / 过期 / 撤销；读取时校验条目可见性，默认功能关闭（rag.share.enabled=false）。

CREATE TABLE IF NOT EXISTS `kb_favorite` (
  `id`        BIGINT NOT NULL AUTO_INCREMENT,
  `user_id`   BIGINT      NOT NULL COMMENT '用户 ID',
  `item_id`   BIGINT      NOT NULL COMMENT '知识条目 ID',
  `kb_id`     BIGINT      DEFAULT NULL COMMENT '所属知识库（便于按库筛选）',
  `created_at` datetime   NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_favorite_user_item` (`user_id`, `item_id`),
  KEY `idx_favorite_user` (`user_id`),
  KEY `idx_favorite_kb` (`kb_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户收藏知识条目';

CREATE TABLE IF NOT EXISTS `kb_share` (
  `id`          BIGINT NOT NULL AUTO_INCREMENT,
  `share_token` VARCHAR(64)  NOT NULL COMMENT '外链令牌（随机 UUID）',
  `item_id`     BIGINT      NOT NULL COMMENT '被分享的条目 ID',
  `kb_id`       BIGINT      DEFAULT NULL COMMENT '所属知识库',
  `created_by`  BIGINT      NOT NULL COMMENT '创建人 userId',
  `permission`  VARCHAR(16) NOT NULL DEFAULT 'read' COMMENT 'read=只读（骨架仅支持只读）',
  `expires_at`  datetime    DEFAULT NULL COMMENT '过期时间（NULL=不过期）',
  `revoked`     TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '是否已撤销',
  `created_at`  datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_share_token` (`share_token`),
  KEY `idx_share_item` (`item_id`),
  KEY `idx_share_creator` (`created_by`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识条目分享外链';

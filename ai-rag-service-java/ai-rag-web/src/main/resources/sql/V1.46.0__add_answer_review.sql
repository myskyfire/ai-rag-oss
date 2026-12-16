-- 答案人工审核（P2-16 可运行骨架）
-- 开启后：LLM 生成的答案先入审核表（pending），不直接返回正文；管理员通过后标记 approved。
-- 高合规场景用；默认关闭（rag.answer.review-enabled=false），不改变既有问答行为。

CREATE TABLE IF NOT EXISTS `kb_answer_review` (
  `id`           BIGINT NOT NULL AUTO_INCREMENT,
  `query_log_id` BIGINT      DEFAULT NULL COMMENT '关联问答日志',
  `trace_id`     VARCHAR(64) DEFAULT NULL COMMENT '链路 ID',
  `user_id`      BIGINT      DEFAULT NULL COMMENT '提问用户',
  `kb_id`        BIGINT      DEFAULT NULL COMMENT '知识库',
  `question`     TEXT        NOT NULL COMMENT '问题',
  `answer`       MEDIUMTEXT  NOT NULL COMMENT '待审核答案',
  `status`       VARCHAR(16) NOT NULL DEFAULT 'pending' COMMENT 'pending|approved|rejected',
  `reviewer_id`  BIGINT      DEFAULT NULL COMMENT '审核人',
  `review_comment` varchar(512) DEFAULT NULL,
  `reviewed_at`  datetime    DEFAULT NULL,
  `created_at`   datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_answer_review_status` (`status`, `created_at`),
  KEY `idx_answer_review_log` (`query_log_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='问答答案人工审核队列';

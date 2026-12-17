-- 站内通知表：审批链路站内信（提交/通过/驳回/删除待审）
-- 设计要点：
--   1. 收件人用内部 Long userId（与 ACL/成员口径一致），邮件发送时再按 userId 取 sys_user.email。
--   2. type 标识事件类型，resource_type/itemId 指向关联资源，前端据此跳转。
--   3. is_read 支持消息中心未读数与标记已读；created_at 有序展示。
--   4. 新表用 CREATE TABLE IF NOT EXISTS，可安全重复执行。

CREATE TABLE IF NOT EXISTS kb_notification (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    recipient_id BIGINT NOT NULL COMMENT '收件人用户ID（内部 Long id）',
    type VARCHAR(48) NOT NULL COMMENT '通知类型：review_submitted/review_approved/review_rejected/review_delete_requested',
    title VARCHAR(255) NOT NULL COMMENT '通知标题',
    content VARCHAR(1024) DEFAULT NULL COMMENT '通知正文（已截断脱敏）',
    resource_type VARCHAR(16) DEFAULT NULL COMMENT '关联资源类型：item/faq',
    resource_id BIGINT DEFAULT NULL COMMENT '关联资源ID',
    link VARCHAR(512) DEFAULT NULL COMMENT '前端跳转路径',
    is_read TINYINT NOT NULL DEFAULT 0 COMMENT '是否已读：0 否 / 1 是',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_notification_recipient_read (recipient_id, is_read, created_at),
    KEY idx_notification_resource (resource_type, resource_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内通知表（审批链路）';

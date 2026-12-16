-- 出站 Webhook 事件订阅（二开扩展体系 L3 侧载：把入库/审核/失败/死信事件推给外部系统）
-- 设计要点：
--   1. 订阅为全局配置（非按 user 隔离），仅管理员维护。
--   2. secret_cipher 用 AES-GCM 加密后落库（ENC: 前缀），明文不落库、查询不回显。
--   3. event_types 逗号分隔，* 表示全部；合法值见 WebhookEvent 常量。
--   4. 投递重试耗尽落 webhook_delivery_dead_letter，(subscription_id,event_id) 幂等。

CREATE TABLE IF NOT EXISTS webhook_subscription (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    subscription_id VARCHAR(64) NOT NULL COMMENT '对外唯一标识(UUID)',
    name VARCHAR(128) NOT NULL COMMENT '显示名称',
    url VARCHAR(512) NOT NULL COMMENT '目标端点(http/https)',
    event_types VARCHAR(512) NOT NULL COMMENT '订阅事件类型(逗号分隔, * 表示全部)',
    secret_cipher TEXT DEFAULT NULL COMMENT 'HMAC 签名密钥密文(ENC: 前缀)',
    is_active TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用: 0 否 / 1 是',
    max_attempts INT NOT NULL DEFAULT 3 COMMENT '最大投递次数(含首次)',
    last_status VARCHAR(16) NOT NULL DEFAULT 'unknown' COMMENT '最近投递状态: unknown/delivered/failed',
    last_error VARCHAR(512) DEFAULT NULL COMMENT '最近投递错误(已截断)',
    last_delivered_at DATETIME DEFAULT NULL COMMENT '最近成功投递时间',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_webhook_subscription_id (subscription_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='出站Webhook订阅配置(L3侧载)';

CREATE TABLE IF NOT EXISTS webhook_delivery_dead_letter (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    dead_letter_id VARCHAR(64) NOT NULL COMMENT '对外唯一标识(UUID)',
    subscription_id VARCHAR(64) NOT NULL COMMENT '关联订阅ID',
    event_id VARCHAR(64) NOT NULL COMMENT '事件ID(幂等键之一)',
    event_type VARCHAR(64) NOT NULL COMMENT '事件类型',
    url VARCHAR(512) DEFAULT NULL COMMENT '目标端点(query 已脱敏)',
    attempts INT NOT NULL DEFAULT 0 COMMENT '实际投递次数',
    last_error VARCHAR(512) DEFAULT NULL COMMENT '末次错误',
    payload_json TEXT DEFAULT NULL COMMENT '事件载荷快照(脱敏, 截断)',
    replayed TINYINT NOT NULL DEFAULT 0 COMMENT '是否重放: 0 否 / 1 是',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '进入死信时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_webhook_dl_sub_event (subscription_id, event_id),
    KEY idx_webhook_dl_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='出站Webhook投递死信表';

-- V1.73 接入应用管理：把跨系统接入主体从 properties 配置升级为团队级数据实体。
-- 三张表分别表达：接入应用、应用下的行为主体（数字员工/服务账号）、外部身份到平台身份的映射。
-- 与现有鉴权链路的关系见 ai-rag-doc/接入应用管理设计方案.md；不重写签发/验签/权限判定。

CREATE TABLE IF NOT EXISTS `sys_app` (
  `id`            bigint       NOT NULL COMMENT '主键（雪花ID）',
  `team_id`       bigint       NOT NULL COMMENT '所属团队（团队级，与 API Key 对齐）',
  `system_id`     varchar(64)  NOT NULL COMMENT '系统标识，对应 JWT systemId',
  `system_name`   varchar(128) NOT NULL COMMENT '应用名称（展示用）',
  `description`   varchar(512) DEFAULT NULL COMMENT '用途说明',
  `status`        varchar(16)  NOT NULL DEFAULT 'active' COMMENT 'active/disabled',
  `client_id`     varchar(128) DEFAULT NULL COMMENT '换取短效 token 的 clientId',
  `client_secret_hash` varchar(256) DEFAULT NULL COMMENT 'clientSecret 哈希（不明文）',
  `jwt_secret_ref` varchar(128) DEFAULT NULL COMMENT '验签密钥引用（指向密钥管理，不存明文）',
  `api_key_id`    bigint       DEFAULT NULL COMMENT '绑定的 kb_api_key.id，撤销即切断',
  `kb_ids`        text         DEFAULT NULL COMMENT '应用可访问知识库白名单，NULL=全部',
  `created_by`    bigint       DEFAULT NULL,
  `created_at`    datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at`    datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_app_system_id` (`system_id`),
  UNIQUE KEY `uk_app_api_key` (`api_key_id`),
  KEY `idx_app_team` (`team_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='接入应用（外部系统）注册表';

CREATE TABLE IF NOT EXISTS `sys_app_actor` (
  `id`            bigint       NOT NULL COMMENT '主键',
  `app_id`        bigint       NOT NULL COMMENT '所属应用 sys_app.id',
  `actor_type`    varchar(16)  NOT NULL COMMENT 'human/service/agent',
  `actor_id`      varchar(128) DEFAULT NULL COMMENT 'agentId 或 systemId；human 可空',
  `display_name`  varchar(128) DEFAULT NULL COMMENT '数字员工显示名（如「客服助手A」）',
  `delegation_mode` varchar(16) NOT NULL DEFAULT 'direct' COMMENT 'direct/delegated/autonomous',
  `owner_user_id` bigint       DEFAULT NULL COMMENT 'autonomous 模式的数据权限归属内部用户ID（显式服务账号）；delegated 时以委托人 subject 为准，此字段忽略',
  `status`        varchar(16)  NOT NULL DEFAULT 'active',
  `created_at`    datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_app_actor` (`app_id`, `actor_type`, `actor_id`),
  KEY `idx_actor_app` (`app_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='接入应用下的行为主体（数字员工/服务账号）';

CREATE TABLE IF NOT EXISTS `sys_app_identity` (
  `id`              bigint       NOT NULL COMMENT '主键',
  `app_id`          bigint       NOT NULL COMMENT '所属应用',
  `external_user_id` varchar(256) NOT NULL COMMENT '外部系统的用户标识',
  `internal_user_id` bigint       NOT NULL COMMENT '平台侧权威声明的内部用户ID（调用方不可自报）',
  `actor_type`      varchar(16)  DEFAULT NULL COMMENT '该映射默认使用的 actor 类型（human/service/agent），空=human',
  `actor_id`        varchar(128) DEFAULT NULL COMMENT '默认 actor 标识',
  `delegation_mode` varchar(16)  DEFAULT NULL COMMENT '默认委托模式（direct/delegated/autonomous）',
  `scopes`          varchar(512) DEFAULT NULL COMMENT '授权范围，逗号分隔（如 kb:1,kb:2）',
  `allowed_actor_ids` text       DEFAULT NULL COMMENT '该用户可使用的 sys_app_actor.id 列表，NULL=不限制',
  `status`          varchar(16)  NOT NULL DEFAULT 'active',
  `created_at`      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_app_identity` (`app_id`, `external_user_id`),
  KEY `idx_identity_app` (`app_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='接入应用的外部身份到平台身份映射';

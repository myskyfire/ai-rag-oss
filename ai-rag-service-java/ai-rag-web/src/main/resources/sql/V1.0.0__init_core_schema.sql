-- =====================================================
-- V1.0.0__init_core_schema.sql
-- AI-RAG 核心基础表（MySQL 8.0+）
--
-- 说明：
--   本脚本是「从零建库」的核心基线，必须在所有版本化迁移之前执行。
--   库名由部署方通过 MYSQL_DATABASE 指定（Docker Compose 会自动创建），
--   因此这里不写 CREATE DATABASE / USE，避免与已选库名冲突。
--
--   表顺序按依赖关系排列：组织 -> 知识库 -> 知识对象 -> 分片 -> 附属。
--
--   以下表不在此文件中，已由对应迁移创建：
--     kb_task                       -> V1.0.0.1__init_kb_task.sql
--     log_query                     -> V1.0.0.2__init_log_query.sql
--     kb_relationship_source        -> V1.11.0__add_relationship_source_sync_history.sql
--     kb_relationship_sync_history  -> V1.11.0__add_relationship_source_sync_history.sql
-- =====================================================

-- -------------------------------------------------------
-- 1. 团队表 —— 组织架构中的团队/部门，作为数据隔离边界
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_team` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `team_code` varchar(64) NOT NULL COMMENT '团队编码，唯一',
  `team_name` varchar(128) NOT NULL COMMENT '团队名称',
  `parent_team_id` bigint DEFAULT NULL COMMENT '上级团队ID',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=启用，inactive=停用',
  `description` text DEFAULT NULL COMMENT '描述',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_team_team_code` (`team_code`),
  KEY `idx_sys_team_parent_team_id` (`parent_team_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='组织团队表';

-- -------------------------------------------------------
-- 2. 用户表 —— 平台用户基本信息，作为权限主体
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_user` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `user_code` varchar(64) NOT NULL COMMENT '用户唯一编码（工号/登录名）',
  `user_name` varchar(128) NOT NULL COMMENT '登录名/工号',
  `display_name` varchar(128) NOT NULL COMMENT '显示名称',
  `email` varchar(128) DEFAULT NULL COMMENT '邮箱',
  `mobile` varchar(32) DEFAULT NULL COMMENT '手机号',
  `team_id` bigint DEFAULT NULL COMMENT '所属团队ID',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=启用，inactive=停用',
  `ext_attrs` json DEFAULT NULL COMMENT '扩展属性（JSON）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_user_user_code` (`user_code`),
  KEY `idx_sys_user_team_id` (`team_id`),
  KEY `idx_sys_user_email` (`email`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='平台用户表';

-- -------------------------------------------------------
-- 3. 角色表 —— 平台角色定义
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_role` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `role_code` varchar(64) NOT NULL COMMENT '角色编码，唯一',
  `role_name` varchar(128) NOT NULL COMMENT '角色名称',
  `role_type` varchar(32) DEFAULT NULL COMMENT '角色类型：system=系统角色，custom=自定义',
  `description` text DEFAULT NULL COMMENT '描述',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_role_role_code` (`role_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='平台角色表';

-- -------------------------------------------------------
-- 4. 用户角色关系表 —— 用户与角色多对多
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_user_role_rel` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `role_id` bigint NOT NULL COMMENT '角色ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_user_role_rel_user_role` (`user_id`, `role_id`),
  KEY `idx_sys_user_role_rel_user_id` (`user_id`),
  KEY `idx_sys_user_role_rel_role_id` (`role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-角色关系表';

-- -------------------------------------------------------
-- 5. 知识库表 —— 知识库实体定义
--    parent_id 同时在 V1.1.1 中为历史库补齐，此处直接包含当前态
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_knowledge_base` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `kb_code` varchar(64) NOT NULL COMMENT '知识库编码，唯一',
  `kb_name` varchar(128) NOT NULL COMMENT '知识库名称',
  `kb_type` varchar(32) NOT NULL DEFAULT 'team' COMMENT '知识库类型：public=公共，team=团队，project=项目，customer_service=客服',
  `team_id` bigint DEFAULT NULL COMMENT '所属团队ID',
  `project_id` bigint DEFAULT NULL COMMENT '所属项目ID（预留）',
  `parent_id` bigint DEFAULT NULL COMMENT '父级知识库ID，用于知识库文件夹嵌套',
  `description` text DEFAULT NULL COMMENT '描述',
  `visibility_scope` varchar(32) NOT NULL DEFAULT 'team' COMMENT '默认可见范围：public/team/project/private/custom',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=启用，archived=归档，disabled=禁用',
  `owner_id` bigint DEFAULT NULL COMMENT '知识库负责人（用户ID）',
  `ext_attrs` json DEFAULT NULL COMMENT '扩展配置（embeddingModel/chunkSize/rerankerModel等）',
  `sensitivity_level` varchar(32) NOT NULL DEFAULT 'normal' COMMENT '敏感度标签：normal=普通，sensitive=敏感，restricted=受限',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_knowledge_base_kb_code` (`kb_code`),
  KEY `idx_kb_knowledge_base_team_id` (`team_id`),
  KEY `idx_kb_knowledge_base_kb_type` (`kb_type`),
  KEY `idx_kb_knowledge_base_parent_id` (`parent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库主表';

-- -------------------------------------------------------
-- 6. 知识库成员表 —— 知识库成员及其权限角色
--    member_role 取值与 MemberRole 枚举一致：owner/admin/member/readonly
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_knowledge_base_member` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `kb_id` bigint NOT NULL COMMENT '知识库ID',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `member_role` varchar(32) NOT NULL DEFAULT 'readonly' COMMENT '成员角色：owner=拥有者，admin=管理员，member=成员，readonly=只读',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=启用，inactive=停用',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_knowledge_base_member_kb_user` (`kb_id`, `user_id`),
  KEY `idx_kb_knowledge_base_member_kb_id` (`kb_id`),
  KEY `idx_kb_knowledge_base_member_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库成员表';

-- -------------------------------------------------------
-- 7. 标签表 —— 统一标签管理
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_tag` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `tag_code` varchar(64) NOT NULL COMMENT '标签编码，唯一',
  `tag_name` varchar(128) NOT NULL COMMENT '标签名称',
  `tag_type` varchar(32) NOT NULL COMMENT '标签类型：product_line/biz_category/faq_category/incident_type等',
  `parent_tag_id` bigint DEFAULT NULL COMMENT '父标签ID（支持层级）',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=启用，inactive=停用',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_tag_tag_code` (`tag_code`),
  KEY `idx_kb_tag_tag_type` (`tag_type`),
  KEY `idx_kb_tag_parent_tag_id` (`parent_tag_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识标签表';

-- -------------------------------------------------------
-- 8. 文件资产表 —— 原始文件元数据（不含实际文件内容）
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_file_asset` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `object_key` varchar(512) NOT NULL COMMENT '对象存储路径（MinIO/NAS/OSS）',
  `bucket_name` varchar(128) DEFAULT NULL COMMENT '存储桶名称',
  `file_name` varchar(512) NOT NULL COMMENT '原始文件名',
  `file_ext` varchar(32) DEFAULT NULL COMMENT '文件后缀名',
  `file_size` bigint DEFAULT 0 COMMENT '文件大小（字节）',
  `file_hash` varchar(128) DEFAULT NULL COMMENT '文件哈希值（用于去重）',
  `mime_type` varchar(128) DEFAULT NULL COMMENT 'MIME类型',
  `storage_type` varchar(32) NOT NULL DEFAULT 'minio' COMMENT '存储类型：minio/nas/oss',
  `parse_mode` varchar(32) NOT NULL DEFAULT 'text' COMMENT '解析模式：text/ocr/mixed',
  `parse_status` varchar(32) NOT NULL DEFAULT 'pending' COMMENT '解析状态：pending/processing/success/failed',
  `extracted_text_key` varchar(512) DEFAULT NULL COMMENT '提取文本在对象存储中的路径',
  `ocr_result_key` varchar(512) DEFAULT NULL COMMENT 'OCR结果在对象存储中的路径',
  `upload_user_id` bigint DEFAULT NULL COMMENT '上传人ID',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=有效，deleted=已删除',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_file_asset_object_key` (`object_key`),
  KEY `idx_kb_file_asset_file_name` (`file_name`),
  KEY `idx_kb_file_asset_file_ext` (`file_ext`),
  KEY `idx_kb_file_asset_file_hash` (`file_hash`),
  KEY `idx_kb_file_asset_parse_status` (`parse_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件资产表';

-- -------------------------------------------------------
-- 9. 知识对象主表 —— 最核心主表，统一承载文档/FAQ/会议纪要等
--    lifecycle_state / lifecycle_updated_at 同时在 V1.29.0 中为历史库补齐，此处直接包含当前态
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_item` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `kb_id` bigint NOT NULL COMMENT '所属知识库ID',
  `team_id` bigint DEFAULT NULL COMMENT '所属团队ID（冗余，便于过滤）',
  `project_id` bigint DEFAULT NULL COMMENT '所属项目ID（预留）',
  `title` varchar(512) NOT NULL COMMENT '标题',
  `knowledge_type` varchar(32) NOT NULL COMMENT '知识类型：document/faq/meeting_record/ticket/incident/spec/guide',
  `ingest_mode` varchar(32) NOT NULL COMMENT '入库模式：fulltext=全文，summary=摘要，index_only=索引式',
  `source_type` varchar(32) NOT NULL COMMENT '来源类型：upload_file/manual_input/feishu_sync/jira_sync/wiki_sync/api_push',
  `source_ref` varchar(256) DEFAULT NULL COMMENT '文档稳定身份 docKey（外部ID或服务端生成）',
  `content_hash` varchar(64) DEFAULT NULL COMMENT '内容指纹（MD5/SHA256），与文档身份解耦',
  `source_url` varchar(1024) DEFAULT NULL COMMENT '源地址/跳转链接',
  `file_id` bigint DEFAULT NULL COMMENT '关联原文件ID',
  `version_no` varchar(64) DEFAULT NULL COMMENT '当前版本号',
  `iteration_no` varchar(64) DEFAULT NULL COMMENT '迭代号',
  `summary` text DEFAULT NULL COMMENT '摘要',
  `content_text` text DEFAULT NULL COMMENT '清洗后正文（全文型必填，索引式可为空）',
  `language` varchar(16) DEFAULT 'zh-CN' COMMENT '语言',
  `product_line` varchar(128) DEFAULT NULL COMMENT '产品线',
  `biz_category` varchar(128) DEFAULT NULL COMMENT '业务分类',
  `visibility_scope` varchar(32) NOT NULL DEFAULT 'team' COMMENT '可见范围：public/team/project/private/custom',
  `owner_id` bigint DEFAULT NULL COMMENT '责任人/上传人ID',
  `status` varchar(32) NOT NULL DEFAULT 'draft' COMMENT '状态：draft=草稿，active=生效中，archived=归档，disabled=禁用，deleted=逻辑删除',
  `lifecycle_state` varchar(32) NOT NULL DEFAULT 'active' COMMENT '生命周期状态：active=正常，archived=已归档，pending_purge=待清理',
  `lifecycle_updated_at` datetime DEFAULT NULL COMMENT '进入当前生命周期状态的时间，用于保留期与宽限期判定',
  `parse_mode` varchar(32) DEFAULT 'text' COMMENT '解析模式：text/ocr/mixed',
  `parse_status` varchar(32) NOT NULL DEFAULT 'pending' COMMENT '解析状态：pending/processing/success/failed',
  `vector_status` varchar(32) NOT NULL DEFAULT 'pending' COMMENT '向量化状态：pending/processing/success/failed',
  `index_status` varchar(32) NOT NULL DEFAULT 'pending' COMMENT '全文索引状态：pending/processing/success/failed',
  `latest_task_id` bigint DEFAULT NULL COMMENT '最近处理任务ID',
  `current_version` int NOT NULL DEFAULT 1 COMMENT '当前最新版本号',
  `effective_version` int NOT NULL DEFAULT 1 COMMENT '当前在线可检索版本号',
  `ext_attrs` json DEFAULT NULL COMMENT '扩展属性（JSON）',
  `is_deleted` tinyint(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记：0=否，1=是',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_item_kb_id` (`kb_id`),
  KEY `idx_kb_item_team_id` (`team_id`),
  KEY `idx_kb_item_knowledge_type` (`knowledge_type`),
  KEY `idx_kb_item_status` (`status`),
  KEY `idx_kb_item_visibility_scope` (`visibility_scope`),
  KEY `idx_kb_item_source_type_source_ref` (`source_type`, `source_ref`),
  KEY `idx_kb_item_kb_content_hash` (`kb_id`, `content_hash`, `is_deleted`),
  KEY `idx_kb_item_updated_at` (`updated_at`),
  KEY `idx_kb_item_effective_version` (`effective_version`),
  KEY `idx_kb_item_lifecycle` (`lifecycle_state`, `lifecycle_updated_at`),
  KEY `idx_kb_item_kb_lifecycle` (`kb_id`, `lifecycle_state`),
  UNIQUE KEY `uk_kb_item_kb_source_ref_del` (`kb_id`, `source_type`, `source_ref`, `is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识对象主表（统一承载文档/FAQ/Jira/会议纪要等）';

-- -------------------------------------------------------
-- 10. 版本表 —— 知识对象历史版本，支持回溯和审计
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_item_version` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `item_id` bigint NOT NULL COMMENT '知识对象ID',
  `version_seq` int NOT NULL DEFAULT 1 COMMENT '整数版本序号，对齐 kb_item_chunk.version_no 与 item.effective_version',
  `version_no` varchar(64) NOT NULL COMMENT '外部版本号（如飞书 revision），与 version_seq 语义不同',
  `file_id` bigint DEFAULT NULL COMMENT '对应文件版本ID',
  `raw_hash` varchar(64) DEFAULT NULL COMMENT '原文内容hash（hex），标识该版本原文',
  `config_fingerprint` varchar(64) DEFAULT NULL COMMENT '运行时配置快照SHA256，涵盖解析/切分/embedding配置',
  `embedding_model` varchar(128) DEFAULT NULL COMMENT '该版本使用的embedding模型code',
  `content_snapshot` text DEFAULT NULL COMMENT '内容快照/摘要',
  `change_desc` text DEFAULT NULL COMMENT '变更说明',
  `published_by` bigint DEFAULT NULL COMMENT '发布人ID',
  `published_at` datetime DEFAULT NULL COMMENT '发布时间',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_item_version_item_version` (`item_id`, `version_no`),
  UNIQUE KEY `uk_item_version_seq` (`item_id`, `version_seq`),
  KEY `idx_kb_item_version_item_id` (`item_id`),
  KEY `idx_kb_item_version_published_at` (`published_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识对象版本表';

-- -------------------------------------------------------
-- 11. 知识对象标签关系表 —— 知识对象与标签多对多
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_item_tag_rel` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `item_id` bigint NOT NULL COMMENT '知识对象ID',
  `tag_id` bigint NOT NULL COMMENT '标签ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_item_tag_rel_item_tag` (`item_id`, `tag_id`),
  KEY `idx_kb_item_tag_rel_item_id` (`item_id`),
  KEY `idx_kb_item_tag_rel_tag_id` (`tag_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识对象-标签关系表';

-- -------------------------------------------------------
-- 12. 分片表 —— 参与检索的文档分片，向量库与全文索引的上游结构化来源
--     chunk_id 同时在 V1.7.0 中为历史库补齐，此处直接包含当前态
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_item_chunk` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `item_id` bigint NOT NULL COMMENT '所属知识对象ID',
  `kb_id` bigint NOT NULL COMMENT '所属知识库ID（冗余，便于检索过滤）',
  `team_id` bigint DEFAULT NULL COMMENT '团队ID（冗余，便于检索过滤）',
  `project_id` bigint DEFAULT NULL COMMENT '项目ID（预留）',
  `chunk_no` int NOT NULL COMMENT '分片序号（从1开始）',
  `chunk_type` varchar(32) DEFAULT 'text' COMMENT '分片类型：text/table/faq/title',
  `section_title` varchar(512) DEFAULT NULL COMMENT '章节标题',
  `source_page` int DEFAULT NULL COMMENT '来源页码',
  `token_count` int DEFAULT 0 COMMENT 'token数量',
  `char_count` int DEFAULT 0 COMMENT '字符数',
  `chunk_text` text NOT NULL COMMENT '分片正文',
  `chunk_summary` text DEFAULT NULL COMMENT '分片摘要',
  `chunk_id` varchar(128) DEFAULT NULL COMMENT '分片逻辑标识（与 Neo4j Chunk.chunk_id 一致）',
  `vector_id` varchar(128) DEFAULT NULL COMMENT 'Qdrant中对应向量ID',
  `search_doc_id` varchar(128) DEFAULT NULL COMMENT 'Elasticsearch/OpenSearch中对应文档ID',
  `visibility_scope` varchar(32) NOT NULL DEFAULT 'team' COMMENT '权限范围冗余：public/team/project/private/custom',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=有效，deleted=已删除',
  `version_no` int NOT NULL DEFAULT 1 COMMENT '所属版本号',
  `is_effective` tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否当前生效版本：1=生效（检索召回），0=历史版本',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_item_chunk_item_version_chunk_no` (`item_id`, `version_no`, `chunk_no`),
  KEY `idx_chunk_item_effective` (`item_id`, `is_effective`, `version_no`),
  KEY `idx_kb_item_chunk_item_id` (`item_id`),
  KEY `idx_kb_item_chunk_kb_id` (`kb_id`),
  KEY `idx_kb_item_chunk_team_id` (`team_id`),
  KEY `idx_kb_item_chunk_visibility_scope` (`visibility_scope`),
  KEY `idx_kb_item_chunk_chunk_id` (`chunk_id`),
  KEY `idx_kb_item_chunk_vector_id` (`vector_id`),
  KEY `idx_kb_item_chunk_search_doc_id` (`search_doc_id`),
  KEY `idx_kb_item_chunk_version_no` (`version_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识分片表（向量库/全文索引上游来源）';

-- -------------------------------------------------------
-- 13. FAQ表 —— 客服FAQ/标准问答结构化管理
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_faq` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `kb_id` bigint NOT NULL COMMENT '所属知识库ID',
  `item_id` bigint DEFAULT NULL COMMENT '关联知识对象ID',
  `team_id` bigint DEFAULT NULL COMMENT '团队ID（冗余）',
  `product_line` varchar(128) DEFAULT NULL COMMENT '产品线',
  `faq_category` varchar(128) DEFAULT NULL COMMENT 'FAQ分类',
  `question` varchar(1024) NOT NULL COMMENT '标准问题',
  `question_alias` json DEFAULT NULL COMMENT '问法别名数组（JSON）',
  `answer` text NOT NULL COMMENT '标准答案',
  `answer_steps` text DEFAULT NULL COMMENT '处理步骤',
  `source_type` varchar(32) NOT NULL DEFAULT 'manual_input' COMMENT '来源类型：manual_input/feishu_sync/api_push',
  `source_url` varchar(1024) DEFAULT NULL COMMENT '来源地址',
  `visibility_scope` varchar(32) NOT NULL DEFAULT 'team' COMMENT '可见范围：public/team/project/private/custom',
  `version_no` varchar(64) DEFAULT NULL COMMENT '版本号',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=启用，draft=草稿，archived=归档',
  `owner_id` bigint DEFAULT NULL COMMENT '责任人ID',
  `created_by` bigint DEFAULT NULL COMMENT '创建人ID',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_faq_kb_id` (`kb_id`),
  KEY `idx_kb_faq_item_id` (`item_id`),
  KEY `idx_kb_faq_team_id` (`team_id`),
  KEY `idx_kb_faq_product_line` (`product_line`),
  KEY `idx_kb_faq_faq_category` (`faq_category`),
  KEY `idx_kb_faq_status` (`status`),
  KEY `idx_kb_faq_question_prefix` (`question`(255))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='FAQ问答表';

-- -------------------------------------------------------
-- 14. ACL规则表 —— 细粒度权限控制
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_acl_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `resource_type` varchar(32) NOT NULL COMMENT '资源类型：kb/item/chunk',
  `resource_id` bigint NOT NULL COMMENT '资源ID',
  `subject_type` varchar(32) NOT NULL COMMENT '授权主体类型：user/role/team',
  `subject_id` bigint NOT NULL COMMENT '授权主体ID',
  `permission_type` varchar(32) NOT NULL DEFAULT 'read' COMMENT '权限类型：read/write/admin',
  `effect_type` varchar(16) NOT NULL DEFAULT 'allow' COMMENT '效果类型：allow=允许，deny=拒绝',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_acl_rule_unique_rule` (`resource_type`, `resource_id`, `subject_type`, `subject_id`, `permission_type`),
  KEY `idx_kb_acl_rule_resource` (`resource_type`, `resource_id`),
  KEY `idx_kb_acl_rule_subject` (`subject_type`, `subject_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库ACL权限规则表';

-- -------------------------------------------------------
-- 15. 数据源表 —— 外部数据源接入配置
--     config_json 的 DEFAULT 在 V1.12.0 中为历史库补齐（MySQL 8.0.13+），此处直接包含当前态
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_data_source` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `source_name` varchar(128) NOT NULL COMMENT '数据源名称',
  `source_type` varchar(32) NOT NULL COMMENT '数据源类型：feishu/wiki/jira/web',
  `kb_id` bigint DEFAULT NULL COMMENT '关联知识库ID',
  `config_json` json NOT NULL DEFAULT (JSON_OBJECT()) COMMENT '数据源连接配置；飞书凭据以 AES-GCM 密文保存',
  `sync_mode` varchar(32) NOT NULL DEFAULT 'manual' COMMENT '同步模式：manual=手动，schedule=定时，webhook=事件触发',
  `last_sync_at` datetime DEFAULT NULL COMMENT '最后同步时间',
  `status` varchar(32) NOT NULL DEFAULT 'active' COMMENT '状态：active=启用，inactive=停用',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_data_source_source_type` (`source_type`),
  KEY `idx_kb_data_source_kb_id` (`kb_id`),
  KEY `idx_kb_data_source_last_sync_at` (`last_sync_at`),
  KEY `idx_kb_data_source_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='外部数据源配置表';

-- -------------------------------------------------------
-- 16. 反馈日志表 —— 用户对检索结果的反馈
--     分类与处置字段在 V1.16.0 中为历史库补齐，此处直接包含当前态
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `log_feedback` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `query_log_id` bigint NOT NULL COMMENT '关联查询日志ID',
  `user_id` bigint DEFAULT NULL COMMENT '反馈用户ID',
  `feedback_type` varchar(32) NOT NULL COMMENT '反馈类型：like/dislike/report',
  `feedback_text` text DEFAULT NULL COMMENT '反馈文本',
  `category` varchar(32) DEFAULT NULL COMMENT '标准化分类：helpful/incorrect/irrelevant/missing/unsafe/stale/source_issue',
  `triage_status` varchar(32) NOT NULL DEFAULT 'new' COMMENT 'triage 状态：new/triaged/converted/resolved/dismissed',
  `reviewer_id` bigint DEFAULT NULL COMMENT '审核人内部用户 ID',
  `triage_reason` varchar(512) DEFAULT NULL COMMENT '处置原因',
  `resolution` varchar(512) DEFAULT NULL COMMENT '处置结果',
  `related_item_id` bigint DEFAULT NULL COMMENT '关联知识对象 ID',
  `related_item_version` varchar(32) DEFAULT NULL COMMENT '关联知识对象版本',
  `eval_dataset_id` bigint DEFAULT NULL COMMENT '转评测后数据集 ID',
  `eval_case_id` bigint DEFAULT NULL COMMENT '转评测后用例 ID',
  `dedupe_key` varchar(128) DEFAULT NULL COMMENT '幂等/去重键',
  `reviewed_at` datetime DEFAULT NULL COMMENT '审核时间',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_log_feedback_query_log_id` (`query_log_id`),
  KEY `idx_log_feedback_user_id` (`user_id`),
  KEY `idx_log_feedback_feedback_type` (`feedback_type`),
  KEY `idx_feedback_triage_status` (`triage_status`, `created_at`),
  KEY `idx_feedback_category` (`category`),
  UNIQUE KEY `uk_feedback_dedupe` (`dedupe_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='检索反馈日志表';

-- -------------------------------------------------------
-- 17. 索引变更出箱事件表 —— Outbox 模式，保证 MySQL / 向量库 / 全文索引最终一致
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_index_outbox_event` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `event_code` varchar(128) NOT NULL COMMENT '事件编码，全局唯一',
  `event_type` varchar(32) NOT NULL COMMENT '事件类型：item_created/item_updated/item_deleted/chunk_rebuilt/reindex_requested',
  `aggregate_type` varchar(32) NOT NULL DEFAULT 'item' COMMENT '聚合类型：item/chunk/kb',
  `aggregate_id` bigint NOT NULL COMMENT '主对象ID（item_id 或 kb_id）',
  `version_no` varchar(32) DEFAULT NULL COMMENT '版本号',
  `payload` json DEFAULT NULL COMMENT '事件负载',
  `dispatch_status` varchar(32) NOT NULL DEFAULT 'pending' COMMENT '分发状态：pending/dispatched/completed/failed',
  `retry_count` int NOT NULL DEFAULT 0 COMMENT '重试次数',
  `max_retry_count` int NOT NULL DEFAULT 5 COMMENT '最大重试次数',
  `next_retry_time` datetime DEFAULT NULL COMMENT '下次重试时间',
  `error_message` text DEFAULT NULL COMMENT '最近一次失败原因',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_index_outbox_event_code` (`event_code`),
  KEY `idx_kb_index_outbox_event_dispatch_status` (`dispatch_status`),
  KEY `idx_kb_index_outbox_event_event_type` (`event_type`),
  KEY `idx_kb_index_outbox_event_aggregate_id` (`aggregate_id`),
  KEY `idx_kb_index_outbox_event_next_retry_time` (`next_retry_time`),
  KEY `idx_kb_index_outbox_event_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='索引变更出箱事件表';

-- -------------------------------------------------------
-- 18. 索引副本补偿表 —— 双写失败时的补偿记录，供一致性巡检消费
--     重试字段在 V1.6.0 中为历史库补齐，此处直接包含当前态
-- -------------------------------------------------------
CREATE TABLE IF NOT EXISTS `kb_replica_compensation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `item_id` bigint DEFAULT NULL COMMENT '关联知识对象ID',
  `kb_id` bigint DEFAULT NULL COMMENT '关联知识库ID',
  `chunk_ids` json DEFAULT NULL COMMENT '需要补偿的 chunk_id 列表',
  `replica_type` varchar(32) NOT NULL DEFAULT 'qdrant' COMMENT '副本类型：qdrant/opensearch/neo4j/mysql',
  `reason` varchar(512) DEFAULT NULL COMMENT '补偿原因',
  `task_code` varchar(128) DEFAULT NULL COMMENT '关联任务编码',
  `status` varchar(32) NOT NULL DEFAULT 'pending' COMMENT '补偿状态：pending/resolved/failed',
  `resolve_strategy` varchar(32) DEFAULT NULL COMMENT '解决策略：reindex/reembed/manual',
  `retry_count` int NOT NULL DEFAULT 0 COMMENT '当前重试次数',
  `max_retry_count` int NOT NULL DEFAULT 3 COMMENT '最大重试次数',
  `next_retry_time` datetime DEFAULT NULL COMMENT '下次重试时间',
  `resolved_at` datetime DEFAULT NULL COMMENT '解决时间',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_kb_replica_compensation_status` (`status`),
  KEY `idx_kb_replica_compensation_item_id` (`item_id`),
  KEY `idx_kb_replica_compensation_task_code` (`task_code`),
  KEY `idx_kb_replica_compensation_created_at` (`created_at`),
  KEY `idx_kb_replica_compensation_next_retry` (`next_retry_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='索引副本补偿记录表';

-- =====================================================
-- 说明：不建外键约束。
--   应用层已保证引用一致性，外键会与分库分表、批量导入、
--   以及 Outbox 补偿链路的写入顺序产生额外耦合。
-- =====================================================

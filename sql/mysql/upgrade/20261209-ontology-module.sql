-- ============================================================
-- 本体（Ontology）模块 P0 —— 建表 + 菜单
-- 数据库：MySQL 8 / ruoyi-vue-pro-jdk17
-- 说明：P0 实现前 9 张表（ontology/object_type/property/link_type/object/link/enum/enum_value/term），
--       后 5 张（rule/mapping/version/extract_task/qa_log）为 P1、P2 预留，先建空表不接代码。
-- ============================================================

-- ---------------- 1. 本体 ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `name` varchar(100) NOT NULL COMMENT '本体名称',
  `code` varchar(64) NOT NULL COMMENT '本体编码',
  `domain` varchar(64) DEFAULT NULL COMMENT '业务域',
  `description` varchar(500) DEFAULT NULL COMMENT '描述',
  `icon` varchar(64) DEFAULT 'ep:connection' COMMENT '图标',
  `color` varchar(32) DEFAULT '#409eff' COMMENT '主题色',
  `owner_user_id` bigint DEFAULT NULL COMMENT '负责人',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态：0 启用；1 停用',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_tenant` (`tenant_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体表';

-- ---------------- 2. 术语（同义词，P1） ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_term` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `term` varchar(100) NOT NULL COMMENT '术语',
  `canonical` varchar(100) NOT NULL COMMENT '标准名',
  `object_type_id` bigint DEFAULT NULL COMMENT '关联对象类型',
  `property_id` bigint DEFAULT NULL COMMENT '关联属性',
  `description` varchar(255) DEFAULT NULL COMMENT '说明',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-术语表';

-- ---------------- 3. 枚举 ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_enum` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `name` varchar(100) NOT NULL COMMENT '枚举名称',
  `code` varchar(64) NOT NULL COMMENT '枚举编码',
  `description` varchar(255) DEFAULT NULL COMMENT '说明',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-枚举表';

-- ---------------- 4. 枚举值 ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_enum_value` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `enum_id` bigint NOT NULL COMMENT '枚举编号',
  `value` varchar(100) NOT NULL COMMENT '值',
  `label` varchar(100) NOT NULL COMMENT '显示名',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_enum` (`tenant_id`,`enum_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-枚举值表';

-- ---------------- 5. 对象类型 ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_object_type` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `name` varchar(100) NOT NULL COMMENT '对象类型名称',
  `code` varchar(64) NOT NULL COMMENT '对象类型编码',
  `description` varchar(500) DEFAULT NULL COMMENT '描述',
  `icon` varchar(64) DEFAULT 'ep:box' COMMENT '图标',
  `color` varchar(32) DEFAULT '#409eff' COMMENT '颜色',
  `primary_property_code` varchar(64) DEFAULT NULL COMMENT '标题属性编码（用于展示实例名称）',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态：0 启用；1 停用',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-对象类型表';

-- ---------------- 6. 属性 ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_property` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `object_type_id` bigint NOT NULL COMMENT '对象类型编号',
  `name` varchar(100) NOT NULL COMMENT '属性名称',
  `code` varchar(64) NOT NULL COMMENT '属性编码',
  `data_type` varchar(32) NOT NULL COMMENT '数据类型：TEXT/NUMBER/DATE/DATETIME/BOOL/ENUM/REF',
  `required` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否必填',
  `unique_flag` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否唯一',
  `enum_id` bigint DEFAULT NULL COMMENT '枚举编号（data_type=ENUM）',
  `ref_object_type_id` bigint DEFAULT NULL COMMENT '引用对象类型编号（data_type=REF）',
  `default_value` varchar(255) DEFAULT NULL COMMENT '默认值',
  `description` varchar(500) DEFAULT NULL COMMENT '说明',
  `searchable` bit(1) NOT NULL DEFAULT b'1' COMMENT '是否参与检索',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态：0 启用；1 停用',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_type` (`tenant_id`,`object_type_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-属性表';

-- ---------------- 7. 关系类型 ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_link_type` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `name` varchar(100) NOT NULL COMMENT '关系名称',
  `code` varchar(64) NOT NULL COMMENT '关系编码',
  `source_object_type_id` bigint NOT NULL COMMENT '源对象类型',
  `target_object_type_id` bigint NOT NULL COMMENT '目标对象类型',
  `cardinality` varchar(8) NOT NULL DEFAULT '1:N' COMMENT '基数：1:1/1:N/N:1/N:N',
  `description` varchar(500) DEFAULT NULL COMMENT '描述',
  `sort` int NOT NULL DEFAULT '0' COMMENT '排序',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态：0 启用；1 停用',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-关系类型表';

-- ---------------- 8. 实例 ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_object` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `object_type_id` bigint NOT NULL COMMENT '对象类型编号',
  `name` varchar(255) DEFAULT NULL COMMENT '实例名称（取标题属性）',
  `code` varchar(128) DEFAULT NULL COMMENT '业务主键',
  `properties` longtext COMMENT '属性值 JSON',
  `source` varchar(16) NOT NULL DEFAULT 'MANUAL' COMMENT '来源：MANUAL/IMPORT/API',
  `sync_time` datetime DEFAULT NULL COMMENT '最近同步时间',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态：0 正常；1 停用',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_type` (`tenant_id`,`object_type_id`,`deleted`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-实例表';

-- ---------------- 9. 实例关系 ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_link` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `link_type_id` bigint NOT NULL COMMENT '关系类型编号',
  `source_object_id` bigint NOT NULL COMMENT '源实例编号',
  `target_object_id` bigint NOT NULL COMMENT '目标实例编号',
  `properties` text COMMENT '关系属性 JSON',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_src` (`tenant_id`,`source_object_id`,`deleted`),
  KEY `idx_tgt` (`tenant_id`,`target_object_id`,`deleted`),
  KEY `idx_link_type` (`tenant_id`,`link_type_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-实例关系表';

-- ---------------- 10. 规则（P2 预留） ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `name` varchar(100) NOT NULL COMMENT '规则名称',
  `rule_type` varchar(32) NOT NULL DEFAULT 'CONSTRAINT' COMMENT '规则类型',
  `object_type_id` bigint DEFAULT NULL COMMENT '对象类型',
  `expression` text COMMENT '规则表达式',
  `level` varchar(16) NOT NULL DEFAULT 'WARN' COMMENT '级别：ERROR/WARN',
  `enabled` bit(1) NOT NULL DEFAULT b'1' COMMENT '是否启用',
  `description` varchar(500) DEFAULT NULL COMMENT '说明',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-规则表';

-- ---------------- 11. 数据映射（P1 预留） ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_mapping` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `object_type_id` bigint NOT NULL COMMENT '对象类型',
  `name` varchar(100) NOT NULL COMMENT '映射名称',
  `source_type` varchar(16) NOT NULL DEFAULT 'TABLE' COMMENT '来源类型：TABLE/API/FILE',
  `source_config` text COMMENT '来源配置 JSON',
  `field_mapping` text COMMENT '字段映射 JSON',
  `sync_mode` varchar(16) NOT NULL DEFAULT 'FULL' COMMENT '同步方式',
  `last_sync_time` datetime DEFAULT NULL COMMENT '上次同步时间',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-数据映射表';

-- ---------------- 12. 版本快照（P1 预留） ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_version` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `version` varchar(32) NOT NULL COMMENT '版本号',
  `snapshot` longtext COMMENT '全量快照 JSON',
  `change_log` varchar(500) DEFAULT NULL COMMENT '变更说明',
  `publisher` varchar(64) DEFAULT NULL COMMENT '发布人',
  `publish_time` datetime DEFAULT NULL COMMENT '发布时间',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-版本表';

-- ---------------- 13. 抽取任务（P1 预留） ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_extract_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `knowledge_id` bigint DEFAULT NULL COMMENT '知识库编号',
  `document_id` bigint DEFAULT NULL COMMENT '文档编号',
  `model_id` bigint DEFAULT NULL COMMENT '抽取模型',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '状态：0 待处理；1 处理中；2 完成；3 失败',
  `candidate_count` int NOT NULL DEFAULT '0' COMMENT '候选数',
  `result` longtext COMMENT '抽取结果 JSON',
  `error_msg` varchar(500) DEFAULT NULL COMMENT '错误信息',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-抽取任务表';

-- ---------------- 14. 问答日志（P1 预留） ----------------
CREATE TABLE IF NOT EXISTS `ai1_ontology_qa_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `ontology_id` bigint NOT NULL COMMENT '本体编号',
  `user_id` bigint DEFAULT NULL COMMENT '用户编号',
  `question` varchar(1000) NOT NULL COMMENT '问题',
  `answer` longtext COMMENT '回答',
  `dsl` text COMMENT '查询 DSL',
  `trace` longtext COMMENT '执行轨迹 JSON',
  `latency_ms` int DEFAULT NULL COMMENT '耗时毫秒',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
  PRIMARY KEY (`id`),
  KEY `idx_ontology` (`tenant_id`,`ontology_id`,`deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI 本体-问答日志表';

-- ============================================================
-- 菜单：AI Agent 平台（SpringAI）→ 本体管理
-- ============================================================
INSERT INTO `system_menu` (`id`,`name`,`permission`,`type`,`sort`,`parent_id`,`path`,`icon`,`component`,`component_name`,`status`,`visible`,`keep_alive`,`always_show`,`creator`,`create_time`,`updater`,`update_time`,`deleted`)
VALUES (30010,'本体管理','',1,20,791,'ontology','ep:share','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0');

INSERT INTO `system_menu` (`id`,`name`,`permission`,`type`,`sort`,`parent_id`,`path`,`icon`,`component`,`component_name`,`status`,`visible`,`keep_alive`,`always_show`,`creator`,`create_time`,`updater`,`update_time`,`deleted`)
VALUES
(30011,'本体总览','ai1:ontology:query',2,1,30010,'list','ep:files','ai1/ontology/index','OntologyList',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30012,'本体建模','ai1:ontology:query',2,2,30010,'editor','ep:edit-pen','ai1/ontology/editor/index','OntologyEditor',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30013,'实例数据','ai1:ontology:data:query',2,3,30010,'instance','ep:coin','ai1/ontology/instance/index','OntologyInstance',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30014,'图谱探索','ai1:ontology:data:query',2,4,30010,'graph','ep:share','ai1/ontology/graph/index','OntologyGraph',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0');

INSERT INTO `system_menu` (`id`,`name`,`permission`,`type`,`sort`,`parent_id`,`path`,`icon`,`component`,`component_name`,`status`,`visible`,`keep_alive`,`always_show`,`creator`,`create_time`,`updater`,`update_time`,`deleted`)
VALUES
(30015,'本体新增','ai1:ontology:create',3,1,30011,'','','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30016,'本体修改','ai1:ontology:update',3,2,30011,'','','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30017,'本体删除','ai1:ontology:delete',3,3,30011,'','','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30018,'实例查询','ai1:ontology:data:query',3,1,30013,'','','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30019,'实例新增','ai1:ontology:data:create',3,2,30013,'','','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30020,'实例修改','ai1:ontology:data:update',3,3,30013,'','','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30021,'实例删除','ai1:ontology:data:delete',3,4,30013,'','','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0'),
(30022,'实例导入','ai1:ontology:data:import',3,5,30013,'','','','',0,b'1',b'1',b'1','1',NOW(),'1',NOW(),b'0');

-- 分配菜单给租户 1 的超级管理员角色（role_id=1）
INSERT INTO `system_role_menu` (`role_id`,`menu_id`,`creator`,`create_time`,`updater`,`update_time`,`deleted`,`tenant_id`)
SELECT 1, t.id, '1', NOW(), '1', NOW(), b'0', 1
FROM `system_menu` t
WHERE t.id BETWEEN 30010 AND 30022
  AND NOT EXISTS (SELECT 1 FROM `system_role_menu` rm WHERE rm.role_id = 1 AND rm.menu_id = t.id);

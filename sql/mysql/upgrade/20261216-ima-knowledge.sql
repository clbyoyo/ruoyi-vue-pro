-- ============================================================
-- AI 知识库：支持 IMA（ima.qq.com）知识库授权对接与引用
--
-- 背景：知识库配置需要支持接入腾讯 ima 知识库（OpenAPI，鉴权头 ima-openapi-clientid / ima-openapi-apikey）。
--      1. ai1_ima_auth     每个用户一条授权记录（Client ID + AES 加密后的 API Key）
--      2. ai1_knowledge    新增 source_type / external_id 区分本地知识库与 IMA 知识库；IMA 知识库无本地向量模型，embedding_model_id 允许为空
--      3. ai1_ima_citation IMA 检索命中条目的本地引用快照（对外用 CITATION_ID_OFFSET + id 作为分段编号，与会话消息 chunk_ids 兼容）
--
-- 执行：mysql -uroot -p ruoyi-vue-pro-jdk17 < 20261216-ima-knowledge.sql
-- 幂等：建表使用 IF NOT EXISTS；ADD COLUMN 重复执行返回 1060 可忽略；MODIFY 可重复执行。
-- ============================================================

ALTER TABLE `ai1_knowledge`
    ADD COLUMN `source_type` varchar(16) NOT NULL DEFAULT 'LOCAL' COMMENT '来源类型：LOCAL 本地知识库 / IMA ima 知识库' AFTER `description`,
    ADD COLUMN `external_id` varchar(128) NULL COMMENT '外部知识库编号（IMA 知识库时为 ima 的 knowledge_base_id）' AFTER `source_type`,
    MODIFY COLUMN `embedding_model_id` bigint NULL COMMENT '向量模型编号（IMA 知识库为空）',
    ADD KEY `idx_source_type` (`source_type`);

CREATE TABLE IF NOT EXISTS `ai1_ima_auth` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `user_id` bigint NOT NULL COMMENT '所属用户编号',
    `client_id` varchar(128) NOT NULL COMMENT 'ima OpenAPI Client ID',
    `api_key` varchar(1024) NOT NULL COMMENT 'ima OpenAPI API Key（AES 加密存储）',
    `last_check_time` datetime DEFAULT NULL COMMENT '最近一次验证成功时间',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI IMA 知识库授权表';

CREATE TABLE IF NOT EXISTS `ai1_ima_citation` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '引用快照编号（对外分段编号 = 1_000_000_000_000 + id）',
    `knowledge_id` bigint NOT NULL COMMENT '知识库编号（ai1_knowledge.id）',
    `external_media_id` varchar(128) NOT NULL COMMENT 'ima 侧条目标识 media_id',
    `title` varchar(500) DEFAULT NULL COMMENT '条目标题',
    `url` varchar(1000) DEFAULT NULL COMMENT '条目访问地址（可能为空）',
    `content` longtext COMMENT '命中片段内容',
    `score` double DEFAULT NULL COMMENT '命中得分（按 ima 返回顺序递减，仅用于排序展示）',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id` bigint NOT NULL DEFAULT '0' COMMENT '租户编号',
    PRIMARY KEY (`id`),
    KEY `idx_knowledge_id` (`knowledge_id`),
    KEY `idx_knowledge_media` (`knowledge_id`, `external_media_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI IMA 知识库引用快照表';

-- ============================================================
-- 字典：知识库来源（新增）、检索模式补充 IMA
-- 幂等：按 type/value 判重后插入
-- ============================================================

INSERT INTO `system_dict_type` (`name`, `type`, `status`, `remark`, `creator`, `updater`)
SELECT 'AI 知识库来源', 'ai1_knowledge_source_type', 0, '知识库配置来源：本地 / IMA', '1', '1'
WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` WHERE `type` = 'ai1_knowledge_source_type');

INSERT INTO `system_dict_data` (`sort`, `label`, `value`, `dict_type`, `status`, `color_type`, `creator`, `updater`)
SELECT 1, '本地', 'LOCAL', 'ai1_knowledge_source_type', 0, 'primary', '1', '1'
WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` WHERE `dict_type` = 'ai1_knowledge_source_type' AND `value` = 'LOCAL');

INSERT INTO `system_dict_data` (`sort`, `label`, `value`, `dict_type`, `status`, `color_type`, `creator`, `updater`)
SELECT 2, 'IMA 知识库', 'IMA', 'ai1_knowledge_source_type', 0, 'success', '1', '1'
WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` WHERE `dict_type` = 'ai1_knowledge_source_type' AND `value` = 'IMA');

INSERT INTO `system_dict_data` (`sort`, `label`, `value`, `dict_type`, `status`, `color_type`, `creator`, `updater`)
SELECT 4, 'IMA 云端', 'IMA', 'ai1_knowledge_retrieval_mode', 0, 'warning', '1', '1'
WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` WHERE `dict_type` = 'ai1_knowledge_retrieval_mode' AND `value` = 'IMA');

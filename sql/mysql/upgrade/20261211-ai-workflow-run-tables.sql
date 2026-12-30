-- ============================================================
-- 补建 AI 工作流运行相关表
--
-- 背景：AiWorkflowRunDO / AiWorkflowNodeRunDO 已在代码中存在，
--       但仓库内任何 SQL 脚本都没有对应建表语句，导致
--       AiWorkflowRunExecutor 启动时清理/恢复运行记录报
--       Table 'ai1_workflow_run' doesn't exist。
-- 依据：两个 DO 字段 + TenantBaseDO（creator/create_time/updater/update_time/deleted/tenant_id）
-- ============================================================

CREATE TABLE IF NOT EXISTS `ai1_workflow_run` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `workflow_id` bigint NOT NULL COMMENT '工作流编号',
    `graph` longtext DEFAULT NULL COMMENT '图 JSON，冗余保存本次运行使用的图',
    `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态，见 AiWorkflowRunStatusEnum',
    `user_id` bigint NOT NULL COMMENT '触发用户编号',
    `inputs` text DEFAULT NULL COMMENT '调用参数（JSON）',
    `outputs` text DEFAULT NULL COMMENT '结束节点输出（JSON），仅成功时有值',
    `error_message` varchar(2048) DEFAULT NULL COMMENT '失败原因',
    `start_time` datetime DEFAULT NULL COMMENT '开始时间',
    `end_time` datetime DEFAULT NULL COMMENT '结束时间',
    `duration` bigint DEFAULT NULL COMMENT '耗时，单位：毫秒',
    `checkpoint` longtext DEFAULT NULL COMMENT '检查点 JSON，等待人工确认时写入',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    KEY `idx_run_workflow_id` (`workflow_id`) USING BTREE,
    KEY `idx_run_status_update_time` (`status`, `update_time`) USING BTREE,
    KEY `idx_run_user_id` (`user_id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'AI 工作流运行表';

CREATE TABLE IF NOT EXISTS `ai1_workflow_node_run` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `run_id` bigint NOT NULL COMMENT '运行编号',
    `node_key` varchar(64) NOT NULL COMMENT '节点编号，对应 graph.nodes[].id',
    `iteration_index` int NOT NULL DEFAULT -1 COMMENT '循环轮次，从 0 开始；循环外为 -1',
    `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态，见 AiWorkflowNodeRunStatusEnum',
    `inputs` text DEFAULT NULL COMMENT '解析引用后的输入（JSON）',
    `outputs` text DEFAULT NULL COMMENT '输出（JSON）',
    `error_message` varchar(2048) DEFAULT NULL COMMENT '失败 / 取消原因',
    `retry_count` int NOT NULL DEFAULT 0 COMMENT '已重试次数',
    `start_time` datetime DEFAULT NULL COMMENT '开始时间',
    `end_time` datetime DEFAULT NULL COMMENT '结束时间',
    `duration` bigint DEFAULT NULL COMMENT '耗时，单位：毫秒',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    KEY `idx_node_run_run_id` (`run_id`) USING BTREE,
    KEY `idx_node_run_node_key` (`run_id`, `node_key`, `iteration_index`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'AI 工作流节点运行表';

-- ============================================================
-- 启用 BPM 工作流模块：bpm_ 业务表
-- 说明：Flowable 的 act_* 表由 flowable.database-schema-update=true 自动创建，无需手动导入
-- 来源：yudao-module-bpm/src/test/resources/sql/create_tables.sql（H2 → MySQL 转换）
-- ============================================================

CREATE TABLE IF NOT EXISTS `bpm_user_group` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name` varchar(63) NOT NULL COMMENT '组名',
    `description` varchar(255) NOT NULL COMMENT '描述',
    `status` tinyint NOT NULL COMMENT '状态',
    `user_ids` varchar(255) NOT NULL COMMENT '用户编号数组',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`)
) COMMENT '用户组';

CREATE TABLE IF NOT EXISTS `bpm_category` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name` varchar(63) NOT NULL COMMENT '分类名',
    `code` varchar(63) NOT NULL COMMENT '分类标志',
    `description` varchar(255) NOT NULL COMMENT '描述',
    `status` tinyint NOT NULL COMMENT '状态',
    `sort` int NOT NULL COMMENT '排序',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`)
) COMMENT '分类';

CREATE TABLE IF NOT EXISTS `bpm_form` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name` varchar(63) NOT NULL COMMENT '表单名',
    `status` tinyint NOT NULL COMMENT '开启状态',
    `fields` varchar(255) NOT NULL COMMENT '表单的字段信息',
    `conf` varchar(255) NOT NULL COMMENT '表单的配置信息',
    `remark` varchar(255) DEFAULT NULL COMMENT '表单备注',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`)
) COMMENT '动态表单';

CREATE TABLE IF NOT EXISTS `bpm_process_expression` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name` varchar(63) NOT NULL COMMENT '表达式名字',
    `status` tinyint NOT NULL COMMENT '状态',
    `expression` varchar(255) NOT NULL COMMENT '表达式内容',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`)
) COMMENT '流程表达式';

CREATE TABLE IF NOT EXISTS `bpm_process_listener` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `name` varchar(63) NOT NULL COMMENT '监听器名字',
    `status` tinyint NOT NULL COMMENT '状态',
    `type` varchar(30) NOT NULL COMMENT '监听器类型',
    `event` varchar(30) NOT NULL COMMENT '监听事件',
    `value_type` varchar(30) NOT NULL COMMENT '值类型',
    `value` varchar(255) NOT NULL COMMENT '监听器值',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`)
) COMMENT '流程监听器';

CREATE TABLE IF NOT EXISTS `bpm_oa_leave` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
    `user_id` bigint NOT NULL COMMENT '请假的用户编号',
    `type` tinyint NOT NULL COMMENT '请假类型',
    `reason` varchar(255) NOT NULL COMMENT '请假原因',
    `start_time` datetime NOT NULL COMMENT '开始时间',
    `end_time` datetime NOT NULL COMMENT '结束时间',
    `day` bigint NOT NULL COMMENT '请假天数',
    `status` tinyint NOT NULL COMMENT '审批结果',
    `process_instance_id` varchar(64) DEFAULT '' COMMENT '流程实例的编号',
    `creator` varchar(64) DEFAULT '' COMMENT '创建者',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater` varchar(64) DEFAULT '' COMMENT '更新者',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`)
) COMMENT 'OA 请假申请';

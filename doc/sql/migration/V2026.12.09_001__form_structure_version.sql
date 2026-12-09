-- =============================================================================
-- 迁移脚本：表单建模结构版本与变更日志
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.09_001
-- 目标库    : blade
-- 影响表    : form_structure_version（新建）、form_structure_version_log（新建）
-- 变更类型  : CREATE TABLE IF NOT EXISTS（幂等，可重复执行）
-- 是否丢数据: 否
-- 回滚脚本  : DROP TABLE IF EXISTS `form_structure_version_log`;
--             DROP TABLE IF EXISTS `form_structure_version`;
--
-- 说明
--   1. 每次表单结构发生实际变化（字段、布局、选项、扩展、明细表组、外键索引、
--      表单基本属性）时自动写入一条版本快照，版本号按 form_id 递增。
--   2. 回滚会基于目标版本快照重建结构，并追加一条新版本（change_type=ROLLBACK）。
--   3. 版本日志记录所有版本创建、回滚、查看与对比事件，供界面追溯。
--   4. 项目未启用 Flyway，本脚本必须手工执行。
-- =============================================================================

USE `blade`;

CREATE TABLE IF NOT EXISTS `form_structure_version` (
  `id` bigint unsigned NOT NULL COMMENT '主键（雪花ID）',
  `form_id` bigint NOT NULL COMMENT '表单ID（workflow_bill.id）',
  `version_no` int NOT NULL COMMENT '版本号（按表单递增）',
  `version_label` varchar(64) DEFAULT NULL COMMENT '版本标签',
  `change_type` varchar(32) NOT NULL COMMENT '变更类型：CREATE/UPDATE/ROLLBACK/MANUAL',
  `change_summary` varchar(500) DEFAULT NULL COMMENT '变更内容摘要',
  `structure_json` longtext NOT NULL COMMENT '完整结构快照JSON',
  `operator_id` bigint DEFAULT NULL COMMENT '操作人ID',
  `operator_name` varchar(64) DEFAULT NULL COMMENT '操作人账号',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000' COMMENT '租户ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '版本创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `status` int NOT NULL DEFAULT '1' COMMENT '状态：1正常 0禁用',
  `is_deleted` int NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_form_version` (`form_id`, `version_no`),
  KEY `idx_form_time` (`form_id`, `create_time`),
  KEY `idx_form_type` (`form_id`, `change_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='表单结构版本快照';

CREATE TABLE IF NOT EXISTS `form_structure_version_log` (
  `id` bigint unsigned NOT NULL COMMENT '主键（雪花ID）',
  `form_id` bigint NOT NULL COMMENT '表单ID（workflow_bill.id）',
  `version_id` bigint DEFAULT NULL COMMENT '关联版本ID',
  `version_no` int DEFAULT NULL COMMENT '关联版本号',
  `action` varchar(32) NOT NULL COMMENT '动作：VERSION_CREATE/ROLLBACK/VIEW/DIFF',
  `change_summary` varchar(500) DEFAULT NULL COMMENT '变更/操作摘要',
  `detail_json` text COMMENT '扩展信息（如对比版本、回滚来源）',
  `operator_id` bigint DEFAULT NULL COMMENT '操作人ID',
  `operator_name` varchar(64) DEFAULT NULL COMMENT '操作人账号',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000' COMMENT '租户ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
  PRIMARY KEY (`id`),
  KEY `idx_form_time` (`form_id`, `create_time`),
  KEY `idx_form_action` (`form_id`, `action`),
  KEY `idx_version` (`version_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='表单结构版本变更日志';

-- =============================================================================
-- 迁移脚本：超时历史重算 before-image 快照
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.08_003
-- 目标库    : blade
-- 影响表    : wf_timeout_recalc_snapshot（新建）
-- 变更类型  : CREATE TABLE IF NOT EXISTS（幂等，可重复执行）
-- 是否丢数据: 否
-- 回滚脚本  : DROP TABLE IF EXISTS `wf_timeout_recalc_snapshot`;
--
-- 说明
--   dev 不跑自动迁移，本脚本必须手工执行后，超时历史重算的「写入 + 回滚」才可用。
--   dry-run 预览不依赖本表；只有把 blade.workflow.compat.timeout-recalc-dry-run 设为 false
--   实际写入时，才先把每条任务的两表旧 DUE_DATE_/TIMEOUT_HANDLED_ 快照落此表。
--   回滚时按 batch_id 批量还原 ACT_RU_TASK 与 ACT_HI_TASKINST 的 DUE_DATE_。
-- =============================================================================

USE `blade`;

CREATE TABLE IF NOT EXISTS `wf_timeout_recalc_snapshot` (
  `id` bigint unsigned NOT NULL COMMENT '主键（雪花ID）',
  `batch_id` varchar(64) NOT NULL COMMENT '重算批次ID（同一次重算共享）',
  `def_id` bigint unsigned NOT NULL COMMENT '流程定义ID',
  `proc_def_id` varchar(128) DEFAULT NULL COMMENT '实例所钉流程定义ID（区分多版本）',
  `inst_id` bigint unsigned NOT NULL COMMENT '流程实例ID',
  `node_key` varchar(64) DEFAULT NULL COMMENT '节点Key',
  `engine_task_id` varchar(64) NOT NULL COMMENT '引擎任务ID（ACT_RU_TASK.ID_）',
  `old_due_date` datetime DEFAULT NULL COMMENT '重算前 DUE_DATE_（回滚依据）',
  `new_due_date` datetime DEFAULT NULL COMMENT '重算后 DUE_DATE_',
  `old_handled` int DEFAULT NULL COMMENT '重算前 TIMEOUT_HANDLED_',
  `restored` int NOT NULL DEFAULT '0' COMMENT '是否已回滚:0否 1是',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000' COMMENT '租户ID',
  `create_user` bigint DEFAULT NULL COMMENT '操作人ID',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '快照时间',
  PRIMARY KEY (`id`),
  KEY `idx_batch` (`batch_id`),
  KEY `idx_task` (`engine_task_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='超时历史重算 before-image 快照';

-- =============================================================================
-- 迁移脚本：自定义接口动作「源码审核 + 审计留痕」
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.03_001
-- 目标库    : blade
-- 影响表    : wf_custom_action（新增审核字段）、wf_custom_action_audit（新建）
-- 变更类型  : CREATE TABLE IF NOT EXISTS + ALTER TABLE（幂等，按 information_schema 判断列）
-- 是否丢数据: 否；存量记录 source_status 回填 APPROVED（保持现有行为）
-- 回滚脚本  : 见文件末尾
--
-- 说明
--   dev 不跑自动迁移，本脚本必须手工执行后，在线源码审核/审计功能才可用。
-- =============================================================================

USE `blade`;

SET @db = DATABASE();

CREATE TABLE IF NOT EXISTS `wf_custom_action_audit` (
  `id` bigint unsigned NOT NULL COMMENT '主键',
  `action_id` bigint unsigned NOT NULL COMMENT '动作ID',
  `action_key` varchar(100) NOT NULL COMMENT '接口动作标识',
  `action_name` varchar(200) DEFAULT NULL COMMENT '接口动作名称',
  `class_name` varchar(300) DEFAULT NULL COMMENT '类全名',
  `source_version` bigint DEFAULT NULL COMMENT '源码版本',
  `source_hash` varchar(64) DEFAULT NULL COMMENT '源码SHA-256哈希',
  `change_type` varchar(32) NOT NULL COMMENT '变更类型',
  `operator_id` bigint DEFAULT NULL COMMENT '操作人ID',
  `operator_name` varchar(64) DEFAULT NULL COMMENT '操作人账号',
  `detail` varchar(500) DEFAULT NULL COMMENT '说明',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000' COMMENT '租户ID',
  `create_user` bigint DEFAULT NULL COMMENT '创建人',
  `create_dept` bigint DEFAULT NULL COMMENT '创建部门',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_user` bigint DEFAULT NULL COMMENT '修改人',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  `status` int NOT NULL DEFAULT '1' COMMENT '状态:1正常 0禁用',
  `is_deleted` int NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  KEY `idx_action_id` (`action_id`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='自定义接口动作审计日志';

SET @sql = (SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action' AND COLUMN_NAME='source_status'),
    'SELECT 1',
    'ALTER TABLE `wf_custom_action` ADD COLUMN `source_status` varchar(20) NOT NULL DEFAULT ''APPROVED'' COMMENT ''源码审核状态：APPROVED/PENDING/REJECTED'' AFTER `source_version`'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action' AND COLUMN_NAME='pending_source_code'),
    'SELECT 1',
    'ALTER TABLE `wf_custom_action` ADD COLUMN `pending_source_code` LONGTEXT NULL COMMENT ''待审核的Java源码'' AFTER `source_status`'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action' AND COLUMN_NAME='pending_source_version'),
    'SELECT 1',
    'ALTER TABLE `wf_custom_action` ADD COLUMN `pending_source_version` bigint NOT NULL DEFAULT 0 COMMENT ''待审核源码版本'' AFTER `pending_source_code`'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

UPDATE `wf_custom_action` SET `source_status` = 'APPROVED' WHERE `source_status` IS NULL OR `source_status` = '';

SELECT COLUMN_NAME, DATA_TYPE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action'
  AND COLUMN_NAME IN ('source_status','pending_source_code','pending_source_version')
ORDER BY ORDINAL_POSITION;

-- 回滚脚本（人工执行）：
-- DROP TABLE IF EXISTS `wf_custom_action_audit`;
-- ALTER TABLE `wf_custom_action` DROP COLUMN `pending_source_version`;
-- ALTER TABLE `wf_custom_action` DROP COLUMN `pending_source_code`;
-- ALTER TABLE `wf_custom_action` DROP COLUMN `source_status`;

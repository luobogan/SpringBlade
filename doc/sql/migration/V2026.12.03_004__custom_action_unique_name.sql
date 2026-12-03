-- =============================================================================
-- 迁移脚本：自定义接口动作「名称 / 类全名」唯一索引
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.03_004
-- 目标库    : blade
-- 影响表    : wf_custom_action
-- 变更类型  : ALTER TABLE（幂等，按 information_schema 判断索引是否存在）
-- 是否丢数据: 否；存在重复行时 ADD UNIQUE 会失败，须先人工清理重复
-- 回滚脚本  : 见文件末尾
--
-- 说明
--   标识 action_key 已有 uk_action_key；本次补上 action_name / class_name，
--   与 WfCustomActionServiceImpl 的三项查重保持一致，防止并发绕过。
-- =============================================================================

USE `blade`;

SET @db = DATABASE();

SET @sql = (SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.STATISTICS
           WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action' AND INDEX_NAME='uk_action_name'),
    'SELECT 1',
    'ALTER TABLE `wf_custom_action` ADD UNIQUE KEY `uk_action_name` (`action_name`)'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.STATISTICS
           WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action' AND INDEX_NAME='uk_class_name'),
    'SELECT 1',
    'ALTER TABLE `wf_custom_action` ADD UNIQUE KEY `uk_class_name` (`class_name`)'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SHOW INDEX FROM `wf_custom_action`;

-- 回滚脚本（人工执行）：
-- ALTER TABLE `wf_custom_action` DROP INDEX `uk_class_name`;
-- ALTER TABLE `wf_custom_action` DROP INDEX `uk_action_name`;

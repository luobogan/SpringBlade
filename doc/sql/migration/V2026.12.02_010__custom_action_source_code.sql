-- =============================================================================
-- 迁移脚本：自定义接口动作在线源码字段（开发版热加载）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.02_010
-- 目标库    : blade
-- 影响表    : wf_custom_action（新增 source_code / source_version）
-- 变更类型  : ALTER TABLE（幂等，按 information_schema 判断列是否存在）
-- 是否丢数据: 否
-- 回滚脚本  : 见文件末尾
--
-- 说明
--   source_code 为空时，执行器仍使用工程 classpath 中的 Java 类；
--   source_code 非空时，保存动作时后端即时编译并热加载，source_version 自增。
-- =============================================================================

USE `blade`;

SET @db = DATABASE();

SET @sql = (SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action' AND COLUMN_NAME='source_code'),
    'SELECT 1',
    'ALTER TABLE `wf_custom_action` ADD COLUMN `source_code` LONGTEXT NULL COMMENT ''在线编辑Java源码（开发版热加载）'' AFTER `params_json`'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action' AND COLUMN_NAME='source_version'),
    'SELECT 1',
    'ALTER TABLE `wf_custom_action` ADD COLUMN `source_version` BIGINT NOT NULL DEFAULT 0 COMMENT ''在线源码版本'' AFTER `source_code`'
));
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT COLUMN_NAME, DATA_TYPE, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA=@db AND TABLE_NAME='wf_custom_action'
  AND COLUMN_NAME IN ('source_code','source_version')
ORDER BY ORDINAL_POSITION;

-- 回滚脚本（人工执行）：
-- ALTER TABLE `wf_custom_action` DROP COLUMN `source_version`;
-- ALTER TABLE `wf_custom_action` DROP COLUMN `source_code`;

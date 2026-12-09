-- =============================================================================
-- 迁移脚本：版本记录增加「本次变化字段」结构化结果
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.09_002
-- 目标库    : blade
-- 影响表    : form_structure_version（新增 changed_fields_json 列）
-- 变更类型  : ALTER TABLE ADD COLUMN（幂等，可重复执行）
-- 是否丢数据: 否
-- 回滚脚本  : ALTER TABLE `form_structure_version` DROP COLUMN `changed_fields_json`;
--
-- 说明
--   1. changed_fields_json 保存本次版本相对上一版本发生变化的字段列表：
--      [{fieldName, fieldLabel, changeType, changes:[{property, oldValue, newValue}]}]
--   2. 检测规则：只比较字段业务属性，忽略 id / create_time / update_time /
--      create_user / update_user / create_dept / is_deleted 等非业务字段。
--   3. 未发生变化的字段不进入该列表。
-- =============================================================================

USE `blade`;

SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'form_structure_version'
    AND COLUMN_NAME = 'changed_fields_json'
);
SET @sql = IF(@col_exists = 0,
  'ALTER TABLE `form_structure_version` ADD COLUMN `changed_fields_json` text COMMENT ''本次变化字段列表JSON（仅含变化字段）'' AFTER `change_summary`',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SELECT COLUMN_NAME, COLUMN_TYPE, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'form_structure_version'
  AND COLUMN_NAME = 'changed_fields_json';

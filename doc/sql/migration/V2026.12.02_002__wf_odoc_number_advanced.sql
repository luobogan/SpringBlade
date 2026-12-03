-- -----------------------------------------------------------------------------
-- 迁移脚本：扩展通用流程编号规则（编号组成 / 流水规则 / 起始编号 / 预留编号描述）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.02_002
-- 目标库    : blade（真实 dev 库名是 blade）
-- 影响表    : wf_odoc_number、wf_odoc_number_reserved（ADD COLUMN）
-- 变更类型  : DDL
-- 是否幂等  : 是（通过 information_schema 判断列是否已存在）
-- 回滚      : ALTER TABLE wf_odoc_number DROP COLUMN compose_json,
--             DROP COLUMN serial_rule_json, DROP COLUMN start_serial_json;
--             ALTER TABLE wf_odoc_number_reserved DROP COLUMN description;
--
-- 背景
--   流程编号不再限定公文；按 E9 形态支持分段编号组成、按流程/日期独立流水、
--   按年/月起始编号，以及预留编号描述。旧字段保留，未配置新字段时运行期继续走旧格式。

SET @sql = (SELECT IF(
  COUNT(*) > 0,
  'SELECT 1',
  'ALTER TABLE wf_odoc_number ADD COLUMN compose_json TEXT COMMENT ''编号组成 JSON'' AFTER mould_ids'
) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_odoc_number' AND COLUMN_NAME = 'compose_json');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
  COUNT(*) > 0,
  'SELECT 1',
  'ALTER TABLE wf_odoc_number ADD COLUMN serial_rule_json TEXT COMMENT ''流水规则 JSON'' AFTER compose_json'
) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_odoc_number' AND COLUMN_NAME = 'serial_rule_json');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
  COUNT(*) > 0,
  'SELECT 1',
  'ALTER TABLE wf_odoc_number ADD COLUMN start_serial_json TEXT COMMENT ''起始编号 JSON'' AFTER serial_rule_json'
) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_odoc_number' AND COLUMN_NAME = 'start_serial_json');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
  COUNT(*) > 0,
  'SELECT 1',
  'ALTER TABLE wf_odoc_number_reserved ADD COLUMN description VARCHAR(255) DEFAULT NULL COMMENT ''预留说明'' AFTER serial'
) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_odoc_number_reserved' AND COLUMN_NAME = 'description');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

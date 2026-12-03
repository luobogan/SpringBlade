-- -----------------------------------------------------------------------------
-- 迁移脚本：补齐督办两表的 status 列（BaseEntity 公共列）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.02_009
-- 目标库    : blade（真实 dev 库名是 blade）
-- 影响表    : wf_supervise_config、wf_supervise_operator（各加 1 列）
-- 变更类型  : DDL
-- 是否幂等  : 是（先判列是否存在，再 ALTER）
-- 回滚      : ALTER TABLE wf_supervise_config DROP COLUMN status;
--             ALTER TABLE wf_supervise_operator DROP COLUMN status;
--
-- 背景
--   V2026.12.02_006 / _007 建表时漏了 status 列，但两个实体（WfSuperviseConfig /
--   WfSuperviseOperator）都继承 BaseEntity，MyBatis-Plus 的 selectList 会把
--   status 列写进 SELECT 列表 → 运行期报
--   "Unknown column 'status' in 'field list'"（bad SQL grammar）。
--   本脚本按工作流其它表（wf_node_operator / wf_process_node / wf_instance）的
--   既有约定补齐：status INT NOT NULL DEFAULT 1（1正常 0禁用）。

-- 1) wf_supervise_config
SET @c1 := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wf_supervise_config' AND COLUMN_NAME = 'status'
);
SET @s1 := IF(@c1 = 0,
  'ALTER TABLE `wf_supervise_config` ADD COLUMN `status` INT NOT NULL DEFAULT 1 COMMENT ''状态:1正常 0禁用'' AFTER `is_deleted`',
  'SELECT ''wf_supervise_config.status already exists, skipped''');
PREPARE p1 FROM @s1; EXECUTE p1; DEALLOCATE PREPARE p1;

-- 2) wf_supervise_operator
SET @c2 := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wf_supervise_operator' AND COLUMN_NAME = 'status'
);
SET @s2 := IF(@c2 = 0,
  'ALTER TABLE `wf_supervise_operator` ADD COLUMN `status` INT NOT NULL DEFAULT 1 COMMENT ''状态:1正常 0禁用'' AFTER `is_deleted`',
  'SELECT ''wf_supervise_operator.status already exists, skipped''');
PREPARE p2 FROM @s2; EXECUTE p2; DEALLOCATE PREPARE p2;

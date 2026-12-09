-- =============================================================================
-- 迁移脚本：清空表单建模数据并改用 bigint 自增主键
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.09_004
-- 目标库    : blade
-- 影响表    : 所有 workflow_bill% / mode% / form_% / lowcode_dbform% / modedata%
--             元数据表，以及 formtable_main_* / modetable_main_* 动态业务表
-- 变更类型  : DELETE + ALTER AUTO_INCREMENT + DROP TABLE（破坏性，不可撤销）
-- 是否丢数据: 是！全部表单建模数据与动态业务数据清空
-- 回滚脚本  : 从 doc/backup/formmode_before_autoinc_20261209_112838.sql 恢复
--
-- 执行前必须确认：
--   1. 已备份（见上方备份文件）
--   2. 已停止 blade-formmode / blade-workflow / blade-formdata 相关写入
--   3. 用户已确认全部表单和表单业务数据可以删除
--
-- 说明
--   1. 元数据表：DELETE 全表后把 id 改为 AUTO_INCREMENT 并重置为 1。
--   2. 动态业务表：直接 DROP，后续新建表单时由代码重建。
--   3. workflow_bill_seq 发号表一并删除，后续用数据库自增。
-- =============================================================================

USE `blade`;

DROP PROCEDURE IF EXISTS `formmode_reset_autoinc`;

DELIMITER $$

CREATE PROCEDURE `formmode_reset_autoinc`()
BEGIN
  DECLARE done INT DEFAULT 0;
  DECLARE tbl VARCHAR(128);
  DECLARE coltype VARCHAR(64);

  DECLARE meta_cur CURSOR FOR
    SELECT c.TABLE_NAME, c.COLUMN_TYPE
    FROM information_schema.COLUMNS c
    INNER JOIN information_schema.TABLES t
      ON t.TABLE_SCHEMA = c.TABLE_SCHEMA AND t.TABLE_NAME = c.TABLE_NAME
    WHERE c.TABLE_SCHEMA = DATABASE()
      AND c.COLUMN_NAME = 'id'
      AND t.TABLE_TYPE = 'BASE TABLE'
      AND (
        c.TABLE_NAME LIKE 'workflow_bill%'
        OR c.TABLE_NAME LIKE 'mode%'
        OR c.TABLE_NAME LIKE 'form\_%'
        OR c.TABLE_NAME LIKE 'lowcode_dbform%'
        OR c.TABLE_NAME LIKE 'modedata%'
      )
      AND c.TABLE_NAME NOT LIKE 'formtable_main\_%'
      AND c.TABLE_NAME NOT LIKE 'modetable_main\_%'
      AND c.TABLE_NAME <> 'workflow_bill_seq';

  DECLARE dyn_cur CURSOR FOR
    SELECT TABLE_NAME
    FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_TYPE = 'BASE TABLE'
      AND (
        TABLE_NAME LIKE 'formtable_main\_%'
        OR TABLE_NAME LIKE 'modetable_main\_%'
        OR TABLE_NAME = 'workflow_bill_seq'
      );

  DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;

  SET FOREIGN_KEY_CHECKS = 0;

  -- 1) 清空元数据表并把主键改为自增，重置计数器
  OPEN meta_cur;
  meta_loop: LOOP
    FETCH meta_cur INTO tbl, coltype;
    IF done THEN LEAVE meta_loop; END IF;

    SET @sql = CONCAT('DELETE FROM `', tbl, '`');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

    SET @sql = CONCAT('ALTER TABLE `', tbl, '` MODIFY COLUMN `id` ', coltype, ' NOT NULL AUTO_INCREMENT');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

    SET @sql = CONCAT('ALTER TABLE `', tbl, '` AUTO_INCREMENT = 1');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
  END LOOP;
  CLOSE meta_cur;

  -- 2) 删除全部动态业务表和旧发号表
  SET done = 0;
  OPEN dyn_cur;
  dyn_loop: LOOP
    FETCH dyn_cur INTO tbl;
    IF done THEN LEAVE dyn_loop; END IF;
    SET @sql = CONCAT('DROP TABLE IF EXISTS `', tbl, '`');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
  END LOOP;
  CLOSE dyn_cur;

  SET FOREIGN_KEY_CHECKS = 1;
END$$

DELIMITER ;

CALL `formmode_reset_autoinc`();
DROP PROCEDURE `formmode_reset_autoinc`;

-- 校验：所有元数据表数据清零且主键已自增
SELECT TABLE_NAME, AUTO_INCREMENT
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('workflow_bill','workflow_billfield','modeinfo','modeformgroup','modeformfield',
                     'form_structure_version','form_structure_version_log','lowcode_dbform_index')
ORDER BY TABLE_NAME;

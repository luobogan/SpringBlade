-- =============================================================================
-- 迁移脚本：修正清库重建（跳过无主键的备份/快照表）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.09_005
-- 目标库    : blade
-- 说明      : V2026.12.09_004 在 workflow_bill_snapshot_* 上因 id 非主键报 1075 中断，
--             本次只处理 id 为主键的建模元数据表，并清理动态业务表。
-- 回滚      : 从 doc/backup/formmode_before_autoinc_20261209_112838.sql 恢复
-- =============================================================================

USE `blade`;

DROP PROCEDURE IF EXISTS `formmode_reset_autoinc_fix`;

DELIMITER $$

CREATE PROCEDURE `formmode_reset_autoinc_fix`()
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
      AND c.COLUMN_KEY = 'PRI'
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
      AND c.TABLE_NAME NOT LIKE '%\_bak\_%'
      AND c.TABLE_NAME NOT LIKE '%\_snapshot\_%'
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

CALL `formmode_reset_autoinc_fix`();
DROP PROCEDURE `formmode_reset_autoinc_fix`;

SELECT TABLE_NAME, AUTO_INCREMENT
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('workflow_bill','workflow_billfield','modeinfo','modeformgroup','modeformfield',
                     'form_structure_version','form_structure_version_log','lowcode_dbform_index')
ORDER BY TABLE_NAME;

SELECT COUNT(*) AS dynamic_tables_left
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND (TABLE_NAME LIKE 'formtable_main\_%' OR TABLE_NAME LIKE 'modetable_main\_%');

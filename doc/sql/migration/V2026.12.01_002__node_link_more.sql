-- 出口信息「更多设置」字段（按nodeLink MoreMenu）
-- dev 不自动迁移，需人工执行；通过 INFORMATION_SCHEMA 守卫可重复执行。

USE blade;

DELIMITER $$

DROP PROCEDURE IF EXISTS blade_add_node_link_col$$
CREATE PROCEDURE blade_add_node_link_col(
  IN p_col VARCHAR(64), IN p_def VARCHAR(512))
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_node_link' AND COLUMN_NAME = p_col
  ) THEN
    SET @sql = CONCAT('ALTER TABLE wf_node_link ADD COLUMN ', p_col, ' ', p_def, ', ALGORITHM=INSTANT');
    PREPARE stmt FROM @sql;
    EXECUTE stmt;
    DEALLOCATE PREPARE stmt;
    SELECT CONCAT('ADDED wf_node_link.', p_col) AS result;
  ELSE
    SELECT CONCAT('SKIP  wf_node_link.', p_col, ' (exists)') AS result;
  END IF;
END$$

CALL blade_add_node_link_col('link_name', "VARCHAR(200) NULL COMMENT '出口名称（既有规范 MoreMenu）'");
CALL blade_add_node_link_col('number_rule', "VARCHAR(500) NULL COMMENT '出口生成编号规则（既有规范 MoreMenu）'");
CALL blade_add_node_link_col('tip', "VARCHAR(500) NULL COMMENT '出口提示信息（既有规范 MoreMenu）'");
CALL blade_add_node_link_col('export_condition', "VARCHAR(1000) NULL COMMENT '导出条件设置（既有规范 MoreMenu）'");

DROP PROCEDURE IF EXISTS blade_add_node_link_col$$

DELIMITER ;

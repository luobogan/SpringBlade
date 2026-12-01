-- =============================================================================
-- 流程路径页签功能差距收口：流程级 JSON 设置列
--
-- 作用：为 wf_process_definition 增加 6 组流程级配置，对应 既有规范 functionSet /
-- remindSet / annexSet / signOption / customPage / advanceSet。
-- 说明：dev 不自动执行迁移，本脚本需人工执行；通过 INFORMATION_SCHEMA 守卫可重复执行。
-- =============================================================================

USE blade;

DELIMITER $$

DROP PROCEDURE IF EXISTS blade_add_process_setting_col$$
CREATE PROCEDURE blade_add_process_setting_col(
  IN p_col VARCHAR(64), IN p_def VARCHAR(512))
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_process_definition' AND COLUMN_NAME = p_col
  ) THEN
    SET @sql = CONCAT('ALTER TABLE wf_process_definition ADD COLUMN ', p_col, ' ', p_def, ', ALGORITHM=INSTANT');
    PREPARE stmt FROM @sql;
    EXECUTE stmt;
    DEALLOCATE PREPARE stmt;
    SELECT CONCAT('ADDED wf_process_definition.', p_col) AS result;
  ELSE
    SELECT CONCAT('SKIP  wf_process_definition.', p_col, ' (exists)') AS result;
  END IF;
END$$

CALL blade_add_process_setting_col('function_settings', "TEXT NULL COMMENT '流程功能设置JSON：标题/水印/批量提交/自动处理/导入等'");
CALL blade_add_process_setting_col('remind_settings', "TEXT NULL COMMENT '流程提醒设置JSON：提醒方式/范围/提交确认/错误提醒人等'");
CALL blade_add_process_setting_col('annex_settings', "TEXT NULL COMMENT '流程附件设置JSON：上传/删除/批量下载策略'");
CALL blade_add_process_setting_col('opinion_settings', "TEXT NULL COMMENT '流程签字意见设置JSON：显示顺序/来源/关联/附件/插入位置'");
CALL blade_add_process_setting_col('custom_page_settings', "TEXT NULL COMMENT '流程自定义页面设置JSON：地址/启用/资源类型'");
CALL blade_add_process_setting_col('advanced_settings', "TEXT NULL COMMENT '流程高级设置JSON：编号/督办/联动/报表/签批/功能管理等'");

DROP PROCEDURE IF EXISTS blade_add_process_setting_col$$

DELIMITER ;

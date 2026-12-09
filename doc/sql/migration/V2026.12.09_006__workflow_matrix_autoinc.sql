-- =============================================================================
-- 迁移脚本：流程设计 / 矩阵模块主键改为 bigint AUTO_INCREMENT
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.09_006
-- 目标库    : blade
-- 影响范围  :
--   矩阵：wf_matrix_field / wf_matrix_data
--   流程设计：wf_definition_gray / wf_custom_operation* / wf_custom_action_audit /
--             wf_node_default_sign / wf_node_timeout / wf_node_config_audit /
--             wf_node_recycle / wf_supervise_* / wf_workflow_attention /
--             wf_timeout_recalc_snapshot / wf_monitor_scope
-- 变更类型  : ALTER TABLE MODIFY COLUMN（幂等，可重复执行）
-- 是否丢数据: 否。本脚本只改 DDL，不清空数据
-- 回滚脚本  : 见文末「回滚说明」
--
-- 重要说明
--   1. MySQL 自增计数器只能升不能降：如果表里有 19 位雪花 ID，
--      AUTO_INCREMENT 仍是 max(id)+1，新 ID 仍是大数（但由数据库自增产生）。
--      若其他环境要求新 ID 从小号开始，需先清表/备份后执行 reset 版本。
--   2. 本脚本只改数据库；要让新记录真的走数据库自增，还必须把对应实体的
--      @TableId 从 ASSIGN_ID 改成 IdType.AUTO（见配套代码改造清单）。
--   3. 不处理 wf_odoc_* 公文模块表（不在本次范围）。
-- =============================================================================

USE `blade`;

DROP PROCEDURE IF EXISTS `wf_matrix_autoinc_ddl`;

DELIMITER $$

CREATE PROCEDURE `wf_matrix_autoinc_ddl`()
BEGIN
  DECLARE done INT DEFAULT 0;
  DECLARE tbl VARCHAR(128);
  DECLARE coltype VARCHAR(64);

  DECLARE cur CURSOR FOR
    SELECT c.TABLE_NAME, c.COLUMN_TYPE
    FROM information_schema.COLUMNS c
    INNER JOIN information_schema.TABLES t
      ON t.TABLE_SCHEMA = c.TABLE_SCHEMA AND t.TABLE_NAME = c.TABLE_NAME
    WHERE c.TABLE_SCHEMA = DATABASE()
      AND c.COLUMN_NAME = 'id'
      AND c.COLUMN_KEY = 'PRI'
      AND t.TABLE_TYPE = 'BASE TABLE'
      AND c.EXTRA NOT LIKE '%auto_increment%'
      AND (
        c.TABLE_NAME IN (
          'wf_matrix_field', 'wf_matrix_data',
          'wf_definition_gray',
          'wf_custom_operation', 'wf_custom_operation_action', 'wf_custom_operation_right',
          'wf_custom_action_audit',
          'wf_node_default_sign', 'wf_node_timeout', 'wf_node_config_audit', 'wf_node_recycle',
          'wf_supervise_config', 'wf_supervise_operator', 'wf_workflow_attention',
          'wf_timeout_recalc_snapshot', 'wf_monitor_scope'
        )
      );

  DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;

  OPEN cur;
  alter_loop: LOOP
    FETCH cur INTO tbl, coltype;
    IF done THEN LEAVE alter_loop; END IF;

    SET @sql = CONCAT('ALTER TABLE `', tbl, '` MODIFY COLUMN `id` ', coltype, ' NOT NULL AUTO_INCREMENT');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
  END LOOP;
  CLOSE cur;
END$$

DELIMITER ;

CALL `wf_matrix_autoinc_ddl`();
DROP PROCEDURE `wf_matrix_autoinc_ddl`;

-- 校验结果
SELECT TABLE_NAME, COLUMN_TYPE, EXTRA
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND COLUMN_NAME = 'id'
  AND TABLE_NAME IN (
    'wf_matrix', 'wf_matrix_field', 'wf_matrix_data',
    'wf_process_definition', 'wf_process_node', 'wf_node_link', 'wf_node_operator',
    'wf_definition_gray', 'wf_custom_operation', 'wf_custom_operation_action',
    'wf_custom_operation_right', 'wf_custom_action_audit',
    'wf_node_default_sign', 'wf_node_timeout', 'wf_node_config_audit', 'wf_node_recycle',
    'wf_supervise_config', 'wf_supervise_operator', 'wf_workflow_attention',
    'wf_timeout_recalc_snapshot', 'wf_monitor_scope'
  )
ORDER BY TABLE_NAME;

-- -----------------------------------------------------------------------------
-- 回滚说明
--   MySQL 没有一条语句把 AUTO_INCREMENT 还原成“应用雪花”。
--   回滚需要：
--     1) 代码侧恢复 @TableId(ASSIGN_ID) / IdWorker；
--     2) DDL 侧按需执行：
--        ALTER TABLE <表> MODIFY COLUMN id BIGINT NOT NULL;
--   回滚前请先备份，且确认历史 ID 不冲突。
--
-- 可选：小号重置（破坏性，仅新环境/可清库环境使用，默认注释）
--   SET FOREIGN_KEY_CHECKS=0;
--   DELETE FROM wf_matrix_field; DELETE FROM wf_matrix_data;
--   ALTER TABLE wf_matrix_field AUTO_INCREMENT=1;
--   ALTER TABLE wf_matrix_data AUTO_INCREMENT=1;
--   SET FOREIGN_KEY_CHECKS=1;
-- -----------------------------------------------------------------------------

-- =============================================================================
-- 迁移脚本：清空流程设计 + 矩阵数据，统一主键为 bigint AUTO_INCREMENT
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.09_007
-- 目标库    : blade
-- 影响范围  : 仅流程设计 + 矩阵；不删流程实例 / 任务 / 审批日志 / 公文数据
-- 变更类型  : DELETE + ALTER TABLE MODIFY COLUMN（破坏性，不可撤销）
-- 是否丢数据: 是！流程定义、节点、矩阵配置全部清空
-- 备份      : doc/backup/workflow_matrix_before_autoinc_20261209_120622.sql
-- 回滚      : 用备份文件恢复
--
-- 注意
--   1. 按用户决策：清空数据但**不重置** AUTO_INCREMENT 计数器，新 ID 为 max(id)+1。
--   2. 只处理当前库中实际存在且 id 为主键的表。
--   3. 配套代码必须把实体主键改成 IdType.AUTO 才会真正走数据库自增。
-- =============================================================================

USE `blade`;

DROP PROCEDURE IF EXISTS `wf_matrix_reset_data`;

DELIMITER $$

CREATE PROCEDURE `wf_matrix_reset_data`()
BEGIN
  DECLARE done INT DEFAULT 0;
  DECLARE tbl VARCHAR(128);
  DECLARE coltype VARCHAR(64);
  DECLARE is_auto VARCHAR(32);

  DECLARE cur CURSOR FOR
    SELECT c.TABLE_NAME, c.COLUMN_TYPE, c.EXTRA
    FROM information_schema.COLUMNS c
    INNER JOIN information_schema.TABLES t
      ON t.TABLE_SCHEMA = c.TABLE_SCHEMA AND t.TABLE_NAME = c.TABLE_NAME
    WHERE c.TABLE_SCHEMA = DATABASE()
      AND c.COLUMN_NAME = 'id'
      AND c.COLUMN_KEY = 'PRI'
      AND t.TABLE_TYPE = 'BASE TABLE'
      AND FIND_IN_SET(c.TABLE_NAME, 'wf_process_definition,wf_process_node,wf_node_link,wf_node_operator,wf_definition_gray,wf_node_detail_filter,wf_node_detail_perm,wf_node_field_perm,wf_node_default_sign,wf_node_timeout,wf_node_config_audit,wf_node_recycle,wf_custom_action,wf_custom_action_audit,wf_custom_operation,wf_custom_operation_action,wf_custom_operation_right,wf_form_snapshot,wf_workflow_type,wf_free_node,wf_free_link,wf_supervise_config,wf_supervise_operator,wf_workflow_attention,wf_monitor_scope,wf_timeout_recalc_snapshot,flow_def_bridge,wf_matrix,wf_matrix_field,wf_matrix_data');

  DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;

  SET FOREIGN_KEY_CHECKS = 0;

  OPEN cur;
  reset_loop: LOOP
    FETCH cur INTO tbl, coltype, is_auto;
    IF done THEN LEAVE reset_loop; END IF;

    SET @sql = CONCAT('DELETE FROM `', tbl, '`');
    PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

    IF is_auto NOT LIKE '%auto_increment%' THEN
      SET @sql = CONCAT('ALTER TABLE `', tbl, '` MODIFY COLUMN `id` ', coltype, ' NOT NULL AUTO_INCREMENT');
      PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
    END IF;
  END LOOP;
  CLOSE cur;

  SET FOREIGN_KEY_CHECKS = 1;
END$$

DELIMITER ;

CALL `wf_matrix_reset_data`();
DROP PROCEDURE `wf_matrix_reset_data`;

-- 校验：目标表行数全部为 0，主键均为 auto_increment（计数器未重置）
SELECT c.TABLE_NAME, c.EXTRA, t.AUTO_INCREMENT
FROM information_schema.COLUMNS c
JOIN information_schema.TABLES t
  ON t.TABLE_SCHEMA = c.TABLE_SCHEMA AND t.TABLE_NAME = c.TABLE_NAME
WHERE c.TABLE_SCHEMA = DATABASE()
  AND c.COLUMN_NAME = 'id'
  AND FIND_IN_SET(c.TABLE_NAME, 'wf_process_definition,wf_process_node,wf_node_link,wf_node_operator,wf_definition_gray,wf_node_detail_filter,wf_node_detail_perm,wf_node_field_perm,wf_node_default_sign,wf_node_timeout,wf_node_recycle,wf_custom_action,wf_custom_action_audit,wf_custom_operation,wf_custom_operation_action,wf_custom_operation_right,wf_form_snapshot,wf_workflow_type,wf_free_node,wf_free_link,wf_supervise_config,wf_supervise_operator,wf_workflow_attention,wf_monitor_scope,wf_timeout_recalc_snapshot,flow_def_bridge,wf_matrix,wf_matrix_field,wf_matrix_data')
ORDER BY c.TABLE_NAME;

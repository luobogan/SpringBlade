-- 网关默认出口标记（wf_node_link.is_default）
-- dev 不自动迁移，需人工执行；通过 INFORMATION_SCHEMA 守卫可重复执行。
-- 说明：事实源为 BPMN gateway.default，本列只用于设计器展示与模拟走 DB 路径时读取。

USE blade;

DELIMITER $$

DROP PROCEDURE IF EXISTS blade_add_node_link_is_default$$
CREATE PROCEDURE blade_add_node_link_is_default()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_node_link' AND COLUMN_NAME = 'is_default'
  ) THEN
    ALTER TABLE wf_node_link
      ADD COLUMN is_default TINYINT NULL DEFAULT 0 COMMENT '是否默认出口 1=是（事实源为 BPMN gateway.default）',
      ALGORITHM=INSTANT;
    SELECT 'ADDED wf_node_link.is_default' AS result;
  ELSE
    SELECT 'SKIP  wf_node_link.is_default (exists)' AS result;
  END IF;
END$$

CALL blade_add_node_link_is_default()$$

DROP PROCEDURE IF EXISTS blade_add_node_link_is_default$$

DELIMITER ;

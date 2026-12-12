-- T0-2 唯一键租户化：工作流/表单核心表
-- 背景：共享库模式下，唯一键缺 tenant_id 会阻止两租户使用同名 procKey/节点 key 等。
-- 范围：仅 wf_*/form_* 核心表的 10 个唯一键；全局表与引擎表不在范围。
-- 策略：先做跨租户冲突预检；无冲突才 DROP 旧键 + ADD 带 tenant_id 的新键。
-- 幂等：通过 information_schema.STATISTICS 判断列是否已入键；已是则 SKIP。
-- 前置：执行前备份 wf_*/form_* 相关表（dev 已有全库备份 docs）。

USE blade;

DELIMITER $$

DROP PROCEDURE IF EXISTS blade_tenant_uk$$
CREATE PROCEDURE blade_tenant_uk(
  IN p_table VARCHAR(64), IN p_index VARCHAR(64), IN p_cols VARCHAR(512))
BEGIN
  DECLARE v_has_tenant INT DEFAULT 0;
  DECLARE v_exists INT DEFAULT 0;
  DECLARE v_conflicts INT DEFAULT 0;
  DECLARE v_sql TEXT;

  SELECT COUNT(*) INTO v_exists
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA='blade' AND TABLE_NAME=p_table AND INDEX_NAME=p_index;

  IF v_exists = 0 THEN
    SELECT CONCAT('SKIP  ', p_table, '.', p_index, ' (index not found)') AS result;
  ELSE
    SELECT COUNT(*) INTO v_has_tenant
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA='blade' AND TABLE_NAME=p_table AND INDEX_NAME=p_index
      AND COLUMN_NAME='tenant_id';

    IF v_has_tenant > 0 THEN
      SELECT CONCAT('SKIP  ', p_table, '.', p_index, ' (already tenant-scoped)') AS result;
    ELSE
      -- 冲突预检：原键分组内出现多个不同 tenant_id 则拒绝迁移
      SET @sql = CONCAT('SELECT COUNT(*) INTO @dup FROM (SELECT 1 FROM ', p_table,
        ' GROUP BY ', p_cols, ' HAVING COUNT(DISTINCT tenant_id) > 1) blade_uk_dup');
      PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
      SET v_conflicts = @dup;

      IF v_conflicts > 0 THEN
        SELECT CONCAT('ABORT ', p_table, '.', p_index, ' (cross-tenant conflicts=', v_conflicts, ')') AS result;
      ELSE
        SET @sql = CONCAT('ALTER TABLE ', p_table, ' DROP INDEX ', p_index, ', ADD UNIQUE INDEX ', p_index, ' (', p_cols, ')');
        PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
        SELECT CONCAT('OK    ', p_table, '.', p_index, ' -> (', p_cols, ')') AS result;
      END IF;
    END IF;
  END IF;
END$$

DELIMITER ;

-- 1) 流程定义：procKey+version+isDeleted 加 tenant_id
CALL blade_tenant_uk('wf_process_definition','uk_proc_key_version','tenant_id,proc_key,version,is_deleted');
-- 2) 流程节点：defId+nodeKey 加 tenant_id
CALL blade_tenant_uk('wf_process_node','uk_def_node','tenant_id,def_id,node_key');
-- 3) 字段权限：defId+nodeKey+scope+fieldName 加 tenant_id
CALL blade_tenant_uk('wf_node_field_perm','uk_node_scope_field','tenant_id,def_id,node_key,scope,field_name');
-- 4) 明细权限
CALL blade_tenant_uk('wf_node_detail_perm','uk_node_dt','tenant_id,def_id,node_key,dt_index');
-- 5) 默认签署
CALL blade_tenant_uk('wf_node_default_sign','uk_default_sign_def_node_menu','tenant_id,def_id,node_key,menu_type');
-- 6) 表单结构版本
CALL blade_tenant_uk('form_structure_version','uk_form_version','tenant_id,form_id,version_no');
-- 7) 自定义动作（三个键）
CALL blade_tenant_uk('wf_custom_action','uk_action_key','tenant_id,action_key');
CALL blade_tenant_uk('wf_custom_action','uk_action_name','tenant_id,action_name');
CALL blade_tenant_uk('wf_custom_action','uk_class_name','tenant_id,class_name');
-- 8) 自由流程
CALL blade_tenant_uk('wf_free_node','uk_inst_node','tenant_id,inst_id,node_key');
CALL blade_tenant_uk('wf_free_node','uk_inst_order','tenant_id,inst_id,flow_order');
CALL blade_tenant_uk('wf_free_link','uk_link','tenant_id,inst_id,from_node_key,to_node_key');

DROP PROCEDURE IF EXISTS blade_tenant_uk;

-- 验证输出
SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS COLS
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA='blade' AND NON_UNIQUE=0 AND INDEX_NAME<>'PRIMARY'
  AND TABLE_NAME IN ('wf_process_definition','wf_process_node','wf_node_field_perm','wf_node_detail_perm','wf_node_default_sign','form_structure_version','wf_custom_action','wf_free_node','wf_free_link')
GROUP BY TABLE_NAME, INDEX_NAME
ORDER BY TABLE_NAME, INDEX_NAME;

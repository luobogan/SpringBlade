-- 清理 defId 重置后遗留的孤儿引用（指向已删除流程定义的历史数据）
-- ⚠️ 不可逆：执行前必须有备份 backup_defid_reset/wf_orphan_before_delete.sql
-- 用事务保证原子性；只删除 def_id 不在 wf_process_definition 中的行。
-- 自引用字段（active_version_id / test_proc_def_id）的孤儿值置 NULL，不删定义行。

USE blade;

START TRANSACTION;

DELETE FROM wf_custom_operation      WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_instance              WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_node_detail_filter    WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_node_timeout          WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_doc              WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_mould            WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_mould_field_map  WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_process_set      WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_request          WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_test_log              WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);

-- 其它 16 张表统计为 0，但为保险起见也清理一遍（有则删、无则不影响）
DELETE FROM wf_definition_gray            WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_free_link                  WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_free_node                  WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_monitor_scope              WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_node_default_sign          WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_node_detail_perm           WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_node_field_perm            WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_node_link                  WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_doc_type_change       WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_doc_type_change_revision WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_number_request        WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_opinion               WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_print_set             WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_supervise             WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_odoc_supervise_setting     WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);
DELETE FROM wf_process_node               WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);

-- 自引用字段：孤儿值置 NULL（不删定义行）
-- MySQL 不允许 UPDATE target ... NOT IN (SELECT FROM target)，用派生表包一层绕过
UPDATE wf_process_definition d
SET d.active_version_id = NULL
WHERE d.active_version_id IS NOT NULL
  AND d.active_version_id NOT IN (SELECT x.id FROM (SELECT id FROM wf_process_definition) x);
UPDATE wf_process_definition d
SET d.test_proc_def_id = NULL
WHERE d.test_proc_def_id IS NOT NULL
  AND d.test_proc_def_id NOT IN (SELECT x.id FROM (SELECT id FROM wf_process_definition) x);

COMMIT;

-- 验证：所有表应无孤儿
SELECT 'wf_instance' t, COUNT(*) orphans FROM wf_instance WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition)
UNION ALL SELECT 'wf_custom_operation', COUNT(*) FROM wf_custom_operation WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition)
UNION ALL SELECT 'wf_test_log', COUNT(*) FROM wf_test_log WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition)
UNION ALL SELECT 'wf_node_timeout', COUNT(*) FROM wf_node_timeout WHERE def_id IS NOT NULL AND def_id NOT IN (SELECT id FROM wf_process_definition);

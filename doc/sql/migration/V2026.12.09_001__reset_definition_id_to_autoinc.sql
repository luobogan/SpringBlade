-- 流程定义 defId 重置为小自增 bigint（1..N）
-- ⚠️ 高风险迁移：先备份！本脚本用事务 + 临时映射表，确保 27 张引用表同步更新。
-- 前置：已执行 backup_defid_reset/wf_defid_before.sql 备份。
-- 说明：只迁移 wf_process_definition 现存的 4 条记录及其引用；历史数据里指向已删除定义的 def_id 保持原样。

USE blade;

START TRANSACTION;

-- 1) 建立映射：旧雪花ID -> 新自增ID（按旧 id 排序，稳定映射）
DROP TEMPORARY TABLE IF EXISTS tmp_defid_map;
CREATE TEMPORARY TABLE tmp_defid_map (
  old_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
  new_id BIGINT UNSIGNED NOT NULL
);
INSERT INTO tmp_defid_map(old_id, new_id)
SELECT id, ROW_NUMBER() OVER (ORDER BY id) FROM wf_process_definition;

-- 2) 先更新所有引用表的 def_id（用映射 join）
UPDATE wf_custom_operation        t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_definition_gray          t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_free_link                t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_free_node                t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_instance                 t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_monitor_scope            t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_node_default_sign        t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_node_detail_filter       t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_node_detail_perm         t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_node_field_perm          t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_node_link                t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_node_timeout             t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_doc                 t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_doc_type_change     t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_doc_type_change_revision t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_mould               t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_mould_field_map     t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_number_request      t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_opinion             t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_print_set           t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_process_set         t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_request             t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_supervise           t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_odoc_supervise_setting   t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_process_node             t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;
UPDATE wf_test_log                 t JOIN tmp_defid_map m ON t.def_id=m.old_id SET t.def_id=m.new_id;

-- 3) 自引用字段（仅当前 4 条内有值）
UPDATE wf_process_definition d JOIN tmp_defid_map m ON d.active_version_id=m.old_id SET d.active_version_id=m.new_id;
UPDATE wf_process_definition d JOIN tmp_defid_map m ON d.test_proc_def_id=m.old_id SET d.test_proc_def_id=m.new_id;

-- 4) 最后更新主表自身 id
UPDATE wf_process_definition d JOIN tmp_defid_map m ON d.id=m.old_id SET d.id=m.new_id;

-- 5) 重置自增计数器到 max(id)+1
SET @maxid = (SELECT COALESCE(MAX(id),0) + 1 FROM wf_process_definition);
SET @sql = CONCAT('ALTER TABLE wf_process_definition AUTO_INCREMENT = ', @maxid);
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

COMMIT;

SELECT id,name,proc_key FROM wf_process_definition ORDER BY id;
SELECT 'AFTER_RESET' AS tag, AUTO_INCREMENT FROM information_schema.TABLES WHERE TABLE_SCHEMA='blade' AND TABLE_NAME='wf_process_definition';

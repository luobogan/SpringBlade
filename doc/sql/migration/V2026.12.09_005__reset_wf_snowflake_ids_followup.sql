-- 补充：雪花ID重置后续操作（这些操作当时以命令行直接执行，现补录为脚本，便于其它环境重放/审计）
-- 关联：V2026.12.09_004__reset_wf_snowflake_ids.sql
-- 本脚本幂等：所有操作都有 WHERE 守卫，重复执行安全。
-- 前置备份：backup_defid_reset/wf_seqid_before.sql、backup_defid_reset/wf_odoc_before_reset.sql

USE blade;

START TRANSACTION;

-- 1) wf_node_operator.id 重置为小自增（V004 只改了它的 node_id 引用，未改自身主键）
--    仅在仍有雪花主键时处理；新 id 从现有各表 max 之后分配，避免冲突
SET @base = (SELECT COALESCE(MAX(mx),0) FROM (
    SELECT MAX(id) mx FROM wf_process_node UNION ALL
    SELECT MAX(id) FROM wf_task UNION ALL
    SELECT MAX(id) FROM wf_node_link UNION ALL
    SELECT MAX(id) FROM wf_node_field_perm UNION ALL
    SELECT MAX(id) FROM wf_custom_operation
) x);
UPDATE wf_node_operator
SET id = (@base := @base + 1)
WHERE id > 9007199254740991
ORDER BY id;

-- 2) wf_task 中实例已删除的孤儿行（上一轮清理 wf_instance 后遗留）
DELETE FROM wf_task
WHERE inst_id IS NOT NULL AND inst_id NOT IN (SELECT id FROM wf_instance);

-- 3) odoc：正文表为空时，版本/版式表里指向不存在正文的记录为孤儿 → 删除
DELETE FROM wf_odoc_doc_version
WHERE doc_id IS NOT NULL AND doc_id NOT IN (SELECT id FROM wf_odoc_doc);
DELETE FROM wf_odoc_layout_file
WHERE doc_id IS NOT NULL AND doc_id NOT IN (SELECT id FROM wf_odoc_doc);

-- 4) bookmarks.mould_id 重置为小自增（保留数据；仅在仍是雪花时处理）
SET @m = 0;
UPDATE wf_odoc_mould_bookmark
SET mould_id = (@m := @m + 1)
WHERE mould_id > 9007199254740991
ORDER BY mould_id;

COMMIT;

-- 5) 空表自增计数器重置（DDL 不能放事务里，单独执行）
--    wf_instance / wf_odoc_doc / wf_odoc_mould 均为空表，TRUNCATE 使 AUTO_INCREMENT 归 1
SET @instance_empty = (SELECT COUNT(*) = 0 FROM wf_instance);
SET @sql = IF(@instance_empty, 'TRUNCATE TABLE wf_instance', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @doc_empty = (SELECT COUNT(*) = 0 FROM wf_odoc_doc);
SET @sql = IF(@doc_empty, 'TRUNCATE TABLE wf_odoc_doc', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @mould_empty = (SELECT COUNT(*) = 0 FROM wf_odoc_mould);
SET @sql = IF(@mould_empty, 'TRUNCATE TABLE wf_odoc_mould', 'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

-- 验证：所有相关表不应再有雪花主键
SELECT 'wf_node_operator' t, COUNT(*) snow FROM wf_node_operator WHERE id > 9007199254740991
UNION ALL SELECT 'wf_task', COUNT(*) FROM wf_task WHERE id > 9007199254740991
UNION ALL SELECT 'wf_odoc_mould_bookmark', COUNT(*) FROM wf_odoc_mould_bookmark WHERE mould_id > 9007199254740991;

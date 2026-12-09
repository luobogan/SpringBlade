-- 将 workflow 各表雪花主键重置为小自增 bigint，并同步逻辑引用
-- ⚠️ 高风险：执行前必须有备份 backup_defid_reset/wf_seqid_before.sql（63 张 wf_ 表全量）
-- 用事务 + 临时映射表保证原子性；只处理当前存在的雪花 id（> 9007199254740991）

USE blade;

START TRANSACTION;

-- ========== 1) wf_process_node.id -> wf_node_operator.node_id ==========
DROP TEMPORARY TABLE IF EXISTS tmp_map_node;
CREATE TEMPORARY TABLE tmp_map_node (old_id BIGINT UNSIGNED PRIMARY KEY, new_id BIGINT UNSIGNED);
INSERT INTO tmp_map_node
SELECT id, ROW_NUMBER() OVER (ORDER BY id) FROM wf_process_node WHERE id > 9007199254740991;
UPDATE wf_node_operator o JOIN tmp_map_node m ON o.node_id=m.old_id SET o.node_id=m.new_id;
UPDATE wf_process_node n JOIN tmp_map_node m ON n.id=m.old_id SET n.id=m.new_id;

-- ========== 2) wf_custom_operation.id -> action/right.op_id ==========
DROP TEMPORARY TABLE IF EXISTS tmp_map_op;
CREATE TEMPORARY TABLE tmp_map_op (old_id BIGINT PRIMARY KEY, new_id BIGINT);
INSERT INTO tmp_map_op
SELECT id, (SELECT COALESCE(MAX(new_id),0) FROM tmp_map_node) + ROW_NUMBER() OVER (ORDER BY id)
FROM wf_custom_operation WHERE id > 9007199254740991;
UPDATE wf_custom_operation_action a JOIN tmp_map_op m ON a.op_id=m.old_id SET a.op_id=m.new_id;
UPDATE wf_custom_operation_right r JOIN tmp_map_op m ON r.op_id=m.old_id SET r.op_id=m.new_id;
UPDATE wf_custom_operation o JOIN tmp_map_op m ON o.id=m.old_id SET o.id=m.new_id;

-- ========== 3) wf_task.id -> wf_approval_log.task_id / wf_odoc_sign_flow.task_id ==========
DROP TEMPORARY TABLE IF EXISTS tmp_map_task;
CREATE TEMPORARY TABLE tmp_map_task (old_id BIGINT UNSIGNED PRIMARY KEY, new_id BIGINT UNSIGNED);
SET @base = (SELECT COALESCE(MAX(new_id),0) FROM tmp_map_node) + (SELECT COALESCE(MAX(new_id),0) FROM tmp_map_op);
INSERT INTO tmp_map_task
SELECT id, @base + ROW_NUMBER() OVER (ORDER BY id) FROM wf_task WHERE id > 9007199254740991;
UPDATE wf_approval_log l JOIN tmp_map_task m ON l.task_id=m.old_id SET l.task_id=m.new_id;
UPDATE wf_odoc_sign_flow s JOIN tmp_map_task m ON s.task_id=m.old_id SET s.task_id=m.new_id;
UPDATE wf_task t JOIN tmp_map_task m ON t.id=m.old_id SET t.id=m.new_id;

-- ========== 4) 独立表：用映射表统一分配（避免 @n 与前面冲突） ==========
SET @n = (SELECT COALESCE(MAX(new_id),0) FROM tmp_map_node) + (SELECT COALESCE(MAX(new_id),0) FROM tmp_map_op) + (SELECT COALESCE(MAX(new_id),0) FROM tmp_map_task);

DROP TEMPORARY TABLE IF EXISTS tmp_map_plain;
CREATE TEMPORARY TABLE tmp_map_plain (tbl VARCHAR(64), old_id BIGINT UNSIGNED, new_id BIGINT UNSIGNED, PRIMARY KEY(tbl,old_id));
INSERT INTO tmp_map_plain SELECT 'wf_node_link', id, @n+ROW_NUMBER() OVER (ORDER BY id) FROM wf_node_link WHERE id > 9007199254740991;
INSERT INTO tmp_map_plain SELECT 'wf_node_field_perm', id, @n+1000+ROW_NUMBER() OVER (ORDER BY id) FROM wf_node_field_perm WHERE id > 9007199254740991;
INSERT INTO tmp_map_plain SELECT 'wf_node_timeout', id, @n+2000+ROW_NUMBER() OVER (ORDER BY id) FROM wf_node_timeout WHERE id > 9007199254740991;

UPDATE wf_node_link t JOIN tmp_map_plain m ON m.tbl='wf_node_link' AND t.id=m.old_id SET t.id=m.new_id;
UPDATE wf_node_field_perm t JOIN tmp_map_plain m ON m.tbl='wf_node_field_perm' AND t.id=m.old_id SET t.id=m.new_id;
UPDATE wf_node_timeout t JOIN tmp_map_plain m ON m.tbl='wf_node_timeout' AND t.id=m.old_id SET t.id=m.new_id;

-- ========== 5) odoc 系列（表主键非 AUTO，雪花 id，有交叉引用） ==========
-- 先建各表映射，再改引用，最后改主键
DROP TEMPORARY TABLE IF EXISTS tmp_map_odoc_docver;
CREATE TEMPORARY TABLE tmp_map_odoc_docver (old_id BIGINT PRIMARY KEY, new_id BIGINT);
SET @n = @n + 1000;
INSERT INTO tmp_map_odoc_docver
SELECT id, @n + ROW_NUMBER() OVER (ORDER BY id) FROM wf_odoc_doc_version WHERE id > 9007199254740991;
UPDATE wf_odoc_layout_file l JOIN tmp_map_odoc_docver m ON l.src_version_id=m.old_id SET l.src_version_id=m.new_id;
UPDATE wf_odoc_doc_version v JOIN tmp_map_odoc_docver m ON v.id=m.old_id SET v.id=m.new_id;

DROP TEMPORARY TABLE IF EXISTS tmp_map_odoc_layout;
CREATE TEMPORARY TABLE tmp_map_odoc_layout (old_id BIGINT PRIMARY KEY, new_id BIGINT);
SET @n = @n + 1000;
INSERT INTO tmp_map_odoc_layout
SELECT id, @n + ROW_NUMBER() OVER (ORDER BY id) FROM wf_odoc_layout_file WHERE id > 9007199254740991;
UPDATE wf_odoc_layout_file l JOIN tmp_map_odoc_layout m ON l.id=m.old_id SET l.id=m.new_id;

DROP TEMPORARY TABLE IF EXISTS tmp_map_odoc_bookmark;
CREATE TEMPORARY TABLE tmp_map_odoc_bookmark (old_id BIGINT PRIMARY KEY, new_id BIGINT);
SET @n = @n + 1000;
INSERT INTO tmp_map_odoc_bookmark
SELECT id, @n + ROW_NUMBER() OVER (ORDER BY id) FROM wf_odoc_mould_bookmark WHERE id > 9007199254740991;
UPDATE wf_odoc_mould_bookmark b JOIN tmp_map_odoc_bookmark m ON b.id=m.old_id SET b.id=m.new_id;

-- 无引用的 odoc 表
INSERT INTO tmp_map_plain SELECT 'wf_odoc_number', id, @n+5000+ROW_NUMBER() OVER (ORDER BY id) FROM wf_odoc_number WHERE id > 9007199254740991;
INSERT INTO tmp_map_plain SELECT 'wf_odoc_gbt_profile', id, @n+6000+ROW_NUMBER() OVER (ORDER BY id) FROM wf_odoc_gbt_profile WHERE id > 9007199254740991;
INSERT INTO tmp_map_plain SELECT 'wf_odoc_secret_rule', id, @n+7000+ROW_NUMBER() OVER (ORDER BY id) FROM wf_odoc_secret_rule WHERE id > 9007199254740991;
UPDATE wf_odoc_number t JOIN tmp_map_plain m ON m.tbl='wf_odoc_number' AND t.id=m.old_id SET t.id=m.new_id;
UPDATE wf_odoc_gbt_profile t JOIN tmp_map_plain m ON m.tbl='wf_odoc_gbt_profile' AND t.id=m.old_id SET t.id=m.new_id;
UPDATE wf_odoc_secret_rule t JOIN tmp_map_plain m ON m.tbl='wf_odoc_secret_rule' AND t.id=m.old_id SET t.id=m.new_id;

-- ========== 6) 重置各表 AUTO_INCREMENT ==========
SET @sql = 'ALTER TABLE wf_process_node AUTO_INCREMENT = 1'; PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = 'ALTER TABLE wf_task AUTO_INCREMENT = 1'; PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = 'ALTER TABLE wf_node_link AUTO_INCREMENT = 1'; PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = 'ALTER TABLE wf_node_field_perm AUTO_INCREMENT = 1'; PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = 'ALTER TABLE wf_node_timeout AUTO_INCREMENT = 1'; PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = 'ALTER TABLE wf_custom_operation AUTO_INCREMENT = 1'; PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = 'ALTER TABLE wf_custom_operation_action AUTO_INCREMENT = 1'; PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
SET @sql = 'ALTER TABLE wf_custom_operation_right AUTO_INCREMENT = 1'; PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

COMMIT;

-- 验证：不应再有雪花 id
SELECT 'wf_process_node' t, COUNT(*) snowflakes FROM wf_process_node WHERE id > 9007199254740991
UNION ALL SELECT 'wf_task', COUNT(*) FROM wf_task WHERE id > 9007199254740991
UNION ALL SELECT 'wf_node_link', COUNT(*) FROM wf_node_link WHERE id > 9007199254740991
UNION ALL SELECT 'wf_node_field_perm', COUNT(*) FROM wf_node_field_perm WHERE id > 9007199254740991
UNION ALL SELECT 'wf_custom_operation', COUNT(*) FROM wf_custom_operation WHERE id > 9007199254740991;

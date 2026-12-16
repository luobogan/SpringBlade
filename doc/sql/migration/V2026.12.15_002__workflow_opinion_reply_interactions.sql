SET @col := (SELECT COUNT(1) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_reply' AND COLUMN_NAME='client_op_id');
SET @sql := IF(@col=0, 'ALTER TABLE wf_approval_log_reply ADD COLUMN client_op_id varchar(64) DEFAULT NULL AFTER tenant_id', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx := (SELECT COUNT(1) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_reply' AND INDEX_NAME='uk_opinion_reply_client_op');
SET @sql := IF(@idx=0, 'ALTER TABLE wf_approval_log_reply ADD UNIQUE KEY uk_opinion_reply_client_op(tenant_id,client_op_id)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx := (SELECT COUNT(1) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_reply' AND INDEX_NAME='idx_opinion_reply_parent');
SET @sql := IF(@idx=0, 'ALTER TABLE wf_approval_log_reply ADD KEY idx_opinion_reply_parent(log_uuid,parent_reply_id)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(1) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_at' AND COLUMN_NAME='target_type');
SET @sql := IF(@col=0, 'ALTER TABLE wf_approval_log_at ADD COLUMN target_type varchar(16) NOT NULL DEFAULT ''log''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(1) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_at' AND COLUMN_NAME='target_id');
SET @sql := IF(@col=0, 'ALTER TABLE wf_approval_log_at ADD COLUMN target_id varchar(64) NOT NULL DEFAULT ''''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

UPDATE wf_approval_log_at SET target_type='log', target_id=log_uuid WHERE target_id IS NULL OR target_id='';

SET @idx := (SELECT COUNT(1) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_at' AND INDEX_NAME='uk_opinion_at_user');
SET @sql := IF(@idx>0, 'ALTER TABLE wf_approval_log_at DROP INDEX uk_opinion_at_user', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx := (SELECT COUNT(1) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_at' AND INDEX_NAME='uk_opinion_at_target');
SET @sql := IF(@idx=0, 'ALTER TABLE wf_approval_log_at ADD UNIQUE KEY uk_opinion_at_target(log_uuid,target_type,target_id,at_user_id)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(1) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_attach' AND COLUMN_NAME='target_type');
SET @sql := IF(@col=0, 'ALTER TABLE wf_approval_log_attach ADD COLUMN target_type varchar(16) NOT NULL DEFAULT ''log''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(1) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_attach' AND COLUMN_NAME='target_id');
SET @sql := IF(@col=0, 'ALTER TABLE wf_approval_log_attach ADD COLUMN target_id varchar(64) NOT NULL DEFAULT ''''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

UPDATE wf_approval_log_attach SET target_type='log', target_id=log_uuid WHERE target_id IS NULL OR target_id='';

SET @idx := (SELECT COUNT(1) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_attach' AND INDEX_NAME='uk_opinion_file');
SET @sql := IF(@idx>0, 'ALTER TABLE wf_approval_log_attach DROP INDEX uk_opinion_file', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx := (SELECT COUNT(1) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_attach' AND INDEX_NAME='uk_opinion_file_target');
SET @sql := IF(@idx=0, 'ALTER TABLE wf_approval_log_attach ADD UNIQUE KEY uk_opinion_file_target(log_uuid,target_type,target_id,file_id)', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(1) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_client_op' AND COLUMN_NAME='target_type');
SET @sql := IF(@col=0, 'ALTER TABLE wf_approval_log_client_op ADD COLUMN target_type varchar(16) NOT NULL DEFAULT ''reply''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(1) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_client_op' AND COLUMN_NAME='target_id');
SET @sql := IF(@col=0, 'ALTER TABLE wf_approval_log_client_op ADD COLUMN target_id varchar(64) NOT NULL DEFAULT ''''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

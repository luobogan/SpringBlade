UPDATE wf_approval_log_at SET forward_resource='at' WHERE forward_resource IS NULL OR forward_resource='';

SET @idx := (SELECT COUNT(1) FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_at'
               AND INDEX_NAME='uk_opinion_at_target');
SET @sql := IF(@idx>0, 'ALTER TABLE wf_approval_log_at DROP INDEX uk_opinion_at_target', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx := (SELECT COUNT(1) FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_at'
               AND INDEX_NAME='uk_opinion_at_target_purpose');
SET @sql := IF(@idx=0,
  'ALTER TABLE wf_approval_log_at ADD UNIQUE KEY uk_opinion_at_target_purpose(log_uuid,target_type,target_id,at_user_id,forward_resource)',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

DROP PROCEDURE IF EXISTS wf_opinion_reply_resource_migrate;

DELIMITER $$
CREATE PROCEDURE wf_opinion_reply_resource_migrate()
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_reply' AND COLUMN_NAME='speech_attachment') THEN
    ALTER TABLE `wf_approval_log_reply` ADD COLUMN `speech_attachment` varchar(500) DEFAULT NULL COMMENT '语音文件ID或URL';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_reply' AND COLUMN_NAME='remark_location') THEN
    ALTER TABLE `wf_approval_log_reply` ADD COLUMN `remark_location` varchar(500) DEFAULT NULL COMMENT '经纬度/地址';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_reply' AND COLUMN_NAME='signature_file_id') THEN
    ALTER TABLE `wf_approval_log_reply` ADD COLUMN `signature_file_id` bigint DEFAULT NULL COMMENT '手写签名文件ID';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_reply' AND COLUMN_NAME='seal_id') THEN
    ALTER TABLE `wf_approval_log_reply` ADD COLUMN `seal_id` bigint DEFAULT NULL COMMENT '电子签章ID';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_reply' AND COLUMN_NAME='seal_img') THEN
    ALTER TABLE `wf_approval_log_reply` ADD COLUMN `seal_img` varchar(500) DEFAULT NULL COMMENT '电子签章图片';
  END IF;

  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_doc' AND COLUMN_NAME='target_type') THEN
    ALTER TABLE `wf_approval_log_doc` ADD COLUMN `target_type` varchar(16) NOT NULL DEFAULT 'log';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_doc' AND COLUMN_NAME='target_id') THEN
    ALTER TABLE `wf_approval_log_doc` ADD COLUMN `target_id` varchar(64) NOT NULL DEFAULT '';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_flow' AND COLUMN_NAME='target_type') THEN
    ALTER TABLE `wf_approval_log_flow` ADD COLUMN `target_type` varchar(16) NOT NULL DEFAULT 'log';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_flow' AND COLUMN_NAME='target_id') THEN
    ALTER TABLE `wf_approval_log_flow` ADD COLUMN `target_id` varchar(64) NOT NULL DEFAULT '';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_sign' AND COLUMN_NAME='target_type') THEN
    ALTER TABLE `wf_approval_log_sign` ADD COLUMN `target_type` varchar(16) NOT NULL DEFAULT 'log';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_sign' AND COLUMN_NAME='target_id') THEN
    ALTER TABLE `wf_approval_log_sign` ADD COLUMN `target_id` varchar(64) NOT NULL DEFAULT '';
  END IF;
END$$
DELIMITER ;

CALL wf_opinion_reply_resource_migrate();
DROP PROCEDURE IF EXISTS wf_opinion_reply_resource_migrate;

DROP PROCEDURE IF EXISTS wf_opinion_relation_target_unique_migrate;

DELIMITER $$
CREATE PROCEDURE wf_opinion_relation_target_unique_migrate()
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_doc' AND INDEX_NAME='uk_opinion_doc') THEN
    ALTER TABLE `wf_approval_log_doc` DROP INDEX `uk_opinion_doc`;
  END IF;
  ALTER TABLE `wf_approval_log_doc`
    ADD UNIQUE KEY `uk_opinion_doc_target` (`log_uuid`, `doc_id`, `target_type`, `target_id`);

  IF EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='wf_approval_log_flow' AND INDEX_NAME='uk_opinion_flow') THEN
    ALTER TABLE `wf_approval_log_flow` DROP INDEX `uk_opinion_flow`;
  END IF;
  ALTER TABLE `wf_approval_log_flow`
    ADD UNIQUE KEY `uk_opinion_flow_target` (`log_uuid`, `related_inst_id`, `relation`, `target_type`, `target_id`);
END$$
DELIMITER ;

CALL wf_opinion_relation_target_unique_migrate();
DROP PROCEDURE IF EXISTS wf_opinion_relation_target_unique_migrate;

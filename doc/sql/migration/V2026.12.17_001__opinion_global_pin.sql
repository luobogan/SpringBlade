-- E9 口径：意见置顶为全局状态（赞/收藏仍按用户），迁移幂等。
ALTER TABLE `wf_approval_log_ext` ADD COLUMN `is_pinned` int DEFAULT 0 COMMENT '是否全局置顶（0/1）';

-- 历史数据：已有 pin 互动记录的意见回填为全局置顶。
UPDATE `wf_approval_log_ext` e
SET e.`is_pinned` = 1
WHERE EXISTS (
  SELECT 1 FROM `wf_approval_log_reaction` r
  WHERE r.`target_type` = 'log' AND r.`kind` = 'pin' AND r.`target_id` = e.`log_uuid`
);

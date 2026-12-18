-- 表单数据版本控制 阶段2：流程实例记录发起时继承的表单结构版本
-- 背景：doc/md/表单数据版本控制改造方案.md §5.6
-- 重复执行：先查 information_schema，存在则跳过（dev 已按幂等脚本执行）。

ALTER TABLE `wf_instance` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '发起时继承的表单结构版本（取自流程定义 form_version）';

-- 存量表单：若已有结构快照，current_version 对齐到最新快照版本号
UPDATE `workflow_bill` b
JOIN (
  SELECT form_id, MAX(version_no) AS max_version
  FROM `form_structure_version`
  WHERE is_deleted = 0
  GROUP BY form_id
) v ON b.id = v.form_id
SET b.current_version = v.max_version
WHERE b.current_version IS NULL OR b.current_version < v.max_version;

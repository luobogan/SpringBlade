-- 表单结构版本快照：changed_fields_json 由 text(64KB) 扩为 LONGTEXT
-- 原因：首版快照 computeInitialFieldChanges 对每个字段的每个属性生成一条变更，
--       88 字段约 293KB，超过 text 上限导致 Data truncation，且 captureInternal
--       吞异常后接口仍返回 success（假成功）。
-- 配套代码修复：FormStructureVersionServiceImpl.computeInitialFieldChanges 首版只记字段摘要；
--               captureInternal 返回 boolean；Controller 失败时返回 R.fail。
-- 幂等：MySQL MODIFY COLUMN 重复执行无副作用。

ALTER TABLE `form_structure_version`
  MODIFY COLUMN `changed_fields_json` LONGTEXT NULL COMMENT '本次相对上一版本变化的字段列表JSON';

-- 说明：structure_json 已是 LONGTEXT，无需改动。

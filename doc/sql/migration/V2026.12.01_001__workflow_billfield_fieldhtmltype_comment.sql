-- -----------------------------------------------------------------------------
-- 迁移脚本：订正 workflow_billfield.fieldhtmltype 列注释
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.01_001
-- 目标库    : blade
-- 影响表    : workflow_billfield
-- 变更类型  : DDL（仅修改列注释，不改数据类型、默认值和数据）
-- 是否幂等  : 是，可重复执行
-- 背景      : 列注释仍保留旧口径（3数字 4日期 5下拉 7复选 8单选 10浏览 11附件 14HTML编辑），
--             与当前权威编码不一致。存量数据已核对为权威编码 1-7，无需迁移数据。
-- 权威编码  : 1文本 2多行 3浏览按钮 4选择框 5附件上传 6复选框 7特殊字段 8布局组件 9正文
-- 执行约束  : 当前工程未启用 Flyway，需人工执行。
-- -----------------------------------------------------------------------------

ALTER TABLE `workflow_billfield`
  MODIFY COLUMN `fieldhtmltype` INT NULL DEFAULT 1
  COMMENT 'HTML表单元素类型(1文本 2多行 3浏览按钮 4选择框 5附件上传 6复选框 7特殊字段 8布局组件 9正文)';

-- 执行后校验
-- SELECT COLUMN_COMMENT
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = 'blade'
--    AND TABLE_NAME = 'workflow_billfield'
--    AND COLUMN_NAME = 'fieldhtmltype';

-- 可选：备份表注释如也需要同步，可按需取消注释后执行
-- ALTER TABLE `workflow_billfield_bak_20261021`
--   MODIFY COLUMN `fieldhtmltype` INT NULL DEFAULT 1
--   COMMENT 'HTML表单元素类型(1文本 2多行 3浏览按钮 4选择框 5附件上传 6复选框 7特殊字段 8布局组件 9正文)';
-- ALTER TABLE `workflow_billfield_bak_20261201_153432`
--   MODIFY COLUMN `fieldhtmltype` INT NULL DEFAULT 1
--   COMMENT 'HTML表单元素类型(1文本 2多行 3浏览按钮 4选择框 5附件上传 6复选框 7特殊字段 8布局组件 9正文)';

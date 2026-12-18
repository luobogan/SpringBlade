-- 表单数据版本控制 阶段1：三处加列
-- 背景：doc/md/表单数据版本控制改造方案.md
-- 备份：doc/backup/blade_before_formversion_20261218_122405.sql
-- 本文件记录已执行的 DDL（dev 已通过 Python 幂等脚本执行）。
-- 重复执行：每条 ALTER 前先查 information_schema，存在则跳过。

-- ① 表单定义：当前表单结构版本号
ALTER TABLE `workflow_bill` ADD COLUMN `current_version` INT DEFAULT 1 COMMENT '当前表单结构版本号';
-- ② 流程定义：发布时绑定的表单结构版本
ALTER TABLE `wf_process_definition` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '发布时绑定的表单结构版本';
-- ③ 业务表（主表 + 明细表）：每行记录写入时的表单版本
--    当前共 10 张：formtable_main_2 / _dt1..dt7、formtable_main_14 / _dt1
ALTER TABLE `formtable_main_2` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_2_dt1` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_2_dt2` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_2_dt3` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_2_dt4` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_2_dt5` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_2_dt6` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_2_dt7` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_14` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';
ALTER TABLE `formtable_main_14_dt1` ADD COLUMN `form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本';

-- 注意：此文件为一次性 DDL，重复执行会因列已存在报错。
-- 幂等执行请用：doc/md/表单数据版本控制改造方案.md §10 阶段1 的 Python 脚本口径
--（先查 information_schema.COLUMNS 再 ADD，dev 已按此方式执行完成）。

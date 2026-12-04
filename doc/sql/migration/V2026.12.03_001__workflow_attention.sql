-- -----------------------------------------------------------------------------
-- 迁移脚本：流程督办「我的关注」（对应 E9 workflow_attention）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.03_001
-- 目标库    : blade
-- 影响表    : 新建 wf_workflow_attention
-- 变更类型  : DDL
-- 是否幂等  : 是（CREATE TABLE IF NOT EXISTS）
-- 回滚      : DROP TABLE wf_workflow_attention;
--
-- 背景
--   E9 督办中心第 4 页签「我的关注」（GetTreeCmd tabid=3）是在「我作为督办人」
--   的记录集内按 workflow_attention 再过滤：
--     exists (SELECT 1 FROM workflow_attention att
--             WHERE att.requestid=s.requestid AND att.userid=<我> AND att.usertype=<0/1>)
--   即督办人把重点单标记为关注后，可在该页签快速筛出。
--   本表按同一语义建模：一个 (inst_id, user_id) 只有一行（唯一键防重复）。

CREATE TABLE IF NOT EXISTS `wf_workflow_attention` (
  `id` BIGINT NOT NULL COMMENT '主键',
  `inst_id` BIGINT NOT NULL COMMENT '流程实例ID（对应 E9 requestid）',
  `user_id` BIGINT NOT NULL COMMENT '关注人ID（对应 E9 userid）',
  `user_type` INT DEFAULT 0 COMMENT '用户类型：0内部 1外部（对应 E9 usertype）',
  `operate_date` DATE DEFAULT NULL COMMENT '关注日期',
  `operate_time` DATETIME DEFAULT NULL COMMENT '关注时间',
  `tenant_id` VARCHAR(20) DEFAULT '000000' COMMENT '租户ID',
  `create_user` BIGINT DEFAULT NULL COMMENT '创建人ID',
  `create_dept` BIGINT DEFAULT NULL COMMENT '创建部门ID',
  `create_time` DATETIME DEFAULT NULL COMMENT '创建时间',
  `update_user` BIGINT DEFAULT NULL COMMENT '更新人ID',
  `update_time` DATETIME DEFAULT NULL COMMENT '更新时间',
  `status` INT NOT NULL DEFAULT 1 COMMENT '状态:1正常 0禁用',
  `is_deleted` TINYINT DEFAULT 0 COMMENT '是否已删除：1是 0否',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_wf_attention_inst_user` (`inst_id`, `user_id`),
  KEY `idx_wf_attention_user` (`user_id`, `is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程督办「我的关注」（对应 E9 workflow_attention）';

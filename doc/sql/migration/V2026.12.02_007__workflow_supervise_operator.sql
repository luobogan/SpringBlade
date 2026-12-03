-- -----------------------------------------------------------------------------
-- 迁移脚本：流程级「督办运行表」（对应 E9 WORKFLOW_SUPERVISEOPERATOR）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.02_007
-- 目标库    : blade
-- 影响表    : 新建 wf_supervise_operator（CREATE TABLE IF NOT EXISTS，天然幂等）
-- 变更类型  : DDL
-- 是否幂等  : 是
-- 回滚      : DROP TABLE wf_supervise_operator;
--
-- 背景
--   E9 的「流程督办」与「公文督办」是两套独立机制：
--     · 流程督办：路径设置 → 高级设置 → 督办设置（配置表 workflow_urgerdetail）
--                 → 运行表 WORKFLOW_SUPERVISEOPERATOR → 督办中心列表
--     · 公文督办：公文督办设置（odoc_supervisesetting）→ 运行表 odoc_superviseinfo
--   本项目此前的实现复用了公文督办的运行表 wf_odoc_supervise，导致两套语义混淆
--   （公文督办允许人工发起、带「办理期限」；流程督办完全由路径配置自动生成、无期限）。
--   本脚本建立流程督办自己的运行表，字段与 E9 WORKFLOW_SUPERVISEOPERATOR 对齐：
--     REQUESTID/WORKFLOWID/USERID/NODEID/NODETYPE/LOGTYPE/RECEIVEDATE/RECEIVETIME
--   其中 LOGTYPE='s' 表示该督办人已督办（E9 DoSuperviseCmd 成功后回写），
--   督办中心据此区分「未督办 / 已督办」页签。

CREATE TABLE IF NOT EXISTS `wf_supervise_operator` (
  `id` BIGINT NOT NULL COMMENT '主键',
  `instance_id` BIGINT NOT NULL COMMENT '流程实例ID（对应 E9 REQUESTID）',
  `def_id` BIGINT NOT NULL COMMENT '流程定义ID（对应 E9 WORKFLOWID）',
  `supervisor_id` BIGINT NOT NULL COMMENT '督办人用户ID（对应 E9 USERID）',
  `supervisor_type` INT DEFAULT 0 COMMENT '督办人类型（对应 E9 USERTYPE）：0人员',
  `starter_id` BIGINT DEFAULT NULL COMMENT '被督办人（流程发起人）ID',
  `node_key` VARCHAR(64) DEFAULT NULL COMMENT '计算督办人时所在节点（对应 E9 NODEID）',
  `node_type` INT DEFAULT NULL COMMENT '节点类型（对应 E9 NODETYPE）',
  `group_detail_id` BIGINT DEFAULT NULL COMMENT '督办者配置行ID（对应 E9 GROUPDETAILID，指向 wf_supervise_config.id）',
  `log_type` VARCHAR(8) DEFAULT NULL COMMENT '督办留痕（对应 E9 LOGTYPE）：s=已督办；空=未督办',
  `receive_date` DATE DEFAULT NULL COMMENT '接收日期（对应 E9 RECEIVEDATE）',
  `receive_time` DATETIME DEFAULT NULL COMMENT '接收时间（对应 E9 RECEIVETIME）',
  `last_remind_time` DATETIME DEFAULT NULL COMMENT '最近催办提醒时间',
  `remark` VARCHAR(500) DEFAULT NULL COMMENT '备注',
  `is_test` TINYINT DEFAULT 0 COMMENT '测试态标记 1=测试产生',
  `tenant_id` VARCHAR(20) DEFAULT '000000' COMMENT '租户ID',
  `create_user` BIGINT DEFAULT NULL COMMENT '创建人ID',
  `create_dept` BIGINT DEFAULT NULL COMMENT '创建部门ID',
  `create_time` DATETIME DEFAULT NULL COMMENT '创建时间',
  `update_user` BIGINT DEFAULT NULL COMMENT '更新人ID',
  `update_time` DATETIME DEFAULT NULL COMMENT '更新时间',
  `is_deleted` TINYINT DEFAULT 0 COMMENT '是否已删除：1是 0否',
  `status` INT NOT NULL DEFAULT 1 COMMENT '状态:1正常 0禁用',
  PRIMARY KEY (`id`),
  KEY `idx_sup_op_inst` (`instance_id`, `is_deleted`),
  KEY `idx_sup_op_user` (`supervisor_id`, `is_deleted`, `log_type`),
  KEY `idx_sup_op_starter` (`starter_id`, `is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程级督办运行记录（对应 E9 WORKFLOW_SUPERVISEOPERATOR）';

-- =============================================================================
-- 迁移脚本：流程节点配置变更审计留痕
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.08_001
-- 目标库    : blade
-- 影响表    : wf_node_config_audit（新建）
-- 变更类型  : CREATE TABLE IF NOT EXISTS（幂等，可重复执行）
-- 是否丢数据: 否
-- 回滚脚本  : DROP TABLE IF EXISTS `wf_node_config_audit`;
--
-- 说明
--   dev 不跑自动迁移，本脚本必须手工执行后，节点配置变更日志功能才可用。
--   审计写入点收敛在 WfDefinitionServiceImpl.saveBpmn 的节点 upsert/删除循环，
--   覆盖新增/改名/改类型/改会签/改排序/删除/复活，以及 ext_json 配置变化。
-- =============================================================================

USE `blade`;

CREATE TABLE IF NOT EXISTS `wf_node_config_audit` (
  `id` bigint unsigned NOT NULL COMMENT '主键（雪花ID）',
  `def_id` bigint unsigned NOT NULL COMMENT '流程定义ID',
  `node_key` varchar(64) NOT NULL COMMENT '节点Key',
  `node_name` varchar(200) DEFAULT NULL COMMENT '节点名称（变更后）',
  `action` varchar(32) NOT NULL COMMENT '动作：CREATE/UPDATE/DELETE/RESTORE',
  `change_summary` varchar(500) DEFAULT NULL COMMENT '人类可读变更摘要',
  `before_json` text COMMENT '变更前配置快照（节点基础属性 + extJson）',
  `after_json` text COMMENT '变更后配置快照',
  `bpmn_revision` bigint DEFAULT NULL COMMENT '草稿修订号（对齐 wf_process_definition.draft_revision）',
  `operator_id` bigint DEFAULT NULL COMMENT '操作人ID',
  `operator_name` varchar(64) DEFAULT NULL COMMENT '操作人账号',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000' COMMENT '租户ID',
  `create_user` bigint DEFAULT NULL COMMENT '创建人',
  `create_dept` bigint DEFAULT NULL COMMENT '创建部门',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_user` bigint DEFAULT NULL COMMENT '修改人',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  `status` int NOT NULL DEFAULT '1' COMMENT '状态:1正常 0禁用',
  `is_deleted` int NOT NULL DEFAULT '0' COMMENT '逻辑删除',
  PRIMARY KEY (`id`),
  KEY `idx_def_node` (`def_id`, `node_key`),
  KEY `idx_def_time` (`def_id`, `create_time`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='流程节点配置变更审计日志';

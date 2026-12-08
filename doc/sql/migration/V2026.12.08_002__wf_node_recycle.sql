-- =============================================================================
-- 迁移脚本：流程节点回收站（删除节点配置快照）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.08_002
-- 目标库    : blade
-- 影响表    : wf_node_recycle（新建）
-- 变更类型  : CREATE TABLE IF NOT EXISTS（幂等，可重复执行）
-- 是否丢数据: 否
-- 回滚脚本  : DROP TABLE IF EXISTS `wf_node_recycle`;
--
-- 说明
--   dev 不跑自动迁移，本脚本必须手工执行后，节点回收站功能才可用。
--   当前 BPMN 是节点可见性的唯一权威源，单纯在 wf_process_node 标 is_deleted 无法阻止
--   运行期读到节点；因此回收站采用「快照表」方案——保存删除前的完整配置 JSON，
--   恢复时由前端重建画布节点形状 + 快照 wf: 扩展写回 BPMN，不碰引擎内部。
-- =============================================================================

USE `blade`;

CREATE TABLE IF NOT EXISTS `wf_node_recycle` (
  `id` bigint unsigned NOT NULL COMMENT '主键（雪花ID）',
  `def_id` bigint unsigned NOT NULL COMMENT '流程定义ID',
  `node_key` varchar(64) NOT NULL COMMENT '节点Key',
  `node_name` varchar(200) DEFAULT NULL COMMENT '节点名称',
  `node_type` tinyint DEFAULT NULL COMMENT '节点类型',
  `sort_order` int DEFAULT NULL COMMENT '原排序',
  `snapshot_json` text COMMENT '删除前完整配置快照（节点属性 + extJson + 操作者 + 权限）',
  `bpmn_revision` bigint DEFAULT NULL COMMENT '删除时草稿修订号',
  `operator_id` bigint DEFAULT NULL COMMENT '删除操作人ID',
  `operator_name` varchar(64) DEFAULT NULL COMMENT '删除操作人账号',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000' COMMENT '租户ID',
  `create_user` bigint DEFAULT NULL COMMENT '创建人',
  `create_dept` bigint DEFAULT NULL COMMENT '创建部门',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '删除时间',
  `update_user` bigint DEFAULT NULL COMMENT '修改人',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  `status` int NOT NULL DEFAULT '1' COMMENT '状态:1在回收站 0已恢复/已清除',
  `is_deleted` int NOT NULL DEFAULT '0' COMMENT '逻辑删除（purge 时使用）',
  PRIMARY KEY (`id`),
  KEY `idx_def_node` (`def_id`, `node_key`),
  KEY `idx_def_time` (`def_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='流程节点回收站（删除节点配置快照）';

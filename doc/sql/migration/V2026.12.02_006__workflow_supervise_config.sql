-- -----------------------------------------------------------------------------
-- 迁移脚本：流程级「督办者设置」（对应 E9 workflow_urgerdetail）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.02_006
-- 目标库    : blade（真实 dev 库名是 blade）
-- 影响表    : 新建 wf_supervise_config（CREATE TABLE IF NOT EXISTS，天然幂等）
-- 变更类型  : DDL
-- 是否幂等  : 是
-- 回滚      : DROP TABLE wf_supervise_config;
--
-- 背景
--   E9 的「督办设置」（路径设置 → 高级设置 → 督办设置）不是手写文本，而是一组
--   结构化的「督办者设置」行：每行 = 类型 + 对象 + 范围 + 条件 (+ 可选强制收回)。
--   其运行期语义是：流程每推进一个节点，就按这些行重新算一遍「谁是本单的督办人」，
--   写入运行表（E9: WORKFLOW_SUPERVISEOPERATOR），供督办中心自动列出。
--
--   本项目此前只有 advanced_settings.superviseSet（textarea 手填）且无运行时消费方，
--   督办记录只能手工输入 19 位实例 ID 发起 —— 语义与 E9 差距很大。
--   本脚本建立「流程级督办者配置」的事实源表，字段与 wf_node_operator 对齐，
--   以便直接复用 WfOperatorResolver 的类型解析能力（人员/部门/角色/岗位/所有人/
--   创建人/创建人上级/本部门/字段类/组织矩阵）。

CREATE TABLE IF NOT EXISTS `wf_supervise_config` (
  `id` BIGINT NOT NULL COMMENT '主键',
  `def_id` BIGINT NOT NULL COMMENT '流程定义ID',
  `op_type` INT NOT NULL COMMENT '督办者类型：3人员 1部门 2角色 58岗位 4所有人 17创建人本人 18创建人上级 19本部门 5字段-人员 42字段-部门 43字段-角色 99组织矩阵',
  `obj_id` VARCHAR(500) DEFAULT NULL COMMENT '对象ID串（逗号分隔）；字段类为字段名；矩阵为 matrixId',
  `bhxj` INT DEFAULT 0 COMMENT '范围：0本部 1含下级 2含上级 3逐级向上',
  `level_min` INT DEFAULT NULL COMMENT '安全级别下界',
  `level_max` INT DEFAULT NULL COMMENT '安全级别上界',
  `condition_json` TEXT COMMENT '生效条件（可视化规则 JSON，结构同 wf_node_operator.condition_json）',
  `matrix_json` TEXT COMMENT '组织矩阵配置（op_type=99 时使用）',
  `is_force_recall` TINYINT DEFAULT 0 COMMENT '允许强制收回：1是 0否',
  `enabled` TINYINT DEFAULT 1 COMMENT '是否启用：1启用 0停用',
  `sort_no` INT DEFAULT 0 COMMENT '排序号',
  `remark` VARCHAR(500) DEFAULT NULL COMMENT '备注',
  `tenant_id` VARCHAR(20) DEFAULT '000000' COMMENT '租户ID',
  `create_user` BIGINT DEFAULT NULL COMMENT '创建人ID',
  `create_dept` BIGINT DEFAULT NULL COMMENT '创建部门ID',
  `create_time` DATETIME DEFAULT NULL COMMENT '创建时间',
  `update_user` BIGINT DEFAULT NULL COMMENT '更新人ID',
  `update_time` DATETIME DEFAULT NULL COMMENT '更新时间',
  `is_deleted` TINYINT DEFAULT 0 COMMENT '是否已删除：1是 0否',
  `status` INT NOT NULL DEFAULT 1 COMMENT '状态:1正常 0禁用',
  PRIMARY KEY (`id`),
  KEY `idx_sup_cfg_def` (`def_id`, `is_deleted`),
  KEY `idx_sup_cfg_sort` (`def_id`, `sort_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程级督办者设置（对应 E9 workflow_urgerdetail）';

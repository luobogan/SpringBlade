-- =============================================================================
-- 迁移脚本 005：流程编号权限按钮 + 编号操作业务日志
-- -----------------------------------------------------------------------------
-- 目标库    : blade
-- 影响表    : wf_number_biz_log（新建）、blade_menu（权限按钮 3）、blade_role_menu（授权）
-- 变更类型  : DDL + DML
-- 是否幂等  : 是（CREATE TABLE IF NOT EXISTS；菜单/授权按 code/menu_id+role_id 判存在）
--
-- 权限口径（与 E9 operateLevel 对齐）：
--   -1 无权限：非 workflow / administrator 角色
--    0 查看   ：workflow / administrator
--    1 编辑   ：workflow / administrator
--    2 完全控制：administrator
-- 权限串：StartCode:Maintenance / ReservedCode:Maintenance / FLOWCODE:All
-- =============================================================================

USE `blade`;

CREATE TABLE IF NOT EXISTS `wf_number_biz_log` (
  `id` BIGINT NOT NULL COMMENT '主键',
  `op_type` VARCHAR(32) NOT NULL COMMENT '操作类型：SEQ_SAVE/RESERVE_ADD/RESERVE_RELEASE/FORM_CHANGE',
  `biz_type` VARCHAR(32) DEFAULT NULL COMMENT '业务类型：NUMBER_SEQ/NUMBER_RESERVED/NUMBER_FORM',
  `biz_id` VARCHAR(64) DEFAULT NULL COMMENT '业务ID',
  `detail` VARCHAR(1000) DEFAULT NULL COMMENT '操作明细',
  `operator_id` BIGINT DEFAULT NULL COMMENT '操作人ID',
  `operator_name` VARCHAR(64) DEFAULT NULL COMMENT '操作人姓名',
  `tenant_id` VARCHAR(64) DEFAULT NULL COMMENT '租户ID',
  `create_user` BIGINT DEFAULT NULL,
  `create_dept` BIGINT DEFAULT NULL,
  `create_time` DATETIME DEFAULT NULL,
  `update_user` BIGINT DEFAULT NULL,
  `update_time` DATETIME DEFAULT NULL,
  `status` INT DEFAULT NULL,
  `is_deleted` INT DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_wf_number_biz_log_op` (`op_type`, `create_time`),
  KEY `idx_wf_number_biz_log_biz` (`biz_type`, `biz_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='流程编号操作业务日志';

INSERT INTO `blade_menu`
  (`id`, `parent_id`, `code`, `name`, `alias`, `path`, `source`, `sort`,
   `category`, `action`, `is_open`, `is_component`, `remark`, `is_deleted`, `tenant_id`, `status`)
SELECT UUID_SHORT(),
       (SELECT `id` FROM `blade_menu` WHERE `code` = 'workflow_number_maintenance' AND `is_deleted` = 0 LIMIT 1),
       'start_code_maintenance', '起始编号维护权限', 'start_code_maintenance', NULL, 'api', 10,
       2, 1, 0, 0,
       'StartCode:Maintenance；操作级别 0 查看 / 1 编辑',
       0, '000000', 1
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM `blade_menu` WHERE `code` = 'start_code_maintenance' AND `is_deleted` = 0
);

INSERT INTO `blade_menu`
  (`id`, `parent_id`, `code`, `name`, `alias`, `path`, `source`, `sort`,
   `category`, `action`, `is_open`, `is_component`, `remark`, `is_deleted`, `tenant_id`, `status`)
SELECT UUID_SHORT(),
       (SELECT `id` FROM `blade_menu` WHERE `code` = 'workflow_number_maintenance' AND `is_deleted` = 0 LIMIT 1),
       'reserved_code_maintenance', '预留编号维护权限', 'reserved_code_maintenance', NULL, 'api', 11,
       2, 1, 0, 0,
       'ReservedCode:Maintenance；操作级别 0 查看 / 1 编辑',
       0, '000000', 1
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM `blade_menu` WHERE `code` = 'reserved_code_maintenance' AND `is_deleted` = 0
);

INSERT INTO `blade_menu`
  (`id`, `parent_id`, `code`, `name`, `alias`, `path`, `source`, `sort`,
   `category`, `action`, `is_open`, `is_component`, `remark`, `is_deleted`, `tenant_id`, `status`)
SELECT UUID_SHORT(),
       (SELECT `id` FROM `blade_menu` WHERE `code` = 'workflow_number_maintenance' AND `is_deleted` = 0 LIMIT 1),
       'flowcode_all', '流程编号完全控制', 'flowcode_all', NULL, 'api', 12,
       2, 1, 0, 0,
       'FLOWCODE:All；操作级别 2 完全控制（仅超级管理员）',
       0, '000000', 1
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM `blade_menu` WHERE `code` = 'flowcode_all' AND `is_deleted` = 0
);

INSERT INTO `blade_role_menu` (`id`, `menu_id`, `role_id`)
SELECT UUID_SHORT(), m.`id`, r.`id`
FROM `blade_menu` m
JOIN `blade_role` r ON r.`id` IN (4000000001, 4000000002) AND r.`is_deleted` = 0
WHERE m.`code` IN ('start_code_maintenance', 'reserved_code_maintenance')
  AND m.`is_deleted` = 0
  AND NOT EXISTS (
    SELECT 1 FROM `blade_role_menu` rm WHERE rm.`menu_id` = m.`id` AND rm.`role_id` = r.`id`
  );

INSERT INTO `blade_role_menu` (`id`, `menu_id`, `role_id`)
SELECT UUID_SHORT(), m.`id`, r.`id`
FROM `blade_menu` m
JOIN `blade_role` r ON r.`id` = 4000000002 AND r.`is_deleted` = 0
WHERE m.`code` = 'flowcode_all'
  AND m.`is_deleted` = 0
  AND NOT EXISTS (
    SELECT 1 FROM `blade_role_menu` rm WHERE rm.`menu_id` = m.`id` AND rm.`role_id` = r.`id`
  );

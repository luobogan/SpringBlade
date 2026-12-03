-- =============================================================================
-- 迁移脚本 004：流程编号「编号维护」独立入口
-- -----------------------------------------------------------------------------
-- 目标库    : blade（blade_menu / blade_role_menu 所在库）
-- 影响表    : blade_menu（父菜单 1 + 子菜单 2）、blade_role_menu（授权）
-- 变更类型  : DML
-- 是否幂等  : 是（按 code 判存在；授权按 menu_id + role_id 判存在）
--
-- 前端路由（src/app.tsx 菜单驱动）：
--   /odoc/numbermaintenance          -> pages/Odoc/NumberMaintenance/index.tsx
--   /odoc/numbermaintenance/start    -> pages/Odoc/NumberMaintenance/Start.tsx
--   /odoc/numbermaintenance/reserved -> pages/Odoc/NumberMaintenance/Reserved.tsx
--   目录名 NumberMaintenance 由 PAGE_DIR_ALIAS 登记，避免 toPascalCase 推成 Numbermaintenance。
--
-- 权限：超级管理员（4000000002）+ 流程管理员（4000000001）可见。
-- 回滚：
--   DELETE rm FROM blade_role_menu rm JOIN blade_menu m ON m.id = rm.menu_id
--    WHERE m.code IN ('workflow_number_maintenance','workflow_number_maintenance_start','workflow_number_maintenance_reserved');
--   DELETE FROM blade_menu
--    WHERE code IN ('workflow_number_maintenance','workflow_number_maintenance_start','workflow_number_maintenance_reserved');
-- =============================================================================

USE `blade`;

INSERT INTO `blade_menu`
  (`id`, `parent_id`, `code`, `name`, `alias`, `path`, `source`, `sort`,
   `category`, `action`, `is_open`, `is_component`, `remark`, `is_deleted`, `tenant_id`, `status`)
SELECT UUID_SHORT(), 0,
       'workflow_number_maintenance', '编号维护', 'workflow_number_maintenance',
       '/odoc/numbermaintenance', 'api', 65,
       1, 1, 0, 0,
       '跨流程维护流程编号的起始流水与预留编号',
       0, '000000', 1
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM `blade_menu` WHERE `code` = 'workflow_number_maintenance' AND `is_deleted` = 0
);

INSERT INTO `blade_menu`
  (`id`, `parent_id`, `code`, `name`, `alias`, `path`, `source`, `sort`,
   `category`, `action`, `is_open`, `is_component`, `remark`, `is_deleted`, `tenant_id`, `status`)
SELECT UUID_SHORT(),
       (SELECT `id` FROM `blade_menu` WHERE `code` = 'workflow_number_maintenance' AND `is_deleted` = 0 LIMIT 1),
       'workflow_number_maintenance_start', '起始编号维护', 'workflow_number_maintenance_start',
       '/odoc/numbermaintenance/start', 'api', 1,
       1, 1, 0, 0,
       '按维度维护各流程编号的起始流水',
       0, '000000', 1
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM `blade_menu` WHERE `code` = 'workflow_number_maintenance_start' AND `is_deleted` = 0
);

INSERT INTO `blade_menu`
  (`id`, `parent_id`, `code`, `name`, `alias`, `path`, `source`, `sort`,
   `category`, `action`, `is_open`, `is_component`, `remark`, `is_deleted`, `tenant_id`, `status`)
SELECT UUID_SHORT(),
       (SELECT `id` FROM `blade_menu` WHERE `code` = 'workflow_number_maintenance' AND `is_deleted` = 0 LIMIT 1),
       'workflow_number_maintenance_reserved', '预留编号维护', 'workflow_number_maintenance_reserved',
       '/odoc/numbermaintenance/reserved', 'api', 2,
       1, 1, 0, 0,
       '按流程维护预留编号，支持预览、新增与释放',
       0, '000000', 1
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM `blade_menu` WHERE `code` = 'workflow_number_maintenance_reserved' AND `is_deleted` = 0
);

INSERT INTO `blade_role_menu` (`id`, `menu_id`, `role_id`)
SELECT UUID_SHORT(), m.`id`, r.`id`
FROM `blade_menu` m
JOIN `blade_role` r ON r.`id` IN (4000000001, 4000000002) AND r.`is_deleted` = 0
WHERE m.`code` IN (
  'workflow_number_maintenance',
  'workflow_number_maintenance_start',
  'workflow_number_maintenance_reserved'
)
  AND m.`is_deleted` = 0
  AND NOT EXISTS (
    SELECT 1 FROM `blade_role_menu` rm WHERE rm.`menu_id` = m.`id` AND rm.`role_id` = r.`id`
  );

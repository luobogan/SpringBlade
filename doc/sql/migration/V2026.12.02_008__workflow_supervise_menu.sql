-- =============================================================================
-- 独立菜单：「流程督办」（流程督办中心）
--
-- 机制（与前端 app.tsx 菜单驱动路由一致）：
--   * 列表页（category=1）：组件路径 = ./pages/{Module}/{Page}/{Page}.tsx
--       -> /workflow/supervise  ->  Workflow/Supervise/Supervise.tsx
--     同时提供 ./pages/Workflow/Supervise/index.tsx 作为目录入口兜底。
--   * 菜单挂在「流程中心」（id=102072348252831767）下，与待办/已办/我的请求/流程监控同级。
--   * 后端接口：/api/blade-workflow/supervise/**（配置 / 列表 / 计数 / 督办 / 催办）。
--
-- 用途：对应 E9「路径设置 → 高级设置 → 督办设置」配置后产生的督办记录，
--       由流程运行时自动生成并在此列出（页签：全部/未督办/已督办/我被督办）。
--
-- 本脚本幂等：已存在则跳过。
-- =============================================================================

INSERT INTO `blade_menu`
  (`id`, `parent_id`, `code`, `name`, `alias`, `path`, `source`, `sort`, `category`, `action`, `is_open`, `is_component`, `remark`, `is_deleted`, `tenant_id`, `status`)
SELECT
  102131407593144321,                 -- id（唯一即可）
  102072348252831767,                 -- parent_id：流程中心 菜单 id
  'workflow_supervise', '流程督办', 'workflow_supervise', '/workflow/supervise', 'api', 6, 1, 1, 0, 1,
  '流程督办中心：督办者由流程「督办者设置」自动生成，督办人可催办或代替当前处理人推进流程', 0, '000000', 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `blade_menu` WHERE `code` = 'workflow_supervise' AND `is_deleted` = 0);

-- 授权给超级管理员与流程管理员（管理员默认可见全部菜单，此处仅确保流程管理员可用）
-- 注：blade_role_menu.id 无默认值，必须显式给 id。
INSERT INTO `blade_role_menu` (`id`, `role_id`, `menu_id`)
SELECT 102131407593144321 + r.seq, r.role_id, 102131407593144321
FROM (
    SELECT 4000000002 AS role_id, 1 AS seq UNION ALL SELECT 4000000001, 2
) r
WHERE NOT EXISTS (
    SELECT 1 FROM `blade_role_menu` rm WHERE rm.role_id = r.role_id AND rm.menu_id = 102131407593144321
);

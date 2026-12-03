-- =============================================================================
-- 迁移脚本：为指定管理员显式授予 workflow 角色（自定义动作高危接口门禁收紧后）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.03_002
-- 目标库    : blade
-- 影响表    : blade_user（role_id 逗号分隔字段）
-- 变更类型  : 幂等 UPDATE（已含角色则不动）
-- 是否丢数据: 否
-- 回滚脚本  : 见文件末尾
--
-- 背景
--   WfCustomActionController 已从「workflow OR administrator」收紧为「仅 workflow」。
--   dev 沙箱里所有用户都带 administrator，为防止任意管理员在服务端编译执行 Java，
--   只有显式列入下方 ACCOUNTS 的账号才应被授予 workflow 角色。
--
-- ⚠️ 本脚本需人工确认账号清单后再执行；不要在共享环境上直接跑未审阅的清单。
-- =============================================================================

USE `blade`;

-- 目标角色（dev 实测：4000000001 = 流程管理员 / workflow）
SET @workflow_role = '4000000001';

-- 【按需修改】只允许这些账号使用「在线源码编译/审核」高危能力
SET @accounts = 'admin';

UPDATE `blade_user`
SET `role_id` = CASE
    WHEN `role_id` IS NULL OR `role_id` = '' THEN @workflow_role
    WHEN FIND_IN_SET(@workflow_role, `role_id`) > 0 THEN `role_id`
    ELSE CONCAT(`role_id`, ',', @workflow_role)
END
WHERE FIND_IN_SET(`account`, @accounts) > 0
  AND (role_id IS NULL OR FIND_IN_SET(@workflow_role, `role_id`) = 0);

SELECT id, account, name, role_id,
       FIND_IN_SET(@workflow_role, IFNULL(role_id, '')) > 0 AS has_workflow_role
FROM blade_user
WHERE FIND_IN_SET(`account`, @accounts) > 0;

-- 回滚脚本（人工执行；只移除本脚本追加的角色，不影响账号原有其它角色）：
-- UPDATE `blade_user`
-- SET `role_id` = TRIM(BOTH ',' FROM REPLACE(CONCAT(',', role_id, ','), CONCAT(',', '4000000001', ','), ','))
-- WHERE FIND_IN_SET(`account`, 'admin') > 0;

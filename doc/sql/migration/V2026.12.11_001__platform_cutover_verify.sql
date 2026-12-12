-- P4 灰度切流：平台租户 000000 → blade_platform 独立库 双读校验
-- 用法：分别在 blade 与 blade_platform 库执行，对比输出。
-- 本脚本不修改数据，仅校验。

USE blade;

SELECT '=== 主库 blade（tenant 000000）===' AS note;

SELECT 'blade_user' tbl, COUNT(*) c, COALESCE(MAX(id),0) mx FROM blade_user WHERE tenant_id='000000'
UNION ALL SELECT 'blade_dept', COUNT(*), COALESCE(MAX(id),0) FROM blade_dept WHERE tenant_id='000000'
UNION ALL SELECT 'blade_role', COUNT(*), COALESCE(MAX(id),0) FROM blade_role WHERE tenant_id='000000'
UNION ALL SELECT 'blade_post', COUNT(*), COALESCE(MAX(id),0) FROM blade_post WHERE tenant_id='000000'
UNION ALL SELECT 'wf_process_definition', COUNT(*), COALESCE(MAX(id),0) FROM wf_process_definition WHERE tenant_id='000000'
UNION ALL SELECT 'act_hi_procinst', COUNT(*), 0 FROM act_hi_procinst WHERE TENANT_ID_='000000'
UNION ALL SELECT 'act_ru_task', COUNT(*), 0 FROM act_ru_task WHERE TENANT_ID_='000000';

-- 全局共享表应两库完全一致（不按 tenant 过滤）
SELECT 'blade_menu' tbl, COUNT(*) c FROM blade_menu
UNION ALL SELECT 'blade_dict', COUNT(*) FROM blade_dict
UNION ALL SELECT 'blade_role_menu', COUNT(*) FROM blade_role_menu;

-- 在平台库执行同样查询：
--   sed 's/^USE blade;/USE blade_platform;/' 本文件 | mysql
-- 对比两组输出，行数/max_id 必须一致。

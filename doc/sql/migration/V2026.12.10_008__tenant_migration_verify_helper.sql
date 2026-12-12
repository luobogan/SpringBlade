-- T4-4 迁移校验辅助视图/过程（生产切流前双读一致性检查）
-- 本次不实际切流，仅提供可复用的校验工具。
-- 用法：迁移前后分别执行下面的校验 SELECT，对比行数/汇总/checksum。

USE blade;

-- 1) 关键租户表行数按 tenant_id 汇总（迁移前后对比）
DROP VIEW IF EXISTS v_tenant_migration_rowcount;
CREATE VIEW v_tenant_migration_rowcount AS
SELECT 'wf_process_definition' AS tbl, tenant_id, COUNT(*) AS cnt, MAX(id) AS max_id
  FROM wf_process_definition GROUP BY tenant_id
UNION ALL
SELECT 'wf_instance', tenant_id, COUNT(*), MAX(id) FROM wf_instance GROUP BY tenant_id
UNION ALL
SELECT 'form_structure_version', tenant_id, COUNT(*), MAX(id) FROM form_structure_version GROUP BY tenant_id
UNION ALL
SELECT 'modeinfo', tenant_id, COUNT(*), MAX(id) FROM modeinfo GROUP BY tenant_id;

-- 2) 校验示例（迁移前源库 / 目标库分别执行，对比结果）
-- SELECT * FROM v_tenant_migration_rowcount WHERE tenant_id='504270' ORDER BY tbl;

-- 3) ACT_* 引擎表按 TENANT_ID_ 汇总（流程数据完整性）
DROP VIEW IF EXISTS v_tenant_migration_act_rowcount;
CREATE VIEW v_tenant_migration_act_rowcount AS
SELECT 'ACT_HI_PROCINST' AS tbl, TENANT_ID_ AS tenant_id, COUNT(*) AS cnt
  FROM act_hi_procinst GROUP BY TENANT_ID_
UNION ALL
SELECT 'ACT_RU_TASK', TENANT_ID_, COUNT(*) FROM act_ru_task GROUP BY TENANT_ID_
UNION ALL
SELECT 'ACT_HI_TASKINST', TENANT_ID_, COUNT(*) FROM act_hi_taskinst GROUP BY TENANT_ID_;

SELECT 'migration verify helpers ready' AS result;

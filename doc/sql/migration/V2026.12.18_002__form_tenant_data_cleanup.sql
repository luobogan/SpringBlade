-- P-07：动态表单历史脏租户数据治理（审计 + 按创建人归属回填）
-- 适用范围：共享库 blade 中的动态主数据表 formtable_main_2（当前唯一存在脏租户行的动态表）。
-- 执行前备份：
--   mysqldump -uroot -p blade formtable_main_2 > formtable_main_2_before_cleanup.sql
-- 规则：仅回填「创建人在 blade_user 中存在且其 tenant_id 为有效租户」的行；
--       无法追溯的行不做猜测归属，应进入隔离/人工确认（本库当前无此类行）。
-- 可重复执行：审计表 UK(table_name,row_id) 防重复；UPDATE 仅处理仍为脏值的行。

CREATE TABLE IF NOT EXISTS blade_form_tenant_cleanup_audit (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    table_name    VARCHAR(64)  NOT NULL COMMENT '动态表名',
    row_id        BIGINT       NOT NULL COMMENT '原始行ID',
    old_tenant_id VARCHAR(36)  NULL     COMMENT '清理前 tenant_id',
    new_tenant_id VARCHAR(36)  NOT NULL COMMENT '回填后 tenant_id',
    creator_id    BIGINT       NULL     COMMENT '创建人ID(modedatacreator)',
    reason        VARCHAR(255) NOT NULL COMMENT '回填依据',
    backup_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_form_cleanup_row (table_name, row_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='动态表单脏租户数据清理审计';

INSERT IGNORE INTO blade_form_tenant_cleanup_audit
    (table_name, row_id, old_tenant_id, new_tenant_id, creator_id, reason)
SELECT 'formtable_main_2', f.id, f.tenant_id, u.tenant_id, f.modedatacreator,
       CONCAT('creator ', f.modedatacreator, ' belongs to tenant ', u.tenant_id)
FROM formtable_main_2 f
JOIN blade_user u ON u.id = f.modedatacreator
JOIN blade_tenant t ON t.tenant_id = u.tenant_id
WHERE (f.tenant_id IS NULL OR f.tenant_id = ''
       OR f.tenant_id COLLATE utf8mb4_general_ci NOT IN (SELECT tenant_id FROM blade_tenant))
  AND u.tenant_id IS NOT NULL AND u.tenant_id <> ''
  AND NOT (f.tenant_id COLLATE utf8mb4_general_ci <=> u.tenant_id);

UPDATE formtable_main_2 f
JOIN blade_form_tenant_cleanup_audit a
  ON a.table_name = 'formtable_main_2' AND a.row_id = f.id
SET f.tenant_id = a.new_tenant_id
WHERE (f.tenant_id IS NULL OR f.tenant_id = ''
       OR f.tenant_id COLLATE utf8mb4_general_ci NOT IN (SELECT tenant_id FROM blade_tenant))
  AND (f.tenant_id COLLATE utf8mb4_general_ci <=> a.old_tenant_id
       OR f.tenant_id COLLATE utf8mb4_general_ci = a.old_tenant_id);

-- 校验（应返回 0）：
-- SELECT COUNT(*) FROM formtable_main_2
--  WHERE tenant_id IS NULL OR tenant_id = ''
--     OR tenant_id NOT IN (SELECT tenant_id FROM blade_tenant);
-- 审计明细：
-- SELECT * FROM blade_form_tenant_cleanup_audit WHERE table_name='formtable_main_2';

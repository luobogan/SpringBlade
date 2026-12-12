-- 修复新实体表缺失 BaseEntity/TenantEntity 审计列导致的 500
-- 根因：实体继承 TenantEntity（BaseEntity），MP 生成的 SELECT 包含
--   id/create_user/create_dept/create_time/update_user/update_time/status/is_deleted，
--   但建表时未全部包含 create_dept 等列 → SQLSyntaxErrorException: Unknown column 'create_dept'。
-- 幂等：information_schema 判断列存在则跳过。

USE blade;

DELIMITER $$

DROP PROCEDURE IF EXISTS blade_add_audit_col$$
CREATE PROCEDURE blade_add_audit_col(IN p_table VARCHAR(64), IN p_col VARCHAR(64), IN p_def VARCHAR(128))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA='blade' AND TABLE_NAME=p_table AND COLUMN_NAME=p_col) THEN
    SET @sql = CONCAT('ALTER TABLE ', p_table, ' ADD COLUMN ', p_col, ' ', p_def, ', ALGORITHM=INSTANT');
    PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
    SELECT CONCAT('ADDED ', p_table, '.', p_col) AS result;
  END IF;
END$$

DELIMITER ;

-- 继承 BaseEntity/TenantEntity 的实体表：补齐 create_dept（其余列大多已有）
CALL blade_add_audit_col('blade_tenant_feature_config', 'create_dept', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_template_package', 'create_dept', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_template_subscription', 'create_dept', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_exchange_agreement', 'create_dept', 'BIGINT DEFAULT NULL');

-- 以下表将来若接入继承 BaseEntity 的实体，预先补齐（无副作用）
CALL blade_add_audit_col('blade_tenant_datasource', 'create_user', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_datasource', 'create_dept', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_datasource', 'update_user', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_exchange_record', 'create_dept', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_exchange_record', 'update_user', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_exchange_log', 'create_user', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_exchange_log', 'create_dept', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_exchange_log', 'update_user', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_exchange_log', 'update_time', 'DATETIME DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_feature_config_history', 'create_user', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_feature_config_history', 'create_dept', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_feature_config_history', 'update_user', 'BIGINT DEFAULT NULL');
CALL blade_add_audit_col('blade_tenant_feature_config_history', 'update_time', 'DATETIME DEFAULT NULL');

DROP PROCEDURE IF EXISTS blade_add_audit_col;

SELECT TABLE_NAME,
       MAX(COLUMN_NAME='create_user') cu, MAX(COLUMN_NAME='create_dept') cd,
       MAX(COLUMN_NAME='update_user') uu, MAX(COLUMN_NAME='update_time') ut
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA='blade' AND TABLE_NAME IN
 ('blade_tenant_feature_config','blade_template_package','blade_template_subscription','blade_tenant_exchange_agreement')
GROUP BY TABLE_NAME;

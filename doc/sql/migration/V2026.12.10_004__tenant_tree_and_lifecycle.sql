-- T2-1 租户树与生命周期字段
-- 目标：blade_tenant 从平表升级为租户树，支持 SHARED/DEDICATED 数据模式与数据源路由键。
-- 幂等：通过 information_schema 判断列/索引是否存在；已存在跳过。
-- 存量 10 个租户默认 parent_id=0、level=1、type=COMPANY、data_mode=SHARED。

USE blade;

DELIMITER $$

DROP PROCEDURE IF EXISTS blade_add_tenant_col$$
CREATE PROCEDURE blade_add_tenant_col(IN p_col VARCHAR(64), IN p_def VARCHAR(512))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA='blade' AND TABLE_NAME='blade_tenant' AND COLUMN_NAME=p_col) THEN
    SET @sql = CONCAT('ALTER TABLE blade_tenant ADD COLUMN ', p_col, ' ', p_def, ', ALGORITHM=INSTANT');
    PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
    SELECT CONCAT('ADDED blade_tenant.', p_col) AS result;
  ELSE
    SELECT CONCAT('SKIP  blade_tenant.', p_col) AS result;
  END IF;
END$$

DELIMITER ;

CALL blade_add_tenant_col('parent_id',     'BIGINT NOT NULL DEFAULT 0 COMMENT ''父租户ID，0=根租户''');
CALL blade_add_tenant_col('tenant_path',   'VARCHAR(512) NOT NULL DEFAULT '''' COMMENT ''租户层级路径 /root/child/...''');
CALL blade_add_tenant_col('tenant_level',  'INT NOT NULL DEFAULT 1 COMMENT ''租户层级，根=1''');
CALL blade_add_tenant_col('tenant_type',   'VARCHAR(32) NOT NULL DEFAULT ''COMPANY'' COMMENT ''租户类型 COMPANY/DEPARTMENT/BU''');
CALL blade_add_tenant_col('data_mode',     'VARCHAR(32) NOT NULL DEFAULT ''SHARED'' COMMENT ''数据模式 SHARED/DEDICATED/PLATFORM''');
CALL blade_add_tenant_col('datasource_key','VARCHAR(64) DEFAULT NULL COMMENT ''专属数据源路由键（DEDICATED 时必填）''');

DROP PROCEDURE IF EXISTS blade_add_tenant_col;

-- 索引：父租户查询、路径前缀查询、数据模式筛选
DELIMITER $$

DROP PROCEDURE IF EXISTS blade_add_tenant_idx$$
CREATE PROCEDURE blade_add_tenant_idx(IN p_idx VARCHAR(64), IN p_cols VARCHAR(256))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA='blade' AND TABLE_NAME='blade_tenant' AND INDEX_NAME=p_idx) THEN
    SET @sql = CONCAT('ALTER TABLE blade_tenant ADD INDEX ', p_idx, ' (', p_cols, ')');
    PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
    SELECT CONCAT('ADDED INDEX blade_tenant.', p_idx) AS result;
  ELSE
    SELECT CONCAT('SKIP  INDEX blade_tenant.', p_idx) AS result;
  END IF;
END$$

DELIMITER ;

CALL blade_add_tenant_idx('idx_tenant_parent', 'parent_id');
CALL blade_add_tenant_idx('idx_tenant_path', 'tenant_path(191)');
CALL blade_add_tenant_idx('idx_tenant_data_mode', 'data_mode');

DROP PROCEDURE IF EXISTS blade_add_tenant_idx;

-- 存量数据初始化
UPDATE blade_tenant SET parent_id=0 WHERE parent_id IS NULL;
UPDATE blade_tenant SET tenant_level=1 WHERE tenant_level IS NULL OR tenant_level<1;
UPDATE blade_tenant SET tenant_type='COMPANY' WHERE tenant_type IS NULL OR tenant_type='';
UPDATE blade_tenant SET data_mode='SHARED' WHERE data_mode IS NULL OR data_mode='';
UPDATE blade_tenant SET tenant_path=CONCAT('/', tenant_id) WHERE tenant_path IS NULL OR tenant_path='';

SELECT tenant_id, tenant_name, parent_id, tenant_path, tenant_level, data_mode FROM blade_tenant ORDER BY id LIMIT 12;

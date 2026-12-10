-- 补齐 blade 库中缺少 tenant_id 的业务表。
-- 范围：非 act_/flw_ 引擎表、物理 BASE TABLE。
-- 说明：Flowable / Flw 引擎表使用 TENANT_ID_（大写下划线），不重复添加 tenant_id。
-- 幂等：列或索引已存在则跳过。

DROP PROCEDURE IF EXISTS p_add_tenant_id_backfill;

DELIMITER $$

CREATE PROCEDURE p_add_tenant_id_backfill()
BEGIN
    DECLARE done INT DEFAULT 0;
    DECLARE tname VARCHAR(128);
    DECLARE col_count INT DEFAULT 0;
    DECLARE idx_count INT DEFAULT 0;
    DECLARE cur CURSOR FOR
        SELECT TABLE_NAME
        FROM information_schema.TABLES t
        WHERE t.TABLE_SCHEMA = DATABASE()
          AND t.TABLE_TYPE = 'BASE TABLE'
          AND t.TABLE_NAME NOT LIKE 'act\_%'
          AND t.TABLE_NAME NOT LIKE 'flw\_%'
          AND NOT EXISTS (
              SELECT 1
              FROM information_schema.COLUMNS c
              WHERE c.TABLE_SCHEMA = DATABASE()
                AND c.TABLE_NAME = t.TABLE_NAME
                AND c.COLUMN_NAME = 'tenant_id'
          )
          AND t.TABLE_NAME IN (
              'addresses', 'blade_client', 'blade_code', 'blade_datasource',
              'blade_dict', 'blade_package_menu', 'blade_param', 'blade_region',
              'blade_report_file', 'blade_role_menu', 'blade_role_scope', 'blade_scope_api',
              'formtable_main_2', 'formtable_main_2_dt1', 'formtable_main_2_dt2',
              'formtable_main_2_dt3', 'formtable_main_2_dt4', 'formtable_main_2_dt5',
              'formtable_main_2_dt6', 'formtable_main_2_dt7', 'id_renumber_mapping',
              'imagefile', 'mailresourcefile', 'mall_addresses', 'mall_admin',
              'mall_admin_role_backup', 'mall_admin_role_migration',
              'mall_permission_backup', 'mall_product_channel', 'mall_role_backup',
              'mall_role_menu_migration', 'mall_role_permission_backup',
              'mode_form_field_extend', 'mode_form_field_option', 'user_id_mapping',
              'wf_travel_finance_event', 'wf_travel_finance_item',
              'wf_travel_finance_payment', 'wf_travel_finance_projection',
              'wf_travel_finance_receipt', 'wf_travel_finance_reimburse',
              'workflow_formula'
          )
        ORDER BY TABLE_NAME;
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;

    OPEN cur;
    read_loop: LOOP
        FETCH cur INTO tname;
        IF done = 1 THEN
            LEAVE read_loop;
        END IF;

        SELECT COUNT(*) INTO col_count
        FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = tname
          AND COLUMN_NAME = 'tenant_id';

        IF col_count = 0 THEN
            SET @sql = CONCAT(
                'ALTER TABLE `', tname,
                '` ADD COLUMN `tenant_id` VARCHAR(36) NOT NULL DEFAULT ''000000'' COMMENT ''租户ID'''
            );
            PREPARE stmt FROM @sql;
            EXECUTE stmt;
            DEALLOCATE PREPARE stmt;
        END IF;

        SELECT COUNT(*) INTO idx_count
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = tname
          AND INDEX_NAME = CONCAT('idx_', tname, '_tenant_id');

        IF idx_count = 0 THEN
            SET @sql = CONCAT(
                'ALTER TABLE `', tname,
                '` ADD INDEX `idx_', tname, '_tenant_id` (`tenant_id`)'
            );
            PREPARE stmt FROM @sql;
            EXECUTE stmt;
            DEALLOCATE PREPARE stmt;
        END IF;
    END LOOP;
    CLOSE cur;
END$$

DELIMITER ;

CALL p_add_tenant_id_backfill();
DROP PROCEDURE IF EXISTS p_add_tenant_id_backfill;

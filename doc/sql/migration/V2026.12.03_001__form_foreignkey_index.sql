-- 表单开发：外键配置表 + 索引配置表（参考 JeeLowCode lowcode_dbform 系列表）
-- 说明：本项目未启用 Flyway，需手动执行本脚本。

CREATE TABLE IF NOT EXISTS `lowcode_dbform_field_foreignkey` (
  `id` bigint NOT NULL COMMENT '主键ID（雪花）',
  `tenant_id` varchar(12) DEFAULT '000000' COMMENT '租户编号',
  `create_user` bigint DEFAULT NULL COMMENT '创建人',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `create_dept` bigint DEFAULT NULL COMMENT '创建部门',
  `update_user` bigint DEFAULT NULL COMMENT '更新人',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  `is_deleted` int DEFAULT 0 COMMENT '是否删除（0否 1是）',
  `dbform_id` bigint DEFAULT NULL COMMENT '表单ID（workflow_bill.id）',
  `detail_table` int DEFAULT 0 COMMENT '所属表：0主表，>0明细表序号',
  `field_code` varchar(64) DEFAULT NULL COMMENT '外键字段编码',
  `main_table` varchar(255) DEFAULT NULL COMMENT '外键主表名',
  `main_field` varchar(255) DEFAULT NULL COMMENT '外键主键字段',
  PRIMARY KEY (`id`),
  KEY `ind_dbformid` (`dbform_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='表单开发-外键配置';

-- 兼容已创建的旧版本：补 status 列
SET @v_col := (
  SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lowcode_dbform_field_foreignkey' AND COLUMN_NAME = 'status'
);
SET @v_sql := IF(@v_col = 0,
  'ALTER TABLE `lowcode_dbform_field_foreignkey` ADD COLUMN `status` int DEFAULT 1 COMMENT ''状态（1正常 0禁用 -1已删除）'' AFTER `is_deleted`',
  'SELECT 1'
);
PREPARE stmt FROM @v_sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 已有 lowcode_dbform_index 表补 detail_table 列（幂等）
SET @v_col := (
  SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lowcode_dbform_index' AND COLUMN_NAME = 'detail_table'
);
SET @v_sql := IF(@v_col = 0,
  'ALTER TABLE `lowcode_dbform_index` ADD COLUMN `detail_table` int DEFAULT 0 COMMENT ''所属表：0主表，>0明细表序号'' AFTER `dbform_id`',
  'SELECT 1'
);
PREPARE stmt FROM @v_sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 历史导入表缺少 status 列（与逻辑删除查询条件一致）
SET @v_col := (
  SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lowcode_dbform_index' AND COLUMN_NAME = 'status'
);
SET @v_sql := IF(@v_col = 0,
  'ALTER TABLE `lowcode_dbform_index` ADD COLUMN `status` int DEFAULT 1 COMMENT ''状态（1正常 0禁用 -1已删除）'' AFTER `is_deleted`',
  'SELECT 1'
);
PREPARE stmt FROM @v_sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

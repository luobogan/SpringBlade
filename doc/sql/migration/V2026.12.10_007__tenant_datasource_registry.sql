-- T4-1 数据源注册表（物理分库基础设施）
-- 对齐 E10：大客户独立数据库实例；本次所有业务租户仍 SHARED，仅平台租户规划 platform_ds（不实际切流）。
-- 密码不明文存表：只存配置引用键（secret_key_ref），真实凭据在 Nacos/环境变量。

USE blade;

CREATE TABLE IF NOT EXISTS blade_tenant_datasource (
  id              BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  datasource_key  VARCHAR(64) NOT NULL COMMENT '逻辑数据源键（default/platform_ds/tenant_xxx）',
  tenant_id       VARCHAR(64) DEFAULT NULL COMMENT '绑定租户（NULL=共享）',
  data_mode       VARCHAR(32) NOT NULL COMMENT 'SHARED/DEDICATED/PLATFORM',
  jdbc_url_ref    VARCHAR(255) NOT NULL COMMENT 'Nacos/环境配置引用键（如 blade.datasource.dev.url）',
  secret_key_ref  VARCHAR(255) DEFAULT NULL COMMENT '凭据配置引用键（密码不明文存表）',
  driver_class    VARCHAR(128) DEFAULT 'com.mysql.cj.jdbc.Driver',
  status          TINYINT NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  remark          VARCHAR(255) DEFAULT NULL,
  create_time     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  is_deleted      INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_ds_key (datasource_key, is_deleted),
  KEY idx_ds_tenant (tenant_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户数据源注册表';

-- 初始化默认数据源与平台数据源（仅注册，不实际切流）
INSERT INTO blade_tenant_datasource(datasource_key, tenant_id, data_mode, jdbc_url_ref, secret_key_ref, remark)
VALUES
  ('default', NULL, 'SHARED', 'spring.datasource.url', 'spring.datasource.password', '默认共享库（全部业务租户当前使用）'),
  ('platform_ds', '000000', 'PLATFORM', 'blade.datasource.platform.url', 'blade.datasource.platform.password', '平台租户独立数据源（规划，未切流）')
ON DUPLICATE KEY UPDATE update_time = CURRENT_TIMESTAMP;

SELECT datasource_key, tenant_id, data_mode, jdbc_url_ref FROM blade_tenant_datasource ORDER BY id;

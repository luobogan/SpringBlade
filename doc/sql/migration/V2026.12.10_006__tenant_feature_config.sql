-- T3-4 租户级配置 / feature flag
-- 目标：版本化、灰度、回滚、审计；覆盖 Nacos 全局配置的租户级差异。
-- 说明：现有 blade_param 仅支持 key/value + tenant_id，无版本/灰度/审计；本表为增强层。
-- 幂等：CREATE TABLE IF NOT EXISTS + 索引内置。

USE blade;

CREATE TABLE IF NOT EXISTS blade_tenant_feature_config (
  id            BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  config_key    VARCHAR(128) NOT NULL COMMENT '配置键（如 captcha_mode）',
  tenant_id     VARCHAR(64) NOT NULL COMMENT '租户ID（* 表示全局默认）',
  config_value  VARCHAR(512) NOT NULL COMMENT '配置值',
  version       INT NOT NULL DEFAULT 1 COMMENT '版本号，每次变更+1',
  gray_ratio    INT NOT NULL DEFAULT 100 COMMENT '灰度比例 0-100（100=全量生效）',
  status        TINYINT NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  remark        VARCHAR(255) DEFAULT NULL,
  create_user   BIGINT DEFAULT NULL,
  create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_user   BIGINT DEFAULT NULL,
  update_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  is_deleted    INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_feature_key_tenant (config_key, tenant_id, is_deleted),
  KEY idx_feature_tenant (tenant_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户级功能配置（版本/灰度）';

CREATE TABLE IF NOT EXISTS blade_tenant_feature_config_history (
  id            BIGINT NOT NULL AUTO_INCREMENT,
  config_id     BIGINT NOT NULL COMMENT 'blade_tenant_feature_config.id',
  config_key    VARCHAR(128) NOT NULL,
  tenant_id     VARCHAR(64) NOT NULL,
  config_value  VARCHAR(512) NOT NULL,
  version       INT NOT NULL,
  gray_ratio    INT NOT NULL DEFAULT 100,
  change_type   VARCHAR(32) NOT NULL COMMENT 'CREATE/UPDATE/GRAY/ROLLBACK/DELETE',
  operator_id   BIGINT DEFAULT NULL,
  operator_name VARCHAR(64) DEFAULT NULL,
  changed_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_feature_hist (config_key, tenant_id, version),
  KEY idx_feature_hist_config (config_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户配置变更历史（支持回滚）';

SELECT 'feature_config tables ready' AS result;

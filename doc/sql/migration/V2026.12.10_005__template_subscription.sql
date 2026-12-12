-- T2-3 模板包发布/订阅/覆盖
-- 目标：主租户发布「流程+表单」模板包版本，子租户订阅后落到自己租户，不跨库直查、不复制源主键。
-- ID 策略：跨租户资源，使用 T0-4 Redis 按表发号（blade_id_sequence 追加这两张表）。

USE blade;

CREATE TABLE IF NOT EXISTS blade_template_package (
  id            BIGINT NOT NULL COMMENT '全局ID（Redis按表发号）',
  package_code  VARCHAR(100) NOT NULL COMMENT '模板包编码（跨版本稳定）',
  version       INT NOT NULL DEFAULT 1 COMMENT '版本号',
  package_name  VARCHAR(200) NOT NULL COMMENT '模板包名称',
  description   VARCHAR(500) DEFAULT NULL,
  -- 模板内容 JSON：{ defs:[{procKey,name,bpmnXml}], forms:[{formName,schema}] }
  content       MEDIUMTEXT COMMENT '模板内容（流程定义+表单结构，不含数据）',
  source_tenant VARCHAR(64) NOT NULL COMMENT '发布方租户',
  status        TINYINT NOT NULL DEFAULT 0 COMMENT '0草稿 1已发布 2已下线',
  published_at  DATETIME DEFAULT NULL,
  tenant_id     VARCHAR(64) NOT NULL DEFAULT '000000' COMMENT '发布方租户（MP隔离用，与 source_tenant 一致）',
  create_user   BIGINT DEFAULT NULL,
  create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_user   BIGINT DEFAULT NULL,
  update_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  is_deleted    INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_tpl_pkg_code_version (source_tenant, package_code, version, is_deleted),
  KEY idx_tpl_pkg_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='模板包版本（主租户发布）';

CREATE TABLE IF NOT EXISTS blade_template_subscription (
  id            BIGINT NOT NULL COMMENT '全局ID（Redis按表发号）',
  template_id   BIGINT NOT NULL COMMENT 'blade_template_package.id',
  target_tenant VARCHAR(64) NOT NULL COMMENT '订阅方租户',
  -- 下发后目标租户内的新ID映射 JSON：{defId:{old:new}, formId:{old:new}}
  id_mapping    TEXT COMMENT '源ID→目标租户新ID映射',
  status        TINYINT NOT NULL DEFAULT 0 COMMENT '0待下发 1已下发 2已覆盖 3失败',
  override_flag TINYINT NOT NULL DEFAULT 0 COMMENT '子租户是否可局部覆盖',
  last_error    VARCHAR(500) DEFAULT NULL,
  tenant_id     VARCHAR(64) NOT NULL DEFAULT '000000' COMMENT 'MP隔离用',
  create_user   BIGINT DEFAULT NULL,
  create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_user   BIGINT DEFAULT NULL,
  update_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  is_deleted    INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_tpl_sub (template_id, target_tenant, is_deleted),
  KEY idx_tpl_sub_tenant (target_tenant, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='模板包订阅关系';

-- 追加到 Redis 按表发号水位表（首次从 4000000035 起）
INSERT INTO blade_id_sequence(table_name, watermark, segment_size, remark)
VALUES
  ('blade_template_package', 4000000035, 1000, '模板包版本（跨租户）'),
  ('blade_template_subscription', 4000000035, 1000, '模板订阅（跨租户）')
ON DUPLICATE KEY UPDATE update_time = CURRENT_TIMESTAMP;

SELECT table_name, watermark FROM blade_id_sequence WHERE table_name LIKE 'blade_template%';

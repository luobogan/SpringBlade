-- T5-1 跨租户交换中心：协议 / 记录 / 日志
-- 设计：对齐 E10「数据交换中心（中转模式）」——跨租户操作不开放直连库，全部经交换协议+审计。
-- ID：三张表用 Redis 按表发号（T0-4 水位已预留 4000000035）。
-- 审计字段：tenantId/operatorId/operatorType/source/traceId（文档 §21.2）。

USE blade;

CREATE TABLE IF NOT EXISTS blade_tenant_exchange_agreement (
  id            BIGINT NOT NULL COMMENT '全局ID（Redis按表发号）',
  agreement_no  VARCHAR(64) NOT NULL COMMENT '协议编号（业务可读）',
  source_tenant VARCHAR(64) NOT NULL COMMENT '发起方租户',
  target_tenant VARCHAR(64) NOT NULL COMMENT '接收方租户',
  resource_type VARCHAR(64) NOT NULL COMMENT '资源类型 DOC/FORM/TEMPLATE/DATA',
  resource_ref  VARCHAR(256) NOT NULL COMMENT '资源引用（ID或路径）',
  direction     VARCHAR(32) NOT NULL COMMENT '方向 PUSH/PULL',
  status        TINYINT NOT NULL DEFAULT 0 COMMENT '0草稿 1待审批 2已生效 3已拒绝 4已撤销',
  idempotent_key VARCHAR(128) DEFAULT NULL COMMENT '幂等键（防重复提交）',
  remark        VARCHAR(500) DEFAULT NULL,
  tenant_id     VARCHAR(64) NOT NULL COMMENT 'MP隔离用（=source_tenant）',
  create_user   BIGINT DEFAULT NULL,
  create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_user   BIGINT DEFAULT NULL,
  update_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  is_deleted    INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_exchange_agreement_no (agreement_no, is_deleted),
  UNIQUE KEY uk_exchange_idem (source_tenant, target_tenant, idempotent_key, is_deleted),
  KEY idx_exchange_agreement_tenants (source_tenant, target_tenant, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跨租户交换协议';

CREATE TABLE IF NOT EXISTS blade_tenant_exchange_record (
  id            BIGINT NOT NULL COMMENT '全局ID（Redis按表发号）',
  agreement_id  BIGINT NOT NULL COMMENT '协议ID',
  source_tenant VARCHAR(64) NOT NULL,
  target_tenant VARCHAR(64) NOT NULL,
  resource_type VARCHAR(64) NOT NULL,
  resource_ref  VARCHAR(256) NOT NULL,
  action        VARCHAR(32) NOT NULL COMMENT 'PUSH/PULL/CONFIRM/REJECT/WITHDRAW',
  status        TINYINT NOT NULL DEFAULT 0 COMMENT '0待处理 1处理中 2成功 3失败 4已撤回',
  payload       MEDIUMTEXT COMMENT '交换载荷（结构JSON，不含敏感数据）',
  error_msg     VARCHAR(500) DEFAULT NULL,
  retry_count   INT NOT NULL DEFAULT 0,
  trace_id      VARCHAR(64) DEFAULT NULL COMMENT '链路追踪ID',
  operator_id   BIGINT DEFAULT NULL COMMENT '操作人ID',
  operator_type VARCHAR(32) DEFAULT NULL COMMENT 'USER/SYSTEM/ASYNC_SYSTEM',
  source        VARCHAR(32) DEFAULT NULL COMMENT 'TIMER/ASYNC_JOB/RETRY/EXCHANGE/API',
  tenant_id     VARCHAR(64) NOT NULL COMMENT 'MP隔离用',
  create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  is_deleted    INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_exchange_record_agree (agreement_id, status),
  KEY idx_exchange_record_tenants (source_tenant, target_tenant, status),
  KEY idx_exchange_record_trace (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跨租户交换记录';

CREATE TABLE IF NOT EXISTS blade_tenant_exchange_log (
  id            BIGINT NOT NULL COMMENT '全局ID（Redis按表发号）',
  record_id     BIGINT NOT NULL COMMENT '交换记录ID',
  step          VARCHAR(64) NOT NULL COMMENT 'CREATE/APPROVE/DELIVER/CONFIRM/REJECT/WITHDRAW/RETRY',
  from_status   TINYINT DEFAULT NULL,
  to_status     TINYINT DEFAULT NULL,
  operator_id   BIGINT DEFAULT NULL,
  operator_type VARCHAR(32) DEFAULT NULL COMMENT 'USER/SYSTEM/ASYNC_SYSTEM',
  source        VARCHAR(32) DEFAULT NULL COMMENT 'API/TIMER/ASYNC_JOB/RETRY',
  trace_id      VARCHAR(64) DEFAULT NULL,
  detail        VARCHAR(1000) DEFAULT NULL,
  tenant_id     VARCHAR(64) NOT NULL,
  create_user   BIGINT DEFAULT NULL,
  create_dept   BIGINT DEFAULT NULL,
  create_time   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_user   BIGINT DEFAULT NULL,
  update_time   DATETIME DEFAULT NULL,
  status        INT DEFAULT 1,
  is_deleted    INT DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_exchange_log_record (record_id, create_time),
  KEY idx_exchange_log_trace (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跨租户交换审计日志';

SELECT 'exchange center tables ready' AS result;

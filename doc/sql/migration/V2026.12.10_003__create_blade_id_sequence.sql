-- T0-4 ID 策略 A3：跨租户交换/模板发布/平台审计表号段发号 - 高水位表
-- 用途：Redis blade:id:seq:{table} 的兜底水位源；分库切流前初始化，禁止从 1 开始。
-- 水位口径：必须 >= 所有分片同表 MAX(id)，当前 dev 基准 4000000035（历史最大自增）。

USE blade;

CREATE TABLE IF NOT EXISTS blade_id_sequence (
  table_name     VARCHAR(128) NOT NULL COMMENT '表名',
  watermark      BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '已分配水位（Redis 不得回退到此值以下）',
  segment_size   INT NOT NULL DEFAULT 1000 COMMENT '每段大小',
  remark         VARCHAR(255) DEFAULT NULL,
  create_time    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (table_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跨租户全局ID高水位表（Redis按表发号兜底）';

-- 目标表清单（P0：跨租户交换/模板发布/平台审计；后续 P5 交换中心表追加）
-- 水位统一初始化为 4000000035，确保大于历史任何已用 ID
INSERT INTO blade_id_sequence(table_name, watermark, segment_size, remark)
VALUES
  ('wf_process_definition', 4000000035, 1000, '流程定义（模板发布跨租户复制）'),
  ('wf_instance',           4000000035, 1000, '流程实例（跨租户引用载体）'),
  ('blade_tenant_exchange_agreement', 4000000035, 1000, 'P5 交换协议（表待建）'),
  ('blade_tenant_exchange_record',    4000000035, 1000, 'P5 交换记录（表待建）'),
  ('blade_tenant_exchange_log',       4000000035, 1000, 'P5 交换审计（表待建）')
ON DUPLICATE KEY UPDATE update_time = CURRENT_TIMESTAMP;

SELECT table_name, watermark, segment_size FROM blade_id_sequence ORDER BY table_name;

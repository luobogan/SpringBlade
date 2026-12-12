-- P5: ExchangeRecord.idMapping 字段对应的数据库列（实体已加字段，建表时遗漏）
USE blade;

ALTER TABLE blade_tenant_exchange_record
  ADD COLUMN id_mapping TEXT DEFAULT NULL COMMENT '投递后源ID→目标新ID映射（P5）';

SELECT COLUMN_NAME, COLUMN_TYPE FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA='blade' AND TABLE_NAME='blade_tenant_exchange_record' AND COLUMN_NAME='id_mapping';

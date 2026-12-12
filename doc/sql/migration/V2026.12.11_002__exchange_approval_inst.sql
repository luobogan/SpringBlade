-- P5: 交换协议接入 Flowable 审批，记录审批流程实例ID
USE blade;

ALTER TABLE blade_tenant_exchange_agreement
  ADD COLUMN approval_inst_id VARCHAR(64) DEFAULT NULL COMMENT '审批流程实例ID（Flowable tenantExchangeApproval）';

SELECT COLUMN_NAME, COLUMN_TYPE FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA='blade' AND TABLE_NAME='blade_tenant_exchange_agreement'
  AND COLUMN_NAME='approval_inst_id';

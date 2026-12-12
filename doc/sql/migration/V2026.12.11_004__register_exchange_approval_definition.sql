-- P5: 注册跨租户交换审批流程定义到业务表（BPMN 自动部署只到引擎，业务表需显式注册才能 startProcess）
-- 前置：tenantExchangeApproval.bpmn20.xml 已由 FlowableConfig 自动部署到引擎。
-- 幂等：NOT EXISTS 判断；proc_def_id/deployment_id 从引擎表动态取，不硬编码。

USE blade;

INSERT INTO wf_process_definition
  (proc_key, name, version, status, tenant_id, deployment_id, proc_def_id, description, create_time, update_time)
SELECT
  'tenantExchangeApproval', '跨租户交换审批', 1, 1, '000000',
  (SELECT DEPLOYMENT_ID_ FROM act_re_procdef WHERE KEY_='tenantExchangeApproval' ORDER BY VERSION_ DESC LIMIT 1),
  (SELECT ID_ FROM act_re_procdef WHERE KEY_='tenantExchangeApproval' ORDER BY VERSION_ DESC LIMIT 1),
  'P5 交换协议审批（BPMN 自动部署 + 业务表注册）', NOW(), NOW()
WHERE NOT EXISTS (
  SELECT 1 FROM wf_process_definition
  WHERE proc_key='tenantExchangeApproval' AND tenant_id='000000' AND is_deleted=0
);

SELECT id, proc_key, name, status, proc_def_id FROM wf_process_definition WHERE proc_key='tenantExchangeApproval';

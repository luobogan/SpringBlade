-- =============================================================================
-- 迁移脚本：自定义接口动作源码中的旧包名同步（action 包只保留动作实现）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.03_003
-- 目标库    : blade
-- 影响表    : wf_custom_action（source_code / pending_source_code）
-- 变更类型  : 幂等 UPDATE（仅替换完整包名前缀）
-- 是否丢数据: 否
-- 回滚脚本  : 见文件末尾（把新旧包名互换再执行一次）
--
-- 说明
--   类已搬到新包：
--     WfActionRequest       -> org.springblade.workflow.dto
--     WfActionMsg           -> org.springblade.workflow.util
--     WfActionExecutor      -> org.springblade.workflow.executor
--     NodeActionExecutor    -> org.springblade.workflow.executor
--     WfServiceTaskDelegate -> org.springblade.workflow.delegate
--     IWfCustomAction        -> org.springblade.workflow.spi
--   在线源码中若 import 了旧包名，部署新代码后会编译失败（找不到符号）。
-- =============================================================================

USE `blade`;

UPDATE `wf_custom_action`
SET `source_code` = REPLACE(`source_code`, 'org.springblade.workflow.action.WfActionRequest', 'org.springblade.workflow.dto.WfActionRequest')
WHERE `source_code` LIKE '%org.springblade.workflow.action.WfActionRequest%';

UPDATE `wf_custom_action`
SET `source_code` = REPLACE(`source_code`, 'org.springblade.workflow.action.WfActionMsg', 'org.springblade.workflow.util.WfActionMsg')
WHERE `source_code` LIKE '%org.springblade.workflow.action.WfActionMsg%';

UPDATE `wf_custom_action`
SET `pending_source_code` = REPLACE(`pending_source_code`, 'org.springblade.workflow.action.WfActionRequest', 'org.springblade.workflow.dto.WfActionRequest')
WHERE `pending_source_code` LIKE '%org.springblade.workflow.action.WfActionRequest%';

UPDATE `wf_custom_action`
SET `pending_source_code` = REPLACE(`pending_source_code`, 'org.springblade.workflow.action.WfActionMsg', 'org.springblade.workflow.util.WfActionMsg')
WHERE `pending_source_code` LIKE '%org.springblade.workflow.action.WfActionMsg%';

UPDATE `wf_custom_action`
SET `source_code` = REPLACE(`source_code`, 'org.springblade.workflow.action.IWfCustomAction', 'org.springblade.workflow.spi.IWfCustomAction')
WHERE `source_code` LIKE '%org.springblade.workflow.action.IWfCustomAction%';

UPDATE `wf_custom_action`
SET `pending_source_code` = REPLACE(`pending_source_code`, 'org.springblade.workflow.action.IWfCustomAction', 'org.springblade.workflow.spi.IWfCustomAction')
WHERE `pending_source_code` LIKE '%org.springblade.workflow.action.IWfCustomAction%';

-- 旧模板保存的源码若已调用 WfActionMsg.check/fail 但没 import（类搬到 util 后同包不再可见），补 import
UPDATE `wf_custom_action`
SET `source_code` = REPLACE(`source_code`,
    'import org.springblade.workflow.dto.WfActionRequest;',
    CONCAT('import org.springblade.workflow.dto.WfActionRequest;\n', 'import org.springblade.workflow.util.WfActionMsg;'))
WHERE `source_code` LIKE '%WfActionMsg.%'
  AND `source_code` LIKE '%org.springblade.workflow.dto.WfActionRequest;%'
  AND `source_code` NOT LIKE '%org.springblade.workflow.util.WfActionMsg%';

-- 原 action 包内的动作实现（如 TravelFinanceLedgerAction）以前靠同包可见，不需要 import；
-- 接口/DTO/执行器搬走后必须补 import，否则服务重启恢复热加载会编译失败。
UPDATE `wf_custom_action`
SET `source_code` = REPLACE(`source_code`,
    'import org.springblade.core.log.exception.ServiceException;',
    CONCAT('import org.springblade.core.log.exception.ServiceException;\n',
           'import org.springblade.workflow.dto.WfActionRequest;\n',
           'import org.springblade.workflow.executor.NodeActionExecutor;\n',
           'import org.springblade.workflow.spi.IWfCustomAction;'))
WHERE `source_code` LIKE '%NodeActionExecutor.PHASE_POST%'
  AND `source_code` NOT LIKE '%import org.springblade.workflow.spi.IWfCustomAction%';

UPDATE `wf_custom_action`
SET `pending_source_code` = REPLACE(`pending_source_code`,
    'import org.springblade.core.log.exception.ServiceException;',
    CONCAT('import org.springblade.core.log.exception.ServiceException;\n',
           'import org.springblade.workflow.dto.WfActionRequest;\n',
           'import org.springblade.workflow.executor.NodeActionExecutor;\n',
           'import org.springblade.workflow.spi.IWfCustomAction;'))
WHERE `pending_source_code` LIKE '%NodeActionExecutor.PHASE_POST%'
  AND `pending_source_code` NOT LIKE '%import org.springblade.workflow.spi.IWfCustomAction%';

-- 错误提示改为「字段名 + 错误信息」，旧 DemoAction 源码仍是 3 参数调用，补字段名
UPDATE `wf_custom_action`
SET `source_code` = REPLACE(`source_code`,
    '"AMOUNT_EMPTY", "金额不能为空，流程已阻断"',
    '"AMOUNT_EMPTY", "预计费用", "金额不能为空，流程已阻断"')
WHERE `source_code` LIKE '%"AMOUNT_EMPTY", "金额不能为空，流程已阻断"%';

SELECT id, action_key, class_name FROM wf_custom_action;

-- 回滚脚本（人工执行）：把上面 4 条 UPDATE 里的新旧包名互换后再执行一次。

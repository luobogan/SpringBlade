package org.springblade.workflow.executor;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.workflow.dto.StartProcessDTO;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfNodeLink;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfNodeLinkMapper;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.mapper.WfProcessNodeMapper;
import org.springblade.workflow.service.IWfInstanceService;
import org.springblade.workflow.service.IWfSubflowService;
import org.springblade.workflow.utils.WfNodeSettingsUtil;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * 节点「前/后附加操作」与「子流程触发」的执行入口。
 *
 * <p>对应节点信息的 {@code settings.preOperate / postOperate / subflow}。既有规范侧这些是
 * 真正的动作配置（接口调用 / DML / 字段赋值 / 触发子流程）。</p>
 *
 * <p><b>异常策略</b>（节点信息「流程异常处理」）：
 * {@code mode=stop} 时抛 {@link ServiceException} 中断流转；{@code continue}（默认）时仅告警跳过，
 * 保证附加操作/子流程失败不阻塞主干。</p>
 */
@Slf4j
@Component
public class NodeActionExecutor {

    /** 节点前附加操作 */
    public static final String PHASE_PRE = "pre";
    /** 节点后附加操作 */
    public static final String PHASE_POST = "post";
    /** 子流程触发时机：提交后 */
    public static final String TRIGGER_AFTER_SUBMIT = "afterSubmit";
    /** 子流程触发时机：归档后 */
    public static final String TRIGGER_AFTER_ARCHIVE = "afterArchive";

    /** 子流程嵌套层级上限（防自引用 / 无限递归） */
    private static final int MAX_SUBFLOW_DEPTH = 5;

    private final WfProcessDefinitionMapper defMapper;
    private final WfInstanceMapper instanceMapper;
    /** 节点查询（出口级附加操作需要目标节点上下文） */
    private final WfProcessNodeMapper nodeMapper;
    /** 出口查询（读取 wf_node_link.extra_operations） */
    private final WfNodeLinkMapper linkMapper;
    /** 附加操作实际执行器（http / sql / field 前缀分派） */
    private final WfActionExecutor actionExecutor;
    /**
     * 发起子流程需要实例服务；与 WfInstanceServiceImpl 存在构造期循环依赖，
     * 故用 {@link Lazy} 延迟到实际调用时再取代理。
     */
    private final IWfInstanceService instanceService;
    /** 子流程高级设置：触发时登记主/子关系，归档时回写并推进主流程 */
    private final IWfSubflowService subflowService;
    /** 表单快照（多规则字段映射从父流程快照取值）；字段注入避免改动构造器影响既有单测 */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springblade.workflow.mapper.WfFormSnapshotMapper snapshotMapper;

    public NodeActionExecutor(WfProcessDefinitionMapper defMapper,
                              WfInstanceMapper instanceMapper,
                              WfProcessNodeMapper nodeMapper,
                              WfNodeLinkMapper linkMapper,
                              WfActionExecutor actionExecutor,
                              @Lazy IWfInstanceService instanceService,
                              @Lazy IWfSubflowService subflowService) {
        this.defMapper = defMapper;
        this.instanceMapper = instanceMapper;
        this.nodeMapper = nodeMapper;
        this.linkMapper = linkMapper;
        this.actionExecutor = actionExecutor;
        this.instanceService = instanceService;
        this.subflowService = subflowService;
    }

    /** 执行节点的前/后附加操作（非退回场景，见 {@link #execute(WfInstance, WfProcessNode, String, Long, boolean)}） */
    public void execute(WfInstance inst, WfProcessNode node, String phase, Long operator) {
        execute(inst, node, phase, operator, false);
    }

    /**
     * 执行节点的前/后附加操作（未配置则直接返回）。
     *
     * @param phase    {@link #PHASE_PRE} / {@link #PHASE_POST}
     * @param onReject 是否「退回」场景：true 时只执行勾选了「退回时触发」的条目
     *                 （读取前端派生的 settings 下 preOperate/postOperate 的 scriptOnReject）；
     *                 false 时执行全部启用条目（settings 下同级的 script）。
     */
    public void execute(WfInstance inst, WfProcessNode node, String phase, Long operator, boolean onReject) {
        if (node == null) {
            return;
        }
        boolean pre = PHASE_PRE.equals(phase);
        String script;
        if (onReject) {
            script = pre
                ? WfNodeSettingsUtil.preOperateRejectScript(node)
                : WfNodeSettingsUtil.postOperateRejectScript(node);
        } else {
            script = pre
                ? WfNodeSettingsUtil.preOperateScript(node)
                : WfNodeSettingsUtil.postOperateScript(node);
        }
        if (script == null || script.isBlank()) {
            return;
        }
        try {
            doExecute(inst, node, phase, script, operator);
        } catch (Exception e) {
            if ("stop".equals(WfNodeSettingsUtil.exceptionMode(node))) {
                // 业务异常原样抛给界面，不加「节点附加操作」等内部文案
                if (e instanceof ServiceException) {
                    throw (ServiceException) e;
                }
                throw new ServiceException("节点附加操作执行失败（流程异常处理=中断）：" + e.getMessage());
            }
            log.warn("[blade-workflow] 节点附加操作执行失败，按「继续」跳过. instId={}, nodeKey={}, phase={}",
                inst == null ? null : inst.getId(), node.getNodeKey(), phase, e);
        }
    }

    /**
     * 实际动作执行体：委派给 {@link WfActionExecutor} 按 {@code script} 前缀分派
     * （{@code http(s)://} / {@code sql:} / {@code field:}）。
     *
     * <p>支持**多行脚本**（按：一个节点可挂多条附加操作）：每行一条命令，按顺序依次执行；
     * 空行与以 {@code #} / {@code //} 开头的注释行跳过。单行脚本（旧数据）行为不变。</p>
     */
    protected void doExecute(WfInstance inst, WfProcessNode node, String phase, String script, Long operator) {
        for (String line : script.split("\\R")) {
            String cmd = line.trim();
            if (cmd.isEmpty() || cmd.startsWith("#") || cmd.startsWith("//")) {
                continue;
            }
            actionExecutor.execute(inst, node, phase, cmd, operator);
        }
    }

    /**
     * 触发子流程（{@code settings.subflow}）。
     *
     * <p>仅当节点配置的子流程触发时机与入参 {@code trigger} 一致时执行：
     * 按 {@code flowKey} 定位同租户下已发布的流程定义，发起子实例并回填 {@code parentId}。</p>
     *
     * <p><b>防环</b>：① 子流程 Key 不能等于本流程 procKey（防自引用）；
     * ② 沿 {@code parentId} 的嵌套层级不超过 {@link #MAX_SUBFLOW_DEPTH}（防无限递归）。</p>
     */
    public void triggerSubflow(WfInstance inst, WfProcessNode node, String trigger, Long operator) {
        if (inst == null || node == null) {
            return;
        }
        // E9 对齐：多条子流程规则（settings.subflow.rules，JSON 数组）优先；
        // 未配置时回落原有单条 flowKey 配置，行为完全不变。
        java.util.List<java.util.Map<String, Object>> rules = WfNodeSettingsUtil.subflowRules(node);
        if (!rules.isEmpty()) {
            java.util.Map<String, Object> parentData = loadParentFormData(inst);
            for (java.util.Map<String, Object> rule : rules) {
                String ruleNode = str(rule.get("nodeKey"));
                String ruleTrigger = str(rule.get("trigger"));
                // 触发节点：空=当前节点；非空必须匹配
                if (!ruleNode.isEmpty() && !ruleNode.equals(node.getNodeKey())) {
                    continue;
                }
                String ruleTriggerMode = ruleTrigger.isEmpty() ? TRIGGER_AFTER_SUBMIT : ruleTrigger;
                if (!ruleTriggerMode.equals(trigger)) {
                    continue;
                }
                // 简单条件：形如 "字段=值" / "字段!=值"；空条件=通过。不支持任意脚本。
                if (!conditionMatched(str(rule.get("condition")), parentData)) {
                    continue;
                }
                String ruleFlowKey = str(rule.get("flowKey"));
                if (ruleFlowKey.isEmpty()) {
                    continue;
                }
                java.util.Map<String, Object> fieldValues = parseFieldMap(str(rule.get("fieldMap")), parentData);
                try {
                    doTriggerSubflow(inst, node, ruleFlowKey, operator, fieldValues);
                } catch (Exception e) {
                    log.warn("[blade-workflow] 子流程规则触发失败（按「继续」跳过）. nodeKey={}, flowKey={}, err={}",
                        node.getNodeKey(), ruleFlowKey, e.getMessage());
                }
            }
            return;
        }

        String flowKey = WfNodeSettingsUtil.subflowKey(node);
        if (flowKey == null || flowKey.isBlank()) {
            return;
        }
        // 全部归档才能提交：子流程必须在「提交后」触发。否则若配置为 afterArchive，
        // 主流程因本开关被阻塞而永不归档 → afterArchive 永远不触发 → 配置失效（死锁）。
        boolean allEndBeforeSubmit = WfNodeSettingsUtil.subflowAllEndBeforeSubmit(node) == 1;
        if (allEndBeforeSubmit) {
            if (!TRIGGER_AFTER_SUBMIT.equals(trigger)) {
                return;
            }
        } else if (!WfNodeSettingsUtil.subflowTrigger(node).equals(trigger)) {
            return;
        }
        try {
            doTriggerSubflow(inst, node, flowKey, operator, null);
        } catch (Exception e) {
            if ("stop".equals(WfNodeSettingsUtil.exceptionMode(node))) {
                throw new ServiceException("子流程触发失败（流程异常处理=中断）：" + e.getMessage());
            }
            log.warn("[blade-workflow] 子流程触发失败，按「继续」跳过. nodeKey={}", node.getNodeKey(), e);
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    /** 读父流程最新表单快照（字段映射与条件求值的数据源），失败返回空 map */
    private java.util.Map<String, Object> loadParentFormData(WfInstance inst) {
        if (snapshotMapper == null || inst == null || inst.getId() == null) {
            return java.util.Collections.emptyMap();
        }
        try {
            org.springblade.workflow.entity.WfFormSnapshot snap = snapshotMapper.selectOne(
                Wrappers.<org.springblade.workflow.entity.WfFormSnapshot>lambdaQuery()
                    .eq(org.springblade.workflow.entity.WfFormSnapshot::getInstId, inst.getId())
                    .orderByDesc(org.springblade.workflow.entity.WfFormSnapshot::getId)
                    .last("LIMIT 1"));
            if (snap == null || snap.getDataJson() == null) {
                return java.util.Collections.emptyMap();
            }
            Object parsed = org.springblade.core.tool.jackson.JsonUtil.parse(snap.getDataJson(), Object.class);
            return parsed instanceof java.util.Map
                ? (java.util.Map<String, Object>) parsed : java.util.Collections.emptyMap();
        } catch (Exception e) {
            log.warn("[blade-workflow] 读取父流程表单快照失败（字段映射跳过）. instId={}, err={}", inst.getId(), e.getMessage());
            return java.util.Collections.emptyMap();
        }
    }

    /** 简单条件匹配：支持 "字段=值" / "字段!=值"，空=通过；不支持任意脚本 */
    private boolean conditionMatched(String condition, java.util.Map<String, Object> data) {
        if (condition == null || condition.isBlank()) {
            return true;
        }
        String c = condition.trim();
        boolean ne = c.contains("!=");
        String[] parts = (ne ? c.split("!=", 2) : c.split("=", 2));
        if (parts.length != 2) {
            return true; // 无法解析的条件不阻断
        }
        String key = parts[0].trim();
        Object actual = data.get(key);
        String expect = parts[1].trim().replace("${", "").replace("}", "");
        if (expect.startsWith("'") && expect.endsWith("'")) {
            expect = expect.substring(1, expect.length() - 1);
        }
        boolean eq = String.valueOf(actual == null ? "" : actual).equals(expect);
        return ne ? !eq : eq;
    }

    /** 字段映射：子字段=${父字段} 或 子字段=固定值，分号/逗号分隔 */
    private java.util.Map<String, Object> parseFieldMap(String fieldMap, java.util.Map<String, Object> data) {
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        if (fieldMap == null || fieldMap.isBlank()) {
            return out;
        }
        for (String pair : fieldMap.split("[;,，；]")) {
            String[] kv = pair.split("=", 2);
            if (kv.length != 2) {
                continue;
            }
            String k = kv[0].trim();
            String v = kv[1].trim();
            if (v.startsWith("${") && v.endsWith("}")) {
                String parentKey = v.substring(2, v.length() - 1);
                out.put(k, data.get(parentKey));
            } else {
                out.put(k, v);
            }
        }
        return out;
    }

    private void doTriggerSubflow(WfInstance inst, WfProcessNode node, String flowKey, Long operator,
                                  java.util.Map<String, Object> fieldValues) {
        // ① 防自引用：子流程 Key 不能是本流程自身
        WfProcessDefinition parentDef = (inst.getDefId() == null) ? null : defMapper.selectById(inst.getDefId());
        if (parentDef != null && flowKey.equals(parentDef.getProcKey())) {
            log.warn("[blade-workflow] 子流程 Key 与本流程相同，跳过以防自引用. instId={}, procKey={}",
                inst.getId(), flowKey);
            return;
        }
        // ② 防深递归：沿 parentId 计数
        int depth = parentDepth(inst);
        if (depth >= MAX_SUBFLOW_DEPTH) {
            log.warn("[blade-workflow] 子流程嵌套层级达上限({})，跳过. instId={}, flowKey={}",
                MAX_SUBFLOW_DEPTH, inst.getId(), flowKey);
            return;
        }
        // ③ 定位同租户下最新已发布的子流程定义
        WfProcessDefinition subDef = defMapper.selectOne(Wrappers.<WfProcessDefinition>lambdaQuery()
            .eq(WfProcessDefinition::getProcKey, flowKey)
            .eq(WfProcessDefinition::getStatus, 1)
            .orderByDesc(WfProcessDefinition::getVersion)
            .last("LIMIT 1"));
        if (subDef == null) {
            log.warn("[blade-workflow] 未找到已发布的子流程定义，跳过. procKey={}", flowKey);
            return;
        }
        StartProcessDTO dto = new StartProcessDTO();
        dto.setDefId(subDef.getId());
        dto.setParentId(inst.getId());
        dto.setFormId(inst.getFormId());
        // 子流程必须创建独立业务行：父/子复用 dataId 会撞 wf_instance.uk_biz_key(formId,dataId)，
        // 触发时嵌套事务被标记 rollback-only，父流程审批最终报 500。
        dto.setDataId(null);
        dto.setStarter(operator);
        dto.setUrgency(inst.getUrgency());
        dto.setTitle((inst.getTitle() == null ? "" : inst.getTitle()) + "-子流程");
        // E9 字段映射：父流程字段值 + 节点规则字段映射一起传入子流程发起参数
        java.util.Map<String, Object> childValues = loadParentFormData(inst);
        if (fieldValues != null && !fieldValues.isEmpty()) {
            childValues.putAll(fieldValues);
        }
        if (!childValues.isEmpty()) {
            dto.setFieldValues(childValues);
        }
        Long subInstId = instanceService.start(dto);
        // 登记主/子流程关系（供「全部归档才能提交 / 数据汇总 / 提醒 / 自动流转」消费）
        try {
            subflowService.record(inst.getId(), subInstId, subDef.getId(), node);
        } catch (Exception e) {
            log.warn("[blade-workflow] 子流程关系登记失败（不影响子流程发起）. parentInstId={}, subInstId={}",
                inst.getId(), subInstId, e);
        }
        log.info("[blade-workflow] 子流程已发起. parentInstId={}, subInstId={}, subProcKey={}, nodeKey={}, depth={}",
            inst.getId(), subInstId, flowKey, node.getNodeKey(), depth);
    }

    /**
     * 出口级附加操作：离开 {@code fromKey} 进入 {@code toKey} 该出口时执行（按连线上的附加操作）。
     *
     * <p>读取 {@code wf_node_link.extra_operations}（多行脚本，前缀分派：http / sql / field / action）；
     * 在目标节点上下文（toKey）下执行。异常按「流程异常处理」策略处理（stop 中断 / continue 跳过）。</p>
     */
    public void executeLink(WfInstance inst, Long defId, String fromKey, String toKey, Long operator) {
        if (defId == null || fromKey == null || toKey == null) {
            return;
        }
        WfNodeLink link = linkMapper.selectOne(Wrappers.<WfNodeLink>lambdaQuery()
            .eq(WfNodeLink::getDefId, defId)
            .eq(WfNodeLink::getFromNodeKey, fromKey)
            .eq(WfNodeLink::getToNodeKey, toKey)
            .last("LIMIT 1"));
        if (link == null || link.getExtraOperations() == null || link.getExtraOperations().isBlank()) {
            return;
        }
        WfProcessNode toNode = loadNode(defId, toKey);
        try {
            doExecute(inst, toNode, PHASE_POST, link.getExtraOperations(), operator);
            log.info("[blade-workflow] 出口级附加操作执行完成. instId={}, from={}, to={}",
                inst == null ? null : inst.getId(), fromKey, toKey);
        } catch (Exception e) {
            if ("stop".equals(WfNodeSettingsUtil.exceptionMode(toNode))) {
                throw new ServiceException("出口级附加操作执行失败（流程异常处理=中断）：" + e.getMessage());
            }
            log.warn("[blade-workflow] 出口级附加操作执行失败，按「继续」跳过. from={}, to={}", fromKey, toKey, e);
        }
    }

    /** 读取节点（取不到返回 null，不抛异常） */
    private WfProcessNode loadNode(Long defId, String nodeKey) {
        if (defId == null || nodeKey == null) {
            return null;
        }
        return nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, defId)
            .eq(WfProcessNode::getNodeKey, nodeKey)
            .last("LIMIT 1"));
    }

    /** 沿 parentId 上溯计算当前实例的嵌套深度（0 = 顶层） */
    private int parentDepth(WfInstance inst) {
        int depth = 0;
        Long pid = inst.getParentId();
        while (pid != null && pid > 0 && depth <= MAX_SUBFLOW_DEPTH) {
            depth++;
            WfInstance parent = instanceMapper.selectById(pid);
            pid = (parent == null) ? null : parent.getParentId();
        }
        return depth;
    }
}

package org.springblade.workflow.resolver;

import lombok.extern.slf4j.Slf4j;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.BusinessRuleTask;
import org.flowable.bpmn.model.CallActivity;
import org.flowable.bpmn.model.EndEvent;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.Gateway;
import org.flowable.bpmn.model.IntermediateCatchEvent;
import org.flowable.bpmn.model.ManualTask;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.ReceiveTask;
import org.flowable.bpmn.model.ScriptTask;
import org.flowable.bpmn.model.SendTask;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.ServiceTask;
import org.flowable.bpmn.model.StartEvent;
import org.flowable.bpmn.model.ThrowEvent;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.repository.ProcessDefinition;
import org.springblade.workflow.entity.WfNodeLink;
import org.springblade.workflow.entity.WfNodeTimeout;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.util.BpmnExtensionUtil;
import org.springblade.workflow.vo.DetailFilterVO;
import org.springblade.workflow.vo.DetailPermVO;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 「定义期语义」BPMN {@code wf:} 扩展的读取收口（P3-5）。
 *
 * <p>迁移目标：把运行期对 {@code wf_node_operator} / {@code wf_field_perm} / {@code wf_process_node.ext_json}
 * 的读取，统一改为从 BPMN {@code extensionElements}（随 {@code ACT_GE_BYTEARRAY} 持久化）读取，
 * 让流程引擎成为定义语义的唯一事实源。</p>
 *
 * <p><b>键解析</b>：调用方传入的 {@code defId} 是 blade {@code wf_process_definition.id}（非 Flowable 的
 * {@code PROC_DEF_ID_}）。本类先按 {@code defId} 取 {@code procKey}，再查 Flowable 最新版本
 * {@code procDefId}，最后 {@code repositoryService.getBpmnModel(procDefId)}。</p>
 *
 * <p><b>缓存</b>：以 Flowable {@code procDefId} 为键缓存 {@link BpmnModel}。重部署会产生新的
 * {@code procDefId}，旧键自然失效（不会被 stale 命中），无需主动淘汰；{@code defId → procDefId} 不缓存，
 * 每次实时解析以保证拿到「最新部署」。</p>
 *
 * <p><b>节点匹配</b>：{@code nodeKey} 即 BPMN 中 {@code UserTask} 的元素 id（回填/保存时 {@code nodeKey}
 * 取元素 id，与 {@link BpmnExtensionUtil#readNode} 一致）。</p>
 */
@Slf4j
@Component
public class WfBpmnExtensionReader {

    private final WfProcessDefinitionMapper defMapper;
    private final RepositoryService repositoryService;

    /** procDefId → BpmnModel 缓存（重部署后 procDefId 变化 → 旧键失效） */
    private final Map<String, BpmnModel> modelCache = new ConcurrentHashMap<>(64);

    public WfBpmnExtensionReader(WfProcessDefinitionMapper defMapper, RepositoryService repositoryService) {
        this.defMapper = defMapper;
        this.repositoryService = repositoryService;
    }

    /** 读节点扩展（operator/fieldPerm/detailPerm/timeout/operation 等）；找不到返回 null */
    public BpmnExtensionUtil.WfNodeExt readNode(Long defId, String nodeKey) {
        FlowNode node = findFlowNode(defId, nodeKey);
        return node == null ? null : BpmnExtensionUtil.readNode(node);
    }

    /**
     * 读单个节点（定义源 BPMN）→ {@link WfProcessNode}（去 wf_ 表：定义期节点配置改从 BPMN 读）。
     *
     * <p>节点名取 BPMN 元素的 name，其余维度取 {@code wf:node} 扩展。
     * {@code findFlowNode} 已泛化到所有 {@link FlowNode}（含创建节点 startEvent / 归档节点 endEvent），
     * 使按 nodeKey 单查也能命中这两类非 UserTask 的节点；BPMN 里没有对应元素则返回 null
     * （调用方按「未配置」处理或回退 wf_* 表）。</p>
     */
    public WfProcessNode node(Long defId, String nodeKey) {
        FlowNode n = findFlowNode(defId, nodeKey);
        if (n == null) {
            return null;
        }
        // 薄 StartEvent：BPMN 仅要求流程存在起点，创建/申请人填单已改为 UserTask(nodeType=0)，
        // StartEvent 不承载业务语义（引擎发起时自动完成）→ 不是业务节点，返回 null
        // （调用方按「未配置」处理）。endEvent 仍是归档节点(3)，照常返回。
        if (n instanceof StartEvent) {
            return null;
        }
        WfProcessNode p = toProcessNode(defId, nodeKey, n.getName(), BpmnExtensionUtil.readNode(n));
        // 非 UserTask 业务元素（结束/网关/等待/自动…）：元素类型映射是 nodeType 的权威口径，
        // 与 nodes()/syntheticNode 按（这些元素的 wf:node 常缺 nodeType 属性）。
        if (!(n instanceof UserTask)) {
            Integer t = nodeTypeByElement(n);
            if (t != null) {
                p.setNodeType(t);
            }
        }
        return p;
    }

    /**
     * 读出口（连线）列表（定义源 BPMN）：真实 sequenceFlow 上的 {@code wf:link}
     * ＋ 流程级 {@code wf:foldedLink}（网关折叠合成连线）合并返回。
     *
     * <p>注意：折叠连线（A→网关→B 折叠为 A→B）在 BPMN 中<b>没有</b>对应的 A→B sequenceFlow，
     * 只能由流程级 {@code wf:foldedLink} 承载；只遍历 sequenceFlow 会漏掉它们，
     * 导致「可退回节点 / 下一节点」计算与设计器连线不一致。</p>
     *
     * <p>解析走 {@link #resolveOwnProcDefId}（def 自己的部署）：草稿/未部署返回空列表，由调用方回退 wf_* 表。</p>
     */
    public List<WfNodeLink> links(Long defId) {
        // 配置展示读源：测试态优先读测试部署（与测试实际运行的 BPMN 同版本，见 resolveConfigProcDefId）
        BpmnModel model = loadConfigModel(defId);
        if (model == null || !nodeExtsComplete(model)) {
            logIncompleteFallback(defId, model);
            return List.of();
        }
        return toNodeLinks(defId, model);
    }

    /**
     * 读全部节点（定义源 BPMN）：每个 {@code UserTask}（含 nodeType=0 的「创建/申请人」开始节点，
     * 回填/保存时均以 nodeKey=UserTask id 写 {@code wf:node} 扩展）→ {@link WfProcessNode}，
     * 按 {@code sortOrder} 升序（空值排末尾），与 {@code wf_process_node} 表读语义一致。
     *
     * <p>解析走 {@link #resolveOwnProcDefId}（def 自己的部署）：草稿/未部署返回空列表，由调用方回退 wf_* 表。</p>
     */
    public List<WfProcessNode> nodes(Long defId) {
        // 配置展示读源：测试态优先读测试部署（与测试实际运行的 BPMN 同版本，见 resolveConfigProcDefId）
        BpmnModel model = loadConfigModel(defId);
        if (model == null || !nodeExtsComplete(model)) {
            logIncompleteFallback(defId, model);
            return List.of();
        }
        return toNodes(defId, model);
    }

    /** 加载 def 自己部署的模型（无部署返回 null） */
    private BpmnModel loadOwnModel(Long defId) {
        String procDefId = resolveOwnProcDefId(defId);
        return procDefId == null ? null : modelCache.computeIfAbsent(procDefId, this::loadModel);
    }

    /**
     * 加载<b>配置展示用</b>的 def 模型：测试态（{@code status=3}）且已「测 试」部署过时，
     * 优先用测试部署的 procDefId，使配置面板与测试实际运行的 BPMN 同版本。
     *
     * <p><b>为什么需要</b>：画布「保存」只更新草稿 {@code bpmn_xml}、<b>不刷新部署</b>，而配置面板
     * （节点信息 / 出口信息）按 {@code proc_def_id} 读已部署模型。于是「配好操作菜单 → 保存 → 测 试」
     * 后，{@code proc_def_id} 仍指向上一次正式部署，面板读到旧模型（extJson 为空），
     * 表现为「我明明配了，操作菜单却没了」——这是真实的用户困惑来源。</p>
     *
     * <p><b>2026-10-11 变更（用户拍板 A）</b>：原边界是「仅 {@code nodes()}/{@code links()} 走本方法、
     * {@code node()}/{@code operators()} 继续读正式部署」。现改为 <b>测试态下全部读测试部署</b>
     * （{@link #findFlowNode} 也改用 {@link #resolveConfigProcDefId}），理由是测试实例本就跑在
     * {@code __test} 部署上，配置读源却读正式部署会导致两边不同版本。
     * 正式态（status≠3）仍读 {@code proc_def_id}，零行为变化。</p>
     */
    private BpmnModel loadConfigModel(Long defId) {
        String procDefId = resolveConfigProcDefId(defId);
        return procDefId == null ? null : modelCache.computeIfAbsent(procDefId, this::loadModel);
    }

    /** 配置展示读源的 procDefId：测试态且已测试部署 → 测试部署；否则回退正式部署。 */
    private String resolveConfigProcDefId(Long defId) {
        try {
            WfProcessDefinition def = defMapper.selectById(defId);
            if (def == null) {
                return null;
            }
            if (def.getStatus() != null && def.getStatus() == 3) {
                String testProcDefId = def.getTestProcDefId();
                if (testProcDefId != null && !testProcDefId.isBlank()) {
                    return testProcDefId;
                }
            }
            String procDefId = def.getProcDefId();
            return (procDefId == null || procDefId.isBlank()) ? null : procDefId;
        } catch (Exception e) {
            log.warn("[blade-workflow] 配置展示读源解析 procDefId 失败，回退正式部署. defId={}, {}", defId, e.getMessage());
            return null;
        }
    }

    /**
     * 完整性守卫（P3-5 灰度期安全阀）：任一 UserTask 缺 {@code wf:node} 扩展 → 视为该定义的
     * BPMN 未配置完整（回填作业未跑 / 画布未携带扩展），返回 false 让调用方整体回退 {@code wf_*} 表。
     *
     * <p>⚠️ 没有这个守卫时，「有节点但没扩展」会返回<b>骨架节点</b>（nodeType/signOrder/extJson 全 null）
     * 而不是回退 —— 运行期会把 DB 里已配置的会签方式/操作菜单/扩展设置<b>静默降级为系统默认值</b>
     * （dev 实测踩坑：2026-09-30，已发布定义引擎模型是裸 BPMN）。无 UserTask 的模型视为完整（空真）。</p>
     */
    public static boolean nodeExtsComplete(BpmnModel model) {
        if (model == null || model.getMainProcess() == null) {
            return false;
        }
        for (UserTask t : model.getMainProcess().findFlowElementsOfType(UserTask.class, true)) {
            if (BpmnExtensionUtil.readNode(t) == null) {
                return false;
            }
        }
        return true;
    }

    private void logIncompleteFallback(Long defId, BpmnModel model) {
        if (model == null) {
            log.info("[blade-workflow] 定义读源=BPMN：该定义未部署（草稿/无 procDefId），回退 wf_* 表. defId={}", defId);
        } else {
            log.info("[blade-workflow] 定义读源=BPMN：BPMN 缺 wf:node 扩展（未回填/画布未携带），回退 wf_* 表. defId={}", defId);
        }
    }

    /**
     * BPMN 模型 → 全部节点 {@link WfProcessNode} 列表（按 sortOrder 升序、空值排末尾）。
     * 纯函数（仅依赖 BpmnModel），便于单测回归；未写 {@code wf:node} 扩展的 UserTask
     * 仅回填 defId/nodeKey/nodeName（与 {@link #toProcessNode} 语义一致）。
     *
     * <p><b>非 UserTask 元素合成（2026-09-30 实测补缺）</b>：回填/保存只把 {@code wf:node} 扩展写在
     * UserTask 上，但 {@code wf_process_node} 还含结束(3)/网关(7)/等待(5)/自动处理(6) 等行——
     * 退回剔除、出口、节点名渲染都依赖类型，缺失会造成「BPMN 读源比表读少行」。
     * 类型映射：EndEvent→3、Gateway→7、
     * ReceiveTask/中间抛出/捕获事件→5、Service/Script/Send/BusinessRule/CallActivity→6、ManualTask→1。
     * StartEvent 是 BPMN 必需的起点连接器，创建/申请人填单已改为 UserTask({@code nodeType=0})，
     * 故 StartEvent 不再合成进 {@code wf_process_node}。
     * 合成节点无 sortOrder（BPMN 扩展未承载）排末尾，且无 signOrder/allowReject 等扩展维度（按 null=默认处理）。</p>
     */
    public static List<WfProcessNode> toNodes(Long defId, BpmnModel model) {
        List<WfProcessNode> result = new ArrayList<>();
        if (model == null || model.getMainProcess() == null) {
            return result;
        }
        Process process = model.getMainProcess();
        // ① UserTask：wf:node 扩展承载全部业务维度
        for (UserTask t : process.findFlowElementsOfType(UserTask.class, true)) {
            result.add(toProcessNode(defId, t.getId(), t.getName(), BpmnExtensionUtil.readNode(t)));
        }
        // ② 非 UserTask 元素合成（含子流程，BoundaryEvent 挂在 activity 上、不在此遍历范围）
        //    StartEvent 是 BPMN 起点连接器，创建/申请人填单已改为 UserTask(nodeType=0)，不合成。
        for (EndEvent e : process.findFlowElementsOfType(EndEvent.class, true)) {
            result.add(syntheticNode(defId, e, 3));
        }
        for (Gateway e : process.findFlowElementsOfType(Gateway.class, true)) {
            result.add(syntheticNode(defId, e, 7));
        }
        for (FlowElement e : process.findFlowElementsOfType(FlowElement.class, true)) {
            Integer type = syntheticNodeType(e);
            if (type != null) {
                result.add(syntheticNode(defId, e, type));
            }
        }
        result.sort(Comparator.comparingInt((WfProcessNode n) ->
            n.getSortOrder() == null ? Integer.MAX_VALUE : n.getSortOrder()));
        return result;
    }

    /** 非 UserTask 元素 → {@code wf_process_node} 的 nodeType（见 {@link #toNodes} 类型映射表）；null=不合成 */
    private static Integer syntheticNodeType(FlowElement fe) {
        if (fe instanceof ReceiveTask || fe instanceof IntermediateCatchEvent
            || fe instanceof ThrowEvent) {
            return 5;
        }
        if (fe instanceof ServiceTask || fe instanceof ScriptTask || fe instanceof SendTask
            || fe instanceof BusinessRuleTask || fe instanceof CallActivity) {
            return 6;
        }
        if (fe instanceof ManualTask) {
            return 1;
        }
        return null;
    }

    /**
     * 非 UserTask 元素 → 权威 nodeType（供 {@link #node} 单查使用），在 {@link #syntheticNodeType}
     * 基础上额外覆盖 EndEvent→3 / Gateway→7。StartEvent 是起点连接器（创建节点已改为 UserTask），
     * 不参与映射。
     *
     * <p>toNodes() 已分别遍历 EndEvent/Gateway 并合成（见其 ② 段），其循环③的
     * syntheticNodeType(FlowElement) 刻意不覆盖它们以避免重复条目；本方法仅用于单查 node()，
     * 因此需完整覆盖，保证「结束节点(3)/网关(7)」等判定与 nodes() 一致。</p>
     */
    private static Integer nodeTypeByElement(FlowNode n) {
        if (n instanceof EndEvent) {
            return 3;
        }
        if (n instanceof Gateway) {
            return 7;
        }
        return syntheticNodeType(n);
    }

    private static WfProcessNode syntheticNode(Long defId, FlowElement e, int nodeType) {
        // 画布保存时同样会把 wf:node 扩展写到开始/结束/网关等非 UserTask 元素上（其 extJson 承载
        // formContent / 超时 / 操作菜单等设置，见 FormContentDesignModal 的 writeExtJson）。
        // 合成节点此前一律只填骨架、丢弃扩展，使这些节点的 extJson 恒为 null —— 预校验
        // 「表单内容=节点布局」等项在开始(0)/归档(3)节点上永远判为未配置（dev 实测：test10021855
        // 的开始/归档节点反复失败，而同一流程的 3 个 UserTask 正常通过）。
        // 故：有扩展时按扩展构造（与 UserTask 走 toProcessNode 同口径），无扩展才退回骨架节点，
        // 保持「未回填/未携带扩展」的历史行为不变（不破坏 nodeExtsComplete 守卫的回退语义）。
        WfProcessNode n = toProcessNode(defId, e.getId(), e.getName(), BpmnExtensionUtil.readNode(e));
        // 元素类型映射对非 UserTask 元素是权威口径（如 endEvent 的扩展里通常没写 nodeType）
        n.setNodeType(nodeType);
        return n;
    }

    /**
     * BPMN 模型 → {@link WfNodeLink} 列表（真实连线 + 折叠连线），按 sortOrder 升序。
     * 纯函数（仅依赖 BpmnModel），便于单测回归。
     */
    public static List<WfNodeLink> toNodeLinks(Long defId, BpmnModel model) {
        List<WfNodeLink> result = new ArrayList<>();
        if (model == null || model.getMainProcess() == null) {
            return result;
        }
        Process process = model.getMainProcess();
        // 网关原生 default 是默认出口的唯一事实源；wf:link@isDefault 仅作旧数据兜底
        Set<String> defaultFlowIds = new HashSet<>();
        for (FlowElement fe : process.getFlowElements()) {
            if (fe instanceof Gateway gw && gw.getDefaultFlow() != null) {
                defaultFlowIds.add(gw.getDefaultFlow());
            }
        }
        // ① 真实 sequenceFlow
        for (FlowElement fe : process.getFlowElements()) {
            if (!(fe instanceof SequenceFlow flow)) {
                continue;
            }
            WfNodeLink l = new WfNodeLink();
            l.setDefId(defId);
            l.setFromNodeKey(flow.getSourceRef());
            l.setToNodeKey(flow.getTargetRef());
            l.setConditionExpr(flow.getConditionExpression());
            BpmnExtensionUtil.WfLinkExt ext = BpmnExtensionUtil.readLink(flow);
            l.setIsDefault(defaultFlowIds.contains(flow.getId()) ? 1 : 0);
            if (ext != null) {
                if (l.getIsDefault() != 1 && ext.isDefault != null && !ext.isDefault.isBlank()) {
                    l.setIsDefault(toInt(ext.isDefault));
                }
                l.setIsReject(toInt(ext.isReject));
                l.setIsMustPass(toInt(ext.isMustPass));
                l.setConditionCn(ext.conditionCn);
                l.setSortOrder(toInt(ext.sortOrder));
                l.setViaGateway(toInt(ext.viaGateway));
                l.setViaGatewayKey(ext.viaGatewayKey);
                l.setExtraOperations(ext.extraOperations);
                l.setLinkName(ext.linkName);
                l.setNumberRule(ext.numberRule);
                l.setTip(ext.tip);
                l.setExportCondition(ext.exportCondition);
            }
            result.add(l);
        }
        // ② 流程级折叠连线（无对应 sequenceFlow）
        for (BpmnExtensionUtil.WfFoldedLinkExt f : BpmnExtensionUtil.readFoldedLinks(process)) {
            WfNodeLink l = new WfNodeLink();
            l.setDefId(defId);
            l.setFromNodeKey(f.from);
            l.setToNodeKey(f.to);
            l.setViaGateway(1);
            l.setViaGatewayKey(f.viaGatewayKey);
            l.setIsReject(toInt(f.isReject));
            l.setIsMustPass(toInt(f.isMustPass));
            l.setConditionCn(f.conditionCn);
            l.setSortOrder(toInt(f.sortOrder));
            l.setExtraOperations(f.extraOperations);
            l.setLinkName(f.linkName);
            l.setNumberRule(f.numberRule);
            l.setTip(f.tip);
            l.setExportCondition(f.exportCondition);
            result.add(l);
        }
        result.sort(Comparator.comparingInt(l -> l.getSortOrder() == null ? Integer.MAX_VALUE : l.getSortOrder()));
        return result;
    }

    /**
     * P3-5：BPMN {@code wf:node} 扩展 → {@link WfProcessNode}（与 {@code wf_process_node} 表读语义一致）。
     *
     * <p>纯函数、无 Spring 依赖，供 {@code definitionFromBpmn} 开关使用并便于单测回归。
     * {@code ext} 为 null（该 UserTask 未写 {@code wf:node} 扩展）时只回填 defId/nodeKey/nodeName，
     * 其余维度保持 null，由调用方按「未配置」处理。</p>
     */
    public static WfProcessNode toProcessNode(Long defId, String nodeKey, String nodeName,
                                              BpmnExtensionUtil.WfNodeExt ext) {
        WfProcessNode n = new WfProcessNode();
        n.setDefId(defId);
        n.setNodeKey(nodeKey);
        n.setNodeName(nodeName);
        if (ext != null) {
            n.setNodeType(toInt(ext.nodeType));
            n.setSignOrder(toInt(ext.signOrder));
            n.setMergeType(toInt(ext.mergeType));
            n.setPassNum(toInt(ext.passNum));
            n.setAllowReject(toInt(ext.allowReject));
            n.setAllowForward(toInt(ext.allowForward));
            n.setAutoApprove(toInt(ext.autoApprove));
            n.setSortOrder(toInt(ext.sortOrder));
            n.setTestStatus(toInt(ext.testStatus));
            n.setExtJson(ext.extJson);
        }
        return n;
    }

    /** 节点操作者列表（空列表表示无配置） */
    public List<BpmnExtensionUtil.WfOperatorExt> operators(Long defId, String nodeKey) {
        BpmnExtensionUtil.WfNodeExt node = readNode(defId, nodeKey);
        return node == null ? List.of() : node.operators;
    }

    /** 节点字段权限列表（空列表表示无配置；含 main 作用域与 dt 作用域的字段级权限） */
    public List<BpmnExtensionUtil.WfFieldPermExt> fieldPerms(Long defId, String nodeKey) {
        BpmnExtensionUtil.WfNodeExt node = readNode(defId, nodeKey);
        return node == null ? List.of() : node.fieldPerms;
    }

    // ───────────────────────── 草稿读源（测试域专用） ─────────────────────────
    // 设计器（画布/布局联动）保存只写 wf_process_definition.bpmn_xml（草稿），
    // 而 readNode/findFlowNode 锚定 proc_def_id 指向的**已部署**版本 →
    // 「改完必填还得先发布才测得到」。测试域改走草稿，实现「改完即测」。

    /** 节点字段权限列表（草稿 BPMN 读源；测试域用，不要求先发布） */
    public List<BpmnExtensionUtil.WfFieldPermExt> fieldPermsFromDraft(Long defId, String nodeKey) {
        BpmnExtensionUtil.WfNodeExt node = readNodeFromDraft(defId, nodeKey);
        return node == null ? List.of() : node.fieldPerms;
    }

    /** 节点明细表字段级权限（草稿 BPMN 读源） */
    public List<BpmnExtensionUtil.WfDetailPermExt> detailPermsFromDraft(Long defId, String nodeKey) {
        BpmnExtensionUtil.WfNodeExt node = readNodeFromDraft(defId, nodeKey);
        return node == null ? List.of() : node.detailPerms;
    }

    /** 按草稿 BPMN 读节点扩展（operator/fieldPerm/...）；找不到返回 null */
    public BpmnExtensionUtil.WfNodeExt readNodeFromDraft(Long defId, String nodeKey) {
        FlowNode node = findFlowNodeInDraft(defId, nodeKey);
        return node == null ? null : BpmnExtensionUtil.readNode(node);
    }

    /**
     * 在<b>草稿</b> XML（{@code wf_process_definition.bpmn_xml}）里按 nodeKey 定位节点。
     * 与 {@link #findFlowNode}（按 proc_def_id 部署）唯一区别就是模型来源；解析失败返回 null，
     * 由调用方按「无配置」处理（测试域会继续走布局必填校验，不会误报）。
     */
    private FlowNode findFlowNodeInDraft(Long defId, String nodeKey) {
        if (defId == null || nodeKey == null || nodeKey.isBlank()) {
            return null;
        }
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null || def.getBpmnXml() == null || def.getBpmnXml().isBlank()) {
            return null;
        }
        BpmnModel model = parseDraftModel(def.getBpmnXml());
        if (model == null || model.getMainProcess() == null) {
            return null;
        }
        for (FlowNode n : model.getMainProcess().findFlowElementsOfType(FlowNode.class, true)) {
            if (nodeKey.equals(n.getId())) {
                return n;
            }
        }
        return null;
    }

    /** 解析草稿 BPMN 文本（不写缓存：草稿每次保存都变，缓存会拿到过期模型） */
    private BpmnModel parseDraftModel(String xml) {
        try {
            // 与 WfTestServiceImpl#parseBpmnModel 同款：本版 convertToBpmnModel 收 InputStreamProvider
            return new org.flowable.bpmn.converter.BpmnXMLConverter()
                .convertToBpmnModel(() -> new java.io.ByteArrayInputStream(
                    xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)), false, false);
        } catch (Exception e) {
            log.warn("[blade-workflow] 草稿 BPMN 解析失败（测试域按无配置处理）", e);
            return null;
        }
    }

    /** 节点明细表内字段级权限列表（dt 作用域；空列表表示无配置） */
    public List<BpmnExtensionUtil.WfDetailPermExt> detailPerms(Long defId, String nodeKey) {
        BpmnExtensionUtil.WfNodeExt node = readNode(defId, nodeKey);
        return node == null ? List.of() : node.detailPerms;
    }

    /** 节点明细表整表权限列表（空列表表示无配置；字段与 {@code wf_node_detail_perm} 表按） */
    public List<BpmnExtensionUtil.WfDetailTablePermExt> detailTablePerms(Long defId, String nodeKey) {
        BpmnExtensionUtil.WfNodeExt node = readNode(defId, nodeKey);
        return node == null ? List.of() : node.detailTablePerms;
    }

    /** 节点明细表字段筛选规则列表（空列表表示无配置；字段与 {@code wf_node_detail_filter} 表按） */
    public List<BpmnExtensionUtil.WfDetailFilterExt> detailFilters(Long defId, String nodeKey) {
        BpmnExtensionUtil.WfNodeExt node = readNode(defId, nodeKey);
        return node == null ? List.of() : node.detailFilters;
    }

    /** 节点超时规则列表（空列表表示无配置；字段与 {@code wf_node_timeout} 表按） */
    public List<BpmnExtensionUtil.WfTimeoutExt> timeouts(Long defId, String nodeKey) {
        BpmnExtensionUtil.WfNodeExt node = readNode(defId, nodeKey);
        return node == null ? List.of() : node.timeouts;
    }

    /**
     * P3-5：BPMN {@code wf:timeout} 扩展 → {@link WfNodeTimeout} 实体列表（仅已启用，按 seq 升序）。
     *
     * <p>与 {@code wf_node_timeout} 表读（{@code enabled=1} + {@code seq} 升序）语义一致，
     * 供 {@code timeoutFromBpmn} 开关切换使用。纯函数、无 Spring 依赖，便于单元测试回归。</p>
     *
     * @param defId   业务定义 id（仅回填到实体，不参与 BPMN 解析）
     * @param nodeKey 节点 key（仅回填到实体）
     * @param exts    BPMN 解析出的超时扩展列表（可为 null）
     */
    public static List<WfNodeTimeout> toNodeTimeouts(Long defId, String nodeKey, List<BpmnExtensionUtil.WfTimeoutExt> exts) {
        List<WfNodeTimeout> result = new ArrayList<>();
        if (exts == null) {
            return result;
        }
        for (BpmnExtensionUtil.WfTimeoutExt t : exts) {
            if (t.enabled != null && !"1".equals(t.enabled.trim()) && !"true".equalsIgnoreCase(t.enabled.trim())) {
                continue; // 仅保留启用规则，与原表 enabled=1 过滤一致
            }
            WfNodeTimeout r = new WfNodeTimeout();
            r.setDefId(defId);
            r.setNodeKey(nodeKey);
            r.setSeq(toInt(t.seq));
            r.setEnabled(1);
            r.setStartType(toInt(t.startType));
            r.setStartField(t.startField);
            r.setEndType(toInt(t.endType));
            r.setEndFixedTime(t.endFixedTime);
            r.setEndField(t.endField);
            r.setDurationMin(toInt(t.durationMin));
            r.setActionWay(t.actionWay);
            r.setOpinion(t.opinion);
            r.setOperatorIds(t.operatorIds);
            r.setRemindBeforeOperator(toInt(t.remindBeforeOperator));
            r.setRemindTypes(t.remindTypes);
            r.setRemindPersons(t.remindPersons);
            // targetNodeKey 未进 BPMN（扩展位，运行期未使用），保持 null
            result.add(r);
        }
        result.sort(Comparator.comparingInt(r -> r.getSeq() == null ? Integer.MAX_VALUE : r.getSeq()));
        return result;
    }

    private static Integer toInt(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * P3-5：BPMN {@code wf:detailTablePerm} 扩展 → {@link DetailPermVO}（按 dtIndex 升序）。
     * 与 {@code wf_node_detail_perm} 表读语义一致，供 {@code detailPermFromBpmn} 开关使用。纯函数，便于单测回归。
     */
    public static List<DetailPermVO> toDetailPermVOs(List<BpmnExtensionUtil.WfDetailTablePermExt> exts) {
        List<DetailPermVO> result = new ArrayList<>();
        if (exts == null) {
            return result;
        }
        for (BpmnExtensionUtil.WfDetailTablePermExt d : exts) {
            DetailPermVO vo = new DetailPermVO();
            vo.setDtIndex(toInt(d.dtIndex));
            vo.setCanAdd(toInt(d.canAdd));
            vo.setCanEdit(toInt(d.canEdit));
            vo.setCanDelete(toInt(d.canDelete));
            vo.setHideEmpty(toInt(d.hideEmpty));
            vo.setDefaultRows(toInt(d.defaultRows));
            vo.setRequired(toInt(d.required));
            vo.setPrintSerial(toInt(d.printSerial));
            vo.setAllowScroll(toInt(d.allowScroll));
            vo.setOpenPaging(toInt(d.openPaging));
            result.add(vo);
        }
        result.sort(Comparator.comparingInt(v -> v.getDtIndex() == null ? Integer.MAX_VALUE : v.getDtIndex()));
        return result;
    }

    /**
     * P3-5：BPMN {@code wf:detailFilter} 扩展 → {@link DetailFilterVO}（按 modeType 过滤 + dtIndex/fieldName 升序）。
     * 与 {@code wf_node_detail_filter} 表读（modeType 过滤 + dtIndex/id 升序）语义一致，供 {@code detailFilterFromBpmn} 开关使用。纯函数。
     */
    public static List<DetailFilterVO> toDetailFilterVOs(Integer modeType, List<BpmnExtensionUtil.WfDetailFilterExt> exts) {
        List<DetailFilterVO> result = new ArrayList<>();
        if (exts == null) {
            return result;
        }
        for (BpmnExtensionUtil.WfDetailFilterExt d : exts) {
            if (modeType != null && !modeType.equals(toInt(d.modeType))) {
                continue;
            }
            DetailFilterVO vo = new DetailFilterVO();
            vo.setDtIndex(toInt(d.dtIndex));
            vo.setFieldName(d.fieldName);
            vo.setCompareType(toInt(d.compareType));
            vo.setCompareValue(d.compareValue);
            vo.setIsRequired(toInt(d.isRequired));
            result.add(vo);
        }
        result.sort(Comparator.comparingInt((DetailFilterVO v) -> v.getDtIndex() == null ? Integer.MAX_VALUE : v.getDtIndex())
            .thenComparing(v -> v.getFieldName() == null ? "" : v.getFieldName()));
        return result;
    }

    /**
     * 按 nodeKey（BPMN 元素 id）在 def 自身部署的模型中定位节点。
     *
     * <p>遍历所有 {@link FlowNode}（UserTask / StartEvent / EndEvent / Gateway…）而非仅 {@code UserTask}：
     * 创建节点(startEvent) 与归档节点(endEvent) 同样承载 {@code wf:node} 扩展（操作者在「节点测试」预校验等
     * 读源中被漏读的根因即在于「按 nodeKey 单查只扫 UserTask」）。readNode 入参已泛化为 BaseElement，
     * 此处泛化后可统一命中各类节点，避免创建/归档节点按 nodeKey 读取时返回 null。</p>
     */
    private FlowNode findFlowNode(Long defId, String nodeKey) {
        // 锚定 def 自身的部署（与 nodes/links 一致），草稿/未部署返回 null 让调用方回退 wf_* 表，
        // 并避免按 procKey 取「最新版本」时把同 procKey 其他定义的模型错串到本 def（跨 def 串数据）。
        //
        // 2026-10-11（用户拍板 A）：测试态（status=3 且已「测 试」部署过）改读**测试部署**
        // （resolveConfigProcDefId → test_proc_def_id），与 nodes()/links() 及「实例实际在引擎上跑的
        // 那份 BPMN」保持同版本。
        //   此前 node()/operators()/fieldPerms 一律读正式 proc_def_id，而测试实例跑的是
        //   __test 部署（deployForTest 生成）→ 两边不是同一份 BPMN：用户在设计器改了操作者/
        //   节点配置，测试里仍按上一次正式部署解析（表现为「改了没生效」）。
        //   正式态（status=1/其它）下 resolveConfigProcDefId 返回的仍是 proc_def_id，行为零变化。
        String procDefId = resolveConfigProcDefId(defId);
        if (procDefId == null) {
            return null;
        }
        BpmnModel model = modelCache.computeIfAbsent(procDefId, this::loadModel);
        if (model == null || model.getMainProcess() == null) {
            return null;
        }
        Collection<FlowNode> nodes = model.getMainProcess().findFlowElementsOfType(FlowNode.class, true);
        for (FlowNode n : nodes) {
            if (nodeKey.equals(n.getId())) {
                return n;
            }
        }
        return null;
    }

    /**
     * 按 def <b>自身的部署</b>精确解析 procDefId（deploy 时回写的 {@code wf_process_definition.proc_def_id}）。
     *
     * <p>与 {@link #resolveProcDefId}（按 procKey 取引擎最新版本）的区别：定义期读源（/nodes /links）
     * 必须锚定 def 自己那版——草稿/未激活版本没有部署（procDefId 为空）时返回 null，
     * 让调用方回退 {@code wf_process_node}/{@code wf_node_link}，而不是错拿同 procKey 已部署版本的数据。</p>
     */
    private String resolveOwnProcDefId(Long defId) {
        try {
            WfProcessDefinition def = defMapper.selectById(defId);
            if (def == null || def.getProcDefId() == null || def.getProcDefId().isBlank()) {
                return null;
            }
            return def.getProcDefId();
        } catch (Exception e) {
            log.warn("[blade-workflow] 按定义自身部署解析 procDefId 失败. defId={}, {}", defId, e.getMessage());
            return null;
        }
    }

    private String resolveProcDefId(Long defId) {
        try {
            WfProcessDefinition def = defMapper.selectById(defId);
            if (def == null || def.getProcKey() == null || def.getProcKey().isBlank()) {
                return null;
            }
            ProcessDefinition pd = repositoryService.createProcessDefinitionQuery()
                .processDefinitionKey(def.getProcKey())
                .latestVersion()
                .singleResult();
            return pd == null ? null : pd.getId();
        } catch (Exception e) {
            log.warn("[blade-workflow] 解析流程定义 procDefId 失败. defId={}, {}", defId, e.getMessage());
            return null;
        }
    }

    private BpmnModel loadModel(String procDefId) {
        try {
            return repositoryService.getBpmnModel(procDefId);
        } catch (Exception e) {
            log.warn("[blade-workflow] 读取 BPMN 模型失败（降级返回 null）. procDefId={}, {}", procDefId, e.getMessage());
            return null;
        }
    }
}

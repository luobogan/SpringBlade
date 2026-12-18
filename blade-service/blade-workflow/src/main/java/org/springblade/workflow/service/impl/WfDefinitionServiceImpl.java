package org.springblade.workflow.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.bpmn.converter.BpmnXMLConverter;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.EndEvent;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.FlowableListener;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.BoundaryEvent;
import org.flowable.bpmn.model.BusinessRuleTask;
import org.flowable.bpmn.model.CallActivity;
import org.flowable.bpmn.model.ReceiveTask;
import org.flowable.bpmn.model.ScriptTask;
import org.flowable.bpmn.model.SendTask;
import org.flowable.bpmn.model.Task;
import org.flowable.bpmn.model.IntermediateCatchEvent;
import org.flowable.bpmn.model.ThrowEvent;
import org.flowable.bpmn.model.ServiceTask;
import org.flowable.bpmn.model.ImplementationType;
import org.flowable.bpmn.model.UserTask;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.EventDefinition;
import org.flowable.bpmn.model.ManualTask;
import org.flowable.bpmn.model.TimerEventDefinition;
import org.flowable.bpmn.model.Gateway;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.ComplexGateway;
import org.flowable.bpmn.model.EventGateway;
import org.flowable.bpmn.model.ParallelGateway;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.formmode.feign.IFormmodeClient;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.workflow.dto.DefinitionSaveDTO;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.workflow.entity.WfNodeConfigAudit;
import org.springblade.workflow.entity.WfNodeRecycle;
import org.springblade.workflow.entity.WfNodeDetailPerm;
import org.springblade.workflow.entity.WfNodeFieldPerm;
import org.springblade.workflow.entity.WfNodeLink;
import org.springblade.workflow.entity.WfNodeTimeout;
import org.springblade.workflow.entity.WfNodeOperator;
import org.springframework.beans.factory.annotation.Value;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.entity.WfWorkflowType;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.mapper.WfNodeConfigAuditMapper;
import org.springblade.workflow.mapper.WfNodeRecycleMapper;
import org.springblade.workflow.mapper.WfNodeDetailPermMapper;
import org.springblade.workflow.mapper.WfNodeFieldPermMapper;
import org.springblade.workflow.mapper.WfNodeLinkMapper;
import org.springblade.workflow.mapper.WfNodeOperatorMapper;
import org.springblade.workflow.mapper.WfNodeTimeoutMapper;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.mapper.WfProcessNodeMapper;
import org.springblade.workflow.mapper.WfWorkflowTypeMapper;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.service.IProcessService;
import org.springblade.workflow.utils.WfAuthUtil;
import org.springblade.workflow.utils.WfNodeSettingsUtil;
import org.springblade.workflow.service.IWfDefinitionService;
import org.springblade.workflow.service.IWfInstanceService;
import org.springblade.workflow.vo.BrowserOptionVO;
import org.springblade.workflow.vo.FormBindingVO;
import org.springblade.workflow.vo.FormConditionVO;
import org.springblade.workflow.vo.FormFieldVO;
import org.springblade.workflow.vo.InstanceVO;
import org.springblade.workflow.vo.SimulateResultVO;
import org.springblade.workflow.utils.WfConditionUtil;
import org.springblade.workflow.vo.VersionDiffVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springblade.workflow.config.WfRetirementProperties;
import org.springblade.workflow.config.WfFlowtableCompatProperties;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springblade.workflow.dto.DefinitionImportDTO;
import org.springblade.workflow.dto.WfCustomOperationFull;
import org.springblade.workflow.entity.WfCustomOperation;
import org.springblade.workflow.entity.WfCustomOperationAction;
import org.springblade.workflow.entity.WfCustomOperationRight;
import org.springblade.workflow.service.IWfCustomOperationService;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.springblade.core.tool.api.R;
import org.springblade.system.user.entity.UserInfo;
import org.springblade.system.user.feign.IUserClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.springblade.workflow.resolver.WfBpmnExtensionReader;
import org.springblade.workflow.util.BpmnExtensionUtil;
import org.springblade.workflow.utils.WfConditionVarUtil;
import org.springblade.workflow.utils.WfNoticeContext;
import org.springblade.workflow.resolver.WfOperatorResolver;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 流程定义服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfDefinitionServiceImpl implements IWfDefinitionService {

    /** 表单绑定提示中最多展示的流程名称数量 */
    private static final int MAX_BINDING_NAME = 10;

    /** 流程定义状态：0草稿 1已发布 3测试（三态；2停用已废除，仅存量数据可能残留） */
    private static final int DEF_STATUS_PUBLISHED = 1;

    /** 自定义操作按钮中文名 → 流程操作标识（actionType=2 的动作 key） */
    private static final Map<String, String> FLOW_OP_MAP = new HashMap<>();

    static {
        FLOW_OP_MAP.put("提交", "submit");
        FLOW_OP_MAP.put("保存草稿", "saveDraft");
        FLOW_OP_MAP.put("审批通过", "approve");
        FLOW_OP_MAP.put("驳回", "reject");
        FLOW_OP_MAP.put("转办", "transfer");
        FLOW_OP_MAP.put("征询", "consult");
        FLOW_OP_MAP.put("重新提交", "resubmit");
    }

    private final WfProcessDefinitionMapper defMapper;
    private final WfProcessNodeMapper nodeMapper;
    private final WfNodeLinkMapper linkMapper;
    private final WfNodeOperatorMapper operatorMapper;
    private final WfNodeTimeoutMapper timeoutMapper;
    private final WfNodeFieldPermMapper fieldPermMapper;
    private final WfNodeDetailPermMapper detailPermMapper;
    private final WfNodeConfigAuditMapper nodeAuditMapper;
    private final WfNodeRecycleMapper nodeRecycleMapper;
    private final WfWorkflowTypeMapper wfWorkflowTypeMapper;
    private final IWfInstanceService instanceService;
    private final IProcessService processService;
    /**
     * 会签/或签/依次下沉 BPMN 多实例的总开关（下沉迁移方案 §1.1 A 档 + 既有规范 对比 §4.1）。
     * 默认关闭：部署期不注入多实例，沿用既有「单 userTask + wf_task 多条待办」自研会签，
     * 不影响任何线上流程。开启前须先完成运行时会签门禁（WfTaskServiceImpl#doApprove）与
     * wf_task 同步（方案 C 事件驱动）的改造，否则多实例节点进入时缺少集合变量会运行期失败。
     */
    @Value("${blade.workflow.engine-multi-instance.enabled:false}")
    private boolean multiInstanceEnabled;
    /** E9 风格并行汇聚（通过分支数合并）总开关；默认关闭，行为与现状完全一致 */
    @Value("${blade.workflow.merge-join.enabled:false}")
    private boolean mergeJoinEnabled;
    /** 跨服务清理节点布局（form_layout）用 */
    private final IFormmodeClient formmodeClient;

    /** 流程删除时的附件级联清理（provider SPI，默认 no-op） */
    private final org.springblade.workflow.provider.WfAttachmentCleanupProvider attachmentCleanupProvider;
    /** 流程实例（删除前保护校验：参考 既有规范「有实例禁止删」） */
    private final WfInstanceMapper instanceMapper;

    /** flowtable 扩展双轨开关（E1 ServiceTask 自动执行注入；默认关，零行为变化） */
    private final WfFlowtableCompatProperties compat;

    /** 发布时读取 workflow_bill.current_version，绑定表单结构版本 */
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    /** 自定义操作（按钮 + 动作 + 权限矩阵）服务：复用其覆盖式删插，保证 op→action/right 外键一致 */
    private final IWfCustomOperationService customOperationService;

    /** 节点操作者解析：把配置（人员/部门/角色/岗位/创建人…）展开成具体办理人ID（模拟日志展示用） */
    private final WfOperatorResolver operatorResolver;

    /** BPMN wf: 扩展读取收口：定义读源=BPMN 时 /nodes /links 只读接口改从引擎部署模型读 */
    private final WfBpmnExtensionReader bpmnReader;

    /**
     * 定义读源开关（P3-5）：与 {@code WfTaskServiceImpl.loadNode} 共用同一配置 key
     * {@code blade.workflow.definition-from-bpmn.enabled}（默认 false，一个开关管运行期与定义期）。
     * 开启后 {@link #loadNodes}/{@link #loadLinks} 优先读 BPMN wf: 扩展；
     * 但 deploy 条件注入、saveBpmn 合并、另存版本复制、simulate、diff 等<b>内部路径仍读 wf_* 表</b>——
     * BPMN 读源锚定 def 自己的部署（procDefId），草稿/未部署拿不到数据，写路径不能依赖它。
     */
    @Value("${blade.workflow.definition-from-bpmn.enabled:false}")
    private boolean definitionFromBpmn;

    @Autowired
    private WfRetirementProperties retirement = new WfRetirementProperties();

    /** 用户中心：模拟日志按用户ID换真实姓名（与「退回候选」展示同源） */
    private final IUserClient userClient;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long save(DefinitionSaveDTO dto) {
        if (dto == null || dto.getDefinition() == null) {
            throw new ServiceException("流程定义不能为空");
        }
        WfProcessDefinition def = dto.getDefinition();
        // 三态归一（草稿/测试/已发布）：「停用(2)」已废除，旧缓存表单或存量数据仍可能提交 2，
        // 服务端统一按草稿落库，杜绝已废除状态被写回（服务端不依赖前端选项收口）
        if (def.getStatus() != null && def.getStatus() == 2) {
            def.setStatus(0);
        }
        if (def.getId() == null) {
            def.setVersion(def.getVersion() == null ? 1 : def.getVersion());
            defMapper.insert(def);
            // 实体 @TableId(AUTO) 对应 bigint 自增主键，MP insert 后会把自增 id 回填到 def。
        } else {
            defMapper.updateById(def);
        }

        Long defId = def.getId();
        // 节点 / 出口 / 操作者「整体覆盖」：**仅当 DTO 显式携带对应集合时才重建**。
        // ⚠️ 历史 bug（数据丢失）：此前无条件「先删 nodes/links/operators，再按 DTO 重建」，
        // 而「基础设置」保存只提交 { definition: {...} }（不带 nodes/links）→ 一次普通保存就把
        // 画布上已设计好的节点/出口/操作者全部（逻辑）删除且不重建，且删除为逻辑删除（is_deleted=1）可恢复。
        if (dto.getNodes() != null) {
            // 先按「节点ID」删除操作者，再删节点。老代码误用 eq(nodeId, defId)（nodeId≠defId）导致操作者残留。
            List<WfProcessNode> oldNodes = nodeMapper.selectList(Wrappers.<WfProcessNode>lambdaQuery()
                .select(WfProcessNode::getId).eq(WfProcessNode::getDefId, defId));
            if (!oldNodes.isEmpty()) {
                List<Long> oldNodeIds = oldNodes.stream().map(WfProcessNode::getId).collect(Collectors.toList());
                operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery().in(WfNodeOperator::getNodeId, oldNodeIds));
            }
            nodeMapper.delete(Wrappers.<WfProcessNode>lambdaQuery().eq(WfProcessNode::getDefId, defId));
            for (WfProcessNode node : dto.getNodes()) {
                node.setId(null);
                node.setDefId(defId);
                nodeMapper.insert(node);
            }
        }
        if (dto.getLinks() != null) {
            linkMapper.delete(Wrappers.<WfNodeLink>lambdaQuery().eq(WfNodeLink::getDefId, defId));
            for (WfNodeLink link : dto.getLinks()) {
                link.setId(null);
                link.setDefId(defId);
                linkMapper.insert(link);
            }
        }
        if (dto.getOperators() != null) {
            // 操作者按 node_id 归属：清理当前（若上面刚重建则为新）节点的操作者后重建
            List<WfProcessNode> curNodes = nodeMapper.selectList(Wrappers.<WfProcessNode>lambdaQuery()
                .select(WfProcessNode::getId).eq(WfProcessNode::getDefId, defId));
            if (!curNodes.isEmpty()) {
                List<Long> curNodeIds = curNodes.stream().map(WfProcessNode::getId).collect(Collectors.toList());
                operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery().in(WfNodeOperator::getNodeId, curNodeIds));
            }
            for (WfNodeOperator op : dto.getOperators()) {
                op.setId(null);
                operatorMapper.insert(op);
            }
        }
        return defId;
    }

    @Override
    public WfProcessDefinition detail(Long id) {
        return defMapper.selectById(id);
    }

    @Override
    public List<WfProcessDefinition> listByForm(Long formId) {
        // 记录级收口：非流程管理员只返回「已发布」的定义 —— 发起页（全体员工）
        // 用的是同一个接口，草稿与停用版本属建模中间态，不该出现在员工的
        //「新建流程」列表里（前端虽已按 status 过滤，但服务端不能依赖前端）。
        boolean admin = WfAuthUtil.isAdmin();
        List<WfProcessDefinition> defs = defMapper.selectList(Wrappers.<WfProcessDefinition>lambdaQuery()
            .eq(formId != null, WfProcessDefinition::getFormId, formId)
            .eq(!admin, WfProcessDefinition::getStatus, DEF_STATUS_PUBLISHED)
            .orderByDesc(WfProcessDefinition::getVersion));

        // 发起权限收口：非管理员只看到「自己落在创建节点操作者范围内」的流程。
        // 口径（用户确认）：创建节点只认 指定人/部门/分部(部门含下级)/角色/岗位/所有人；
        // opType=17 创建人本人 / 40 本人 属配置错误，不算可发起范围。
        Long me = WfAuthUtil.userId();
        if (admin || me == null) {
            return defs;
        }
        return defs.stream()
            .filter(def -> canLaunchByCreateNode(def.getId(), me))
            .collect(java.util.stream.Collectors.toList());
    }

    /** 判断当前用户是否在流程「创建节点(nodeType=0)」操作者范围内；异常降级为不可发起（宁少不越权）。 */
    private boolean canLaunchByCreateNode(Long defId, Long me) {
        try {
            List<WfProcessNode> nodes = loadNodes(defId);
            if (nodes == null || nodes.isEmpty()) {
                return false;
            }
            WfProcessNode createNode = nodes.stream()
                .filter(n -> n.getNodeType() != null && n.getNodeType() == 0)
                .findFirst().orElse(null);
            if (createNode == null || createNode.getNodeKey() == null) {
                return false;
            }
            return operatorResolver.canUserLaunch(defId, createNode.getNodeKey(), me);
        } catch (Exception e) {
            log.warn("[blade-workflow] 发起页按创建节点操作者过滤失败，按无权限处理. defId={}, userId={}, err={}",
                defId, me, e.getMessage());
            return false;
        }
    }

    @Override
    public FormBindingVO formBinding(Long formId) {
        FormBindingVO vo = new FormBindingVO();
        if (formId == null) {
            return vo;
        }

        List<WfProcessDefinition> defs = defMapper.selectList(Wrappers.<WfProcessDefinition>lambdaQuery()
            .eq(WfProcessDefinition::getFormId, formId)
            .eq(WfProcessDefinition::getIsDeleted, 0)
            .orderByAsc(WfProcessDefinition::getVersion));
        int instanceCount = instanceService.countByForm(formId);

        List<String> names = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (WfProcessDefinition def : defs) {
            ids.add(String.valueOf(def.getId()));
            // 只展示前 10 个，避免提示信息过长
            if (names.size() < MAX_BINDING_NAME) {
                String name = def.getName() == null ? def.getProcKey() : def.getName();
                names.add(def.getVersion() == null ? name : name + "（v" + def.getVersion() + "）");
            }
        }

        vo.setDefinitionIds(ids);
        vo.setDefinitionNames(names);
        vo.setDefinitionCount(defs.size());
        vo.setInstanceCount(instanceCount);
        vo.setBound(!defs.isEmpty() || instanceCount > 0);
        return vo;
    }

    @Override
    public List<WfProcessNode> nodes(Long defId) {
        return nodeMapper.selectList(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, defId)
            .orderByAsc(WfProcessNode::getSortOrder));
    }

    @Override
    public List<WfNodeRecycle> nodeRecycleList(Long defId) {
        try {
            if (nodeRecycleMapper == null) {
                return java.util.Collections.emptyList();
            }
            return nodeRecycleMapper.selectList(Wrappers.<WfNodeRecycle>lambdaQuery()
                .eq(WfNodeRecycle::getDefId, defId)
                .eq(WfNodeRecycle::getStatus, 1)
                .orderByDesc(WfNodeRecycle::getCreateTime));
        } catch (Exception e) {
            log.warn("[blade-workflow] 节点回收站列表查询失败（表可能未建）. defId={}, err={}", defId, e.getMessage());
            return java.util.Collections.emptyList();
        }
    }

    @Override
    public boolean nodeRecyclePurge(Long id) {
        try {
            if (nodeRecycleMapper == null || id == null) {
                return false;
            }
            nodeRecycleMapper.deleteById(id);
            return true;
        } catch (Exception e) {
            log.warn("[blade-workflow] 节点回收站清除失败. id={}, err={}", id, e.getMessage());
            return false;
        }
    }

    @Override
    public List<WfNodeConfigAudit> nodeAuditLog(Long defId, String nodeKey) {
        try {
            if (nodeAuditMapper == null) {
                return java.util.Collections.emptyList();
            }
            return nodeAuditMapper.selectList(Wrappers.<WfNodeConfigAudit>lambdaQuery()
                .eq(WfNodeConfigAudit::getDefId, defId)
                .eq(nodeKey != null && !nodeKey.isBlank(), WfNodeConfigAudit::getNodeKey, nodeKey)
                .orderByDesc(WfNodeConfigAudit::getCreateTime));
        } catch (Exception e) {
            // 表未建（DDL 未执行）时返回空，不报错
            log.warn("[blade-workflow] 节点审计日志查询失败（表可能未建）. defId={}, err={}", defId, e.getMessage());
            return java.util.Collections.emptyList();
        }
    }

    /**
     * 节点列表（读源收口，P3-5 定义期）：开关开启时优先读 BPMN {@code wf:node} 扩展
     * （锚定 def 自己的部署 procDefId；测试态优先读测试部署）。
     *
     * <p><b>未部署（草稿 / 无 procDefId）时改读「草稿 BPMN」</b>（{@code wf_process_definition.bpmn_xml}），
     * 而非直接返回空：设计器要在发布前配置节点 / 操作者 / 表单内容 / 出口，而这些都依赖本列表；
     * T-14 退役开关（{@code blade.workflow.wf-table-retirement.enabled=true}）开启时
     * {@code wf_process_node} 回退已被禁用，若此处返回空就等于「不部署就没法配置节点」。
     * 草稿兜底刻意<b>不套 nodeExtsComplete 守卫</b>（草稿是设计中的中间态，应如实展示）。</p>
     *
     * <p>仅供只读接口（{@code /definition/{id}/nodes}）使用；deploy 条件注入、saveBpmn 合并、
     * 另存版本复制、simulate、diff 等<b>内部路径必须继续走 {@link #nodes(Long)}</b>
     * （读 wf_* 表）——BPMN 读源/草稿兜底都拿不到完整写路径所需数据。</p>
     */
    @Override
    public List<WfProcessNode> loadNodes(Long defId) {
        if (definitionFromBpmn) {
            try {
                List<WfProcessNode> fromBpmn = bpmnReader.nodes(defId);
                if (fromBpmn != null && !fromBpmn.isEmpty()) {
                    return fromBpmn;
                }
                // 未部署（草稿 / 无 procDefId）：部署读源拿不到模型，改读「草稿 BPMN」。
                // 设计器要在发布前配置节点/操作者/表单内容/出口，而这些都依赖本列表；
                // 若此处直接返回空，等于「不部署就没法配置节点」（T-14 退役开关开启时
                // wf_process_node 回退已被禁用，见下）。口径与测试预校验 loadTestNodes 一致。
                List<WfProcessNode> fromDraft = draftNodes(defId);
                if (!fromDraft.isEmpty()) {
                    return fromDraft;
                }
                log.info("[blade-workflow] 定义读源=BPMN：该定义未部署且草稿无节点，回退 wf_process_node. defId={}", defId);
            } catch (Exception e) {
                log.warn("[blade-workflow] 定义读源=BPMN 读取节点失败，回退 wf_process_node. defId={}, {}", defId, e.getMessage());
            }
        }
        // T-14 退役：主开关开启时禁用 wf_process_node 回退读（BPMN 为唯一源；草稿/缺扩展按空返回）。
        if (!retirement.isEnabled()) {
            return nodes(defId);
        }
        return new ArrayList<>();
    }

    @Override
    public List<WfProcessNode> loadDraftNodes(Long defId) {
        List<WfProcessNode> fromDraft = draftNodes(defId);
        if (!fromDraft.isEmpty()) {
            return fromDraft;
        }
        // 草稿为空（极端：新建定义还没画完）时回退统一读源，避免设计器白屏。
        return loadNodes(defId);
    }

    /**
     * 读「草稿」BPMN（{@code wf_process_definition.bpmn_xml}）里的节点列表，供<b>未部署</b>定义在
     * 设计期展示/配置节点使用（{@link #loadNodes} 的兜底分支）。
     *
     * <p>不套用读源的 {@code nodeExtsComplete} 完整性守卫：守卫的用途是「部署产物是否完整」，
     * 而草稿本就是设计器正在编辑的中间态（可能只画了一半、扩展还没写全），此时应<b>如实展示</b>，
     * 否则用户会看到空列表而不知原因。</p>
     */
    private List<WfProcessNode> draftNodes(Long defId) {
        BpmnModel model = parseDraftBpmn(defId);
        if (model == null || model.getMainProcess() == null) {
            return List.of();
        }
        try {
            return WfBpmnExtensionReader.toNodes(defId, model);
        } catch (Exception e) {
            log.warn("[blade-workflow] 草稿 BPMN 解析节点失败. defId={}, {}", defId, e.getMessage());
            return List.of();
        }
    }

    /** 读「草稿」BPMN 里的出口（连线）列表，供未部署定义在设计期展示出口用（{@link #loadLinks} 的兜底分支）。 */
    private List<WfNodeLink> draftLinks(Long defId) {
        BpmnModel model = parseDraftBpmn(defId);
        if (model == null || model.getMainProcess() == null) {
            return List.of();
        }
        try {
            return WfBpmnExtensionReader.toNodeLinks(defId, model);
        } catch (Exception e) {
            log.warn("[blade-workflow] 草稿 BPMN 解析出口失败. defId={}, {}", defId, e.getMessage());
            return List.of();
        }
    }

    /**
     * 解析定义的草稿 BPMN 为模型；无内容或解析失败返回 {@code null}。
     *
     * <p>与 {@code saveBpmn} 同款容错：首次解析失败时剔除 {@code <bpmndi:BPMNDiagram>} 整段重试
     * （bpmn-js 导出的画布交换信息偶尔会让 StAX 抛 Error reading XML，而节点/出口解析不关心它）。</p>
     */
    private BpmnModel parseDraftBpmn(Long defId) {
        if (defId == null) {
            return null;
        }
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null || def.getBpmnXml() == null || def.getBpmnXml().isBlank()) {
            return null;
        }
        BpmnXMLConverter converter = new BpmnXMLConverter();
        try {
            return converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(def.getBpmnXml().getBytes(StandardCharsets.UTF_8)), false, false);
        } catch (Exception e) {
            try {
                String stripped = def.getBpmnXml()
                    .replaceAll("(?s)<bpmndi:BPMNDiagram.*?</bpmndi:BPMNDiagram>", "");
                return converter.convertToBpmnModel(
                    () -> new ByteArrayInputStream(stripped.getBytes(StandardCharsets.UTF_8)), false, false);
            } catch (Exception e2) {
                log.warn("[blade-workflow] 草稿 BPMN 解析失败（设计期节点/出口将回退表读源）. defId={}, {}",
                    defId, e2.getMessage());
                return null;
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean configOperator(Long defId, String nodeKey, List<WfNodeOperator> operators) {
        WfProcessNode node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, defId)
            .eq(WfProcessNode::getNodeKey, nodeKey)
            .last("LIMIT 1"));
        if (node == null) {
            throw new ServiceException("节点不存在: " + nodeKey);
        }
        operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery()
            .eq(WfNodeOperator::getNodeId, node.getId()));
        if (operators != null) {
            for (WfNodeOperator op : operators) {
                op.setId(null);
                op.setNodeId(node.getId());
                operatorMapper.insert(op);
            }
        }
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean syncOperatorToNodes(Long defId, String fromNodeKey, List<String> targetNodeKeys) {
        WfProcessNode from = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, defId)
            .eq(WfProcessNode::getNodeKey, fromNodeKey)
            .last("LIMIT 1"));
        if (from == null) {
            throw new ServiceException("源节点不存在: " + fromNodeKey);
        }
        List<WfNodeOperator> src = operatorMapper.selectList(Wrappers.<WfNodeOperator>lambdaQuery()
            .eq(WfNodeOperator::getNodeId, from.getId()));
        if (targetNodeKeys == null || targetNodeKeys.isEmpty()) {
            return true;
        }
        for (String tk : targetNodeKeys) {
            if (tk == null || tk.isBlank() || tk.equals(fromNodeKey)) {
                continue;
            }
            WfProcessNode target = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
                .eq(WfProcessNode::getDefId, defId)
                .eq(WfProcessNode::getNodeKey, tk)
                .last("LIMIT 1"));
            if (target == null) {
                continue;
            }
            operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery()
                .eq(WfNodeOperator::getNodeId, target.getId()));
            for (WfNodeOperator op : src) {
                WfNodeOperator copy = new WfNodeOperator();
                org.springframework.beans.BeanUtils.copyProperties(op, copy, "id");
                copy.setId(null);
                copy.setNodeId(target.getId());
                operatorMapper.insert(copy);
            }
        }
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deploy(Long defId) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        // 门禁：未关联流程表单（formId 为空）一律不准发布，否则发起后无业务表单可用
        if (def.getFormId() == null) {
            throw new ServiceException("流程未关联流程表单，无法发布，请先在「基础设置」选择对应表单");
        }
        // 绑定发布时的表单结构版本：workflow_bill.current_version 由表单结构捕获事务维护。
        // 在途实例已自带 form_version，不受后续表单版本变化影响。
        List<Integer> formVersions = jdbcTemplate.query(
            "SELECT COALESCE(current_version, 1) FROM workflow_bill WHERE id = ? AND is_deleted = 0",
            (rs, rowNum) -> rs.getInt(1), def.getFormId());
        if (formVersions.isEmpty()) {
            throw new ServiceException("关联的流程表单不存在或已删除，无法发布");
        }
        int boundFormVersion = formVersions.get(0);
        def.setFormVersion(boundFormVersion);
        // BPMN 由流程设计器（bpmn-js）产出后，真正部署到 Flowable 引擎
        if (def.getBpmnXml() != null && !def.getBpmnXml().isBlank()) {
            if (def.getProcKey() == null || def.getProcKey().isBlank()) {
                throw new ServiceException("流程定义缺少 procKey（应由画布 BPMN process id 提供）");
            }
            // 发布门禁：正式部署前的硬校验，杜绝「测试绿灯、正式跑不了」（测试态靠关校验 + 消毒才跑通）
            validateForDeploy(def);
            // 部署前把「出口条件」注入到对应 sequenceFlow，保证 Flowable 运行时按条件流转
            String deployXml = injectLinkConditions(def.getBpmnXml(), links(defId));
            // 「生成编号」出口：给勾选的 sequenceFlow 注入 take 监听，真正经过该出口时才取号
            deployXml = injectNumberTakeListeners(deployXml);
            // 并行汇聚：给入向 sequenceFlow 注入分支标记监听，供自定义 behavior 去重
            deployXml = injectMergeTakeListeners(deployXml);
            // 再归一化「引擎无法执行 / 本平台未实现」的元素（如画布「发送通知」sendTask）为自动通过，
            // 否则 Flowable 语义校验在部署期直接拒绝（发送任务缺 flowable:type/operation → 500）
            deployXml = neutralizeForDeploy(deployXml);
            // 会签/或签/依次下沉多实例（开关默认关闭，见 multiInstanceEnabled）
            deployXml = applyMultiInstanceIfEnabled(deployXml, defId);
            // E1 ServiceTask 自动执行：把挂了 customAction 的 ServiceTask 注入统一 delegate（开关默认关）
            deployXml = injectServiceTaskDelegate(deployXml, defId);
            // 落库 deployment_id：此前 deployProcess 的返回值被丢弃，导致无法精确比对
            // 「引擎 latest == 正式部署」（只能靠部署时间与消毒标记间接判读，见巡检 ⑥）。
            // 落库后：① 巡检可直接 JOIN 比对；② 发起自检可给出 engineDeploymentMatched 标志。
            // 部署/回写必须用 BPMN 真实的 process id 调 Flowable（与 stored proc_key 解耦）：
            // 导入流程的 stored proc_key 是派生独立 key（如 comprehensiveApproval_2），但 Flowable
            // 实际以 BPMN 的 <process id> 为流程 key；若用派生 key 去查会查不到 → 发布后发起失败。
            // 设计器流程的 stored proc_key 本就等于 BPMN id，此处对它们无变化。
            String flowKey = extractProcKey(def.getBpmnXml());
            if (flowKey == null || flowKey.isBlank()) {
                flowKey = def.getProcKey();
            }
            def.setDeploymentId(processService.deployProcess(flowKey, def.getTenantId(), deployXml));
            // 回写「激活版本的流程定义ID」（方案 §3 / 迁移 _015）：
            // 发起时据此走 startProcessInstanceById，精确绑定这一版，与「哪个部署最新」解耦。
            def.setProcDefId(processService.latestProcDefId(flowKey));
        } else {
            throw new ServiceException("尚无 BPMN 定义，请先在「流程画布」中设计并保存");
        }
        def.setStatus(1);
        defMapper.updateById(def);
        // 发布即激活（版本控制）：组内锚点统一切到本版本；同组其它已发布版本转停用。
        // 在途实例由 Flowable 绑定创建时的 ACT_RE_PROCDEF.ID_ 原生隔离，不受新版本影响。
        promoteActiveVersion(def);
        log.info("[blade-workflow] 流程定义已发布并部署到引擎（并激活为当前版本）. "
                + "defId={}, procKey={}, version={}, formVersion={}, deploymentId={}, procDefId={}",
            defId, def.getProcKey(), def.getVersion(), def.getFormVersion(), def.getDeploymentId(), def.getProcDefId());
        return true;
    }

    @Override
    public String deployForTest(Long defId) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        if (def.getBpmnXml() == null || def.getBpmnXml().isBlank()) {
            throw new ServiceException("尚无 BPMN 定义，请先在「流程画布」中设计并保存");
        }
        if (def.getProcKey() == null || def.getProcKey().isBlank()) {
            throw new ServiceException("流程定义缺少 procKey（应由画布 BPMN process id 提供）");
        }
        // 门禁：未关联流程表单（formId 为空）一律不准测试部署
        if (def.getFormId() == null) {
            throw new ServiceException("流程未关联流程表单，无法测试，请先在「基础设置」选择对应表单");
        }
        // 测试部署：注入出口条件 + 测试态消毒（businessRuleTask 降级等），不改 status、不激活版本。
        // ⚠️ 用独立 key（procKey + "__test"）：Flowable 的 startProcessInstanceByKey 取「该 key 最新部署」，
        //    若测试沿用正式 procKey，每次测试都会把正式版本顶掉（未清理时正式发起跑的是「关校验+消毒」的测试 BPMN）。
        //    发起侧必须成对使用同一 key：WfTestServiceImpl 把 StartProcessDTO.engineKey 设为下面这个值。
        String testKey = def.getProcKey() + WorkflowConstant.TEST_DEPLOY_KEY_SUFFIX;
        // ⚠️ 必须把 BPMN 的 <process id> 一并改成 testKey（见 neutralizeForTest(_, testKey)），
        //    否则引擎里不存在 __test 这个流程 key，测试发起会报 no process definition。
        String deployXml = neutralizeForTest(injectLinkConditions(def.getBpmnXml(), links(defId)), testKey);
        // 并行汇聚分支标记监听（与正式部署同口径）
        deployXml = injectMergeTakeListeners(deployXml);
        // 会签/或签/依次下沉多实例（开关默认关闭，与正式部署同口径）
        deployXml = applyMultiInstanceIfEnabled(deployXml, defId);
        // E1 ServiceTask 自动执行：测试部署与正式部署同口径注入（开关默认关）
        deployXml = injectServiceTaskDelegate(deployXml, defId);
        String deploymentId = processService.deployProcessForTest(testKey, def.getTenantId(), deployXml);
        // 记录本次测试部署的 procDefId：让「配置面板」在测试态读到测试实际会跑的那份 BPMN。
        // 否则用户在设计器配好操作菜单/表单内容后「保存 → 测 试」，面板仍按 proc_def_id 读
        // 上一次正式部署的旧模型（保存只更新草稿 bpmn_xml、不刷新部署），表现为「配置消失了」。
        // ⚠️ 仅配置展示类读源（nodes()/links()）在测试态优先用它；node()/operators() 仍读正式部署，
        //    避免真实实例在测试态读到被 neutralizeForTest 降级过的元素。
        try {
            String testProcDefId = processService.latestProcDefId(testKey);
            if (testProcDefId != null && !testProcDefId.isBlank()) {
                WfProcessDefinition patch = new WfProcessDefinition();
                patch.setId(defId);
                patch.setTestProcDefId(testProcDefId);
                defMapper.updateById(patch);
                def.setTestProcDefId(testProcDefId);
            }
        } catch (Exception e) {
            // 记录失败不影响测试部署本身（面板退回读正式部署即可）
            log.warn("[blade-workflow] 记录测试部署 procDefId 失败（面板将退回读正式部署）. defId={}, testKey={}, {}",
                defId, testKey, e.getMessage());
        }
        log.info("[blade-workflow] 流程定义已测试部署到引擎（未改发布状态，独立 key 不顶正式版本）. "
            + "defId={}, testKey={}, deploymentId={}", defId, testKey, deploymentId);
        return deploymentId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveBpmn(Long defId, String bpmnXml, Long baseRevision) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        // D15/R11 乐观锁·前置快速失败：在解析 BPMN 之前先比修订号，冲突立即提示刷新（省解析开销）。
        // 原子 gate 在文末条件 UPDATE（check-then-act 竞态由 MySQL 行锁串行化兜底），失败整体回滚。
        if (baseRevision != null && def.getDraftRevision() != null
            && !baseRevision.equals(def.getDraftRevision())) {
            throw new ServiceException("定义已被他人修改（草稿修订 " + baseRevision + " → "
                + def.getDraftRevision() + "），请刷新页面后重试");
        }
        if (bpmnXml == null || bpmnXml.isBlank()) {
            throw new ServiceException("BPMN 内容不能为空");
        }

        // 解析 BPMN，提取 userTask 作为流程节点
        // 前端传来的 bpmnXml 为 base64（规避 SpringBlade XSS 过滤器对请求体“去标签”，会把 BPMN 的
        // <bpmn:*> 标签整段删掉、只剩文本而解析失败）。此处解码；若已是含 < 的 XML（XSS 已跳过/旧调用）则直接用。
        String xmlSource;
        if (bpmnXml != null && bpmnXml.indexOf('<') >= 0) {
            xmlSource = bpmnXml;
        } else {
            xmlSource = new String(java.util.Base64.getDecoder().decode(bpmnXml), StandardCharsets.UTF_8);
        }
        int docStart = xmlSource.indexOf("<?xml");
        if (docStart < 0) {
            docStart = xmlSource.indexOf("<bpmn:definitions");
        }
        if (docStart > 0) {
            xmlSource = xmlSource.substring(docStart);
        }
        final String xmlInput = xmlSource;

        Process process;
        BpmnModel model;
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(xmlInput.getBytes(StandardCharsets.UTF_8)), false, false);
        } catch (Exception e) {
            // 兜底：bpmn-js 导出的 bpmndi 图形交换信息偶尔会让 flowable 的 StAX 解析抛
            // "Error reading XML"；保存画布只关心流程结构（flow elements），故剔除
            // <bpmndi:BPMNDiagram> 整段后重试。
            try {
                String stripped = xmlInput.replaceAll("(?s)<bpmndi:BPMNDiagram.*?</bpmndi:BPMNDiagram>", "");
                BpmnXMLConverter converter = new BpmnXMLConverter();
                model = converter.convertToBpmnModel(
                    () -> new ByteArrayInputStream(stripped.getBytes(StandardCharsets.UTF_8)), false, false);
                log.warn("[blade-workflow] BPMN 首次解析失败，剔除 bpmndi 后重试成功. defId={}", defId, e);
            } catch (Exception e2) {
                Throwable cause = e2.getCause() != null ? e2.getCause() : e2;
                String causeMsg = cause.getMessage();
                // 落盘完整 XML 便于精确定位
                try {
                    java.nio.file.Files.writeString(
                        java.nio.file.Path.of("d:/temp/bpmn_" + defId + ".xml"), xmlInput, StandardCharsets.UTF_8);
                } catch (Exception ignore) {
                    // ignore
                }
                byte[] head = xmlInput.substring(0, Math.min(xmlInput.length(), 64)).getBytes(StandardCharsets.UTF_8);
                StringBuilder hex = new StringBuilder();
                for (byte b : head) {
                    hex.append(String.format("%02x ", b & 0xff));
                }
                log.error("[blade-workflow] BPMN 解析失败. defId={}, cause={}, headHex={}", defId, causeMsg, hex, e2);
                throw new ServiceException("BPMN 解析失败：" + causeMsg);
            }
        }
        process = model.getMainProcess();
        String procId = process.getId();
        // 仅当 proc_key 尚未设置时才用 BPMN process id 校正：导入流程已派生独立 key（如
        // comprehensiveApproval_2），此处必须保留、不得覆盖回 BPMN 原 id——否则同文件多次导入
        // 会撞唯一键 uk_proc_key_version，且失去「独立流程」语义。设计器流程创建时 proc_key 即等于
        // BPMN id（非空），此处永不触发覆盖，行为不变。
        if (procId != null && !procId.isBlank()
            && (def.getProcKey() == null || def.getProcKey().isBlank())) {
            def.setProcKey(procId);
        }
        // 4.12 审计：保存覆盖前的旧 BPMN XML，用于提取变更前的 wf:operator 配置摘要
        String oldBpmnXml = def.getBpmnXml();
        def.setBpmnXml(xmlInput);
        defMapper.updateById(def);

        // D15/R11 乐观锁·原子 gate：条件递增草稿修订号（check-then-act 残余竞态由
        // MySQL 行锁把并发同 key 的条件 UPDATE 串行化兜底：另一请求先递增后，本请求
        // 的 WHERE 不再命中 → rows=0 → 抛异常回滚本事务，XML 覆盖一并撤销）。
        // baseRevision 为 NULL（兼容旧前端/脚本）时无条件递增、不校验。
        if (baseRevision == null) {
            defMapper.update(null, Wrappers.<WfProcessDefinition>lambdaUpdate()
                .eq(WfProcessDefinition::getId, defId)
                .setSql("draft_revision = COALESCE(draft_revision, 0) + 1"));
        } else {
            int rows = defMapper.update(null, Wrappers.<WfProcessDefinition>lambdaUpdate()
                .eq(WfProcessDefinition::getId, defId)
                .eq(WfProcessDefinition::getDraftRevision, baseRevision)
                .setSql("draft_revision = draft_revision + 1"));
            if (rows == 0) {
                throw new ServiceException("定义已被他人修改，请刷新页面后重试");
            }
        }

        // 解析画布元素 → 按 nodeKey upsert 节点。
        // 关键：不能整体 delete+insert，否则节点信息（类型/审批方式/扩展/操作者）会被清空。
        Map<String, WfProcessNode> existNodes = new LinkedHashMap<>();
        for (WfProcessNode n : nodes(defId)) {
            existNodes.putIfAbsent(n.getNodeKey(), n);
        }
        // 4.12 审计：旧 BPMN 的操作者配置摘要（wf:operator 不在 extJson 内，需单独纳入审计快照）
        java.util.Map<String, String> oldOperatorDigest = nodeOperatorDigest(oldBpmnXml);
        Set<String> seenNodeKeys = new HashSet<>();
        // 列表顺序（sortOrder）由用户在「节点信息」列表拖拽维护：已有节点保留其 sortOrder，
        // 仅给新增节点续接（现有最大值 + 1 …），避免保存画布时把手动排序打回流程顺序。
        int newSort = 1;
        for (WfProcessNode n : existNodes.values()) {
            if (n.getSortOrder() != null && n.getSortOrder() >= newSort) {
                newSort = n.getSortOrder() + 1;
            }
        }
        for (FlowElement fe : new ArrayList<>(process.getFlowElements())) {
            Integer nodeType = nodeTypeOf(fe);
            if (nodeType == null) {
                continue;
            }
            String key = fe.getId();
            String nodeName = defaultNodeName(fe, nodeType);
            WfProcessNode exist = existNodes.get(key);
            if (exist != null) {
                // 保留既有语义属性与操作者，仅同步画布名称（sortOrder 由列表拖拽维护，不覆盖）
                String beforeSnap = withOperatorDigest(nodeSnapshot(exist), oldOperatorDigest.get(key));
                exist.setNodeName(nodeName);
                nodeMapper.updateById(exist);
                // 审计：ext_json 等配置由其它路径写入后同样经本方法保存，快照对比能覆盖
                WfProcessNode afterAudit = new WfProcessNode();
                afterAudit.setNodeKey(exist.getNodeKey());
                afterAudit.setNodeName(exist.getNodeName());
                afterAudit.setNodeType(exist.getNodeType());
                afterAudit.setSignOrder(exist.getSignOrder());
                afterAudit.setSortOrder(exist.getSortOrder());
                afterAudit.setExtJson(exist.getExtJson());
                // before 快照放 extJson 字段复用：审计里 beforeJson 用字符串直传的重载
                auditNodeChangeRaw(defId, exist.getNodeKey(), nodeName, beforeSnap,
                    withOperatorDigest(nodeSnapshot(afterAudit), operatorDigest(fe)),
                    "UPDATE", def.getDraftRevision());
            } else {
                // ⚠️ 唯一索引 uk_def_node(def_id,node_key) 不含 is_deleted：节点被逻辑删除后
                //    行仍在、唯一键仍被占用，而 @TableLogic 让 nodes(defId) 看不到它，
                //    于是画布把该节点重新加回来时会走到这里 insert → DuplicateKeyException。
                //    故先查「含已删除行」：命中则复活复用原行，未命中才新建。
                WfProcessNode ghost = nodeMapper.selectAnyByDefAndKey(defId, key);
                if (ghost != null) {
                    nodeMapper.reviveNode(defId, key, nodeName, nodeType, 0, newSort++);
                    log.info("[blade-workflow] saveBpmn 复活逻辑删除节点: defId={}, nodeKey={}, oldId={}", defId, key, ghost.getId());
                    auditNodeChangeRaw(defId, key, nodeName, nodeSnapshot(ghost), null, "RESTORE", def.getDraftRevision());
                    // 回收站：节点复活后把对应快照标记为已恢复（status=0），避免重复出现在回收站
                    try {
                        if (nodeRecycleMapper != null) {
                            java.util.List<WfNodeRecycle> recs = nodeRecycleMapper.selectList(
                                Wrappers.<WfNodeRecycle>lambdaQuery().eq(WfNodeRecycle::getDefId, defId)
                                    .eq(WfNodeRecycle::getNodeKey, key).eq(WfNodeRecycle::getStatus, 1));
                            for (WfNodeRecycle r : recs) {
                                r.setStatus(0);
                                nodeRecycleMapper.updateById(r);
                            }
                        }
                    } catch (Exception ignore) {
                        log.warn("[blade-workflow] 回收站快照标记恢复失败. defId={}, nodeKey={}", defId, key);
                    }
                } else {
                    WfProcessNode node = new WfProcessNode();
                    node.setDefId(defId);
                    node.setNodeKey(key);
                    node.setNodeName(nodeName);
                    node.setNodeType(nodeType);
                    node.setSignOrder(0); // 或签
                    node.setSortOrder(newSort++);
                    nodeMapper.insert(node);
                    auditNodeChangeRaw(defId, key, nodeName, null, nodeSnapshot(node), "CREATE", def.getDraftRevision());
                }
            }
            seenNodeKeys.add(key);
        }
        // 删除画布上已不存在的节点及其操作者 / 字段权限 / 明细权限。
        // ⚠️ 字段权限按 (def_id, node_key) 存储，必须一并清理：
        //    否则节点删除后权限行残留成孤儿，日后新建节点若复用了同一 nodeKey，旧权限矩阵会「复活」。
        for (WfProcessNode n : existNodes.values()) {
            if (!seenNodeKeys.contains(n.getNodeKey())) {
                // 回收站：删除前先存完整配置快照（节点属性 + extJson + 操作者 + 字段/明细权限）
                writeNodeRecycleSnapshot(defId, n, def.getDraftRevision());
                operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery().eq(WfNodeOperator::getNodeId, n.getId()));
                fieldPermMapper.delete(Wrappers.<WfNodeFieldPerm>lambdaQuery()
                    .eq(WfNodeFieldPerm::getDefId, defId)
                    .eq(WfNodeFieldPerm::getNodeKey, n.getNodeKey()));
                detailPermMapper.delete(Wrappers.<WfNodeDetailPerm>lambdaQuery()
                    .eq(WfNodeDetailPerm::getDefId, defId)
                    .eq(WfNodeDetailPerm::getNodeKey, n.getNodeKey()));
                auditNodeChangeRaw(defId, n.getNodeKey(), n.getNodeName(), nodeSnapshot(n), null,
                    "DELETE", def.getDraftRevision());
                nodeMapper.deleteById(n.getId());
                // 跨服务清理该节点的布局（form_layout），避免画布删节点后留下孤儿布局
                try {
                    deleteFormLayoutIfUnused(def, n.getNodeKey(), defId);
                } catch (Exception e) {
                    log.warn("[blade-workflow] 清理节点布局失败（节点已移除）. defId={}, nodeKey={}", defId, n.getNodeKey(), e);
                }
            }
        }

        // 解析 SequenceFlow → 按 from→to upsert 出口（保留已配置的条件/必经/退回等）。
        // 关键：把「经过网关」的连线折叠成「节点 → 节点」出口（A→网关→B 记为 A→B，
        // via_gateway=1），否则网关分支在「出口信息」里完全不可见、条件也无法配置，
        // 且部署时条件注入（injectLinkConditions 按 A→B 匹配）也会漏掉网关分支。
        Map<String, WfNodeLink> existLinks = new LinkedHashMap<>();
        for (WfNodeLink l : links(defId)) {
            existLinks.putIfAbsent(linkKey(l.getFromNodeKey(), l.getToNodeKey()), l);
        }
        // 网关 default 属性是默认出口的事实源
        Set<String> defaultFlowIds = new HashSet<>();
        for (FlowElement fe : process.getFlowElements()) {
            if (fe instanceof Gateway gw && gw.getDefaultFlow() != null) {
                defaultFlowIds.add(gw.getDefaultFlow());
            }
        }
        // 全量出边（含网关端点），按物理连线建出口；cond 取 BPMN sequenceFlow 条件（设计期多为空，以库里为准）
        Map<String, List<SeqEdge>> outEdges = new LinkedHashMap<>();
        for (FlowElement fe : new ArrayList<>(process.getFlowElements())) {
            if (!(fe instanceof SequenceFlow sf)) {
                continue;
            }
            String from = sf.getSourceRef();
            String to = sf.getTargetRef();
            if (from == null || to == null) {
                continue;
            }
            BpmnExtensionUtil.WfLinkExt linkExt = BpmnExtensionUtil.readLink(sf);
            outEdges.computeIfAbsent(from, k -> new ArrayList<>())
                .add(new SeqEdge(
                    to,
                    sf.getConditionExpression(),
                    linkExt == null ? null : linkExt.numberRule,
                    defaultFlowIds.contains(sf.getId())));
        }
        // 边界事件不是独立的流转节点：它附加在宿主上，其出线应视为「宿主的逃逸出口」（超时/异常等），
        // 必须归入宿主，否则——
        // 1) bpmn-js「追加边界事件」会把宿主原出线(A→B)的 sourceRef 改挂到边界事件(BE→B)，
        //    删除边界事件时这条线随之一并被删，宿主原出口(含出口条件)丢失；
        // 2) 会产生 BE→X 的孤立出口，出口信息里出现无意义的边界事件连线。
        // 故：把边界事件出线并入宿主、并把边界事件本身从出边起点中剔除。
        Map<String, String> beHost = new LinkedHashMap<>();
        for (FlowElement fe : new ArrayList<>(process.getFlowElements())) {
            if (fe instanceof BoundaryEvent be && be.getAttachedToRef() != null
                && seenNodeKeys.contains(be.getAttachedToRef().getId())) {
                beHost.put(be.getId(), be.getAttachedToRef().getId());
            }
        }
        for (Map.Entry<String, String> en : beHost.entrySet()) {
            List<SeqEdge> bes = outEdges.remove(en.getKey());
            if (bes != null && !bes.isEmpty()) {
                outEdges.computeIfAbsent(en.getValue(), k -> new ArrayList<>()).addAll(bes);
            }
        }
        // 旧折叠出口的条件迁移：历史数据把「A→B（经网关 G）」记成一条逻辑出口，其条件实际
        // 应挂在 G→B 这条物理线上。改成按物理连线存出口后，若直接丢弃会丢失用户已配置的条件，
        // 故先按 (G→B) 收集旧条件，供新建 / 补空物理出口时回填。
        Map<String, String> legacyBranchCond = new LinkedHashMap<>();
        for (WfNodeLink l : existLinks.values()) {
            String gw = l.getViaGatewayKey();
            if (gw != null && !gw.isBlank() && l.getToNodeKey() != null
                && l.getConditionExpr() != null && !l.getConditionExpr().isBlank()) {
                legacyBranchCond.putIfAbsent(linkKey(gw, l.getToNodeKey()), l.getConditionExpr());
            }
        }
        Set<String> seenLinkKeys = new HashSet<>();
        int linkSort = 1;
        // 每条物理连线各存一条出口（不再折叠）：网关已入 wf_process_node（节点类型 7），
        // 故 from/to 两端都是真实节点，「节点→网关」「网关→节点」各自成为独立出口，
        // 画布上点任意一条线都能查看 / 编辑它自己的出口信息。
        // 边界事件的出线已在 outEdges 中并入宿主，不会出现 BE→X 孤立出口。
        for (Map.Entry<String, List<SeqEdge>> en : outEdges.entrySet()) {
            String from = en.getKey();
            if (!seenNodeKeys.contains(from)) {
                continue;
            }
            for (SeqEdge e : en.getValue()) {
                String to = e.to;
                if (!seenNodeKeys.contains(to)) {
                    continue;
                }
                String k = linkKey(from, to);
                String cond = e.cond;
                WfNodeLink exist = existLinks.get(k);
                if (exist != null) {
                    exist.setSortOrder(linkSort++);
                    exist.setViaGateway(0);
                    exist.setViaGatewayKey(null);
                    exist.setIsDefault(e.isDefault ? 1 : 0);
                    if (e.numberRule != null) {
                        exist.setNumberRule("1".equals(e.numberRule) ? "1" : "");
                    }
                    // 已存在但没有条件的：优先用 BPMN 上的条件，否则回填旧折叠出口迁移来的
                    // 条件（仅补空，绝不覆盖用户现已配置的条件）
                    if (exist.getConditionExpr() == null || exist.getConditionExpr().isBlank()) {
                        String c = (cond != null && !cond.isBlank()) ? cond : legacyBranchCond.get(k);
                        if (c != null && !c.isBlank()) {
                            exist.setConditionExpr(c);
                        }
                    }
                    linkMapper.updateById(exist);
                } else {
                    WfNodeLink link = new WfNodeLink();
                    link.setDefId(defId);
                    link.setFromNodeKey(from);
                    link.setToNodeKey(to);
                    link.setIsReject(0);
                    link.setIsMustPass(0);
                    link.setIsDefault(e.isDefault ? 1 : 0);
                    link.setViaGateway(0);
                    link.setViaGatewayKey(null);
                    if (e.numberRule != null) {
                        link.setNumberRule("1".equals(e.numberRule) ? "1" : "");
                    }
                    String c = (cond != null && !cond.isBlank()) ? cond : legacyBranchCond.get(k);
                    if (c != null && !c.isBlank()) {
                        link.setConditionExpr(c);
                    }
                    link.setSortOrder(linkSort++);
                    linkMapper.insert(link);
                }
                seenLinkKeys.add(k);
            }
        }
        // 删除画布上已不存在的出口
        for (WfNodeLink l : existLinks.values()) {
            if (!seenLinkKeys.contains(linkKey(l.getFromNodeKey(), l.getToNodeKey()))) {
                linkMapper.deleteById(l.getId());
            }
        }
        log.info("[blade-workflow] BPMN 已保存并解析. defId={}, procKey={}, nodeCount={}, linkCount={}",
            defId, def.getProcKey(), seenNodeKeys.size(), seenLinkKeys.size());
        return defId;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long importNewDefinition(DefinitionImportDTO dto) {
        if (dto == null || dto.getBpmnXml() == null || dto.getBpmnXml().isBlank()) {
            throw new ServiceException("BPMN 内容不能为空");
        }
        // 解析 BPMN process id 作为基准 key。
        String baseKey = extractProcKey(dto.getBpmnXml());

        // 【产品语义】导入 = 重新创建一条「独立」的流程定义，不是原流程的版本。
        //
        // 约束：saveBpmn（importBpmnXml 必经）会把 proc_key 强制覆盖成 BPMN 的 process id；
        // 而同一份 BPMN 的 process id 固定（如 comprehensiveApproval），若直接用它当 proc_key，
        // 受唯一键 (proc_key, version) 约束只能退化成原流程的「版本」，与需求相悖。
        // 故此处为导入派生一个【独立 proc_key】（comprehensiveApproval_2 / _3 …），使新导入成为
        // 真正独立的流程（独立版本组、互不干扰），且不会覆盖/删除任何既有流程。
        String finalKey = (baseKey != null && !baseKey.isBlank())
            ? uniqueProcKey(baseKey) : ("import_" + System.currentTimeMillis());

        WfProcessDefinition def = new WfProcessDefinition();
        def.setName(dto.getName() != null && !dto.getName().isBlank() ? dto.getName() : "未命名流程");
        def.setFormId(dto.getFormId());
        def.setType(dto.getType());
        def.setVersion(1);            // 独立流程，固定版本 1（不再是 max+1 的版本递增）
        def.setStatus(0);
        def.setProcKey(finalKey);
        defMapper.insert(def);
        Long defId = def.getId();
        // 自锚定：新导入的定义独立成组（版本组锚点 = 自身 id），刻意不与任何其它流程合并。
        // 不能直接 setActiveVersionId(null)：MP 插入策略会跳过 null 字段，落到库列默认值 -1，
        // 导致前端「版本组仅显示激活版本」过滤把该草稿整行丢弃、列表看不到。
        def.setActiveVersionId(defId);
        defMapper.updateById(def);
        // saveBpmn 已改为「proc_key 非空则不覆盖」，上面设置的独立 key（finalKey）会被保留，
        // 无需再改回；导入即得到一条真正独立的流程（独立版本组、互不干扰）。
        importBpmnXml(defId, dto.getBpmnXml());
        return defId;
    }

    /**
     * 为导入派生一个不与既有活跃流程冲突的独立 proc_key。
     * 基准 key 已存在时追加 _2 / _3 …（如 comprehensiveApproval → comprehensiveApproval_2）。
     * 仅比对未逻辑删除的行（@TableLogic 会自动过滤 is_deleted=1）。
     */
    private String uniqueProcKey(String base) {
        String cand = base;
        int i = 2;
        while (defMapper.selectCount(Wrappers.<WfProcessDefinition>lambdaQuery()
                .eq(WfProcessDefinition::getProcKey, cand)) > 0) {
            cand = base + "_" + i;
            i++;
        }
        return cand;
    }

    /** 从 BPMN XML（base64 或原文）解析 <process id="...">，作为 proc_key 初值 */
    private String extractProcKey(String bpmnXml) {
        if (bpmnXml == null || bpmnXml.isBlank()) {
            return null;
        }
        String xml = bpmnXml.indexOf('<') >= 0 ? bpmnXml
            : new String(java.util.Base64.getDecoder().decode(bpmnXml), java.nio.charset.StandardCharsets.UTF_8);
        // BPMN 设计器导出用 <bpmn:process>（带命名空间前缀），indexOf("<process") 匹配不到，
        // 导致发布时 flowKey 回退到 stored proc_key；若 stored key 与 XML 内 process id 不一致，
        // latestProcDefId 查不到引擎定义 → proc_def_id 为 null → 发起报「引擎中不存在该流程定义」。
        // 用正则兼容「<process」与「<bpmn:process」两种写法，并从匹配到的 process 起始标签后取 id。
        java.util.regex.Matcher pm = java.util.regex.Pattern
            .compile("<(?:[A-Za-z_][\\w.-]*:)?process\\b[^>]*>", java.util.regex.Pattern.CASE_INSENSITIVE)
            .matcher(xml);
        if (!pm.find()) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("id\\s*=\\s*\"([^\"]+)\"").matcher(xml.substring(pm.start()));
        return m.find() ? m.group(1) : null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long importBpmnXml(Long defId, String bpmnXml) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        // 1) 复用 saveBpmn：落库 BPMN、按节点/出口 upsert（节点信息 / 出口信息），procKey 校正
        //    baseRevision=null：导入属系统内部写，不做草稿乐观锁校验
        saveBpmn(defId, bpmnXml, null);
        // 2) 重新读取已解码落库的 XML，解析 wf: 扩展并填充三张表
        WfProcessDefinition saved = defMapper.selectById(defId);
        String xml = saved.getBpmnXml();
        if (xml != null && !xml.isBlank()) {
            parseAndSaveWfExtensions(defId, xml);
        }
        return defId;
    }

    /**
     * 解析 BPMN XML 中的 {@code wf:} 扩展并自动配置节点操作者 / 自定义操作 / 字段权限。
     *
     * <p>关键点：直接用 DOM 解析<b>原始 XML 字符串</b>（而非 Flowable 的
     * {@code BpmnModel.getExtensionElements()}），避免依赖 Flowable 对自定义命名空间的
     * 解析细节；{@code wf:} 容器写在各任务元素的 {@code extensionElements} 内。解析结果以
     * 节点 id（= nodeKey）为锚点写入三张表，对<b>每个含 wf: 扩展的节点</b>采用「先删后插」
     * 的覆盖式写入，保证重复导入幂等。</p>
     */
    private void parseAndSaveWfExtensions(Long defId, String xml) {
        // nodeKey → 节点 DB id（操作者表以 nodeId 外键关联）
        Map<String, Long> nodeKey2Id = new LinkedHashMap<>();
        for (WfProcessNode n : nodes(defId)) {
            if (n.getNodeKey() != null) {
                nodeKey2Id.put(n.getNodeKey(), n.getId());
            }
        }

        Document doc;
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(false);
            dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            dbf.setExpandEntityReferences(false);
            DocumentBuilder db = dbf.newDocumentBuilder();
            doc = db.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            log.warn("[blade-workflow] 解析 wf: 扩展失败（跳过自动配置）: {}", e.getMessage());
            return;
        }

        NodeList all = doc.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Node node = all.item(i);
            if (!(node instanceof Element el)) {
                continue;
            }
            // wf: 容器嵌套在 extensionElements 内，先下钻
            Element ext = firstChildElement(el, "extensionElements");
            if (ext == null) {
                continue;
            }
            String nodeKey = el.getAttribute("id");
            Long nodeId = nodeKey2Id.get(nodeKey);
            if (nodeId == null) {
                log.warn("[blade-workflow] importBpmn 节点在流程中不存在，跳过 wf 扩展: nodeKey={}", nodeKey);
                continue;
            }

            // —— 新格式优先（BpmnExtensionUtil.writeNode / 回填作业产出）：语义统一收敛在 wf:node 内 ——
            // 各分类「仅当 BPMN 显式携带该子元素时才同步」：避免未迁移分类（仍存于 wf_* 的存量数据）
            // 被「先删后插」误清空（过渡期双轨安全）。例如仅迁移了操作者、字段权限仍走 REST 的节点，
            // 不会因 wf:node 存在而把字段权限洗掉。
            Element wfNode = firstChildElement(ext, "wf:node");
            if (wfNode != null) {
                // operatorSynced=1 表示设计器整体写回操作者；空 operator 列表也必须清空旧台账。
                // 无标记时沿旧口径：仅当 BPMN 显式携带 wf:operator 子元素才同步，保护未迁移分类。
                boolean operatorSynced = "1".equals(wfNode.getAttribute("operatorSynced"))
                    || "true".equalsIgnoreCase(wfNode.getAttribute("operatorSynced"));
                if (operatorSynced || !childElements(wfNode, "wf:operator").isEmpty()) {
                    importNodeOperatorsFromWfNode(nodeId, wfNode);
                }
                if (!childElements(wfNode, "wf:operation").isEmpty()) {
                    importNodeCustomOpsFromWfNode(defId, nodeKey, wfNode);
                }
                if (!childElements(wfNode, "wf:fieldPerm").isEmpty()) {
                    importNodeFieldPermsFromWfNode(defId, nodeKey, wfNode);
                }
                if (!childElements(wfNode, "wf:timeout").isEmpty()) {
                    importNodeTimeoutsFromWfNode(defId, nodeKey, wfNode);
                }
                // 节点扩展 JSON（操作菜单 / 退回白名单 / 表单内容等自由 JSON）：
                // 从 extJson 子元素取出写回 wf_process_node.ext_json，使导入 BPMN 也能落库。
                // 元素名与 BpmnExtensionUtil.readNode/writeNode 一致，为无前缀的 "extJson"
                // （非 "wf:extJson"），见 BpmnExtensionUtil:245/:381。
                // 仅当 BPMN 显式携带时才同步，过渡期双轨安全（未迁移节点不会被洗空）。
                Element extJsonEl = firstChildElement(wfNode, "extJson");
                if (extJsonEl != null) {
                    String ej = extJsonEl.getTextContent();
                    if (ej != null && !ej.isBlank()) {
                        WfProcessNode extNode = new WfProcessNode();
                        extNode.setId(nodeId);
                        extNode.setExtJson(ej.trim());
                        nodeMapper.updateById(extNode);
                    }
                }
                continue;
            }

            // —— 旧格式兼容（历史 BPMN 未回填）：平行容器 wf:operators / wf:customOperations / wf:fieldPerms ——
            Element wfOps = firstChildElement(ext, "wf:operators");
            Element wfCustom = firstChildElement(ext, "wf:customOperations");
            Element wfPerm = firstChildElement(ext, "wf:fieldPerms");
            if (wfOps == null && wfCustom == null && wfPerm == null) {
                continue;
            }

            // —— 节点操作者：wf:operators/wf:operator（type/person|role|dept|all, value, signOrder）——
            if (wfOps != null) {
                operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery()
                    .eq(WfNodeOperator::getNodeId, nodeId));
                for (Element opEl : childElements(wfOps, "wf:operator")) {
                    WfNodeOperator op = new WfNodeOperator();
                    op.setNodeId(nodeId);
                    String type = attr(opEl, "type", "person");
                    op.setOpType(opTypeOf(type));
                    op.setObjId(attr(opEl, "value", null));
                    op.setGroupNo(1);
                    op.setSignOrder(parseIntSafe(attr(opEl, "signOrder", null), 1));
                    op.setBatchNo(1);
                    op.setCanView(1);
                    op.setGroupName(opTypeName(type));
                    operatorMapper.insert(op);
                }
            }

            // —— 自定义操作：wf:customOperations/wf:operation（按钮 + 动作 + 权限矩阵）——
            if (wfCustom != null) {
                List<WfCustomOperationFull> fulls = new ArrayList<>();
                for (Element opEl : childElements(wfCustom, "wf:operation")) {
                    WfCustomOperationFull full = new WfCustomOperationFull();
                    WfCustomOperation op = new WfCustomOperation();
                    op.setBtnName(attr(opEl, "btnName", null));
                    op.setBtnOrder(parseIntSafe(attr(opEl, "btnOrder", null), 0));
                    op.setActionType(parseIntSafe(attr(opEl, "actionType", null), 2));
                    op.setEnabled(parseIntSafe(attr(opEl, "enabled", null), 1));
                    WfCustomOperationAction action = new WfCustomOperationAction();
                    action.setFlowOperation(flowOperationOf(op.getBtnName()));
                    action.setOpinion(op.getBtnName());
                    full.setOp(op);
                    full.setAction(action);
                    List<WfCustomOperationRight> rights = new ArrayList<>();
                    for (Element rEl : childElements(opEl, "wf:right")) {
                        WfCustomOperationRight r = new WfCustomOperationRight();
                        r.setRightType(attr(rEl, "rightType", null));
                        r.setRightValue(attr(rEl, "rightValue", null));
                        rights.add(r);
                    }
                    full.setRights(rights);
                    fulls.add(full);
                }
                // saveBatch 内部按 defId+nodeKey 覆盖式删插（含 action/right 级联），保证外键一致
                customOperationService.saveBatch(defId, nodeKey, fulls);
            }

            // —— 字段权限：wf:fieldPerms/wf:fieldPerm（scope/fieldName/perm）——
            if (wfPerm != null) {
                fieldPermMapper.delete(Wrappers.<WfNodeFieldPerm>lambdaQuery()
                    .eq(WfNodeFieldPerm::getDefId, defId)
                    .eq(WfNodeFieldPerm::getNodeKey, nodeKey));
                for (Element pEl : childElements(wfPerm, "wf:fieldPerm")) {
                    WfNodeFieldPerm p = new WfNodeFieldPerm();
                    p.setDefId(defId);
                    p.setNodeKey(nodeKey);
                    p.setScope(attr(pEl, "scope", "main"));
                    p.setFieldName(attr(pEl, "fieldName", null));
                    int perm = parseIntSafe(attr(pEl, "perm", null), 1);
                    p.setPerm(perm);
                    applyThreeDim(p, perm);
                    fieldPermMapper.insert(p);
                }
            }
        }
    }

    /** 从新格式 wf:node 读取操作者并覆盖式写入 wf_node_operator（字段齐全：opType/objId/groupNo/levelMin/levelMax/协办/条件…） */
    private void importNodeOperatorsFromWfNode(Long nodeId, Element wfNode) {
        operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery()
            .eq(WfNodeOperator::getNodeId, nodeId));
        for (Element opEl : childElements(wfNode, "wf:operator")) {
            WfNodeOperator op = new WfNodeOperator();
            op.setNodeId(nodeId);
            op.setOpType(parseIntSafe(attr(opEl, "opType", null), 3));
            op.setObjId(attr(opEl, "objId", null));
            op.setGroupNo(parseIntSafe(attr(opEl, "groupNo", null), 1));
            op.setBhxj(parseIntSafe(attr(opEl, "bhxj", null), 0));
            op.setLevelMin(parseIntOrNull(attr(opEl, "levelMin", null)));
            op.setLevelMax(parseIntOrNull(attr(opEl, "levelMax", null)));
            op.setSignOrder(parseIntSafe(attr(opEl, "signOrder", null), 1));
            op.setBatchNo(parseIntSafe(attr(opEl, "batchNo", null), 1));
            op.setGroupName(attr(opEl, "groupName", null));
            op.setCanView(parseIntSafe(attr(opEl, "canView", null), 1));
            op.setConditionJson(attr(opEl, "conditionJson", null));
            op.setIsCoadjutant(parseIntSafe(attr(opEl, "isCoadjutant", null), 0));
            op.setCoadjutants(attr(opEl, "coadjutants", null));
            op.setIsPending(parseIntSafe(attr(opEl, "isPending", null), 0));
            op.setIsModify(parseIntSafe(attr(opEl, "isModify", null), 0));
            op.setSignType(parseIntSafe(attr(opEl, "signType", null), 0));
            // matrixJson 非表列（仅 BPMN 读源装配），此处在内存对象上携带，便于同进程消费方一致
            op.setMatrixJson(attr(opEl, "matrixJson", null));
            operatorMapper.insert(op);
        }
    }

    /** 从新格式 wf:node 读取自定义操作（按钮 + 动作 + 权限矩阵），复用 saveBatch 级联写入 */
    private void importNodeCustomOpsFromWfNode(Long defId, String nodeKey, Element wfNode) {
        List<WfCustomOperationFull> fulls = new ArrayList<>();
        for (Element opEl : childElements(wfNode, "wf:operation")) {
            WfCustomOperationFull full = new WfCustomOperationFull();
            WfCustomOperation op = new WfCustomOperation();
            op.setDefId(defId);
            op.setNodeKey(nodeKey);
            op.setBtnName(attr(opEl, "btnName", null));
            op.setBtnOrder(parseIntSafe(attr(opEl, "btnOrder", null), 0));
            op.setActionType(parseIntSafe(attr(opEl, "actionType", null), 2));
            op.setEnabled(parseIntSafe(attr(opEl, "enabled", null), 1));
            WfCustomOperationAction action = new WfCustomOperationAction();
            action.setFlowOperation(flowOperationOf(op.getBtnName()));
            action.setOpinion(op.getBtnName());
            full.setOp(op);
            full.setAction(action);
            List<WfCustomOperationRight> rights = new ArrayList<>();
            for (Element rEl : childElements(opEl, "wf:right")) {
                WfCustomOperationRight r = new WfCustomOperationRight();
                r.setRightType(attr(rEl, "rightType", null));
                r.setRightValue(attr(rEl, "rightValue", null));
                rights.add(r);
            }
            full.setRights(rights);
            fulls.add(full);
        }
        customOperationService.saveBatch(defId, nodeKey, fulls);
    }

    /** 从新格式 wf:node 读取字段权限并覆盖式写入 wf_node_field_perm（field/perm，scope 默认 main；明细表权限以 dt{idx} 形式携带） */
    private void importNodeFieldPermsFromWfNode(Long defId, String nodeKey, Element wfNode) {
    	int removed = fieldPermMapper.delete(Wrappers.<WfNodeFieldPerm>lambdaQuery()
    		.eq(WfNodeFieldPerm::getDefId, defId)
    		.eq(WfNodeFieldPerm::getNodeKey, nodeKey));
    	int inserted = 0;
    	for (Element pEl : childElements(wfNode, "wf:fieldPerm")) {
    		WfNodeFieldPerm p = new WfNodeFieldPerm();
    		p.setDefId(defId);
    		p.setNodeKey(nodeKey);
    		String scope = attr(pEl, "scope", "main");
    		p.setScope(scope == null || scope.isBlank() ? "main" : scope);
    		p.setFieldName(attr(pEl, "field", null));
    		int perm = parseIntSafe(attr(pEl, "perm", null), 1);
    		p.setPerm(perm);
    		// 三维度：BPMN 显式携带（scope/三维度补齐后）时优先，否则按 perm 反推（向后兼容历史 BPMN）
    		String vis = attr(pEl, "visible", null);
    		String edt = attr(pEl, "editable", null);
    		String req = attr(pEl, "required", null);
    		if (vis != null || edt != null || req != null) {
    			p.setIsVisible(parseIntSafe(vis, 0));
    			p.setIsEditable(parseIntSafe(edt, 0));
    			p.setIsRequired(parseIntSafe(req, 0));
    		} else {
    			applyThreeDim(p, perm);
    		}
    		fieldPermMapper.upsertFieldPerm(p);
    		inserted++;
    	}
    	log.warn("[blade-workflow] importNodeFieldPermsFromWfNode defId={} nodeKey={} removed={} inserted={}",
    		defId, nodeKey, removed, inserted);
    }

    /** 从新格式 wf:node 读取超时规则并覆盖式写入 wf_node_timeout（按 NodeTimeoutModal 的 BPMN 写入） */
    private void importNodeTimeoutsFromWfNode(Long defId, String nodeKey, Element wfNode) {
        timeoutMapper.delete(Wrappers.<WfNodeTimeout>lambdaQuery()
            .eq(WfNodeTimeout::getDefId, defId)
            .eq(WfNodeTimeout::getNodeKey, nodeKey));
        for (Element tEl : childElements(wfNode, "wf:timeout")) {
            WfNodeTimeout t = new WfNodeTimeout();
            t.setDefId(defId);
            t.setNodeKey(nodeKey);
            t.setSeq(parseIntSafe(attr(tEl, "seq", null), 0));
            t.setEnabled(parseIntSafe(attr(tEl, "enabled", null), 1));
            t.setStartType(parseIntSafe(attr(tEl, "startType", null), 1));
            t.setStartField(attr(tEl, "startField", null));
            t.setEndType(parseIntSafe(attr(tEl, "endType", null), 1));
            t.setEndFixedTime(attr(tEl, "endFixedTime", null));
            t.setEndField(attr(tEl, "endField", null));
            t.setDurationMin(parseIntOrNull(attr(tEl, "durationMin", null)));
            t.setActionWay(attr(tEl, "actionWay", "autoApprove"));
            t.setOpinion(attr(tEl, "opinion", null));
            t.setOperatorIds(attr(tEl, "operatorIds", null));
            t.setRemindBeforeOperator(parseIntSafe(attr(tEl, "remindBeforeOperator", null), 0));
            t.setRemindTypes(attr(tEl, "remindTypes", null));
            t.setRemindPersons(attr(tEl, "remindPersons", null));
            timeoutMapper.insert(t);
        }
    }

    private Integer parseIntOrNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    /** 节点内首个指定名的子元素（非递归） */
    private Element firstChildElement(Element parent, String name) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node c = children.item(i);
            if (c instanceof Element && name.equals(c.getNodeName())) {
                return (Element) c;
            }
        }
        return null;
    }

    /** 节点内全部指定名的子元素（非递归） */
    private List<Element> childElements(Element parent, String name) {
        List<Element> result = new ArrayList<>();
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node c = children.item(i);
            if (c instanceof Element && name.equals(c.getNodeName())) {
                result.add((Element) c);
            }
        }
        return result;
    }

    private String attr(Element el, String name, String def) {
        String v = el.getAttribute(name);
        return (v == null || v.isEmpty()) ? def : v;
    }

    private int parseIntSafe(String s, int def) {
        if (s == null || s.isBlank()) {
            return def;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    /** wf:operator type → opType（按 OperatorDBType：3人员 1部门 2角色 4所有人） */
    private int opTypeOf(String type) {
        if (type == null) {
            return 3;
        }
        switch (type) {
            case "dept":
                return 1;
            case "role":
                return 2;
            case "person":
                return 3;
            case "all":
            case "everyone":
                return 4;
            default:
                return 3;
        }
    }

    private String opTypeName(String type) {
        if (type == null) {
            return "人员";
        }
        switch (type) {
            case "dept":
                return "部门";
            case "role":
                return "角色";
            case "person":
                return "人员";
            case "all":
            case "everyone":
                return "所有人";
            default:
                return "人员";
        }
    }

    /** 按钮中文名 → 流程操作标识（actionType=2 的动作 key）；未知则按名生成 slug */
    private String flowOperationOf(String btnName) {
        if (btnName == null) {
            return "custom";
        }
        String key = FLOW_OP_MAP.get(btnName);
        if (key != null) {
            return key;
        }
        StringBuilder sb = new StringBuilder();
        for (char c : btnName.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.length() > 0 ? sb.toString() : "custom";
    }

    /** 由 perm（0隐藏 1只读 2可编辑 3必填）推导三维度列（is_visible/is_editable/is_required） */
    private void applyThreeDim(WfNodeFieldPerm p, int perm) {
        switch (perm) {
            case 0:
                p.setIsVisible(0);
                p.setIsEditable(0);
                p.setIsRequired(0);
                break;
            case 1:
                p.setIsVisible(1);
                p.setIsEditable(0);
                p.setIsRequired(0);
                break;
            case 2:
                p.setIsVisible(1);
                p.setIsEditable(1);
                p.setIsRequired(0);
                break;
            case 3:
                p.setIsVisible(1);
                p.setIsEditable(1);
                p.setIsRequired(1);
                break;
            default:
                p.setIsVisible(1);
                p.setIsEditable(0);
                p.setIsRequired(0);
        }
    }

    @Override
    public String getBpmn(Long defId) {
        WfProcessDefinition def = defMapper.selectById(defId);
        return def == null ? null : def.getBpmnXml();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveAsNewVersion(Long defId) {
        WfProcessDefinition old = defMapper.selectById(defId);
        if (old == null) {
            throw new ServiceException("流程定义不存在");
        }
        // 版本号 = 同 procKey 组内最大值 + 1（按防重；唯一键 uk_proc_key_version 兜底并发）
        int newVersion = defMapper.selectList(Wrappers.<WfProcessDefinition>lambdaQuery()
            .eq(WfProcessDefinition::getProcKey, old.getProcKey()))
            .stream()
            .mapToInt(d -> d.getVersion() == null ? 0 : d.getVersion())
            .max().orElse(0) + 1;

        WfProcessDefinition neo = new WfProcessDefinition();
        neo.setProcKey(old.getProcKey());
        neo.setFormId(old.getFormId());
        neo.setName(old.getName());
        neo.setVersion(newVersion);
        // 版本组锚点：新版本继承所在组的锚点（NULL = 尚未成组，锚点即旧版本自身）
        neo.setActiveVersionId(anchorOf(old));
        neo.setIsFree(old.getIsFree());
        neo.setFreeWfType(old.getFreeWfType());
        neo.setType(old.getType());
        neo.setFormType(old.getFormType());
        neo.setDescription(old.getDescription());
        neo.setSortOrder(old.getSortOrder());
        // 完整复制 BPMN（画布结构随版本留存；修复此前新版本画布为空的缺口）
        neo.setBpmnXml(old.getBpmnXml());
        // 新版本是「未部署」的草稿：deployment_id 不继承（它是「本行最后一次正式部署」的产物）
        neo.setDeploymentId(null);
        neo.setStatus(0);
        defMapper.insert(neo);

        // 复制节点（节点ID重新生成，与 既有规范 版本模型一致），并建立 旧节点id-新节点id 映射
        List<WfProcessNode> nodes = nodes(defId);
        Map<Long, Long> nodeIdMap = new LinkedHashMap<>();
        for (WfProcessNode n : nodes) {
            Long oldNodeId = n.getId();
            n.setId(null);
            n.setDefId(neo.getId());
            nodeMapper.insert(n);
            if (oldNodeId != null) {
                nodeIdMap.put(oldNodeId, n.getId());
            }
        }
        // 复制出口
        List<WfNodeLink> links = links(defId);
        for (WfNodeLink l : links) {
            l.setId(null);
            l.setDefId(neo.getId());
            linkMapper.insert(l);
        }
        // 复制节点字段权限（defId + nodeKey 关联，nodeKey 不变，仅换 defId）
        List<WfNodeFieldPerm> perms = fieldPermMapper.selectList(
            Wrappers.<WfNodeFieldPerm>lambdaQuery().eq(WfNodeFieldPerm::getDefId, defId));
        for (WfNodeFieldPerm p : perms) {
            p.setId(null);
            p.setDefId(neo.getId());
            fieldPermMapper.insert(p);
        }
        // 复制节点级明细表权限（defId + nodeKey 关联）
        List<WfNodeDetailPerm> detailPerms = detailPermMapper.selectList(
            Wrappers.<WfNodeDetailPerm>lambdaQuery().eq(WfNodeDetailPerm::getDefId, defId));
        for (WfNodeDetailPerm p : detailPerms) {
            p.setId(null);
            p.setDefId(neo.getId());
            detailPermMapper.insert(p);
        }
        // 复制节点操作者（nodeId 关联 wf_process_node.id，须经映射换成新节点ID）
        for (Map.Entry<Long, Long> e : nodeIdMap.entrySet()) {
            List<WfNodeOperator> ops = operatorMapper.selectList(
                Wrappers.<WfNodeOperator>lambdaQuery().eq(WfNodeOperator::getNodeId, e.getKey()));
            for (WfNodeOperator op : ops) {
                op.setId(null);
                op.setNodeId(e.getValue());
                operatorMapper.insert(op);
            }
        }
        log.info("[blade-workflow] 已另存为新版本. sourceDefId={}, newDefId={}, version={}, 复制节点={} 出口={} 字段权限={} 明细权限={} 操作者组={}",
            defId, neo.getId(), newVersion, nodes.size(), links.size(),
            perms.size(), detailPerms.size(), nodeIdMap.size());
        return neo.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean testDeploy(Long defId) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        if (def.getBpmnXml() == null || def.getBpmnXml().isBlank()) {
            throw new ServiceException("尚无 BPMN 定义，请先在「流程画布」中设计并保存");
        }
        if (def.getProcKey() == null || def.getProcKey().isBlank()) {
            throw new ServiceException("流程定义缺少 procKey（应由画布 BPMN process id 提供）");
        }
        // 门禁：未关联流程表单（formId 为空）一律不准测试
        if (def.getFormId() == null) {
            throw new ServiceException("流程未关联流程表单，无法测试，请先在「基础设置」选择对应表单");
        }
        // 先确保已部署到测试引擎（独立 __test key，不顶正式版本、不激活版本）
        deployForTest(defId);
        // 置为「测试」态：已部署测试引擎，可发起测试单，但不可正式发起
        def.setStatus(3);
        defMapper.updateById(def);
        log.info("[blade-workflow] 流程定义已标记为测试态（部署到测试引擎）. defId={}, procKey={}",
            defId, def.getProcKey());
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean withdraw(Long defId) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        int status = def.getStatus() == null ? 0 : def.getStatus();
        if (status != 1 && status != 3) {
            throw new ServiceException("仅「已发布 / 测试」状态可撤回为草稿");
        }
        // 挂起引擎部署：正式态挂起正式 procDefId；测试态挂起 __test 最新 procDefId
        if (status == 1) {
            processService.suspendProcessDefinition(def.getProcDefId());
        } else {
            processService.suspendProcessDefinition(
                processService.latestProcDefId(def.getProcKey() + WorkflowConstant.TEST_DEPLOY_KEY_SUFFIX));
        }
        def.setStatus(0);
        defMapper.updateById(def);
        log.info("[blade-workflow] 流程定义已撤回为草稿并挂起引擎部署. defId={}, procKey={}, 原状态={}",
            defId, def.getProcKey(), status);
        return true;
    }

    @Override
    public List<WfProcessDefinition> versions(Long defId) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        return versionGroup(anchorOf(def));
    }

    @Override
    public VersionDiffVO diff(Long defId, Long targetId) {
        WfProcessDefinition s = defMapper.selectById(defId);
        WfProcessDefinition t = defMapper.selectById(targetId);
        if (s == null || t == null) {
            throw new ServiceException("流程定义不存在");
        }
        VersionDiffVO vo = new VersionDiffVO();
        vo.setSourceDefId(s.getId());
        vo.setSourceVersion(s.getVersion());
        vo.setTargetDefId(t.getId());
        vo.setTargetVersion(t.getVersion());

        // 节点对比：按 nodeKey 匹配；操作者摘要随比对（F-T8 扩展语义范围）
        Map<String, WfProcessNode> sn = new LinkedHashMap<>();
        for (WfProcessNode n : nodes(defId)) {
            sn.putIfAbsent(n.getNodeKey(), n);
        }
        Map<String, WfProcessNode> tn = new LinkedHashMap<>();
        for (WfProcessNode n : nodes(targetId)) {
            tn.putIfAbsent(n.getNodeKey(), n);
        }
        Map<String, String> sOps = operatorSummaries(defId, sn.keySet());
        Map<String, String> tOps = operatorSummaries(targetId, tn.keySet());
        for (Map.Entry<String, WfProcessNode> e : sn.entrySet()) {
            WfProcessNode ts = tn.get(e.getKey());
            if (ts == null) {
                vo.getRemovedNodes().add(toNodeDiff(e.getValue(), null, sOps.get(e.getKey()), null));
            } else if (nodeChanged(e.getValue(), ts, sOps.get(e.getKey()), tOps.get(e.getKey()))) {
                vo.getChangedNodes().add(toNodeDiff(e.getValue(), ts, sOps.get(e.getKey()), tOps.get(e.getKey())));
            }
        }
        for (Map.Entry<String, WfProcessNode> e : tn.entrySet()) {
            if (!sn.containsKey(e.getKey())) {
                vo.getAddedNodes().add(toNodeDiff(null, e.getValue(), null, tOps.get(e.getKey())));
            }
        }

        // 出口对比：按 fromNodeKey-toNodeKey 匹配
        Map<String, WfNodeLink> sl = new LinkedHashMap<>();
        for (WfNodeLink l : links(defId)) {
            sl.putIfAbsent(l.getFromNodeKey() + "->" + l.getToNodeKey(), l);
        }
        Map<String, WfNodeLink> tl = new LinkedHashMap<>();
        for (WfNodeLink l : links(targetId)) {
            tl.putIfAbsent(l.getFromNodeKey() + "->" + l.getToNodeKey(), l);
        }
        for (Map.Entry<String, WfNodeLink> e : sl.entrySet()) {
            WfNodeLink tLink = tl.get(e.getKey());
            if (tLink == null) {
                vo.getRemovedLinks().add(toLinkDiff(e.getValue(), null));
            } else if (linkChanged(e.getValue(), tLink)) {
                vo.getChangedLinks().add(toLinkDiff(e.getValue(), tLink));
            }
        }
        for (Map.Entry<String, WfNodeLink> e : tl.entrySet()) {
            if (!sl.containsKey(e.getKey())) {
                vo.getAddedLinks().add(toLinkDiff(null, e.getValue()));
            }
        }
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean activateVersion(Long defId) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        // 仅切换版本组锚点：不部署引擎、不改 status（区别于 deploy 的“发布即激活”）
        setGroupAnchor(def);
        log.info("[blade-workflow] 已切换当前（激活）版本. defId={}, procKey={}, version={}",
            defId, def.getProcKey(), def.getVersion());
        return true;
    }

    /** 版本组锚点：active_version_id 为空时视为单版本流程（锚点 = 自身） */
    private Long anchorOf(WfProcessDefinition def) {
        return def.getActiveVersionId() != null ? def.getActiveVersionId() : def.getId();
    }

    /** 版本组：active_version_id = 锚点 OR id = 锚点（按WorkflowVersion 组查询语义） */
    private List<WfProcessDefinition> versionGroup(Long anchor) {
        return defMapper.selectList(Wrappers.<WfProcessDefinition>lambdaQuery()
            .and(w -> w.eq(WfProcessDefinition::getActiveVersionId, anchor)
                .or().eq(WfProcessDefinition::getId, anchor))
            .orderByAsc(WfProcessDefinition::getVersion));
    }

    /** 版本组锚点统一切到本版本（不含发布停用等副作用） */
    private void setGroupAnchor(WfProcessDefinition def) {
        Long target = def.getId();
        for (WfProcessDefinition g : versionGroup(anchorOf(def))) {
            if (!Objects.equals(g.getActiveVersionId(), target)) {
                g.setActiveVersionId(target);
                defMapper.updateById(g);
            }
        }
    }

    /** 发布即激活：组内锚点统一切到本版本。旧版本保持各自 status 不变（已发布即一直为已发布，
     *  当前生效版本由 activeVersionId 锚点决定，不再用「停用(2)」态表达，三态模型：草稿/测试/已发布） */
    private void promoteActiveVersion(WfProcessDefinition def) {
        setGroupAnchor(def);
    }

    private VersionDiffVO.NodeDiff toNodeDiff(WfProcessNode s, WfProcessNode t, String sOpSummary, String tOpSummary) {
        VersionDiffVO.NodeDiff d = new VersionDiffVO.NodeDiff();
        d.setNodeKey((s != null ? s : t).getNodeKey());
        if (s != null) {
            d.setSourceName(s.getNodeName());
            d.setSourceType(s.getNodeType());
            d.setSourceSignOrder(s.getSignOrder());
            d.setSourceOperators(sOpSummary == null ? "" : sOpSummary);
        }
        if (t != null) {
            d.setTargetName(t.getNodeName());
            d.setTargetType(t.getNodeType());
            d.setTargetSignOrder(t.getSignOrder());
            d.setTargetOperators(tOpSummary == null ? "" : tOpSummary);
        }
        return d;
    }

    /** F-T8：节点变更判定扩展到 BPMN 扩展承载的全部设计语义（基础属性 + extJson + 操作者构成） */
    private boolean nodeChanged(WfProcessNode s, WfProcessNode t,
                                String sOpSummary, String tOpSummary) {
        return !Objects.equals(s.getNodeName(), t.getNodeName())
            || !Objects.equals(s.getNodeType(), t.getNodeType())
            || !Objects.equals(s.getSignOrder(), t.getSignOrder())
            || !Objects.equals(s.getMergeType(), t.getMergeType())
            || !Objects.equals(s.getPassNum(), t.getPassNum())
            || !Objects.equals(s.getAllowReject(), t.getAllowReject())
            || !Objects.equals(s.getAllowForward(), t.getAllowForward())
            || !Objects.equals(s.getAutoApprove(), t.getAutoApprove())
            || !Objects.equals(normalizeJson(s.getExtJson()), normalizeJson(t.getExtJson()))
            || !Objects.equals(sOpSummary, tOpSummary);
    }

    /** extJson 比较：忽略键序与空白抖动（解析后重序列化；解析失败退化为原文比较） */
    private String normalizeJson(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            mapper.configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
            Object obj = mapper.readValue(json, Object.class);
            return mapper.writeValueAsString(obj);
        } catch (Exception e) {
            return json.trim();
        }
    }

    /** 操作者摘要：opType#objId@groupNo 升序逗号拼接（仅比较「构成」，忽略 id/时间等无意义列） */
    private String operatorSummary(List<WfNodeOperator> ops) {
        if (ops == null || ops.isEmpty()) {
            return "";
        }
        return ops.stream()
            .map(o -> String.valueOf(o.getOpType()) + "#" + String.valueOf(o.getObjId())
                + "@" + String.valueOf(o.getGroupNo()))
            .sorted()
            .collect(java.util.stream.Collectors.joining(","));
    }

    /** 批量取节点操作者摘要（nodeKey → summary）；单节点失败按空摘要处理，不阻断对比 */
    private Map<String, String> operatorSummaries(Long defId, java.util.Collection<String> nodeKeys) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String k : nodeKeys) {
            try {
                m.put(k, operatorSummary(nodeOperators(defId, k)));
            } catch (Exception e) {
                m.put(k, "");
            }
        }
        return m;
    }

    private VersionDiffVO.LinkDiff toLinkDiff(WfNodeLink s, WfNodeLink t) {
        VersionDiffVO.LinkDiff d = new VersionDiffVO.LinkDiff();
        d.setFromNodeKey((s != null ? s : t).getFromNodeKey());
        d.setToNodeKey((s != null ? s : t).getToNodeKey());
        if (s != null) {
            d.setSourceConditionCn(s.getConditionCn());
            d.setSourceIsReject(s.getIsReject());
            d.setSourceIsMustPass(s.getIsMustPass());
            d.setSourceViaGatewayKey(s.getViaGatewayKey());
        }
        if (t != null) {
            d.setTargetConditionCn(t.getConditionCn());
            d.setTargetIsReject(t.getIsReject());
            d.setTargetIsMustPass(t.getIsMustPass());
            d.setTargetViaGatewayKey(t.getViaGatewayKey());
        }
        return d;
    }

    private boolean linkChanged(WfNodeLink s, WfNodeLink t) {
        return !Objects.equals(s.getConditionCn(), t.getConditionCn())
            || !Objects.equals(s.getConditionExpr(), t.getConditionExpr())
            || !Objects.equals(s.getIsReject(), t.getIsReject())
            || !Objects.equals(s.getIsMustPass(), t.getIsMustPass())
            || !Objects.equals(s.getViaGatewayKey(), t.getViaGatewayKey())
            || !Objects.equals(s.getExtraOperations(), t.getExtraOperations());
    }

    @Override
    public InstanceVO instanceDetail(Long id) {
        return instanceService.detail(id);
    }

    @Override
    public List<WfNodeLink> links(Long defId) {
        return linkMapper.selectList(Wrappers.<WfNodeLink>lambdaQuery()
            .eq(WfNodeLink::getDefId, defId)
            .orderByAsc(WfNodeLink::getSortOrder));
    }

    /**
     * 出口列表（读源收口，P3-5 定义期）：开关开启时优先读 BPMN
     * （真实 sequenceFlow 的 {@code wf:link} ＋ 流程级 {@code wf:foldedLink} 折叠连线），
     * 空（草稿/未部署）或异常时回退 {@code wf_node_link}。仅供只读接口
     * （{@code /definition/{id}/links}）使用，内部路径（deploy 条件注入等）继续走 {@link #links(Long)}。
     */
    @Override
    public List<WfNodeLink> loadLinks(Long defId) {
        if (definitionFromBpmn) {
            try {
                List<WfNodeLink> fromBpmn = bpmnReader.links(defId);
                if (fromBpmn != null && !fromBpmn.isEmpty()) {
                    return fromBpmn;
                }
                // 未部署（草稿）：改读草稿 BPMN 的连线（与 loadNodes 同口径，见其注释）
                List<WfNodeLink> fromDraft = draftLinks(defId);
                if (!fromDraft.isEmpty()) {
                    return fromDraft;
                }
                log.info("[blade-workflow] 定义读源=BPMN：该定义未部署且草稿无出口，回退 wf_node_link. defId={}", defId);
            } catch (Exception e) {
                log.warn("[blade-workflow] 定义读源=BPMN 读取出口失败，回退 wf_node_link. defId={}, {}", defId, e.getMessage());
            }
        }
        // T-14 退役：主开关开启时禁用 wf_node_link 回退读（BPMN 为唯一源；草稿/缺扩展按空返回）。
        if (!retirement.isEnabled()) {
            return links(defId);
        }
        return new ArrayList<>();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public WfProcessNode updateNode(Long defId, String nodeKey, WfProcessNode patch) {
        WfProcessNode node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, defId)
            .eq(WfProcessNode::getNodeKey, nodeKey)
            .last("LIMIT 1"));
        if (node == null) {
            throw new ServiceException("节点不存在: " + nodeKey);
        }
        if (patch != null) {
            if (patch.getNodeName() != null) {
                node.setNodeName(patch.getNodeName());
            }
            if (patch.getNodeType() != null) {
                node.setNodeType(patch.getNodeType());
            }
            if (patch.getSignOrder() != null) {
                node.setSignOrder(patch.getSignOrder());
            }
            if (patch.getMergeType() != null) {
                node.setMergeType(patch.getMergeType());
            }
            if (patch.getPassNum() != null) {
                node.setPassNum(patch.getPassNum());
            }
            if (patch.getAllowReject() != null) {
                node.setAllowReject(patch.getAllowReject());
            }
            if (patch.getAllowForward() != null) {
                node.setAllowForward(patch.getAllowForward());
            }
            if (patch.getAutoApprove() != null) {
                node.setAutoApprove(patch.getAutoApprove());
            }
            if (patch.getSortOrder() != null) {
                node.setSortOrder(patch.getSortOrder());
            }
            if (patch.getExtJson() != null) {
                node.setExtJson(patch.getExtJson());
            }
        }
        nodeMapper.updateById(node);
        return node;
    }

    @Override
    public List<WfNodeOperator> nodeOperators(Long defId, String nodeKey) {
        WfProcessNode node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, defId)
            .eq(WfProcessNode::getNodeKey, nodeKey)
            .last("LIMIT 1"));
        if (node == null) {
            return Collections.emptyList();
        }
        return operatorMapper.selectList(Wrappers.<WfNodeOperator>lambdaQuery()
            .eq(WfNodeOperator::getNodeId, node.getId())
            .orderByAsc(WfNodeOperator::getGroupNo)
            .orderByAsc(WfNodeOperator::getBatchNo));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public WfNodeLink saveLink(Long defId, WfNodeLink link) {
        if (link == null) {
            throw new ServiceException("出口不能为空");
        }
        link.setDefId(defId);
        if (link.getId() == null) {
            if (link.getIsReject() == null) {
                link.setIsReject(0);
            }
            if (link.getIsMustPass() == null) {
                link.setIsMustPass(0);
            }
            if (link.getSortOrder() == null) {
                link.setSortOrder(0);
            }
            linkMapper.insert(link);
        } else {
            WfNodeLink exist = linkMapper.selectById(link.getId());
            if (exist == null || !defId.equals(exist.getDefId())) {
                throw new ServiceException("出口不存在");
            }
            linkMapper.updateById(link);
        }
        return link;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteLink(Long defId, Long linkId) {
        if (linkId == null) {
            return false;
        }
        WfNodeLink exist = linkMapper.selectById(linkId);
        if (exist == null || !defId.equals(exist.getDefId())) {
            return false;
        }
        linkMapper.deleteById(linkId);
        return true;
    }

    /**
     * 移除节点并级联清理其全部关联数据，避免残留无用 / 孤立数据。
     *
     * <p>清理顺序（先明细后主记录）：
     * ① 操作者 wf_node_operator（按 node_id）
     * ② 字段权限 wf_node_field_perm、明细权限 wf_node_detail_perm（按 def_id + node_key）
     * ③ 出口连线 wf_node_link（进出该节点的都要删，否则连线指向已不存在的节点）
     * ④ 节点本身 wf_process_node
     * ⑤ 跨服务清理该节点保存过的布局 form_layout（best-effort：表单服务不可用时仅告警，不回滚主流程）</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteNode(Long defId, String nodeKey) {
        if (defId == null || nodeKey == null || nodeKey.isEmpty()) {
            return false;
        }
        WfProcessNode node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, defId)
            .eq(WfProcessNode::getNodeKey, nodeKey)
            .last("LIMIT 1"));
        if (node == null) {
            throw new ServiceException("节点不存在: " + nodeKey);
        }

        // ① 操作者
        if (node.getId() != null) {
            operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery()
                .eq(WfNodeOperator::getNodeId, node.getId()));
        }
        // ② 字段权限 / 明细权限
        fieldPermMapper.delete(Wrappers.<WfNodeFieldPerm>lambdaQuery()
            .eq(WfNodeFieldPerm::getDefId, defId)
            .eq(WfNodeFieldPerm::getNodeKey, nodeKey));
        detailPermMapper.delete(Wrappers.<WfNodeDetailPerm>lambdaQuery()
            .eq(WfNodeDetailPerm::getDefId, defId)
            .eq(WfNodeDetailPerm::getNodeKey, nodeKey));
        // ③ 出口连线（进 / 出）
        linkMapper.delete(Wrappers.<WfNodeLink>lambdaQuery()
            .eq(WfNodeLink::getDefId, defId)
            .and(w -> w.eq(WfNodeLink::getFromNodeKey, nodeKey)
                .or()
                .eq(WfNodeLink::getToNodeKey, nodeKey)));
        // ④ 节点本身
        nodeMapper.deleteById(node.getId());

        // ⑤ 节点布局（form_layout）：没保存过则无记录，保存过的一并删除，避免孤儿布局
        try {
            WfProcessDefinition def = defMapper.selectById(defId);
            deleteFormLayoutIfUnused(def, nodeKey, defId);
        } catch (Exception e) {
            // 跨服务清理失败不影响节点移除结果，仅记录告警（布局记录可在表单侧单独清理）
            log.warn("[blade-workflow] 清理节点布局失败（节点已移除）. defId={}, nodeKey={}", defId, nodeKey, e);
        }
        return true;
    }

    /**
     * 节点布局是否仍被其它流程定义使用。
     *
     * <p>form_layout 只按 formId + nodeKey 归属，没有 defId 维度；多个流程复用同一表单且
     * 节点 key 相同（Task_Create、branch1 等很常见）时，删除其中一个流程不能把另一个流程
     * 的节点布局一起删掉。删除/重建节点前调用本方法判断是否可以安全清理布局。</p>
     */
    private boolean formLayoutNodeShared(Long formId, String nodeKey, Long excludeDefId) {
        if (formId == null || nodeKey == null || nodeKey.isBlank()) {
            return false;
        }
        java.util.List<WfProcessDefinition> defs = defMapper.selectList(
            Wrappers.<WfProcessDefinition>lambdaQuery()
                .select(WfProcessDefinition::getId)
                .eq(WfProcessDefinition::getFormId, formId)
                .ne(excludeDefId != null, WfProcessDefinition::getId, excludeDefId));
        if (defs == null || defs.isEmpty()) {
            return false;
        }
        java.util.List<Long> defIds = defs.stream().map(WfProcessDefinition::getId)
            .filter(java.util.Objects::nonNull).collect(Collectors.toList());
        if (defIds.isEmpty()) {
            return false;
        }
        Long count = nodeMapper.selectCount(Wrappers.<WfProcessNode>lambdaQuery()
            .in(WfProcessNode::getDefId, defIds)
            .eq(WfProcessNode::getNodeKey, nodeKey));
        return count != null && count > 0;
    }

    private void deleteFormLayoutIfUnused(WfProcessDefinition def, String nodeKey, Long excludeDefId) {
        if (def == null || def.getFormId() == null || formmodeClient == null) {
            return;
        }
        if (formLayoutNodeShared(def.getFormId(), nodeKey, excludeDefId)) {
            log.info("[blade-workflow] 跳过节点布局清理：仍被其它流程使用. formId={}, nodeKey={}, excludeDefId={}",
                def.getFormId(), nodeKey, excludeDefId);
            return;
        }
        formmodeClient.deleteFormLayoutByNode(def.getFormId(), nodeKey);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeDefinition(Long id) {
        WfProcessDefinition def = defMapper.selectById(id);
        if (def == null) {
            return false;
        }
        // 删除前保护：参考 既有规范 WFMainManager.getCheckBox —— 同一流程版本组（按 active_version_id 锚点）内
        // 只要存在「正式（非测试）且在用（未删除）」的流程实例，就禁止删除，避免误删正在被使用的流程。
        Long anchor = anchorOf(def);
        List<WfProcessDefinition> group = versionGroup(anchor);
        List<Long> groupIds = group.stream().map(WfProcessDefinition::getId).collect(Collectors.toList());
        // 版本组可能因 @TableLogic 过滤为空（如正在物理清理的「幽灵行」本身被排除），
        // 此时退化为只检查本定义，既避免 def_id IN () 的非法 SQL，也保留「在用则禁止删除」保护。
        List<Long> checkIds = groupIds.isEmpty() ? List.of(id) : groupIds;
        Long used = instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
            .in(WfInstance::getDefId, checkIds)
            .eq(WfInstance::getIsTest, 0)
            .eq(WfInstance::getIsDeleted, 0));
        if (used != null && used > 0) {
            throw new ServiceException("该流程正在使用中（存在流程实例），无法删除");
        }
        // ① 节点列表（用于级联清理操作者 / 布局）
        List<WfProcessNode> nodes = nodeMapper.selectList(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, id));
        List<Long> nodeIds = nodes.stream().map(WfProcessNode::getId)
            .filter(Objects::nonNull).collect(Collectors.toList());
        // ② 操作者（按 node_id 批量）
        if (!nodeIds.isEmpty()) {
            operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery()
                .in(WfNodeOperator::getNodeId, nodeIds));
        }
        // ③ 字段权限 / 明细权限 / 出口连线（按 def_id 整定义清理）
        fieldPermMapper.delete(Wrappers.<WfNodeFieldPerm>lambdaQuery().eq(WfNodeFieldPerm::getDefId, id));
        detailPermMapper.delete(Wrappers.<WfNodeDetailPerm>lambdaQuery().eq(WfNodeDetailPerm::getDefId, id));
        linkMapper.delete(Wrappers.<WfNodeLink>lambdaQuery().eq(WfNodeLink::getDefId, id));
        // ④ 节点本身
        nodeMapper.delete(Wrappers.<WfProcessNode>lambdaQuery().eq(WfProcessNode::getDefId, id));
        // ⑤ 表单布局（best-effort，跨服务）
        try {
            for (WfProcessNode n : nodes) {
                deleteFormLayoutIfUnused(def, n.getNodeKey(), id);
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 清理流程布局失败（定义已移除）. defId={}", id, e);
        }
        // ⑥ 附件级联清理（best-effort，provider 未实现时 no-op）
        cleanupAttachments(id, def, nodes);
        // ⑦ 删除定义本身（逻辑删除或物理删除取决于实体 @TableLogic 配置；均会从列表消失）
        defMapper.deleteById(id);
        return true;
    }

    /**
     * 物理删除流程定义（含子表级联），绕过 @TableLogic。
     * <p>用于导入时清掉同 proc_key+version 的旧记录（含逻辑删除的「幽灵行」），
     * 彻底避免「逻辑删除 + 唯一键冲突」以及「连续软删两次」的边界；让重复导入幂等。
     * 子表清理逻辑与 {@link #removeDefinition(Long)} 一致（节点/操作者/权限/出口/布局）。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean physicalRemoveDefinition(Long id) {
        // 用原生查询读行（绕过 @TableLogic，幽灵行也能读到），用于清理前取 form_id 与版本组
        WfProcessDefinition def = defMapper.selectByIdIgnoreLogic(id);
        if (def == null) {
            return false;
        }
        // 删除前保护：同版本组内存在正式（非测试）且在用（未删除）的流程实例则禁止删除
        Long anchor = anchorOf(def);
        List<WfProcessDefinition> group = versionGroup(anchor);
        List<Long> groupIds = group.stream().map(WfProcessDefinition::getId).collect(Collectors.toList());
        // 版本组可能因 @TableLogic 过滤为空（如正在物理清理的「幽灵行」本身被排除），
        // 此时退化为只检查本定义，既避免 def_id IN () 的非法 SQL，也保留「在用则禁止删除」保护。
        List<Long> checkIds = groupIds.isEmpty() ? List.of(id) : groupIds;
        Long used = instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
            .in(WfInstance::getDefId, checkIds)
            .eq(WfInstance::getIsTest, 0)
            .eq(WfInstance::getIsDeleted, 0));
        if (used != null && used > 0) {
            throw new ServiceException("该流程正在使用中（存在流程实例），无法删除");
        }
        // ① 节点列表（用于级联清理操作者 / 布局）
        List<WfProcessNode> nodes = nodeMapper.selectList(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, id));
        List<Long> nodeIds = nodes.stream().map(WfProcessNode::getId)
            .filter(Objects::nonNull).collect(Collectors.toList());
        // ② 操作者（按 node_id 批量）
        if (!nodeIds.isEmpty()) {
            operatorMapper.delete(Wrappers.<WfNodeOperator>lambdaQuery()
                .in(WfNodeOperator::getNodeId, nodeIds));
        }
        // ③ 字段权限 / 明细权限 / 出口连线（按 def_id 整定义清理）
        fieldPermMapper.delete(Wrappers.<WfNodeFieldPerm>lambdaQuery().eq(WfNodeFieldPerm::getDefId, id));
        detailPermMapper.delete(Wrappers.<WfNodeDetailPerm>lambdaQuery().eq(WfNodeDetailPerm::getDefId, id));
        linkMapper.delete(Wrappers.<WfNodeLink>lambdaQuery().eq(WfNodeLink::getDefId, id));
        // ④ 节点本身
        nodeMapper.delete(Wrappers.<WfProcessNode>lambdaQuery().eq(WfProcessNode::getDefId, id));
        // ⑤ 表单布局（best-effort，跨服务）
        try {
            for (WfProcessNode n : nodes) {
                deleteFormLayoutIfUnused(def, n.getNodeKey(), id);
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 清理流程布局失败（定义已移除）. defId={}", id, e);
        }
        cleanupAttachments(id, def, nodes);
        // ⑥ 物理删除定义本身（绕过 @TableLogic，彻底移除行，解除唯一键占用）
        defMapper.physicalDeleteById(id);
        return true;
    }

    private void cleanupAttachments(Long defId, WfProcessDefinition def, List<WfProcessNode> nodes) {
        try {
            List<String> nodeKeys = nodes == null ? List.of()
                : nodes.stream().map(WfProcessNode::getNodeKey).filter(java.util.Objects::nonNull).toList();
            attachmentCleanupProvider.cleanupDefinitionAttachments(defId, def == null ? null : def.getFormId(), nodeKeys);
        } catch (Exception e) {
            log.warn("[blade-workflow] 附件级联清理失败（忽略）. defId={}", defId, e);
        }
    }

    @Override
    public FormConditionVO getFormCondition(String method, Long id) {
        boolean edit = "edit".equalsIgnoreCase(method);
        FormConditionVO vo = new FormConditionVO();
        vo.setMethod(edit ? "edit" : "add");
        vo.setTitle(edit ? "编辑路径" : "添加路径");
        vo.setFields(buildDefinitionFields());
        return vo;
    }

    @Override
    public List<BrowserOptionVO> listBrowserOptions(String type, String keyword) {
        if (!"wftype".equalsIgnoreCase(type)) {
            return Collections.emptyList();
        }
        var q = Wrappers.<WfWorkflowType>lambdaQuery()
            .eq(WfWorkflowType::getStatus, 1)
            .orderByAsc(WfWorkflowType::getSortOrder);
        if (keyword != null && !keyword.isBlank()) {
            q.like(WfWorkflowType::getTypeName, keyword);
        }
        return wfWorkflowTypeMapper.selectList(q).stream().map(t -> {
            BrowserOptionVO o = new BrowserOptionVO();
            o.setValue(t.getId());
            o.setLabel(t.getTypeName());
            o.setDescription(t.getTypeDesc());
            return o;
        }).collect(Collectors.toList());
    }

    @Override
    public BrowserOptionVO getBrowserOption(String type, Long id) {
        if (!"wftype".equalsIgnoreCase(type) || id == null) {
            return null;
        }
        WfWorkflowType t = wfWorkflowTypeMapper.selectById(id);
        if (t == null) {
            return null;
        }
        BrowserOptionVO o = new BrowserOptionVO();
        o.setValue(t.getId());
        o.setLabel(t.getTypeName());
        o.setDescription(t.getTypeDesc());
        return o;
    }

    @Override
    public BrowserOptionVO saveBrowserOption(String type, WfWorkflowType data) {
        if (!"wftype".equalsIgnoreCase(type)) {
            throw new ServiceException("不支持的浏览框类型：" + type);
        }
        if (data == null || data.getTypeName() == null || data.getTypeName().isBlank()) {
            throw new ServiceException("路径类型名称不能为空");
        }
        if (data.getSortOrder() == null) {
            data.setSortOrder(0);
        }
        // tenant_id / create_user 等由 MetaObjectHandler 自动填充；status 默认 1（启用）
        wfWorkflowTypeMapper.insert(data);
        BrowserOptionVO o = new BrowserOptionVO();
        o.setValue(data.getId());
        o.setLabel(data.getTypeName());
        o.setDescription(data.getTypeDesc());
        return o;
    }

    /** 元素 → 节点类型；非节点元素（起点连接器/子流程等）返回 null。0创建 1审批 3归档 */
    private Integer nodeTypeOf(FlowElement fe) {
        // 创建/申请人填单 = UserTask 且 wf:node.nodeType=0（业务语义），与读源 WfBpmnExtensionReader.toNodes
        // ①段（toProcessNode 读 wf:node.nodeType）口径一致。StartEvent 是 BPMN 必需的起点连接器，
        // 引擎发起时自动完成、不承载业务 → 不落 wf_process_node（返回 null 由 saveBpmn 跳过）。
        if (fe instanceof UserTask) {
            BpmnExtensionUtil.WfNodeExt ext = BpmnExtensionUtil.readNode(fe);
            return (ext != null && "0".equals(ext.nodeType)) ? 0 : 1;
        }
        if (fe instanceof EndEvent) {
            return 3;
        }
        // 网关 → 网关节点（7）。此前网关不入 wf_process_node，连线被折叠成「节点→节点」逻辑出口
        // （A→网关→B 记为 A→B），导致网关旁的线（A→网关 / 网关→B）没有属于自己的出口记录、
        // 「出口信息」里点不出详情。改为网关入节点表后，每条物理连线各存一条出口，
        // 每条线都能独立查看 / 配置出口信息。
        if (fe instanceof Gateway) {
            return 7;
        }
        // 中间事件（中间件，catch/throw 都落到这里）/ 边界事件：画布上追加后也要落成「等待」节点，
        // 否则节点信息与出口会丢失。（flowable 无 IntermediateThrowEvent 类，抛出事件解析为
        // IntermediateCatchEvent 或 ThrowEvent 基类，故用 ThrowEvent 兜底）
        if (fe instanceof IntermediateCatchEvent || fe instanceof ThrowEvent
            || fe instanceof BoundaryEvent) {
            return 5;
        }
        // 服务任务 → 自动处理
        if (fe instanceof ServiceTask) {
            return 6;
        }
        // 画布「更改元素」（bpmn-js 替换元素）会为新元素**重新生成 id**（原 id 仍被旧元素占用，
        // moddle ids 拒绝复用）。若此处不识别新类型，saveBpmn 会跳过它 → 「节点信息」不生成，
        // 且旧节点因「画布上已不存在」被连带删除。故补齐其余任务类元素。
        // 调用活动（调用子流程）→ 自动处理
        if (fe instanceof CallActivity) {
            return 6;
        }
        if (fe instanceof Task) {
            // 发送 / 脚本 / 业务规则任务 → 自动处理；接收任务 → 等待（等外部消息）
            if (fe instanceof SendTask || fe instanceof ScriptTask
                || fe instanceof BusinessRuleTask) {
                return 6;
            }
            if (fe instanceof ReceiveTask) {
                return 5;
            }
            // 通用任务 / 手工任务（UserTask 已在前面返回）→ 审批
            return 1;
        }
        return null;
    }

    /** 节点默认名称：优先取画布名称，缺省按类型兜底 */
    private String defaultNodeName(FlowElement fe, Integer nodeType) {
        if (fe.getName() != null && !fe.getName().isBlank()) {
            return fe.getName();
        }
        if (fe instanceof IntermediateCatchEvent || fe instanceof ThrowEvent) {
            return "中间事件";
        }
        if (fe instanceof BoundaryEvent) {
            return "边界事件";
        }
        if (fe instanceof ServiceTask) {
            return "自动处理";
        }
        // 画布「更改元素」新纳入识别的任务类型：补中文默认名（节点信息列表不显示裸 id）
        if (fe instanceof ReceiveTask) {
            return "等待";
        }
        if (fe instanceof SendTask || fe instanceof ScriptTask
            || fe instanceof BusinessRuleTask || fe instanceof CallActivity) {
            return "自动处理";
        }
        if (fe instanceof Task) {
            return "审批";
        }
        if (fe instanceof Gateway) {
            return "网关";
        }
        if (nodeType != null && nodeType == 0) {
            return "开始";
        }
        if (nodeType != null && nodeType == 3) {
            return "结束";
        }
        return fe.getId();
    }

    private String linkKey(String from, String to) {
        return from + "→" + to;
    }

    /**
     * 测试态 BPMN 消毒：把「依赖可选依赖 / 运行期必失败 / 必卡死等待」的元素降级为 manualTask
     * （具体类、运行时自动通过），让草稿能用「关闭校验」的方式部署并跑通主干路径，
     * 而不引入 Drools 等重型依赖、也不因未配置元素卡死。
     * 当前处理：
     *  - businessRuleTask（Flowable 解析即需 org.kie / Drools 类）；
     *  - intermediateThrowEvent（未配置 / 不支持的抛出事件，运行期失败）；
     *  - intermediateCatchEvent / boundaryEvent 含 timerEventDefinition（未配置则卡死、已配置则测试不应真等待）。
     * 另外把 main process 的 id 改写为测试独立 key（{@code procKey + "__test"}）——Flowable 的流程 key
     * 取自 BPMN 的 {@code <process id>}，不改这里则引擎中不存在该 key（测试发起报 no process definition）。
     * 消毒失败时回退原 XML，保证部署不中断。
     */
    private String neutralizeForTest(String bpmnXml, String testKey) {
        if (bpmnXml == null || bpmnXml.isBlank()) {
            return bpmnXml;
        }
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            BpmnModel model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)), false, false);
            Process process = model.getMainProcess();
            boolean changed = false;
            // ⚠️ 关键：Flowable 的「流程 key」来自 BPMN 的 <process id="...">，**不是**部署名/资源名。
            //    测试必须把 process id 改成独立 key（procKey + "__test"），否则：
            //      ① 引擎里不存在 __test 这个 key → 测试发起 startProcessInstanceByKey("xxx__test")
            //         报 "no processes deployed with key 'xxx__test'"（即日志 no process definition）；
            //      ② 测试部署会落到正式 procKey 的版本序列上，把正式版本顶掉（一致性规范 §1.5 风险1）。
            if (testKey != null && !testKey.isBlank() && !testKey.equals(process.getId())) {
                log.info("[blade-workflow] 测试态改用独立流程 key：process id {} → {}", process.getId(), testKey);
                process.setId(testKey);
                changed = true;
            }
            for (FlowElement fe : new ArrayList<>(process.getFlowElements())) {
                if (needsNeutralize(fe)) {
                    ManualTask task = new ManualTask();
                    task.setId(fe.getId());
                    task.setName(fe.getName());
                    process.removeFlowElement(fe.getId());
                    process.addFlowElement(task);
                    changed = true;
                    log.info("[blade-workflow] 测试态消毒：{} 降级为 manualTask（自动通过） id={}",
                        fe.getClass().getSimpleName(), fe.getId());
                }
            }
            // 发送任务（画布「发送通知」sendTask）本平台未实现、引擎无实现不可执行：
            // 与正式部署同规则降级为自动通过，保证测试/正式行为一致（详见 downgradeUnexecutableTasks）
            if (downgradeUnexecutableTasks(process, "测试态")) {
                changed = true;
            }
            if (!changed) {
                return bpmnXml;
            }
            byte[] out = converter.convertToXML(model);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[blade-workflow] 测试态 BPMN 消毒失败，使用原 BPMN 部署: {}", e.getMessage());
            return bpmnXml;
        }
    }

    /** 测试态需降级为自动通过占位的元素：依赖可选依赖 / 运行期必失败 / 必卡死等待。 */
    private boolean needsNeutralize(FlowElement fe) {
        if (fe instanceof BusinessRuleTask) {
            return true; // 解析期需 org.kie（Drools），本工程未引入
        }
        if (fe instanceof ThrowEvent) {
            return true; // 中间抛出事件：未配置 / 不支持的抛出事件（如缺 messageRef 的 message throw）运行期失败
        }
        if (fe instanceof IntermediateCatchEvent ice) {
            return hasTimer(ice.getEventDefinitions()); // 定时捕获：未配置卡死、已配置测试不应真等待
        }
        if (fe instanceof BoundaryEvent be) {
            return hasTimer(be.getEventDefinitions());
        }
        return false;
    }

    private boolean hasTimer(List<EventDefinition> defs) {
        if (defs == null) {
            return false;
        }
        for (EventDefinition ed : defs) {
            if (ed instanceof TimerEventDefinition) {
                return true;
            }
        }
        return false;
    }

    /**
     * 把「本平台未实现、引擎无实现不可执行」的自动任务降级为 manualTask（自动通过）。
     *
     * <p>Flowable 对 {@code <sendTask>}（画布「发送通知」）强制要求 {@code flowable:type} 或
     * {@code operation}：不配置则<b>正式部署</b>被语义校验直接拒绝
     * （{@code flowable-sendtask-invalid-implementation}）；测试态虽关校验能部署，
     * 但运行到该节点同样无实现可执行。本平台把这类节点视为「自动处理」(nodeType=6)，
     * 故统一降级为自动通过的 manualTask——正式部署可过，且测试/正式行为一致。</p>
     *
     * <p>降级只改「部署用的 XML」，元素 id 原样保留，故不影响 {@code wf_process_node}
     * 的节点配置与按 nodeKey 的匹配。</p>
     *
     * @return 是否发生了降级（供调用方决定是否需要重新序列化）
     */
    private boolean downgradeUnexecutableTasks(Process process, String scene) {
        boolean changed = false;
        for (FlowElement fe : new ArrayList<>(process.getFlowElements())) {
            if (fe instanceof SendTask) {
                ManualTask task = new ManualTask();
                task.setId(fe.getId());
                task.setName(fe.getName());
                process.removeFlowElement(fe.getId());
                process.addFlowElement(task);
                changed = true;
                log.info("[blade-workflow] {}：发送任务降级为自动通过 manualTask. id={}, name={}",
                    scene, fe.getId(), fe.getName());
            }
        }
        return changed;
    }

    /**
     * 正式部署前的 BPMN 归一化：把「引擎无法执行、本平台又未实现」的元素降级为自动通过，
     * 避免 Flowable 语义校验在部署期直接抛 500（如 {@code <sendTask>} 缺 flowable:type/operation）。
     *
     * <p>与 {@link #neutralizeForTest} 复用同一套降级规则（{@link #downgradeUnexecutableTasks}），
     * 使正式/测试行为一致，杜绝「测试绿灯、正式跑不了」。归一化失败时回退原 XML，保证部署不中断。</p>
     */
    private String neutralizeForDeploy(String bpmnXml) {
        if (bpmnXml == null || bpmnXml.isBlank()) {
            return bpmnXml;
        }
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            BpmnModel model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)), false, false);
            Process process = model.getMainProcess();
            if (!downgradeUnexecutableTasks(process, "正式部署")) {
                return bpmnXml;
            }
            byte[] out = converter.convertToXML(model);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[blade-workflow] 正式部署 BPMN 归一化失败，使用原 BPMN 部署: {}", e.getMessage());
            return bpmnXml;
        }
    }

    /**
     * E1 ServiceTask 自动执行（2026-11-18）：部署期把「挂了 customAction 的 ServiceTask」实现注入为
     * 统一 delegateExpression {@code ${wfServiceTaskDelegate}}，由运行时 delegate 读 actionKey 执行。
     *
     * <p>仅处理 {@code wf:node/customAction} 里带非空 actionKey 的 ServiceTask；无自定义动作的
     * ServiceTask 保持原生实现不动（避免误伤导入流程已有的 class/expression 实现）。</p>
     *
     * <p>仅在开关 {@code blade.workflow.compat.service-task-exec} 开启时生效，默认关闭零行为变化。</p>
     *
     * <p><b>失败策略</b>：BPMN 声明了 customAction 却注入失败时<b>抛异常中止发布</b>（fail-fast），
     * 避免「部署成功但运行期 token 卡在无实现的 ServiceTask」；无 customAction 声明的原生 ServiceTask
     * 注入失败则 warn 回退原 XML（零影响）。</p>
     *
     * <p><b>灰度</b>：受 {@code blade.workflow.compat.service-task-exec-gray-def-ids} 约束——
     * 名单为空=对所有定义生效；非空=仅名单内 defId 注入，名单外保持引擎原生 ServiceTask 语义。</p>
     */
    private String injectServiceTaskDelegate(String bpmnXml, Long defId) {
        if (!compat.isServiceTaskExec() || bpmnXml == null || bpmnXml.isBlank()) {
            return bpmnXml;
        }
        // 灰度判定：名单非空时，名单外的定义不注入（保持原生语义，零影响）
        List<Long> gray = compat.getServiceTaskExecGrayDefIds();
        if (gray != null && !gray.isEmpty() && (defId == null || !gray.contains(defId))) {
            return bpmnXml;
        }
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            BpmnModel model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)), false, false);
            Process process = model.getMainProcess();
            int injected = 0;
            for (ServiceTask serviceTask : process.findFlowElementsOfType(ServiceTask.class, true)) {
                BpmnExtensionUtil.WfNodeExt nodeExt = BpmnExtensionUtil.readNode(serviceTask);
                if (nodeExt == null || nodeExt.customActions == null) {
                    continue;
                }
                boolean hasAction = nodeExt.customActions.stream()
                    .anyMatch(c -> c != null && c.actionKey != null && !c.actionKey.isBlank());
                if (!hasAction) {
                    continue;
                }
                serviceTask.setImplementationType(ImplementationType.IMPLEMENTATION_TYPE_DELEGATEEXPRESSION);
                serviceTask.setImplementation("${wfServiceTaskDelegate}");
                injected++;
            }
            if (injected == 0) {
                return bpmnXml;
            }
            byte[] out = converter.convertToXML(model);
            log.info("[e1-service-task] ServiceTask delegateExpression 注入完成. defId={}, count={}", defId, injected);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            // fail-fast（灰度内）：BPMN 声明了 ServiceTask 自定义动作却注入失败时，若静默回退原 XML，
            // 部署会「显示成功」但运行期 token 卡在无实现的 ServiceTask——正是 validateForDeploy 要杜绝的
            //「测试绿灯、正式跑不了」。此处抛异常让发布事务回滚，迫使修复 BPMN 后再发布。
            // 无 customAction 声明时（导入流程的原生 ServiceTask）保持 warn 回退，零影响。
            boolean declaresAction = bpmnXml.contains("customAction")
                && (bpmnXml.contains("serviceTask") || bpmnXml.contains("ServiceTask"));
            if (declaresAction) {
                throw new ServiceException("E1 注入失败：BPMN 声明了 ServiceTask 自定义动作但无法注入 delegate，"
                    + "发布已中止以避免运行期卡单. defId=" + defId + ", err=" + e.getMessage());
            }
            log.warn("[e1-service-task] ServiceTask delegate 注入失败，使用原 BPMN 部署: {}", e.getMessage());
            return bpmnXml;
        }
    }

    /**
     * 会签/或签/依次下沉为 Flowable 多实例（下沉迁移方案 §1.1 A 档 + 既有规范 对比 §4.1）。
     * 仅在开关 {@link #multiInstanceEnabled} 开启时生效；默认关闭，不影响既有流程。
     *
     * <p>做法：部署期在 BPMN 的 userTask 上注入 {@code multiInstanceLoopCharacteristics}，
     * 由引擎统一负责「分叉 / 汇聚 / 放行」，替代 WfTaskServiceImpl#doApprove 里基于
     * wf_task.status 的自研计数（countPending / closeSiblings / nextPending）。</p>
     *
     * <p>集合变量名固定为 {@code wfMiAssignees_<nodeKey>}，须在运行期进入该节点前由调用方写入
     * （见 WfInstanceServiceImpl 推进逻辑 / 方案C 事件驱动台账同步）；元素变量为 {@code wfMiAssignee}。</p>
     *
     * <p>约定：仅对 {@code wf_process_node.nodeType ∈ {1审批, 2提交}} 且存在于流程节点表中的节点注入；
     * signOrder 由「节点级 + 操作组级取更严格者」合并（见 WfNodeSettingsUtil#combineSignOrder）。</p>
     */
    private String applyMultiInstanceIfEnabled(String bpmnXml, Long defId) {
        if (!multiInstanceEnabled || bpmnXml == null || bpmnXml.isBlank()) {
            return bpmnXml;
        }
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            BpmnModel model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)), false, false);
            Process process = model.getMainProcess();
            for (FlowElement fe : process.getFlowElements()) {
                if (!(fe instanceof UserTask userTask)) {
                    continue;
                }
                String nodeKey = userTask.getId();
                // T-10 B4 #9：部署期 MI 注入读源改走「手里这份 BPMN」的 wf:node 扩展（BpmnExtensionUtil.readNode），
                // 既去 wf_ 表依赖，又避免回读已部署旧工件导致的陈旧签序。
                BpmnExtensionUtil.WfNodeExt nodeExt = BpmnExtensionUtil.readNode(userTask);
                if (nodeExt == null) {
                    continue;
                }
                Integer nt = parseSignOrder(nodeExt.nodeType);
                if (!(Integer.valueOf(1).equals(nt) || Integer.valueOf(2).equals(nt))) {
                    continue;
                }
                Integer parsedNodeSign = parseSignOrder(nodeExt.signOrder);
                int nodeSign = parsedNodeSign == null ? 0 : parsedNodeSign;
                List<Integer> opSigns = nodeExt.operators.stream()
                    .map(o -> parseSignOrder(o.signOrder))
                    .filter(Objects::nonNull)
                    .toList();
                int signOrder = WfNodeSettingsUtil.combineSignOrder(nodeSign, opSigns);
                WfNodeSettingsUtil.SignMiConfig mi = WfNodeSettingsUtil.signToMultiInstance(signOrder);
                if (mi == null) {
                    continue;
                }
                MultiInstanceLoopCharacteristics miChar = new MultiInstanceLoopCharacteristics();
                miChar.setSequential(mi.sequential());
                if (mi.completionCondition() != null) {
                    miChar.setCompletionCondition(mi.completionCondition());
                }
                miChar.setInputDataItem("wfMiAssignees_" + nodeKey);
                miChar.setElementVariable("wfMiAssignee");
                userTask.setLoopCharacteristics(miChar);
                // 多实例任务须按集合元素「逐人分配」：把 userTask.assignee 接成元素变量，
                // 并清空候选用户（否则每人任务会重复挂全员候选，且引擎不会按人拆分）。
                // 元素值（办理人ID）由运行期进入节点前写入的集合变量 wfMiAssignees_<nodeKey> 提供。
                userTask.setAssignee("${wfMiAssignee}");
                userTask.setCandidateUsers(new java.util.ArrayList<>());
                log.info("[blade-workflow] 注入多实例: defId={}, nodeKey={}, signOrder={}, sequential={}",
                    defId, nodeKey, signOrder, mi.sequential());
            }
            byte[] out = converter.convertToXML(model);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[blade-workflow] 多实例注入失败，使用原 BPMN 部署: {}", e.getMessage());
            return bpmnXml;
        }
    }

    private static Integer parseSignOrder(String s) {
        if (s == null) {
            return null;
        }
        try {
            return Integer.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 发布门禁（正式部署前）：测试态靠「关闭校验 + {@link #neutralizeForTest 消毒}」才能跑通，
     * 正式部署保留完整校验，故必须在这里把「测试过、正式跑不了」的情况拦住。
     *
     * <p><b>① 元素级（硬拦）</b>：{@code businessRuleTask} 解析期需要 org.kie（Drools），
     * 本工程未引入 → 测试被降级成 manualTask「自动通过」，正式部署必被引擎拒。指名道姓报错。</p>
     *
     * <p><b>② 元素级（强提示）</b>：{@code ThrowEvent}（未配置/不支持的抛出事件运行期失败）、
     * 含 timer 的 catch/boundary 事件（正式环境会真等待）→ 记 warn，不阻断（可能是刻意设计）。</p>
     *
     * <p><b>③ 结构级（硬拦）</b>：BPMN 中的节点集合必须 ⊆/≡ {@code wf_process_node} 存活节点。
     * 画布改了没保存、或节点配置被逻辑删除时，引擎按 BPMN 跑而语义层查不到节点配置
     * （发起后无人可办、网关出口条件缺失），属于典型「测试能跑、正式跑不通」。</p>
     */
    private void validateForDeploy(WfProcessDefinition def) {
        BpmnModel model;
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(def.getBpmnXml().getBytes(StandardCharsets.UTF_8)), false, false);
        } catch (Exception e) {
            throw new ServiceException("发布被拒绝：BPMN 解析失败（" + e.getMessage() + "）");
        }
        Process process = model.getMainProcess();

        List<String> hardBlock = new ArrayList<>();
        List<String> warn = new ArrayList<>();
        List<String> bpmnNodeKeys = new ArrayList<>();
        // S0 防呆（2026-11-18）：遍历全部元素（含子流程内），对「画了也跑不通」的未实现元素硬拦，
        // 杜绝「测试态静默降级→测试绿灯→正式发布后卡单/空跑」。
        for (FlowElement fe : process.findFlowElementsOfType(FlowElement.class, true)) {
            String label = (fe.getName() == null || fe.getName().isBlank())
                ? fe.getId() : (fe.getName() + "(" + fe.getId() + ")");
            if (fe instanceof BusinessRuleTask) {
                // 正式环境无 Drools（既有硬拦）
                hardBlock.add(label + " 业务规则任务：正式环境无 Drools 依赖");
            } else if (fe instanceof ScriptTask && !compat.isS6ScriptTaskEnabled()) {
                // S6 开关打开后放行：由 FlowableConfig 注册的沙箱 Groovy 引擎执行（scriptFormat=groovy）
                hardBlock.add(label + " 脚本任务：S6 脚本执行未开启"
                    + "（blade.workflow.compat.s6-script-task-enabled=false）");
            } else if (fe instanceof CallActivity) {
                hardBlock.add(label + " 调用活动：BPMN 子流程语义未归一（S3，请用平台业务层子流程）");
            } else if (fe instanceof org.flowable.bpmn.model.SubProcess) {
                hardBlock.add(label + " 子流程：本平台未实现 BPMN 子流程运行（S3）");
            } else if (fe instanceof ReceiveTask && !compat.isS4WakeupEnabled()) {
                // S4 条件硬拦：唤醒开关未开时 ReceiveTask 发起后永久停留；开关打开后由 WfWakeupService 驱动
                hardBlock.add(label + " 接收任务：S4 唤醒能力未开启（blade.workflow.compat.s4-wakeup-enabled=false）");
            } else if (fe instanceof SendTask) {
                // 原为 warn + 静默降级为自动通过 —— 属「画了不执行」，升级为硬拦
                hardBlock.add(label + " 发送任务：本平台未实现发送（原静默降级为自动通过，语义欺骗）");
            } else if (fe instanceof ServiceTask && !compat.isServiceTaskExec()) {
                // ServiceTask 条件硬拦：E1 开关未开时无执行能力（画了空跑）；开关打开后由 E1 注入 delegate，放行。
                hardBlock.add(label + " 服务任务：E1 自动执行未开启（blade.workflow.compat.service-task-exec=false）");
            } else if (fe instanceof ThrowEvent) {
                // 部分支持（非完全未实现），保留 warn：正式环境未配置则运行期失败
                warn.add(label + " 抛出事件：正式环境未配置则运行期失败");
            } else if (fe instanceof IntermediateCatchEvent ice) {
                if (hasTimer(ice.getEventDefinitions())) {
                    warn.add(label + " 定时捕获事件：正式环境需开启 S3 timer 轮询"
                        + "（blade.workflow.compat.s3-timer-enabled=true），否则 timer 到期无人消费将真等待");
                }
            } else if (fe instanceof BoundaryEvent be) {
                if (hasTimer(be.getEventDefinitions())) {
                    warn.add(label + " 定时边界事件：正式环境需开启 S3 timer 轮询"
                        + "（blade.workflow.compat.s3-timer-enabled=true），否则 timer 到期无人消费将真等待");
                }
            }
            if (nodeTypeOf(fe) != null) {
                bpmnNodeKeys.add(fe.getId());
            }
        }
        if (!hardBlock.isEmpty()) {
            throw new ServiceException("发布被拒绝：以下节点使用了正式环境不支持的元素 → 请改为受支持的"
                + "「用户任务/网关」类型，或开启对应能力开关后在画布重新保存：" + String.join("；", hardBlock));
        }
        if (!warn.isEmpty()) {
            log.warn("[blade-workflow] 发布提示：正式环境可能存在运行期失败/等待的节点（不阻断发布）：{}",
                String.join("；", warn));
        }

        // ③ 结构一致性（T-14：BPMN 为唯一源，不再交叉比对 wf_process_node）。
        // 每个 BPMN UserTask 必须携带完整的 wf:node 扩展，否则引擎按 BPMN 跑却无办理人/出口配置
        // （发起后卡住/无人可办）。def.getBpmnXml() 即部署工件，缺扩展即说明画布未「保存」节点配置。
        if (!WfBpmnExtensionReader.nodeExtsComplete(model)) {
            throw new ServiceException("发布被拒绝：BPMN 中存在未配置节点扩展（wf:node）的节点 → "
                + "引擎会按 BPMN 跑，但这些节点没有办理人/出口配置，发起后会卡住或无人可办。"
                + "请在画布「保存」以写入节点配置，再发布。");
        }
        // ③-b E9 对齐：节点结构硬校验（创建节点唯一 / 归档至少一个 / 节点名称不重复）。
        // 与 E9 节点信息页保存时的三条规则一致，避免发布出「无创建节点/多创建节点/无归档/重名」
        // 的不可运行流程。统计口径与 nodeTypeOf 一致、直接读部署工件 BPMN（唯一源）。
        List<UserTask> allUserTasks = process.findFlowElementsOfType(UserTask.class, true);
        int createNodeCount = 0;
        int endEventCount = 0;
        Map<String, String> nodeNameKeys = new LinkedHashMap<>();
        for (FlowElement fe : process.findFlowElementsOfType(FlowElement.class, true)) {
            Integer nt = nodeTypeOf(fe);
            if (nt == null) {
                continue;
            }
            if (nt == 0) {
                createNodeCount++;
            }
            if (nt == 3) {
                endEventCount++;
            }
            // 名称重复：以 BPMN 元素 @name 为键；未命名节点由 defaultNodeName 兜底，不参与去重
            String nm = fe.getName();
            if (nm != null && !nm.isBlank()) {
                String prev = nodeNameKeys.putIfAbsent(nm, fe.getId());
                if (prev != null && !prev.equals(fe.getId())) {
                    throw new ServiceException("发布被拒绝：节点名称「" + nm + "」重复（"
                        + prev + " / " + fe.getId() + "）→ 请在节点信息中改为唯一名称后重新发布。");
                }
            }
        }
        // 有 UserTask 的流程必须恰好一个创建节点；纯自动流程（无 UserTask，如 E1 ServiceTask）允许 0 个
        if (!allUserTasks.isEmpty() && createNodeCount != 1) {
            throw new ServiceException("发布被拒绝：创建节点(nodeType=0)数量为 " + createNodeCount
                + "，流程必须且只能有一个创建节点 → 请在节点信息中调整节点类型后重新发布。");
        }
        if (endEventCount == 0) {
            throw new ServiceException("发布被拒绝：流程缺少归档节点(EndEvent) → 流程无法走到终点，请添加一个归档节点后重新发布。");
        }
        // ④ 办理人配置门禁（2026-10-09 拍板）：审批节点必须至少配置一个操作者。
        // 「没设置操作者」在运行期只会静默降级（非 MI 卡住等"无人"审 / MI 空集合整节点被跳过），
        // 属最早、最便宜的提示点 —— 在发布期直接拦截，而不是等发起/流转时才暴露。
        List<String> noOperatorNodes = new ArrayList<>();
        for (UserTask ut : process.findFlowElementsOfType(UserTask.class, true)) {
            BpmnExtensionUtil.WfNodeExt ext = BpmnExtensionUtil.readNode(ut);
            if (ext == null || !ext.operators.isEmpty()) {
                continue;
            }
            String label = (ut.getName() == null || ut.getName().isBlank())
                ? ut.getId() : (ut.getName() + "(" + ut.getId() + ")");
            noOperatorNodes.add(label);
        }
        if (!noOperatorNodes.isEmpty()) {
            throw new ServiceException("发布被拒绝：以下节点未设置任何操作者（wf:operator）→ "
                + String.join("、", noOperatorNodes)
                + "。运行期会静默降级（无人可办/节点被整级跳过），请为节点配置操作者后重新保存并发布。");
        }
        // ⑤ 出口条件变量「配置完整性」非阻断提示（既有规范 口径：配置问题靠提示，不靠静默兜底/硬拦）。
        //    真实运行期用 Flowable UEL，缺变量会抛 Unknown property 让提交失败；此处提前把
        //    「条件引用了没配置 / 非必填的字段」暴露给管理员，由其检查配置，不阻断发布。
        // ⑥ 网关体检（非阻断提示）：把隐式兜底、事件/复杂网关支持度等问题前置暴露给管理员
        inspectGateways(process);
        warnConditionFields(def, process);
        log.info("[blade-workflow] 发布门禁通过(结构级). defId={}, bpmnNodes={}", def.getId(), bpmnNodeKeys.size());
    }

    /** 网关配置体检；提示经 {@link WfNoticeContext} 拼进发布接口 msg，不阻断发布 */
    private void inspectGateways(Process process) {
        for (Gateway gw : process.findFlowElementsOfType(Gateway.class, true)) {
            String label = (gw.getName() == null || gw.getName().isBlank())
                ? gw.getId() : (gw.getName() + "(" + gw.getId() + ")");
            boolean routeGateway = !(gw instanceof ParallelGateway)
                && !(gw instanceof EventGateway)
                && !(gw instanceof ComplexGateway);
            String defaultFlowId = gw.getDefaultFlow();
            if (routeGateway && gw.getOutgoingFlows().size() > 1) {
                long noCond = gw.getOutgoingFlows().stream()
                    .filter(f -> f.getConditionExpression() == null || f.getConditionExpression().isBlank())
                    .count();
                if (defaultFlowId == null && noCond == 0) {
                    WfNoticeContext.add("网关【" + label + "】多条出口都有条件但没有默认出口，条件都不成立时流程会找不到路径");
                }
                if (defaultFlowId == null && noCond > 1) {
                    WfNoticeContext.add("网关【" + label + "】存在多条无条件出口且未标记默认出口，可能意外分流");
                }
                FlowElement defaultEl = defaultFlowId == null ? null : process.getFlowElement(defaultFlowId);
                if (defaultEl instanceof SequenceFlow sf
                    && sf.getConditionExpression() != null
                    && !sf.getConditionExpression().isBlank()) {
                    WfNoticeContext.add("网关【" + label + "】默认出口带有条件，发布时将自动剥离该条件");
                }
            }
            if (gw instanceof EventGateway) {
                boolean hasCatch = gw.getOutgoingFlows().stream()
                    .map(f -> process.getFlowElement(f.getTargetRef()))
                    .anyMatch(el -> el instanceof IntermediateCatchEvent || el instanceof ReceiveTask);
                if (!hasCatch) {
                    WfNoticeContext.add("事件网关【" + label + "】后面没有中间捕获事件/接收任务，无法确定触发事件");
                }
            }
            if (gw instanceof ComplexGateway) {
                WfNoticeContext.add("复杂网关【" + label + "】的 activationCondition 当前 Flowable 不消费，不会影响路由");
            }
        }
        boolean hasParallelFork = process.findFlowElementsOfType(ParallelGateway.class, true).stream()
            .anyMatch(g -> g.getOutgoingFlows().size() > 1);
        boolean hasParallelJoin = process.findFlowElementsOfType(ParallelGateway.class, true).stream()
            .anyMatch(g -> g.getIncomingFlows().size() > 1);
        if (hasParallelFork && !hasParallelJoin) {
            WfNoticeContext.add("流程中存在并行网关分叉但找不到汇聚网关，分支可能悬挂");
        }
        if (mergeJoinEnabled) {
            validateMergeJoinConfig(process);
        }
    }

    /**
     * E9 风格汇聚配置校验：第一版只允许 parallelGateway join 配置 mergeType=3，
     * passNum 必须是 1 到 incoming 数量的整数。开关关闭时完全跳过，保持原有行为。
     */
    private void validateMergeJoinConfig(Process process) {
        for (FlowElement element : process.getFlowElements()) {
            if (!(element instanceof FlowNode node)) {
                continue;
            }
            BpmnExtensionUtil.WfNodeExt ext = BpmnExtensionUtil.readNode(node);
            if (ext == null || ext.mergeType == null || ext.mergeType.isBlank()) {
                continue;
            }
            int mergeType = intOrDefault(ext.mergeType, 0);
            boolean parallelJoin = element instanceof ParallelGateway
                && ((ParallelGateway) element).getIncomingFlows().size() > 1;
            String label = (node.getName() == null || node.getName().isBlank())
                ? node.getId() : (node.getName() + "(" + node.getId() + ")");
            if (!parallelJoin && mergeType != 0) {
                throw new ServiceException("节点【" + label + "】配置了节点属性（分叉合并），但只有并行汇聚网关支持该配置");
            }
            if (!parallelJoin) {
                continue;
            }
            if (mergeType != 0 && mergeType != 3 && mergeType != 5) {
                throw new ServiceException("汇聚网关【" + label + "】的节点属性暂不支持，仅支持“一般”“通过分支数合并”“比例合并”");
            }
            int passNum = intOrDefault(ext.passNum, 0);
            if (mergeType == 3) {
                int incoming = ((ParallelGateway) element).getIncomingFlows().size();
                if (passNum < 1 || passNum > incoming) {
                    throw new ServiceException("汇聚网关【" + label + "】的通过分支数必须是 1-" + incoming + " 的整数");
                }
            }
            if (mergeType == 5 && (passNum < 1 || passNum > 100)) {
                throw new ServiceException("汇聚网关【" + label + "】的通过比例必须是 1-100 的整数");
            }
        }
    }

    private int intOrDefault(String value, int defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 发布期配置提示（非阻断）：出口条件引用的字段若「表单里查不到」或「未设必填」，给管理员提示。
     *
     * <p>字段存在性口径：BPMN 各节点 {@code wf:fieldPerm} 的并集（节点字段权限矩阵，
     * 由设计器从表单字段生成）∪ 表单布局 {@code fieldMeta.fieldName}（跨服务读取，失败则跳过），
     * 避免仅看权限矩阵把「布局里有、但没显式配权限」的字段误报成不存在。</p>
     *
     * <p>必填口径：{@code wf:fieldPerm.required=1} 或布局 {@code fieldMeta.fieldAttr=3/required=true}，
     * 与运行期 {@code WfNodeSettingsUtil} / {@code collectLayoutRequired} 的双口径一致。</p>
     */
    private void warnConditionFields(WfProcessDefinition def, Process process) {
        try {
            Set<String> condVars = new LinkedHashSet<>();
            for (WfNodeLink l : links(def.getId())) {
                condVars.addAll(WfConditionVarUtil.extract(l.getConditionExpr()));
            }
            if (condVars.isEmpty()) {
                return;
            }
            Set<String> known = new LinkedHashSet<>();
            Set<String> required = new LinkedHashSet<>();
            for (FlowElement fe : process.getFlowElements()) {
                BpmnExtensionUtil.WfNodeExt ext = BpmnExtensionUtil.readNode(fe);
                if (ext == null) {
                    continue;
                }
                for (BpmnExtensionUtil.WfFieldPermExt fp : ext.fieldPerms) {
                    if (fp.field == null || fp.field.isBlank()) {
                        continue;
                    }
                    known.add(fp.field);
                    if ("1".equals(fp.required)) {
                        required.add(fp.field);
                    }
                }
            }
            // 布局字段（best-effort，跨服务；失败不影响门禁）
            try {
                R<org.springblade.formmode.vo.FormLayoutVO> lr = formmodeClient.getFormLayout(def.getFormId(), 0, null);
                String lj = (lr == null || lr.getData() == null || lr.getData().getId() == null) ? null : lr.getData().getLayoutJson();
                if (lj != null && !lj.isBlank()) {
                    JsonNode root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(lj);
                    collectLayoutFieldMeta(root, known, required);
                }
            } catch (Exception e) {
                log.debug("[blade-workflow] 发布期布局字段读取跳过. defId={}, {}", def.getId(), e.getMessage());
            }

            List<String> tips = new ArrayList<>();
            for (String v : condVars) {
                if (!known.contains(v)) {
                    tips.add("出口条件引用的字段【" + v + "】在表单字段/节点字段权限中未找到，"
                        + "请确认该字段已配置且条件引用的字段名正确");
                } else if (!required.contains(v)) {
                    tips.add("出口条件引用的字段【" + v + "】未设为必填，"
                        + "发起或办理时若不填写，网关条件变量会缺失（建议设为必填）");
                }
            }
            if (tips.isEmpty()) {
                return;
            }
            for (String t : tips) {
                // 用户可见：由 WfDefinitionController 拼进 R.msg
                WfNoticeContext.add(t);
            }
            log.warn("[blade-workflow] 发布配置提示（不阻断）. defId={}, formId={}, {}",
                def.getId(), def.getFormId(), String.join("；", tips));
        } catch (Exception e) {
            // 提示是尽力而为，绝不能因为检查本身失败而阻断发布
            log.warn("[blade-workflow] 发布期出口条件配置检查跳过. defId={}, {}", def.getId(), e.getMessage());
        }
    }

    /** 遍历布局 JSON，收集 fieldMeta.fieldName 及必填标记（fieldAttr=3 / required=true） */
    private void collectLayoutFieldMeta(JsonNode node, Set<String> known, Set<String> required) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            JsonNode fm = node.get("fieldMeta");
            if (fm != null && fm.isObject()) {
                JsonNode fn = fm.get("fieldName");
                if (fn != null && !fn.asText("").isBlank()) {
                    String name = fn.asText();
                    known.add(name);
                    boolean req = fm.path("fieldAttr").asInt(0) == 3 || fm.path("required").asBoolean(false);
                    if (req) {
                        required.add(name);
                    }
                }
            }
        }
        if (node.isContainerNode()) {
            node.elements().forEachRemaining(child -> collectLayoutFieldMeta(child, known, required));
        }
    }

    /**
     * 把出口条件表达式注入 BPMN 的 sequenceFlow.conditionExpression，返回新的 XML。
     * 注入失败时回退原 XML，保证部署不中断。
     */
    private String injectLinkConditions(String bpmnXml, List<WfNodeLink> links) {
        if (bpmnXml == null || bpmnXml.isBlank() || links == null || links.isEmpty()) {
            return bpmnXml;
        }
        Map<String, String> condMap = new LinkedHashMap<>();
        for (WfNodeLink l : links) {
            if (Integer.valueOf(1).equals(l.getIsDefault())) {
                continue;
            }
            if (l.getConditionExpr() != null && !l.getConditionExpr().isBlank()) {
                condMap.putIfAbsent(linkKey(l.getFromNodeKey(), l.getToNodeKey()), l.getConditionExpr());
            }
        }
        if (condMap.isEmpty()) {
            return bpmnXml;
        }
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            BpmnModel model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)), false, false);
            Process process = model.getMainProcess();
            // 全量出边邻接（source → 其全部 sequenceFlow），用于把「节点→节点」逻辑出口
            // 映射到实际 sequenceFlow：直接连线对 source=from&target=to；网关分支则取
            // from 经网关穿透、末跳进入 to 的那条（即网关分支判别条件应挂的线）。
            Map<String, List<SequenceFlow>> outFlows = new LinkedHashMap<>();
            // 默认出口是 Flowable 原生 default 语义，不能再注入 conditionExpression，
            // 否则发布前刚剥离、发布时又写回。wf_node_link.is_default 仅作旧数据兜底。
            Set<String> defaultFlowIds = new HashSet<>();
            for (FlowElement fe : new ArrayList<>(process.getFlowElements())) {
                if (fe instanceof SequenceFlow sf && sf.getSourceRef() != null && sf.getTargetRef() != null) {
                    outFlows.computeIfAbsent(sf.getSourceRef(), k -> new ArrayList<>()).add(sf);
                }
                if (fe instanceof Gateway gw && gw.getDefaultFlow() != null) {
                    defaultFlowIds.add(gw.getDefaultFlow());
                }
            }
            for (Map.Entry<String, String> en : condMap.entrySet()) {
                String[] pair = en.getKey().split("→", 2);
                if (pair.length != 2) {
                    continue;
                }
                String from = pair[0];
                String to = pair[1];
                SequenceFlow target = findBranchFlow(outFlows, from, to);
                if (target != null && !defaultFlowIds.contains(target.getId())) {
                    target.setConditionExpression(en.getValue());
                }
            }
            byte[] out = converter.convertToXML(model);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[blade-workflow] 出口条件注入失败，使用原 BPMN 部署（条件将不生效）: {}", e.getMessage());
            return bpmnXml;
        }
    }

    /**
     * 给勾选了「生成编号」的 sequenceFlow 注入 take 执行监听器。
     * 标志来自 BPMN {@code wf:link@numberRule}，与出口属性面板共用同一字段。
     */
    private String injectNumberTakeListeners(String bpmnXml) {
        if (bpmnXml == null || bpmnXml.isBlank()) {
            return bpmnXml;
        }
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            BpmnModel model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)), false, false);
            int injected = 0;
            for (FlowElement fe : model.getMainProcess().getFlowElements()) {
                if (!(fe instanceof SequenceFlow flow)) {
                    continue;
                }
                BpmnExtensionUtil.WfLinkExt link = BpmnExtensionUtil.readLink(flow);
                if (link == null || !"1".equals(link.numberRule)) {
                    continue;
                }
                boolean exists = flow.getExecutionListeners().stream()
                    .anyMatch(l -> "${wfNumberTakeListener}".equals(l.getImplementation()));
                if (exists) {
                    continue;
                }
                FlowableListener listener = new FlowableListener();
                listener.setEvent("take");
                listener.setImplementationType(ImplementationType.IMPLEMENTATION_TYPE_DELEGATEEXPRESSION);
                listener.setImplementation("${wfNumberTakeListener}");
                flow.getExecutionListeners().add(listener);
                injected++;
            }
            if (injected == 0) {
                return bpmnXml;
            }
            byte[] out = converter.convertToXML(model);
            log.info("[wf-number] 出口取号监听器注入完成 count={}", injected);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[wf-number] 出口取号监听器注入失败，使用原 BPMN 部署: {}", e.getMessage());
            return bpmnXml;
        }
    }

    /**
     * 给并行汇聚网关的入向 sequenceFlow 注入分支标记监听器。
     * 开关关闭或未配置 mergeType=3 时原样返回，保证零行为变化。
     */
    private String injectMergeTakeListeners(String bpmnXml) {
        if (!mergeJoinEnabled || bpmnXml == null || bpmnXml.isBlank()) {
            return bpmnXml;
        }
        try {
            BpmnXMLConverter converter = new BpmnXMLConverter();
            BpmnModel model = converter.convertToBpmnModel(
                () -> new ByteArrayInputStream(bpmnXml.getBytes(StandardCharsets.UTF_8)), false, false);
            int injected = 0;
            for (FlowElement fe : model.getMainProcess().getFlowElements()) {
                // 并行 fork：进入时递增 generation，出口记录本轮实际产生的分支
                if (fe instanceof ParallelGateway fork && fork.getOutgoingFlows().size() > 1) {
                    injected += addFlowableListener(fork, "start", "${wfMergeForkListener}");
                }
                if (!(fe instanceof SequenceFlow flow)) {
                    continue;
                }
                FlowElement source = flow.getSourceRef() == null ? null
                    : model.getMainProcess().getFlowElement(flow.getSourceRef());
                if (source instanceof ParallelGateway
                    && ((ParallelGateway) source).getOutgoingFlows().size() > 1) {
                    injected += addFlowableListener(flow, "take", "${wfMergeForkBranchListener}");
                }
                if (flow.getTargetRef() == null) {
                    continue;
                }
                FlowElement target = model.getMainProcess().getFlowElement(flow.getTargetRef());
                if (!(target instanceof ParallelGateway)
                    || ((ParallelGateway) target).getIncomingFlows().size() <= 1) {
                    continue;
                }
                BpmnExtensionUtil.WfNodeExt targetExt =
                    BpmnExtensionUtil.readNode((org.flowable.bpmn.model.BaseElement) target);
                if (targetExt == null
                    || (!"3".equals(targetExt.mergeType) && !"5".equals(targetExt.mergeType))) {
                    continue;
                }
                injected += addFlowableListener(flow, "take", "${wfMergeFlowTakeListener}");
            }
            if (injected == 0) {
                return bpmnXml;
            }
            byte[] out = converter.convertToXML(model);
            log.info("[wf-merge] 汇聚分支标记监听器注入完成 count={}", injected);
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[wf-merge] 汇聚分支标记监听器注入失败，使用原 BPMN 部署: {}", e.getMessage());
            return bpmnXml;
        }
    }

    private int addFlowableListener(FlowElement node, String event, String implementation) {
        boolean exists = node.getExecutionListeners().stream()
            .anyMatch(l -> event.equals(l.getEvent()) && implementation.equals(l.getImplementation()));
        if (exists) {
            return 0;
        }
        FlowableListener listener = new FlowableListener();
        listener.setEvent(event);
        listener.setImplementationType(ImplementationType.IMPLEMENTATION_TYPE_DELEGATEEXPRESSION);
        listener.setImplementation(implementation);
        node.getExecutionListeners().add(listener);
        return 1;
    }

    /**
     * 在 BPMN 出边邻接里，找到「逻辑出口 from→to」对应的实际 sequenceFlow：
     * 优先直接连线（source=from & target=to）；否则从 from 经网关（非 from/to 的中间顶点）穿透 BFS，
     * 命中 target=to 的那条即网关分支末跳线。
     */
    private SequenceFlow findBranchFlow(Map<String, List<SequenceFlow>> outFlows, String from, String to) {
        // 直接连线优先
        for (SequenceFlow sf : outFlows.getOrDefault(from, Collections.emptyList())) {
            if (to.equals(sf.getTargetRef())) {
                return sf;
            }
        }
        // 网关穿透：中间顶点既非 from 也非 to
        java.util.Deque<String> queue = new java.util.ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        queue.add(from);
        visited.add(from);
        while (!queue.isEmpty()) {
            String v = queue.poll();
            for (SequenceFlow sf : outFlows.getOrDefault(v, Collections.emptyList())) {
                String w = sf.getTargetRef();
                if (to.equals(w)) {
                    return sf;
                }
                if (!from.equals(w) && !to.equals(w) && visited.add(w)) {
                    queue.add(w);
                }
            }
        }
        return null;
    }

    /**
     * 构建「流程（路径）」表单字段清单（condition 驱动）。
     *
     * <p>字段的增减、标签、必填、控件类型、选项、校验与提示均在此维护，
     * 前端自动渲染，无需改前端代码。<b>该结构按* {@code GetBaseInfoConditionCmd.getBaseInfoItemList()}</b> 的 conditioninfo 模型
     * （SearchConditionItem：类型 / 标签 / key / 值 / rules / options / viewAttr /
     * selectLinkage / browser 参数）；差异仅在控件渲染由前端 SchemaForm 承担。</p>
     */
    private List<FormFieldVO> buildDefinitionFields() {
        List<FormFieldVO> fields = new ArrayList<>();

        // 1. 路径名称 —— INPUT，必填，最大 200（按workflowName: rules=required|stringLength:200）
        FormFieldVO name = field("name", "路径名称", "input", true);
        name.setPlaceholder("请输入路径名称");
        name.setMaxLength(200);
        name.setRules("required|stringLength:200");
        fields.add(name);

        // 2. 路径类型 —— 按getWorkflowTypeItem（BROWSER "wftype" 浏览框，带新增按钮）
        //    点击弹出选择弹窗，回写 workflow_type.id（前端 BrowserBox 通过 /definition/browser/wftype 取数）
        FormFieldVO type = field("type", "路径类型", "browser", true);
        type.setPlaceholder("请选择路径类型");
        type.setRules("required");
        type.setDataSource("wftype");
        FormFieldVO.BrowserParamVO browser = new FormFieldVO.BrowserParamVO();
        browser.setType("wftype");
        browser.setIcon("workflow");
        browser.setIconBgcolor("#4f8cff");
        browser.setHasAdd(true);
        browser.setMultiple(false);
        type.setBrowser(browser);
        fields.add(type);

        // 3. 对应表单 —— 按getTargetFormItem（isBill SELECT_LINKAGE 联动自定义/系统表单浏览框）
        //    formType 选择 0/1 时，由前端 formSelect 联动显示对应表单浏览（control=formSelect）
        FormFieldVO form = field("form", "对应表单", "formSelect", true);
        form.setDataSource("formList");
        form.setOptions(Arrays.asList(
            option(0, "自定义表单"),
            option(1, "系统表单")
        ));
        FormFieldVO.EmitsVO emits = new FormFieldVO.EmitsVO();
        emits.setTypeKey("formType");
        emits.setIdKey("formId");
        form.setEmits(emits);
        fields.add(form);

        // 4. 路径描述 —— TEXTAREA，最大 1000（按workflowDesc: rules=stringLength:1000）
        FormFieldVO desc = field("description", "路径描述", "textarea", false);
        desc.setPlaceholder("请输入路径描述");
        desc.setRows(4);
        desc.setMaxLength(1000);
        desc.setRules("stringLength:1000");
        fields.add(desc);

        // 5. 流程状态 —— 三态：0草稿 1已发布 3测试（已发布/测试均已部署到引擎，不变式由
        //   deploy/deployForTest 构造保证；「停用(2)」已废除，下线统一走「撤回」→ 草稿并挂起引擎。
        //   测试态流程：仅 /formmode/test 可选，不进正式发起页 /workflow/create）
        FormFieldVO status = field("status", "流程状态", "select", false);
        status.setDefaultValue(0);
        status.setOptions(Arrays.asList(
            option(0, "草稿"),
            option(1, "已发布"),
            option(3, "测试")
        ));
        fields.add(status);

        // 6. 显示顺序 —— 按showOrder（INPUT，最大长度 8）
        FormFieldVO order = field("sortOrder", "显示顺序", "number", false);
        order.setDefaultValue(0);
        order.setMin(0);
        order.setMax(99999999);
        fields.add(order);

        // 7. 是否为自由流程 —— SWITCH（按isFreeWf）
        //    旧文案「一旦启用不允许关闭」是空壳时代的误导：本期启用后为
        //    「提交时自选下一步/办理人 + 流转设定编排步骤」，且允许关闭回普通流程。
        FormFieldVO free = field("isFree", "是否为自由流程", "switch", false);
        free.setDefaultValue(0);
        free.setTip("启用后办理人可在提交时自选下一步与办理人，并通过「流转设定」编排本次单据的步骤；可选节点范围限设计器内预置的通用节点");
        fields.add(free);

        // 8. 自由流程类型：本期仅落地简易模式（高级=分支/合并/模板，留待后续）
        FormFieldVO freeType = field("freeWfType", "自由流程类型", "select", false);
        freeType.setDefaultValue(1);
        freeType.setOptions(Arrays.asList(option(1, "简易模式")));
        FormFieldVO.VisibleWhenVO vis = new FormFieldVO.VisibleWhenVO();
        vis.setKey("isFree");
        vis.setEquals(true);
        freeType.setVisibleWhen(vis);
        fields.add(freeType);

        // 9. 通用节点池容量（= 单实例自由步骤上限；NULL 由后端按 5 处理）
        FormFieldVO pool = field("freeNodePoolSize", "通用节点数量", "number", false);
        pool.setDefaultValue(5);
        pool.setMin(1);
        pool.setMax(20);
        pool.setTip("自由流程单实例可编排的最大步骤数；调整后须重新生成默认画布并点「发布」刷新部署才生效（保存画布不等于生效）");
        FormFieldVO.VisibleWhenVO poolVis = new FormFieldVO.VisibleWhenVO();
        poolVis.setKey("isFree");
        poolVis.setEquals(true);
        pool.setVisibleWhen(poolVis);
        fields.add(pool);

        return fields;
    }

    private FormFieldVO field(String key, String label, String control, boolean required) {
        FormFieldVO f = new FormFieldVO();
        f.setKey(key);
        f.setLabel(label);
        f.setControl(control);
        f.setRequired(required);
        return f;
    }

    private FormFieldVO.OptionVO option(Object value, String label) {
        FormFieldVO.OptionVO o = new FormFieldVO.OptionVO();
        o.setValue(value);
        o.setLabel(label);
        return o;
    }

    // ============================================================
    // 流程模拟运行（设计期校验）：带模拟表单数据走查节点 / 网关条件
    // ============================================================

    /**
     * 流程模拟运行：从开始节点出发，按出口条件（结合模拟表单数据）选择分支，逐节点校验其配置
     * 是否足以正常流转，回写每条节点的测试状态（test_status）；全部通过方可生成出口属性。
     *
     * <p>走查逻辑：每个节点按 nodeType 校验（人工节点需配置操作者）；某个节点有多条出口时，
     * 取「无条件」或「条件求值为真」的分支（条件都不满足时退回走无条件的默认分支），并行网关
     * 会同时走多条；路径环与步数均设上限，避免死循环。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SimulateResultVO simulate(Long defId, Map<String, Object> formData) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        List<WfProcessNode> nodeList = nodes(defId);
        List<WfNodeLink> linkList = links(defId);
        // 先重置全部节点测试状态，再标记本次走查到的节点
        for (WfProcessNode n : nodeList) {
            if (n.getTestStatus() == null || n.getTestStatus() != 0) {
                n.setTestStatus(0);
                nodeMapper.updateById(n);
            }
        }
        Map<String, WfProcessNode> nodeMap = new LinkedHashMap<>();
        for (WfProcessNode n : nodeList) {
            nodeMap.putIfAbsent(n.getNodeKey(), n);
        }
        Map<String, List<WfNodeLink>> outLinks = new LinkedHashMap<>();
        for (WfNodeLink l : linkList) {
            outLinks.computeIfAbsent(l.getFromNodeKey(), k -> new ArrayList<>()).add(l);
        }

        SimulateResultVO result = new SimulateResultVO();
        List<SimulateResultVO.NodeSimResult> nodeResults = new ArrayList<>();
        List<SimulateResultVO.PathStep> path = new ArrayList<>();
        Map<String, Integer> nodeStatus = new LinkedHashMap<>();
        Map<String, String> nodeMsg = new LinkedHashMap<>();
        // 未带模拟表单数据 → 全量走查（忽略条件，验证连通性）；带数据 → 按条件选分支
        boolean full = formData == null || formData.isEmpty();

        // 起点：创建节点（nodeType=0）；否则取无入边的节点；再否则取第一个节点
        String startKey = nodeList.stream().filter(n -> n.getNodeType() != null && n.getNodeType() == 0)
            .map(WfProcessNode::getNodeKey).findFirst().orElse(null);
        if (startKey == null) {
            Set<String> hasIncoming = new HashSet<>();
            for (WfNodeLink l : linkList) {
                hasIncoming.add(l.getToNodeKey());
            }
            startKey = nodeList.stream().filter(n -> !hasIncoming.contains(n.getNodeKey()))
                .map(WfProcessNode::getNodeKey).findFirst().orElse(null);
        }
        if (startKey == null && !nodeList.isEmpty()) {
            startKey = nodeList.get(0).getNodeKey();
        }

        // 已配置「表单内容（字段权限）」的节点集合：创建 / 归档节点必须配置，
        // 否则模拟运行不应判「走通」（此前只校验审批/提交的操作者，创建与归档即使全空也显示通过）。
        Set<String> fieldPermNodeKeys = new HashSet<>();
        for (WfNodeFieldPerm p : fieldPermMapper.selectList(
                Wrappers.<WfNodeFieldPerm>lambdaQuery().eq(WfNodeFieldPerm::getDefId, defId))) {
            if (p.getNodeKey() != null) {
                fieldPermNodeKeys.add(p.getNodeKey());
            }
        }

        // 网关子类型从草稿 BPMN 读取（wf_process_node 只有统一 nodeType=7）
        Map<String, String> gatewayTypes = new HashMap<>();
        try {
            BpmnModel simModel = new BpmnXMLConverter().convertToBpmnModel(
                () -> new ByteArrayInputStream(def.getBpmnXml().getBytes(StandardCharsets.UTF_8)), false, false);
            if (simModel != null && simModel.getMainProcess() != null) {
                for (Gateway gw : simModel.getMainProcess().findFlowElementsOfType(Gateway.class, true)) {
                    gatewayTypes.put(gw.getId(), gw.getClass().getSimpleName());
                }
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 模拟运行读取网关类型失败，按通用分支处理. defId={}, err={}", defId, e.getMessage());
        }

        Set<String> visitedNodes = new HashSet<>();
        int[] steps = {0};
        final int MAX_STEPS = 500;
        List<String> logLines = new ArrayList<>();
        LocalDateTime base = LocalDateTime.now().withNano(0);
        DateTimeFormatter dtf = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        long[] clock = {0};
        Map<Long, String> nameCache = new HashMap<>();
        boolean[] billGenerated = {false};
        boolean[] firstSubmitDone = {false};
        WalkCtx ctx = new WalkCtx(defId, nodeMap, outLinks, formData, nodeStatus, nodeMsg, path, full,
            fieldPermNodeKeys, gatewayTypes, logLines, base, dtf, clock, nameCache, billGenerated, firstSubmitDone);
        if (startKey != null) {
            walkNode(startKey, visitedNodes, steps, MAX_STEPS, ctx);
        }

        // 汇总逐节点结果（含未走到但存在的节点，统一标记未测试）
        boolean allPassed = true;
        int unreached = 0;
        int blocked = 0;
        for (WfProcessNode n : nodeList) {
            Integer st = nodeStatus.get(n.getNodeKey());
            if (st == null) {
                st = 0;
            }
            if (st != 1) {
                allPassed = false;
                if (st == 0) {
                    unreached++;
                } else if (st == 2) {
                    blocked++;
                }
            }
            SimulateResultVO.NodeSimResult nr = new SimulateResultVO.NodeSimResult();
            nr.setNodeKey(n.getNodeKey());
            nr.setNodeName(n.getNodeName());
            nr.setNodeType(n.getNodeType());
            nr.setStatus(st);
            if (st == 1) {
                nr.setMessage("走通");
            } else if (st == 2) {
                nr.setMessage(nodeMsg.getOrDefault(n.getNodeKey(), "流程走不通（连线可能画错或节点未配置）"));
            } else {
                nr.setMessage("未走到该节点（与起点不连通，可能连线缺失或画错）");
            }
            nodeResults.add(nr);
        }
        // 回写测试状态到库（已在 walkNode 内对走到节点标记，这里对未走到也统一落库）
        for (WfProcessNode n : nodeList) {
            Integer st = nodeStatus.getOrDefault(n.getNodeKey(), 0);
            if (!Objects.equals(n.getTestStatus(), st)) {
                n.setTestStatus(st);
                nodeMapper.updateById(n);
            }
        }
        result.setAllPassed(allPassed && !path.isEmpty());
        result.setNodes(nodeResults);
        result.setPath(path);
        result.setLogLines(ctx.log);
        if (allPassed && !path.isEmpty()) {
            result.setSummary("流程图走通：所有节点均从起点可达且能到达终点。");
        } else {
            StringBuilder sb = new StringBuilder("流程图未完全走通：");
            if (unreached > 0) {
                sb.append(unreached).append(" 个节点未连通（可能连线缺失/画错）；");
            }
            if (blocked > 0) {
                sb.append(blocked).append(" 个节点走不通（死路或节点未配置）；");
            }
            sb.append("请检查并修正连线或节点设置。");
            result.setSummary(sb.toString());
        }
        return result;
    }

    /** 走查上下文（避免方法参数过长） */
    private static class WalkCtx {
        final Long defId;
        final Map<String, WfProcessNode> nodeMap;
        final Map<String, List<WfNodeLink>> outLinks;
        final Map<String, Object> formData;
        final Map<String, Integer> nodeStatus;
        final Map<String, String> nodeMsg;
        final List<SimulateResultVO.PathStep> path;
        /** 无模拟数据时按「全量走查」：忽略条件、所有分支都走，验证可达性与死路 */
        final boolean full;
        /** 已配置「表单内容（字段权限）」的节点 key 集合（创建/归档节点据此校验） */
        final Set<String> fieldPermNodeKeys;
        /** nodeKey → 网关 BPMN 类型（排他/包容/并行/事件/复杂） */
        final Map<String, String> gatewayTypes;
        /** 可读时间线日志（逐事件一行，带时间戳） */
        final List<String> log;
        /** 模拟开始基准时刻（纳秒清零） */
        final LocalDateTime base;
        final DateTimeFormatter dtf;
        /** 事件时钟：每产生一条日志 +1 秒，使时间线单调递增 */
        final long[] clock;
        /** 用户ID → 姓名 缓存（避免同一用户重复调 feign） */
        final Map<Long, String> nameCache;
        /** 流程编号是否已生成（离开创建节点时仅一次） */
        final boolean[] billGenerated;
        /** 「开始自动测试」是否已输出（全局仅一次） */
        final boolean[] firstSubmitDone;

        WalkCtx(Long defId, Map<String, WfProcessNode> nodeMap, Map<String, List<WfNodeLink>> outLinks,
                Map<String, Object> formData, Map<String, Integer> nodeStatus,
                Map<String, String> nodeMsg, List<SimulateResultVO.PathStep> path, boolean full,
                Set<String> fieldPermNodeKeys, Map<String, String> gatewayTypes, List<String> log,
                LocalDateTime base, DateTimeFormatter dtf, long[] clock,
                Map<Long, String> nameCache, boolean[] billGenerated, boolean[] firstSubmitDone) {
            this.defId = defId;
            this.fieldPermNodeKeys = fieldPermNodeKeys;
            this.gatewayTypes = gatewayTypes;
            this.nodeMap = nodeMap;
            this.outLinks = outLinks;
            this.formData = formData;
            this.nodeStatus = nodeStatus;
            this.nodeMsg = nodeMsg;
            this.path = path;
            this.full = full;
            this.log = log;
            this.base = base;
            this.dtf = dtf;
            this.clock = clock;
            this.nameCache = nameCache;
            this.billGenerated = billGenerated;
            this.firstSubmitDone = firstSubmitDone;
        }
    }

    /** 递归走查单个节点：校验 + 选分支 + 记录路径 + 生成可读时间线日志 */
    private void walkNode(String nodeKey, Set<String> visitedNodes, int[] steps, int maxSteps, WalkCtx ctx) {
        if (nodeKey == null || steps[0] >= maxSteps) {
            return;
        }
        steps[0]++;
        WfProcessNode node = ctx.nodeMap.get(nodeKey);
        if (node == null) {
            return;
        }
        // 节点校验（仅校验一次）
        if (!ctx.nodeStatus.containsKey(nodeKey)) {
            String problem = validateNode(node, ctx.fieldPermNodeKeys);
            if (problem == null) {
                ctx.nodeStatus.put(nodeKey, 1);
            } else {
                ctx.nodeStatus.put(nodeKey, 2);
                ctx.nodeMsg.put(nodeKey, problem);
            }
        }
        String nodeName = node.getNodeName() == null ? nodeKey : node.getNodeName();
        Integer nodeType = node.getNodeType();
        boolean isGateway = nodeType != null && nodeType == 7;
        if (isGateway) {
            // 网关不生成任务，不能套用「操作者/提交/通过」等任务语义日志
            String gwType = ctx.gatewayTypes.getOrDefault(nodeKey, "网关");
            ctx.log.add(fmtTs(ctx) + " 网关\"" + nodeName + "\"（" + gwType + "）自动流转");
        } else {
            // —— 到达节点 + 操作者 ——
            ctx.log.add(fmtTs(ctx) + " 到达节点\"" + nodeName + "\"，操作者\"" + operatorDisplay(ctx, nodeKey) + "\"");
            // —— 节点前附加操作 ——
            ctx.log.add(fmtTs(ctx) + " 执行节点\"" + nodeName + "\"的节点前附加操作");
            // —— 开始自动测试（全局仅一次）——
            if (!ctx.firstSubmitDone[0]) {
                ctx.firstSubmitDone[0] = true;
                ctx.log.add(fmtTs(ctx) + " 开始自动测试");
            }
            // —— 操作者提交 ——
            ctx.log.add(fmtTs(ctx) + " 操作者\"" + submitterDisplay(ctx, nodeKey) + "\"提交");
            // —— 通过节点 ——
            ctx.log.add(fmtTs(ctx) + " 通过节点\"" + nodeName + "\"");
        }

        // 归档节点：终点
        if (nodeType != null && nodeType == 3) {
            return;
        }
        List<WfNodeLink> outs = ctx.outLinks.getOrDefault(nodeKey, Collections.emptyList());
        // 全量走查（无模拟数据）：忽略条件，所有分支都走，用于验证流程图是否连通、有无死路。
        // 否则：按条件选分支（无条件分支 或 条件求值为真的分支）。
        List<WfNodeLink> taken;
        if (ctx.full) {
            taken = outs;
        } else {
            List<WfNodeLink> matched = new ArrayList<>();
            List<WfNodeLink> noCond = new ArrayList<>();
            List<WfNodeLink> defaults = new ArrayList<>();
            for (WfNodeLink l : outs) {
                if (Integer.valueOf(1).equals(l.getIsDefault())) {
                    defaults.add(l);
                } else if (l.getConditionExpr() == null || l.getConditionExpr().isBlank()) {
                    noCond.add(l);
                } else if (evalCondition(l.getConditionExpr(), ctx.formData)) {
                    matched.add(l);
                }
            }
            String gwType = ctx.gatewayTypes.getOrDefault(nodeKey, "");
            if (gwType.contains("ExclusiveGateway")) {
                // 排他网关：第一条命中的出口；全不命中走显式默认出口
                if (!matched.isEmpty()) {
                    taken = Collections.singletonList(matched.get(0));
                } else {
                    taken = defaults.isEmpty() ? noCond : Collections.singletonList(defaults.get(0));
                }
            } else if (gwType.contains("InclusiveGateway")) {
                // 包容网关：所有命中的出口同时走；全不命中走显式默认出口
                if (!matched.isEmpty()) {
                    taken = matched;
                } else {
                    taken = defaults.isEmpty() ? noCond : defaults;
                }
            } else if (gwType.contains("ParallelGateway")) {
                taken = outs;
            } else if (gwType.contains("EventGateway") || gwType.contains("ComplexGateway")) {
                taken = defaults.isEmpty() ? noCond : defaults;
                ctx.log.add(fmtTs(ctx) + " 该类网关由引擎原生语义决定，模拟仅验证可达性");
            } else {
                taken = matched.isEmpty() ? (defaults.isEmpty() ? noCond : defaults) : matched;
            }
            if (matched.isEmpty() && !defaults.isEmpty()) {
                ctx.log.add(fmtTs(ctx) + " 未命中任何条件，走默认出口\"" + defaults.get(0).getConditionCn() + "\"");
            }
        }
        if (taken.isEmpty()) {
            // 非归档节点却无后续出口 → 死路（线可能画错，或漏连出口）
            if (nodeType != null && nodeType != 3) {
                ctx.nodeStatus.put(nodeKey, 2);
                ctx.nodeMsg.put(nodeKey, "非归档节点却无后续出口，流程走不通（连线可能画错或漏连）");
                ctx.log.add(fmtTs(ctx) + " 节点\"" + nodeName + "\"无后续出口，流程走不通（连线可能画错或漏连）");
            }
            return;
        }
        boolean isCreate = nodeType != null && nodeType == 0;
        for (WfNodeLink l : taken) {
            SimulateResultVO.PathStep step = new SimulateResultVO.PathStep();
            step.setFromNodeKey(l.getFromNodeKey());
            step.setToNodeKey(l.getToNodeKey());
            step.setConditionCn(l.getConditionCn());
            ctx.path.add(step);
            String condCn = (l.getConditionCn() == null || l.getConditionCn().isBlank())
                ? "默认出口" : l.getConditionCn();
            // —— 执行出口 ——
            ctx.log.add(fmtTs(ctx) + " 执行出口\"" + condCn + "\"");
            // —— 生成流程编号（离开创建节点时仅一次）——
            if (isCreate && !ctx.billGenerated[0]) {
                ctx.billGenerated[0] = true;
                ctx.log.add(fmtTs(ctx) + " 出口\"" + condCn + "\"生成流程编号");
            }
            String next = l.getToNodeKey();
            if (!visitedNodes.contains(next)) {
                visitedNodes.add(next);
                walkNode(next, visitedNodes, steps, maxSteps, ctx);
            }
        }
    }

    /** 时间戳：基于模拟开始时刻，每事件递增 1 秒，格式 yyyy-MM-dd HH:mm:ss */
    private String fmtTs(WalkCtx ctx) {
        return ctx.base.plusSeconds(ctx.clock[0]++).format(ctx.dtf);
    }

    /** 节点全部操作者展示：「姓名（ID）」，多操作者以「，」分隔；无配置时返回「未配置操作者」 */
    private String operatorDisplay(WalkCtx ctx, String nodeKey) {
        return joinOperatorNames(ctx, safeResolve(ctx, nodeKey));
    }

    /** 提交人展示：取首个解析出的操作者「姓名（ID）」，无人时返回「系统」 */
    private String submitterDisplay(WalkCtx ctx, String nodeKey) {
        List<Long> ids = safeResolve(ctx, nodeKey);
        if (ids.isEmpty()) {
            return "系统";
        }
        Long first = ids.get(0);
        String name = ctx.nameCache.computeIfAbsent(first, this::fetchName);
        return name != null ? name + "（" + first + "）" : "（" + first + "）";
    }

    /** 调 WfOperatorResolver 解析节点办理人（设计期无实例，starter/currentOperator 传 null；失败降级为空） */
    private List<Long> safeResolve(WalkCtx ctx, String nodeKey) {
        try {
            return operatorResolver.resolveWithForm(ctx.defId, nodeKey, ctx.formData, null, null);
        } catch (Exception e) {
            log.debug("[blade-workflow] 模拟日志解析操作者失败. defId={}, nodeKey={}", ctx.defId, nodeKey, e);
            return List.of();
        }
    }

    /** 把用户ID集合拼成「姓名（ID）」并用「，」连接；空时返回「未配置操作者」 */
    private String joinOperatorNames(WalkCtx ctx, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return "未配置操作者";
        }
        List<String> parts = new ArrayList<>();
        for (Long id : ids) {
            if (id == null || id <= 0) {
                continue;
            }
            String name = ctx.nameCache.computeIfAbsent(id, this::fetchName);
            parts.add(name != null ? name + "（" + id + "）" : "（" + id + "）");
        }
        return parts.isEmpty() ? "未配置操作者" : String.join("，", parts);
    }

    /** 按用户ID换真实姓名（失败降级为 null，不抛异常阻塞模拟） */
    private String fetchName(Long id) {
        try {
            R<UserInfo> r = userClient.userInfo(id);
            if (r != null && r.getData() != null && r.getData().getUser() != null
                && r.getData().getUser().getId() != null) {
                String n = r.getData().getUser().getRealName();
                return n != null ? n : null;
            }
        } catch (Exception ignore) {
            // 单个用户查询失败不影响整条日志
        }
        return null;
    }

    /**
     * 节点配置校验：返回问题描述（null = 通过）。
     *
     * <p>校验口径（与「流程测试」的真引擎校验保持一致）：
     * <ul>
     *   <li>网关(7)：系统节点，免校验；</li>
     *   <li>创建(0)：必须有<b>操作者</b>（否则无人可发起）+ 必须有<b>表单内容</b>（字段权限）；</li>
     *   <li>归档(3)：必须有<b>操作者</b> + 必须有<b>表单内容</b>（字段权限）；</li>
     *   <li>审批(1)/提交(2)：必须有操作者（原有）；</li>
     *   <li>其余（等待 5 / 自动处理 6 等）：免校验。</li>
     * </ul>
     * ⚠️ 此前只校验 1/2 的操作者，导致创建 / 归档节点即使「操作者与表单内容全空」也显示「走通」。</p>
     */
    private String validateNode(WfProcessNode node, Set<String> fieldPermNodeKeys) {
        Integer t = node.getNodeType();
        if (t == null || t == 7) {
            return null;
        }
        // ① 操作者
        if (t == 0) {
            if (!hasOperator(node)) {
                return "创建节点未设置操作者：无人可发起该流程（请在「节点信息-操作者」配置）";
            }
        } else if (t == 3) {
            if (!hasOperator(node)) {
                return "归档节点未设置操作者（请在「节点信息-操作者」配置）";
            }
        } else if (t == 1 || t == 2) {
            if (!hasOperator(node)) {
                return "人工节点未配置操作者，无法提交/审批（请在节点信息补充操作者）";
            }
        }
        // ② 表单内容：会渲染表单的节点（创建 0 / 审批 1 / 提交 2 / 归档 3）必须设置「节点布局」。
        //    本系统已屏蔽「普通模式」，故「是否设置了表单内容」= ext_json.settings.formContent.mode 是否为 custom；
        //    未设置（含存量的 normal）一律视为未配置，测试不通过。
        if (t >= 0 && t <= 3 && !isLayoutMode(node)) {
            return "节点未设置表单内容，请在「节点信息-表单内容」选择「节点布局」后再测试";
        }
        // 注：不再把「字段权限」当作「表单内容」的判据 —— 表单内容统一由上面的
        // ext_json.settings.formContent.mode 判定（节点布局），字段权限是独立维度，不在此拦截。
        return null;
    }

    /** 节点「表单内容」是否已设置为「节点布局」（ext_json.settings.formContent.mode = custom） */
    private boolean isLayoutMode(WfProcessNode node) {
        return "custom".equals(WfNodeSettingsUtil.str(node.getExtJson(), "formContent", "mode"));
    }

    /** 节点是否已配置操作者 */
    private boolean hasOperator(WfProcessNode node) {
        Long count = operatorMapper.selectCount(Wrappers.<WfNodeOperator>lambdaQuery()
            .eq(WfNodeOperator::getNodeId, node.getId()));
        return count != null && count > 0;
    }

    @Override
    public void saveNodeTestStatus(Long defId, String nodeKey, int status) {
        WfProcessNode node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
            .eq(WfProcessNode::getDefId, defId)
            .eq(WfProcessNode::getNodeKey, nodeKey)
            .last("LIMIT 1"));
        if (node == null) {
            throw new ServiceException("节点不存在: " + nodeKey);
        }
        node.setTestStatus(status);
        nodeMapper.updateById(node);
    }

    /**
     * 求条件表达式（格式 {@code ${field op value && ...}}）在给定模拟表单数据下是否为真。
     * 字段 key 形如 {@code main.xxx} / {@code dt1.xxx}，查找时优先精确匹配，其次按字段名后缀匹配。
     */
    private boolean evalCondition(String expr, Map<String, Object> formData) {
        return WfConditionUtil.eval(expr, formData);
    }

    /**
     * 节点配置变更审计：仅当快照真的变化才写，避免画布 700ms 防抖保存产生海量重复日志。
     * 快照覆盖节点基础属性 + ext_json（配置下沉后 ext_json 才是关键配置载体）。
     */
    private void auditNodeChange(Long defId, WfProcessNode before, WfProcessNode after,
                                 String action, Long revision) {
        try {
            if (nodeAuditMapper == null) {
                return;
            }
            String beforeJson = before == null ? null : nodeSnapshot(before);
            String afterJson = after == null ? null : nodeSnapshot(after);
            if ("UPDATE".equals(action) && java.util.Objects.equals(beforeJson, afterJson)) {
                return;
            }
            WfNodeConfigAudit a = new WfNodeConfigAudit();
            a.setId(null); // 由数据库自增填充
            a.setDefId(defId);
            WfProcessNode src = after != null ? after : before;
            a.setNodeKey(src == null ? null : src.getNodeKey());
            a.setNodeName(src == null ? null : src.getNodeName());
            a.setAction(action);
            a.setChangeSummary(buildChangeSummary(before, after, action));
            a.setBeforeJson(beforeJson);
            a.setAfterJson(afterJson);
            a.setBpmnRevision(revision);
            Long me = WfAuthUtil.userId();
            a.setOperatorId(me);
            a.setOperatorName(me == null ? "system" : String.valueOf(me));
            nodeAuditMapper.insert(a);
        } catch (Exception e) {
            // 审计失败绝不阻断主流程（流程保存/发布优先）
            log.warn("[blade-workflow] 节点配置审计写入失败（不影响主流程）. defId={}, action={}, err={}",
                defId, action, e.getMessage());
        }
    }

    /**
     * 节点回收站：删除前把完整配置写入快照表。表未建时静默跳过（不影响删除主流程）。
     * 快照内容 = 节点基础属性 + extJson + 操作者列表 + 字段权限 + 明细权限。
     */
    private void writeNodeRecycleSnapshot(Long defId, WfProcessNode node, Long revision) {
        try {
            if (nodeRecycleMapper == null || node == null) {
                return;
            }
            java.util.Map<String, Object> snap = new java.util.LinkedHashMap<>();
            snap.put("node", nodeSnapshot(node));
            List<WfNodeOperator> ops = operatorMapper.selectList(
                Wrappers.<WfNodeOperator>lambdaQuery().eq(WfNodeOperator::getNodeId, node.getId()));
            snap.put("operators", ops);
            List<WfNodeFieldPerm> fps = fieldPermMapper.selectList(
                Wrappers.<WfNodeFieldPerm>lambdaQuery().eq(WfNodeFieldPerm::getDefId, defId)
                    .eq(WfNodeFieldPerm::getNodeKey, node.getNodeKey()));
            snap.put("fieldPerms", fps);
            List<WfNodeDetailPerm> dps = detailPermMapper.selectList(
                Wrappers.<WfNodeDetailPerm>lambdaQuery().eq(WfNodeDetailPerm::getDefId, defId)
                    .eq(WfNodeDetailPerm::getNodeKey, node.getNodeKey()));
            snap.put("detailPerms", dps);

            WfNodeRecycle rec = new WfNodeRecycle();
            rec.setDefId(defId);
            rec.setNodeKey(node.getNodeKey());
            rec.setNodeName(node.getNodeName());
            rec.setNodeType(node.getNodeType());
            rec.setSortOrder(node.getSortOrder());
            rec.setSnapshotJson(JsonUtil.toJson(snap));
            rec.setBpmnRevision(revision);
            Long me = WfAuthUtil.userId();
            rec.setOperatorId(me);
            rec.setOperatorName(me == null ? "system" : String.valueOf(me));
            nodeRecycleMapper.insert(rec);
            log.info("[blade-workflow] 节点回收站快照已写入. defId={}, nodeKey={}", defId, node.getNodeKey());
        } catch (Exception e) {
            log.warn("[blade-workflow] 节点回收站快照写入失败（不影响删除主流程）. defId={}, nodeKey={}, err={}",
                defId, node == null ? null : node.getNodeKey(), e.getMessage());
        }
    }

    /** 审计重载：直接传 JSON 快照（用于 before 是修改前取的字符串快照的场景） */
    private void auditNodeChangeRaw(Long defId, String nodeKey, String nodeName,
                                    String beforeJson, String afterJson, String action, Long revision) {
        try {
            if (nodeAuditMapper == null) {
                return;
            }
            if ("UPDATE".equals(action) && java.util.Objects.equals(beforeJson, afterJson)) {
                return;
            }
            WfNodeConfigAudit a = new WfNodeConfigAudit();
            a.setDefId(defId);
            a.setNodeKey(nodeKey);
            a.setNodeName(nodeName);
            a.setAction(action);
            String detail = "";
            if ("UPDATE".equals(action)) {
                String b = beforeJson == null ? "" : beforeJson;
                String af = afterJson == null ? "" : afterJson;
                String bOps = operatorPart(b);
                String aOps = operatorPart(af);
                if (!java.util.Objects.equals(bOps, aOps)) {
                    detail = "（操作者配置变化）";
                } else if (!java.util.Objects.equals(b.replace("\"operators\":\"" + bOps + "\"", ""),
                    af.replace("\"operators\":\"" + aOps + "\"", ""))) {
                    detail = "（节点配置变化）";
                }
            }
            a.setChangeSummary(action + " 节点「" + nodeName + "」" + detail);
            a.setBeforeJson(beforeJson);
            a.setAfterJson(afterJson);
            a.setBpmnRevision(revision);
            Long me = WfAuthUtil.userId();
            a.setOperatorId(me);
            a.setOperatorName(me == null ? "system" : String.valueOf(me));
            nodeAuditMapper.insert(a);
        } catch (Exception e) {
            log.warn("[blade-workflow] 节点配置审计写入失败（不影响主流程）. defId={}, action={}, err={}",
                defId, action, e.getMessage());
        }
    }

    /** 从快照 JSON 中提取 operators 摘要片段（不存在返回空串） */
    private String operatorPart(String json) {
        if (json == null) {
            return "";
        }
        int i = json.indexOf("\"operators\":\"");
        if (i < 0) {
            return "";
        }
        int start = i + "\"operators\":\"".length();
        int end = json.indexOf('"', start);
        return end < 0 ? "" : json.substring(start, end);
    }

    /**
     * 4.12 审计：把 wf:operator 配置摘要追加到快照 JSON 字符串，使操作者变更也能被审计检测到。
     * 摘要包含每个操作者的 type/value/groupName/signOrder/条件，按出现顺序拼接。
     */
    private String withOperatorDigest(String snapshotJson, String operatorDigest) {
        if (operatorDigest == null || operatorDigest.isBlank()) {
            return snapshotJson;
        }
        return snapshotJson.replaceFirst("\\}$", ",\"operators\":" + JsonUtil.toJson(operatorDigest) + "}");
    }

    /** 从旧 BPMN XML 解析每个节点的 wf:operator 摘要（DOM，零外部依赖） */
    private java.util.Map<String, String> nodeOperatorDigest(String xml) {
        java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
        if (xml == null || xml.isBlank()) {
            return result;
        }
        try {
            javax.xml.parsers.DocumentBuilderFactory dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            org.w3c.dom.Document doc = dbf.newDocumentBuilder().parse(
                new java.io.ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            org.w3c.dom.NodeList tasks = doc.getElementsByTagNameNS("http://www.omg.org/spec/BPMN/20100524/MODEL", "userTask");
            for (int i = 0; i < tasks.getLength(); i++) {
                org.w3c.dom.Element task = (org.w3c.dom.Element) tasks.item(i);
                String key = task.getAttribute("id");
                if (key == null || key.isEmpty()) {
                    continue;
                }
                StringBuilder sb = new StringBuilder();
                org.w3c.dom.NodeList ops = task.getElementsByTagNameNS("http://www.springblade.org/workflow", "operator");
                for (int j = 0; j < ops.getLength(); j++) {
                    org.w3c.dom.Element op = (org.w3c.dom.Element) ops.item(j);
                    sb.append(op.getAttribute("opType")).append(':').append(op.getAttribute("objId"))
                        .append(':').append(op.getAttribute("groupName"))
                        .append(':').append(op.getAttribute("signOrder")).append(';');
                }
                result.put(key, sb.toString());
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 旧 BPMN 操作者摘要解析失败（审计降级）. err={}", e.getMessage());
        }
        return result;
    }

    /** 从新 BPMN 元素读 wf:operator 摘要（与 nodeOperatorDigest 同口径） */
    private String operatorDigest(org.flowable.bpmn.model.FlowElement fe) {
        try {
            org.springblade.workflow.util.BpmnExtensionUtil.WfNodeExt ext =
                org.springblade.workflow.util.BpmnExtensionUtil.readNode(fe);
            if (ext == null || ext.operators == null || ext.operators.isEmpty()) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            for (org.springblade.workflow.util.BpmnExtensionUtil.WfOperatorExt op : ext.operators) {
                sb.append(op.opType).append(':').append(op.objId)
                    .append(':').append(op.groupName)
                    .append(':').append(op.signOrder).append(';');
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("[blade-workflow] 新 BPMN 操作者摘要解析失败（审计降级）. nodeKey={}, err={}",
                fe == null ? null : fe.getId(), e.getMessage());
            return null;
        }
    }

    private String nodeSnapshot(WfProcessNode n) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("nodeKey", n.getNodeKey());
        m.put("nodeName", n.getNodeName());
        m.put("nodeType", n.getNodeType());
        m.put("signOrder", n.getSignOrder());
        m.put("sortOrder", n.getSortOrder());
        m.put("extJson", n.getExtJson());
        return JsonUtil.toJson(m);
    }

    private String buildChangeSummary(WfProcessNode before, WfProcessNode after, String action) {
        if ("CREATE".equals(action)) {
            return "新增节点「" + (after == null ? "" : after.getNodeName()) + "」";
        }
        if ("DELETE".equals(action)) {
            return "删除节点「" + (before == null ? "" : before.getNodeName()) + "」";
        }
        if ("RESTORE".equals(action)) {
            return "恢复已删除节点「" + (after == null ? "" : after.getNodeName()) + "」";
        }
        StringBuilder sb = new StringBuilder("修改节点「").append(after == null ? "" : after.getNodeName()).append("」：");
        if (before != null && after != null) {
            if (!java.util.Objects.equals(before.getNodeName(), after.getNodeName())) {
                sb.append("名称 ").append(before.getNodeName()).append("→").append(after.getNodeName()).append("；");
            }
            if (!java.util.Objects.equals(before.getNodeType(), after.getNodeType())) {
                sb.append("类型 ").append(before.getNodeType()).append("→").append(after.getNodeType()).append("；");
            }
            if (!java.util.Objects.equals(before.getSignOrder(), after.getSignOrder())) {
                sb.append("会签 ").append(before.getSignOrder()).append("→").append(after.getSignOrder()).append("；");
            }
            if (!java.util.Objects.equals(before.getSortOrder(), after.getSortOrder())) {
                sb.append("排序 ").append(before.getSortOrder()).append("→").append(after.getSortOrder()).append("；");
            }
            if (!java.util.Objects.equals(before.getExtJson(), after.getExtJson())) {
                sb.append("扩展配置变化；");
            }
        }
        return sb.toString();
    }

    /** 出口解析 / 条件注入共用的有向边（目标 + 条件 + 生成编号标志） */
    private static class SeqEdge {
        final String to;
        final String cond;
        final String numberRule;
        final boolean isDefault;
        SeqEdge(String to, String cond, String numberRule, boolean isDefault) {
            this.to = to;
            this.cond = cond;
            this.numberRule = numberRule;
            this.isDefault = isDefault;
        }
    }

}

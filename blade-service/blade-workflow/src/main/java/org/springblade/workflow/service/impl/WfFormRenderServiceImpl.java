package org.springblade.workflow.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.api.R;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.formmode.dto.FormDataSaveDTO;
import org.springblade.formmode.feign.IFormmodeClient;
import org.springblade.workflow.dto.FormSaveDTO;
import org.springblade.workflow.dto.ValidateDTO;
import org.springblade.workflow.entity.WfFormSnapshot;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfNodeFieldPerm;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.mapper.WfFormSnapshotMapper;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.mapper.WfProcessNodeMapper;
import org.springblade.workflow.mapper.WfTaskMapper;
import org.springblade.workflow.utils.WfNodeSettingsUtil;
import org.springblade.formmode.utils.LayoutFormulaResolver;
import org.springblade.workflow.exception.WfAccessDeniedException;
import org.springblade.workflow.resolver.WfBpmnExtensionReader;
import org.springblade.workflow.service.IWfFormRenderService;
import org.springblade.workflow.service.IWfInstanceService;
import org.springblade.workflow.service.IWfPermService;
import org.springblade.workflow.utils.WfAuthUtil;
import org.springblade.workflow.vo.DetailFilterVO;
import org.springblade.workflow.vo.DetailPermVO;
import org.springblade.workflow.vo.FieldPermVO;
import org.springblade.workflow.vo.FieldErrorVO;
import org.springblade.workflow.vo.FormRenderVO;
import org.springblade.workflow.vo.InstanceFreshVO;
import org.springblade.workflow.config.WfRetirementProperties;
import org.springblade.workflow.entity.ActHiProcinst;
import org.springblade.workflow.mapper.ActHiProcinstMapper;
import org.springblade.workflow.service.helper.ActInstanceConverter;
import org.springblade.workflow.service.helper.WfApprovalLogActReader;
import org.springblade.workflow.service.helper.WfTaskActReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 审批态渲染服务实现
 *
 * <p>数据来源：</p>
 * <ul>
 *   <li>布局：跨服务读取 formmode（{@code GET /form-layout/{formId}}）</li>
 *   <li>业务数据：取本实例最新的 {@code wf_form_snapshot}（决策 3：数据与布局解耦，
 *       历史实例可原样重现，且避免渲染路径再依赖业务动态表）</li>
 *   <li>权限：本地 {@code wf_node_field_perm} / {@code wf_node_detail_perm}</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfFormRenderServiceImpl implements IWfFormRenderService {

    /** 必填 */
    private static final int PERM_REQUIRED = 3;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final WfInstanceMapper instanceMapper;
    private final WfTaskMapper taskMapper;
    /** E9 第二套菜单：按当前用户的抄送/传阅扩展待办判定接收人身份 */
    private final org.springblade.workflow.mapper.WfExtTaskMapper extTaskMapper;
    private final WfFormSnapshotMapper snapshotMapper;
    private final WfProcessNodeMapper nodeMapper;
    private final IWfPermService permService;
    private final IFormmodeClient formmodeClient;
    /** 记录级鉴权复用实例服务的口径（发起人 / 参与人 / 管理员） */
    private final IWfInstanceService instanceService;
    /** 保存时按 defId 回退表单ID */
    private final WfProcessDefinitionMapper defMapper;
    /** BPMN 扩展读取（定义读源=BPMN 时取节点 wf:node 扩展，替代 wf_process_node 直读） */
    private final WfBpmnExtensionReader bpmnReader;
    private final ActHiProcinstMapper actProcinstMapper;
    private final WfApprovalLogActReader actLogReader;
    private final WfTaskActReader taskActReader;
    /** 自由流程：办理页渲染也应用影子节点装饰（仅 Mapper + Component，无 Service 回边） */
    private final org.springblade.workflow.mapper.WfFreeNodeMapper freeNodeMapper;
    private final org.springblade.workflow.freeflow.WfFreeNodeResolver freeNodeResolver;
    /**
     * 渲染层节点读源开关（T-10 孤立缺口闭环）：与定义期总开关 {@code definition-from-bpmn} 解耦，仅影响
     * {@code /form/render} 与 {@code /form/preview} 的节点配置读取（操作菜单/签字意见/打印设置/意见显示）。
     * 开启时读 BPMN {@code wf:node} 扩展；草稿/未部署/缺扩展自动回退 {@code wf_process_node}
     * （与 nodes/reject 同源，零行为变化）。不影响 /definition/nodes、/definition/links、reject。
     */
    @Value("${blade.workflow.render-node-from-bpmn.enabled:false}")
    private boolean renderNodeFromBpmn;

    @Autowired
    private WfRetirementProperties retirement = new WfRetirementProperties();

    /**
     * 按「字段权限优先级链」合流建模侧字段权限：wf_node_field_perm（流程侧）> modefieldauthorize（建模侧）。
     *
     * <p>流程侧已定义的字段（scope|fieldName）直接采用；流程侧未定义的字段才回退建模侧。
     * Feign 不可用 / 返回空视为建模侧「未配置」（fail-open），保留流程侧权限原样。
     * 建模侧 VO 转为 workflow VO，required 恒 null（不覆盖流程侧必填）。</p>
     *
     * @param formId 表单ID（workflow_bill.id；与 modeId 不同源，走 by-form 端点）
     * @param wfPerms 流程侧节点字段权限
     */
    private List<FieldPermVO> mergeFieldPermsWithFormmode(Long formId, List<FieldPermVO> wfPerms) {
        List<FieldPermVO> result = (wfPerms == null) ? new ArrayList<>() : new ArrayList<>(wfPerms);
        if (formId == null) {
            return result;
        }
        try {
            R<List<org.springblade.formmode.vo.FieldPermVO>> r = formmodeClient.listFieldPermByForm(formId);
            if (r == null || !r.isSuccess() || r.getData() == null || r.getData().isEmpty()) {
                return result;
            }
            // key = scope|fieldName，先放建模侧，再用流程侧覆盖（节点级优先）
            Map<String, FieldPermVO> merged = new LinkedHashMap<>();
            for (org.springblade.formmode.vo.FieldPermVO fp : r.getData()) {
                if (fp == null || fp.getFieldName() == null) {
                    continue;
                }
                String key = (fp.getScope() == null ? "main" : fp.getScope()) + "|" + fp.getFieldName();
                merged.put(key, new FieldPermVO(
                    fp.getScope(), fp.getFieldName(), fp.getVisible(), fp.getEditable(), null));
            }
            for (FieldPermVO w : result) {
                if (w == null || w.getFieldName() == null) {
                    continue;
                }
                String key = (w.getScope() == null ? "main" : w.getScope()) + "|" + w.getFieldName();
                merged.put(key, w);
            }
            result = new ArrayList<>(merged.values());
        } catch (Exception e) {
            log.warn("[workflow] 建模字段权限合流失败，保留流程侧权限. formId={}, err={}", formId, e.getMessage());
        }
        return result;
    }

    @Override
    public FormRenderVO render(Long instanceId, Long taskId, String nodeKeyParam, boolean testMode) {
        WfInstance inst = actLogReader.actRead()
            ? ActInstanceConverter.fromAct(actProcinstMapper.selectOne(
                ActInstanceConverter.queryByBusinessId(instanceId)))
            : instanceMapper.selectById(instanceId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        // 记录级鉴权：渲染包会带出单据全部字段值与布局，只有发起人、参与人
        // （办理人/被抄送/被传阅）或流程管理员能取。控制器已放开为「登录即可」
        // （发起页/办理页/已办查看都要用），这一层是防「猜 instanceId 读单据」的关键。
        if (!instanceService.canView(instanceId)) {
            log.warn("[blade-workflow] 越权拦截：渲染包非参与人. instId={}, starter={}, current={}",
                instanceId, inst.getStarter(), WfAuthUtil.userId());
            throw new WfAccessDeniedException("无权查看该流程表单：只有流程发起人、参与人（办理人/抄送人）或流程管理员可以查看");
        }
        // 测试态实例：生产办理页不允许渲染（方案 §6.4 C8 / V3、S2）；测试入口（testMode=true）放行
        assertNotTestForProdEntry(inst, testMode);

        String nodeKey = inst.getCurrentNodeKey();
        WfTask task = null;
        if (taskId != null) {
            if (taskActReader.actRead()) {
                task = taskActReader.toWfTaskByBizIdFromAct(taskId);
                if (task != null && task.getNodeKey() != null && !task.getNodeKey().isEmpty()) {
                    nodeKey = task.getNodeKey();
                }
            } else {
                task = taskMapper.selectById(taskId);
                if (task != null && task.getNodeKey() != null && !task.getNodeKey().isEmpty()) {
                    nodeKey = task.getNodeKey();
                }
            }
        }
        // 显式指定节点（测试页直显某节点布局）优先级最高
        if (nodeKeyParam != null && !nodeKeyParam.isEmpty()) {
            nodeKey = nodeKeyParam;
        }

        // 归档/办结态 currentNodeKey 被清空（WfInstanceServiceImpl 注释：归档态 current_node_key 为空），
        // 实例查看（通过/不通过/撤销/暂停等终态）无「当前节点」可渲染，若仍用空 nodeKey 取布局，
        // getFormLayout(formId, type, "") 取不到任何布局，整张表单会退化为裸默认（兜底）表单，
        // 即便归档节点（nodeType=3）已同步了专属布局也无从展示。此处回退到归档节点的 nodeKey，
        // 使归档布局与字段权限在终态查看时正常生效。草稿(5)/运行中(0)保持原逻辑（前者走发起页、后者有活动任务节点）。
        if ((nodeKey == null || nodeKey.isEmpty()) && inst.getStatus() != null
            && inst.getStatus() != 0 && inst.getStatus() != 5) {
            WfProcessNode archiveNode = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
                .eq(WfProcessNode::getDefId, inst.getDefId())
                .eq(WfProcessNode::getNodeType, 3)
                .last("LIMIT 1"));
            if (archiveNode != null && archiveNode.getNodeKey() != null && !archiveNode.getNodeKey().isEmpty()) {
                nodeKey = archiveNode.getNodeKey();
            }
        }

        FormRenderVO vo = new FormRenderVO();
        vo.setInstanceId(inst.getId());
        vo.setDefId(inst.getDefId());
        vo.setTaskId(taskId);
        vo.setNodeKey(nodeKey);
        vo.setFormId(inst.getFormId());
        vo.setDataId(inst.getDataId());
        vo.setInstanceStatus(inst.getStatus());
        // 表单结构版本：按实例绑定的版本回显（快照缺失时 formmode 回退当前结构）
        Integer formVersion = resolveInstanceFormVersion(inst);
        vo.setFormVersion(formVersion);
        fillSnapshotFieldNames(vo, inst.getFormId(), formVersion);
        vo.setFieldPerms(mergeFieldPermsWithFormmode(inst.getFormId(), permService.getFieldPerm(inst.getDefId(), nodeKey)));
        vo.setDetailPerms(permService.getDetailPerm(inst.getDefId(), nodeKey));
        vo.setDetailFilters(permService.getDetailFilter(inst.getDefId(), nodeKey, 1));
        vo.setReadonly(!canOperate(task));

        // 节点信息 → 运行时消费：操作菜单（可用操作）与签字意见必填
        // 渲染层读源=BPMN（开关 blade.workflow.render-node-from-bpmn.enabled，与定义期总开关解耦）时读 wf:node 扩展；
        // 草稿/未部署/缺扩展自动回退 wf_process_node（与 /definition/nodes、reject 同源）。
        WfProcessNode node = null;
        if (renderNodeFromBpmn) {
            node = bpmnReader.node(inst.getDefId(), nodeKey);
        }
        // T-14 退役：主开关开启时禁用 wf_process_node 回退读（BPMN 为唯一源；草稿/缺扩展按空返回）。
        if (node == null && !retirement.isEnabled()) {
            node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
                .eq(WfProcessNode::getDefId, inst.getDefId())
                .eq(WfProcessNode::getNodeKey, nodeKey)
                .last("LIMIT 1"));
        }
        // 自由流程：办理页渲染也应用影子节点装饰，使操作菜单/签字意见/打印设置
        // 读到本实例该步骤的配置（非自由实例为空上下文，原样返回、零额外生效）。
        node = freeNodeResolver.decorate(
            org.springblade.workflow.freeflow.WfFreeNodeContext.load(freeNodeMapper, inst.getId()), node, nodeKey);
        List<String> allowMenus = WfNodeSettingsUtil.operateMenus(node);
        vo.setAllowMenus(allowMenus);
        // 未配置操作菜单时 operateMenus() 返回默认四项（提交/保存/退回/转发），不再全部放行；
        // allowMenusUnset 仅为兼容旧响应保留，前端遇到 true 也按默认四项处理。
        vo.setAllowMenusUnset(allowMenus == null);
        // E9 第二套菜单（其他参与人）同口径下发，显式 unset 规避 nullToEmpty
        java.util.List<java.util.Map<String, Object>> participantMenus =
            WfNodeSettingsUtil.participantItems(node);
        vo.setParticipantMenus(participantMenus);
        vo.setParticipantMenusUnset(participantMenus == null);
        vo.setParticipantOperatorType(resolveParticipantOperatorType(instanceId));
        fillSignOpinion(vo, node);
        // 节点信息 → 运行时消费：数据保护字段（强制压低 visible/editable，管理员豁免）。
        // 配置存 ext_json.settings.dataProtect，不新增 wf: 扩展字段；仅前端隐藏不够，
        // 服务端守门见 WfTaskServiceImpl / WfFormRenderServiceImpl.validateFields。
        List<String> protectedFields = WfNodeSettingsUtil.dataProtectFields(node);
        if (!protectedFields.isEmpty() && !WfAuthUtil.isAdmin()) {
            List<FieldPermVO> perms = vo.getFieldPerms();
            if (perms != null) {
                for (FieldPermVO fp : perms) {
                    if (fp != null && protectedFields.contains(fp.getFieldName())) {
                        fp.setVisible(false);
                        fp.setEditable(false);
                    }
                }
            }
        }
        // 节点信息 → 运行时消费：打印内容设置（打印模板页签的「打印内容设置」）
        vo.setPrintSet(WfNodeSettingsUtil.printSet(node));
        // 节点信息 → 运行时消费：签字意见显示设置（节点意见页签的「意见显示设置」）
        vo.setOpinionDisplay(WfNodeSettingsUtil.opinionDisplay(node));
        // 节点信息 → 运行时消费：表单页边距 / 移动模板（settings.formContent.margin/mobile）
        applyFormContentExtras(vo, node);

        // 布局：跨服务读取（按节点取布局：优先节点级，回退表单级）
        // 布局类型：可办（可编辑）→ 编辑布局(0)；只读（不可办 / 已办查看）→ 优先显示布局(1)，取不到回退编辑布局(0)。
        // 说明：此前恒取 0，导致「显示布局」虽已配置却从不生效（P1-2 修复）。
        // 校验类读取（layoutFieldNames / collectLayoutRequired）仍固定用编辑布局 0，不受此处影响。
        try {
            boolean editable = !Boolean.TRUE.equals(vo.getReadonly());
            R<org.springblade.formmode.vo.FormLayoutVO> layoutResult =
                fetchLayout(inst.getFormId(), editable ? 0 : 1, nodeKey, formVersion);
            // 只读态未配「显示布局」时回退编辑布局，保证不空白（fail-safe）
            if (!editable && !hasLayout(layoutResult)) {
                layoutResult = fetchLayout(inst.getFormId(), 0, nodeKey, formVersion);
            }
            if (hasLayout(layoutResult)) {
                vo.setLayoutId(layoutResult.getData().getId());
                vo.setLayoutJson(layoutResult.getData().getLayoutJson());
                vo.setLayoutType(editable ? 0 : 1);
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 读取表单布局失败，渲染包将不含布局. formId={}", inst.getFormId(), e);
        }

        // 业务数据：取本实例最新快照
        WfFormSnapshot snap = snapshotMapper.selectOne(Wrappers.<WfFormSnapshot>lambdaQuery()
            .eq(WfFormSnapshot::getInstId, inst.getId())
            .orderByDesc(WfFormSnapshot::getCreateTime)
            .last("LIMIT 1"));
        if (snap != null && snap.getDataJson() != null) {
            try {
                vo.setDataJson(OBJECT_MAPPER.readValue(snap.getDataJson(),
                    new TypeReference<Map<String, Object>>() {
                    }));
            } catch (Exception e) {
                log.warn("[blade-workflow] 解析表单数据快照失败. instId={}", inst.getId(), e);
            }
        }
        return vo;
    }

    /** 把节点「签字意见设置」三组（输入/显示/反馈）填充进渲染包 */
    private void fillSignOpinion(FormRenderVO vo, WfProcessNode node) {
        vo.setOpinionRequired(WfNodeSettingsUtil.opinionRequired(node));
        vo.setOpinionMustInput(WfNodeSettingsUtil.signOpinionMustInput(node));
        vo.setOpinionMustInputOperations(WfNodeSettingsUtil.signOpinionMustInputOperations(node));
        vo.setOpinionHideInput(WfNodeSettingsUtil.signOpinionHideInput(node));
        vo.setOpinionHideArea(WfNodeSettingsUtil.signOpinionHideArea(node));
        vo.setOpinionViewMode(WfNodeSettingsUtil.signOpinionViewMode(node));
        vo.setOpinionViewNodeKeys(WfNodeSettingsUtil.signOpinionViewNodeKeys(node));
        vo.setOpinionNotSeeEachOther(WfNodeSettingsUtil.signOpinionNotSeeEachOther(node));
        vo.setOpinionFeedback(WfNodeSettingsUtil.signOpinionFeedback(node));
        vo.setOpinionNullNotFeedback(WfNodeSettingsUtil.signOpinionNullNotFeedback(node));
    }

    @Override
    public FormRenderVO preview(Long defId, Long formId, String nodeKey) {
        if (defId == null && formId == null) {
            throw new ServiceException("无法确定预览所用的流程定义或表单");
        }
        FormRenderVO vo = new FormRenderVO();
        WfProcessDefinition previewDef = defId != null ? defMapper.selectById(defId) : null;
        if (formId == null && previewDef != null) {
            formId = previewDef.getFormId();
        }
        Integer formVersion = previewDef == null ? null : previewDef.getFormVersion();
        vo.setDefId(defId);
        vo.setFormId(formId);
        vo.setFormVersion(formVersion);
        vo.setNodeKey(nodeKey);
        vo.setReadonly(true);
        fillSnapshotFieldNames(vo, formId, formVersion);

        // 节点信息（操作菜单 / 签字意见必填）：依赖定义 + 节点
        // 渲染层读源=BPMN（开关 blade.workflow.render-node-from-bpmn.enabled，与定义期总开关解耦）时读 wf:node 扩展，
        // 否则回退 wf_process_node（与 render 同源）。
        if (defId != null && nodeKey != null && !nodeKey.isEmpty()) {
            WfProcessNode node = null;
            if (renderNodeFromBpmn) {
                node = bpmnReader.node(defId, nodeKey);
            }
            // T-14 退役：主开关开启时禁用 wf_process_node 回退读（BPMN 为唯一源；草稿/缺扩展按空返回）。
            if (node == null && !retirement.isEnabled()) {
                node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
                    .eq(WfProcessNode::getDefId, defId)
                    .eq(WfProcessNode::getNodeKey, nodeKey)
                    .last("LIMIT 1"));
            }
            List<String> allowMenus = WfNodeSettingsUtil.operateMenus(node);
        vo.setAllowMenus(allowMenus);
        // 未配置操作菜单时 operateMenus() 返回默认四项（提交/保存/退回/转发），不再全部放行；
        // allowMenusUnset 仅为兼容旧响应保留，前端遇到 true 也按默认四项处理。
        vo.setAllowMenusUnset(allowMenus == null);
            java.util.List<java.util.Map<String, Object>> participantMenus =
                WfNodeSettingsUtil.participantItems(node);
            vo.setParticipantMenus(participantMenus);
            vo.setParticipantMenusUnset(participantMenus == null);
            // preview 无真实实例，不判定接收人身份
            vo.setParticipantOperatorType(null);
            fillSignOpinion(vo, node);
            vo.setPrintSet(WfNodeSettingsUtil.printSet(node));
            vo.setOpinionDisplay(WfNodeSettingsUtil.opinionDisplay(node));
            applyFormContentExtras(vo, node);
            vo.setFieldPerms(mergeFieldPermsWithFormmode(formId, permService.getFieldPerm(defId, nodeKey)));
            vo.setDetailPerms(permService.getDetailPerm(defId, nodeKey));
            vo.setDetailFilters(permService.getDetailFilter(defId, nodeKey, 1));
        }

        // 布局：跨服务读取（与 render 同口径，按节点取布局：优先节点级，回退表单级）
        // 预览恒为只读（vo.setReadonly(true)），故优先取「显示布局(1)」，取不到回退「编辑布局(0)」。
        if (formId != null && nodeKey != null && !nodeKey.isEmpty()) {
            try {
                R<org.springblade.formmode.vo.FormLayoutVO> layoutResult =
                    fetchLayout(formId, 1, nodeKey, formVersion);
                // 未配显示布局时回退编辑布局，保证预览不空白（fail-safe）
                if (!hasLayout(layoutResult)) {
                    layoutResult = fetchLayout(formId, 0, nodeKey, formVersion);
                }
                if (hasLayout(layoutResult)) {
                    vo.setLayoutId(layoutResult.getData().getId());
                    vo.setLayoutJson(layoutResult.getData().getLayoutJson());
                    vo.setLayoutType(1);
                }
            } catch (Exception e) {
                log.warn("[blade-workflow] 预览读取表单布局失败. formId={}, nodeKey={}", formId, nodeKey, e);
            }
        }
        return vo;
    }

    /** 从提交载荷里拆出明细行：detailRows = { "1": [{字段名:值}, ...] }，其余字段留给主表。 */
    @SuppressWarnings("unchecked")
    private Map<String, List<Map<String, Object>>> detailRowsOf(Map<String, Object> values) {
        Object raw = values == null ? null : values.get("detailRows");
        if (!(raw instanceof Map)) {
            return null;
        }
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        ((Map<?, ?>) raw).forEach((k, v) -> {
            if (k == null || !String.valueOf(k).matches("\\d+") || !(v instanceof List)) {
                return;
            }
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Object item : (List<?>) v) {
                if (item instanceof Map) {
                    rows.add((Map<String, Object>) item);
                }
            }
            out.put(String.valueOf(k), rows);
        });
        return out.isEmpty() ? null : out;
    }

    @Override
    public String save(FormSaveDTO dto) {
        if (dto == null) {
            throw new ServiceException("保存参数不能为空");
        }
        Long formId = dto.getFormId();
        if (formId == null && dto.getDefId() != null) {
            WfProcessDefinition def = defMapper.selectById(dto.getDefId());
            formId = def == null ? null : def.getFormId();
        }
        if (formId == null) {
            throw new ServiceException("无法确定保存所用的表单（formId 与 defId 都拿不到表单）");
        }
        // 办理态：记录级鉴权（与 render / validate 同口径），防止保存别人的单据
        if (dto.getInstanceId() != null && !instanceService.canView(dto.getInstanceId())) {
            throw new WfAccessDeniedException("无权保存该流程表单：只有流程发起人、参与人（办理人/抄送人）或流程管理员可以操作");
        }
        // 测试态实例：生产入口不允许保存（同 C8；测试面板由管理员操作，故管理员放行）。
        // 保存不参与「真人模式」（测试域只做提交），故固定按生产入口口径（testMode=false）
        if (dto.getInstanceId() != null) {
            assertNotTestForProdEntry(instanceMapper.selectById(dto.getInstanceId()), false);
        }

        // ① 过期页面守卫（与「页面新鲜度复检」同一套规则，单一权威实现见 IWfInstanceService#fresh）：
        //    流程被退回、被他人流转、已归档/撤回后，浏览器里未刷新的页面仍显示原节点，
        //    若继续保存会把过期数据写回业务行，并污染「原节点」的表单快照。
        //    故先复检：stale=true 直接拒绝，并把过期原因（已成人话）透出给前端展示。
        if (dto.getInstanceId() != null) {
            InstanceFreshVO fresh = instanceService.fresh(dto.getInstanceId(), dto.getNodeKey(), null);
            if (Boolean.TRUE.equals(fresh.getStale())) {
                log.warn("[blade-workflow] 拒绝保存：页面已过期. instId={}, uiNodeKey={}, curNodeKey={}, reason={}",
                    dto.getInstanceId(), dto.getNodeKey(), fresh.getCurrentNodeKey(), fresh.getStaleReason());
                throw new ServiceException("本页已过期：" + fresh.getStaleReason());
            }
        }

        // ① 测试态判定：测试实例「不写业务表行」（见方案 V13 / C17）。
        //    测试产生的业务行不会被 cleanupTestData 删除，会永久留在 formtable_main_N 成为
        //    「无主脏行」（有行、无 request_id）。改为只更新快照 —— 快照在 wf_form_snapshot 内，
        //    清理测试数据时一并删除，零残留。
        WfInstance saveInst = dto.getInstanceId() != null
            ? instanceMapper.selectById(dto.getInstanceId()) : null;
        boolean testInst = saveInst != null && saveInst.getIsTest() != null && saveInst.getIsTest() == 1;

        // 表单结构版本：优先沿用实例版本（在途单据不受表单后续改版影响）；
        // 无实例时取流程定义发布时绑定的版本；都没有则由 formmode 回退 current_version
        Integer formVersion = null;
        if (saveInst != null && saveInst.getFormVersion() != null) {
            formVersion = saveInst.getFormVersion();
        } else if (dto.getDefId() != null) {
            WfProcessDefinition def = defMapper.selectById(dto.getDefId());
            formVersion = def == null ? null : def.getFormVersion();
        }

        // ★ 服务端按布局公式重算（按「公式结果入库」）：
        //   公式配置挂在布局 cellData[r][c].f + formulaCfg.destField 上，
        //   保存前按当前节点布局重算一次，把结果写进目标字段（既有规范 destfield 语义）。
        //   这样「业务表 / 快照 / 引擎变量」三处用同一份值，前端算错或被篡改都不会写入脏数据。
        Map<String, Object> fieldValues = dto.getFieldValues() == null
            ? new LinkedHashMap<>() : new LinkedHashMap<>(dto.getFieldValues());
        applyLayoutFormulas(formId, resolveNodeKey(dto), fieldValues, formVersion);

        // ① 写业务数据行（跨服务 formmode：dataId 为空=新建，非空=更新同一行）
        Long dataId;
        if (testInst) {
            // 测试态：沿用实例上的 dataId（占位或已建），业务表不落任何行
            dataId = dto.getDataId() != null ? dto.getDataId() : saveInst.getDataId();
        } else {
            FormDataSaveDTO saveDto = new FormDataSaveDTO();
            saveDto.setFormId(formId);
            saveDto.setDataId(dto.getDataId());
            saveDto.setFieldValues(fieldValues);
            saveDto.setDetailRows(detailRowsOf(fieldValues));
            saveDto.setFormVersion(formVersion);
            // 工作流审批保存：业务行由发起人创建，审批人并非创建人。
            // 必须标记工作流上下文，跳过 formmode 的行级创建人归属校验，
            // 否则非发起人审批时 form/save 报「无权编辑他人创建的数据」→ 流转卡死。
            saveDto.setWorkflowContext(true);
            R<Long> r = formmodeClient.saveBusinessData(saveDto);
            if (r == null || !r.isSuccess() || r.getData() == null) {
                throw new ServiceException("保存业务数据失败：" + (r == null ? "无响应" : r.getMsg()));
            }
            dataId = r.getData();
        }

        // ② 办理态：同步当前节点快照（不改任务状态、不推进引擎）
        if (dto.getInstanceId() != null) {
            String nodeKey = resolveNodeKey(dto);
            upsertSnapshot(dto.getInstanceId(), nodeKey, fieldValues);
        }
        log.info("[blade-workflow] 表单已保存（未流转）. instId={}, formId={}, dataId={}",
            dto.getInstanceId(), formId, dataId);
        return String.valueOf(dataId);
    }

    /**
     * 保存/重算用的节点 Key：优先取请求里的 nodeKey，缺省回退到实例当前节点。
     */
    private String resolveNodeKey(FormSaveDTO dto) {
        if (dto.getNodeKey() != null && !dto.getNodeKey().isEmpty()) {
            return dto.getNodeKey();
        }
        return dto.getInstanceId() != null ? currentNodeKey(dto.getInstanceId()) : "";
    }

    /**
     * 按当前节点布局重算公式，把结果写进目标字段（服务端权威口径）。
     *
     * <p>布局读取失败 / 无公式 / 公式出错时均<b>降级跳过</b>：保留前端提交的值，
     * 不阻断整表保存（与 既有规范「公式算错只影响该公式」的行为一致）。</p>
     */
    private void applyLayoutFormulas(Long formId, String nodeKey, Map<String, Object> fieldValues,
                                     Integer formVersion) {
        try {
            R<org.springblade.formmode.vo.FormLayoutVO> layoutResult =
                fetchLayout(formId, 0, nodeKey, formVersion);
            if (!hasLayout(layoutResult)) {
                return;
            }
            String layoutJson = layoutResult.getData().getLayoutJson();
            if (layoutJson == null || layoutJson.isEmpty()) {
                return;
            }
            Map<String, Object> computed = LayoutFormulaResolver.resolve(layoutJson, fieldValues);
            if (!computed.isEmpty()) {
                fieldValues.putAll(computed);
                log.info("[blade-workflow] 布局公式已重算. formId={}, nodeKey={}, fields={}",
                    formId, nodeKey, computed.keySet());
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 布局公式重算失败，已降级为直接保存. formId={}, nodeKey={}", formId, nodeKey, e);
        }
    }

    /**
     * 测试态实例：生产入口不允许渲染 / 保存（方案 §6.4 **C8** / V3、S2）。
     *
     * <p>放行条件（满足其一）：① 调用方来自测试入口（{@code testMode=true}，即测试面板 / 真人模式
     * —— 这条正是 C12「用相应用户审批」的通道）② 流程管理员（测试面板历史兼容）。
     * 其余情况（尤其是<b>生产办理页拼 URL</b>）一律拒绝。</p>
     *
     * <p>⚠️ {@code testMode} 由调用方显式声明，可被伪造 —— 但这不构成安全缺口：
     * 能走到这里的前提是已通过 {@code canView}（本人是发起人/参与人/管理员），
     * 伪造只是「让自己看到自己参与的测试单」；真正要防的是「测试单出现在生产办理链路」，
     * 而生产页面（{@code ApprovalPage}）不会传该标记。</p>
     */
    private void assertNotTestForProdEntry(WfInstance inst, boolean testMode) {
        if (inst == null || inst.getIsTest() == null || inst.getIsTest() != 1) {
            return;
        }
        if (!testMode && !WfAuthUtil.isAdmin()) {
            throw new WfAccessDeniedException("该流程为测试数据，无权办理");
        }
    }

    /** 实例的当前节点Key（保存时未显式指定节点时用它定位快照） */
    private String currentNodeKey(Long instId) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null || inst.getCurrentNodeKey() == null) {
            return "";
        }
        return inst.getCurrentNodeKey();
    }

    /** 快照 upsert：与 {@code snapshot(instId,nodeKey)} 的取数口径一致（同节点取最新一条） */
    private void upsertSnapshot(Long instId, String nodeKey, Map<String, Object> values) {
        if (nodeKey == null || nodeKey.isEmpty()) {
            return;
        }
        String json = JsonUtil.toJson(values == null ? Map.of() : values);
        WfFormSnapshot latest = snapshotMapper.selectOne(Wrappers.<WfFormSnapshot>lambdaQuery()
            .eq(WfFormSnapshot::getInstId, instId)
            .eq(WfFormSnapshot::getNodeKey, nodeKey)
            .orderByDesc(WfFormSnapshot::getCreateTime)
            .last("LIMIT 1"));
        if (latest != null) {
            WfFormSnapshot patch = new WfFormSnapshot();
            patch.setId(latest.getId());
            patch.setDataJson(json);
            snapshotMapper.updateById(patch);
            return;
        }
        WfFormSnapshot snap = new WfFormSnapshot();
        snap.setInstId(instId);
        snap.setNodeKey(nodeKey);
        snap.setDataJson(json);
        snapshotMapper.insert(snap);
    }

    @Override
    public boolean validate(ValidateDTO dto) {
        List<FieldErrorVO> errors = validateFields(dto);
        if (!errors.isEmpty()) {
            // 兼容既有前端：仍按「拼串」抛出（前端据此提示）；
            // 结构化明细（可按字段标红）见 validateFields 的返回值。
            StringBuilder sb = new StringBuilder("以下字段为必填： ");
            for (int i = 0; i < errors.size(); i++) {
                if (i > 0) {
                    sb.append("、");
                }
                sb.append(errors.get(i).getFieldName());
            }
            throw new ServiceException(sb.toString());
        }
        return true;
    }

    /**
     * 必填校验（<b>结构化、不抛异常</b>）：汇总三个来源的缺失项。
     *
     * <p>来源：</p>
     * <ol>
     *   <li>节点字段权限矩阵 {@code required}（含「幽灵字段」过滤）</li>
     *   <li>明细表「必须至少一条」</li>
     *   <li><b>布局级必填</b>（{@code fieldMeta.fieldAttr==3} 或 {@code required==true}）
     *       —— 此前 {@link #collectLayoutRequired} 是<b>死代码、从未接线</b>，
     *       导致「布局标了必填但节点矩阵没配」的字段服务端放行（前端虽拦，存在绕过风险），
     *       P1-3 修复</li>
     * </ol>
     *
     * @return 缺失项结构化列表（含 {@code source}，便于前端按字段标红）；无缺失返回空列表
     */
    public List<FieldErrorVO> validateFields(ValidateDTO dto) {
        List<FieldErrorVO> errors = new ArrayList<>();
        if (dto == null || dto.getFormData() == null) {
            throw new ServiceException("待校验表单数据不能为空");
        }
        Long defId = dto.getDefId();
        String nodeKey = dto.getNodeKey();
        Long formId = null;
        Integer formVersion = null;

        // 实例态：加载实例（鉴权 + 实例绑定的表单版本），并补全缺失的定义/节点/表单
        if (dto.getInstanceId() != null) {
            WfInstance inst = instanceMapper.selectById(dto.getInstanceId());
            if (inst == null) {
                throw new ServiceException("流程实例不存在");
            }
            // 记录级鉴权：按实例推断节点、必填矩阵时也要求能看到该实例
            if (!instanceService.canView(dto.getInstanceId())) {
                log.warn("[blade-workflow] 越权拦截：表单校验非参与人. instId={}, current={}",
                    dto.getInstanceId(), WfAuthUtil.userId());
                throw new WfAccessDeniedException("无权校验该流程表单：只有流程发起人、参与人（办理人/抄送人）或流程管理员可以操作");
            }
            if (defId == null) {
                defId = inst.getDefId();
            }
            if (nodeKey == null || nodeKey.isEmpty()) {
                nodeKey = inst.getCurrentNodeKey();
            }
            if (formId == null) {
                formId = inst.getFormId();
            }
            formVersion = inst.getFormVersion();
        }
        // 无实例/实例未带版本时，按流程定义发布时绑定的版本校验（新发起按定义版本）
        if (formVersion == null && defId != null) {
            WfProcessDefinition def = defMapper.selectById(defId);
            formVersion = def == null ? null : def.getFormVersion();
        }
        if (defId == null || nodeKey == null || nodeKey.isEmpty()) {
            throw new ServiceException("无法确定校验所用的流程定义与节点");
        }

        // 0. 节点级数据保护守门：受保护字段不得随表单提交（管理员豁免）。
        // 渲染层已强制隐藏/只读，这里堵住直接调 API 绕过前端的口子。
        if (!WfAuthUtil.isAdmin() && dto.getFormData() != null) {
            WfProcessNode protectNode = bpmnReader.node(defId, nodeKey);
            java.util.List<String> protectedFieldNames = WfNodeSettingsUtil.dataProtectFields(protectNode);
            for (String pf : protectedFieldNames) {
                if (dto.getFormData().containsKey(pf)) {
                    throw new ServiceException("字段「" + pf + "」在当前节点受数据保护，不允许提交");
                }
            }
        }

        // 1. 节点必填字段校验
        // 测试域（dto.draftRead=true）按草稿 BPMN 判定：设计器改动落在草稿上，
        // 按 proc_def_id 部署读会「改了必填仍报必填」，逼用户每次先发布。
        List<FieldPermVO> perms = Boolean.TRUE.equals(dto.getDraftRead())
            ? permService.getFieldPermFromDraft(defId, nodeKey)
            : permService.getFieldPerm(defId, nodeKey);
        // 幽灵必填过滤：表单改版（删除/改名/未铺某字段）后，流程定义的字段权限矩阵可能残留旧字段。
        // 这类字段用户在表单里永远填不了，按缺失拦截会造成死锁（测试页与正式提交都过不去）。
        // → 必填校验只对「布局中真实存在的字段」生效；权限矩阵里的幽灵字段跳过并记 warn。
        // 布局读取失败/为空时不过滤（保持原行为，fail-safe）。
        Set<String> layoutFields = layoutFieldNames(resolveFormIdQuiet(defId), nodeKey, formVersion);
        for (FieldPermVO perm : perms) {
            // 必填判定：优先用三维度的 required（权威值）；仅当它缺省时才回退到 perm 兼容列
            boolean required = perm.getRequired() != null
                ? perm.getRequired()
                : (perm.getPerm() != null && perm.getPerm() == PERM_REQUIRED);
            if (required) {
                String fieldName = perm.getFieldName();
                if (!layoutFields.isEmpty() && !layoutFields.contains(fieldName)) {
                    log.warn("[blade-workflow] 字段权限要求必填，但表单布局无此字段，跳过校验. defId={}, nodeKey={}, field={}",
                        defId, nodeKey, fieldName);
                    continue;
                }
                if (isEmpty(dto.getFormData().get(fieldName))) {
                    errors.add(FieldErrorVO.of(fieldName, "该字段为必填", "node"));
                }
            }
        }

        // 2. 明细表「必须新增」校验
        List<DetailPermVO> details = permService.getDetailPerm(defId, nodeKey);
        for (DetailPermVO d : details) {
            if (d.getRequired() != null && d.getRequired() == 1) {
                String prefix = "dt" + d.getDtIndex();
                boolean hasRow = dto.getFormData().keySet().stream()
                    .anyMatch(k -> k != null && k.startsWith(prefix));
                if (!hasRow) {
                    errors.add(FieldErrorVO.of("明细表" + d.getDtIndex() + "（必须至少一条）",
                        "该明细表必须至少有一条数据", "detail"));
                }
            }
        }

        // 3. 布局级必填（P1-3 接线）：此前 collectLayoutRequired 无调用点，布局必填形同虚设
        List<String> layoutMissing = new ArrayList<>();
        collectLayoutRequired(resolveFormIdQuiet(defId), nodeKey, dto.getFormData(), layoutMissing, formVersion);
        for (String f : layoutMissing) {
            // 与节点必填去重：已报过的不再重复（保留 node 来源，信息更完整）
            boolean dup = false;
            for (FieldErrorVO e : errors) {
                if (f.equals(e.getFieldName())) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                errors.add(FieldErrorVO.of(f, "该字段为必填（布局配置）", "layout"));
            }
        }
        return errors;
    }

    /** 解析定义关联的表单ID（读不到返回 null，不抛异常） */
    private Long resolveFormIdQuiet(Long defId) {
        if (defId == null) {
            return null;
        }
        WfProcessDefinition def = defMapper.selectById(defId);
        return def == null ? null : def.getFormId();
    }

    /**
     * 节点布局中真实存在的字段名集合（主表字段 + {@code dt{i}__} 前缀的明细字段）。
     *
     * <p>供必填校验做「幽灵字段」过滤：权限矩阵里残留、布局中已不存在的字段不可能被填写。
     * 布局读取失败/为空时返回空集合，调用方据此跳过过滤（保持原行为，fail-safe）。</p>
     */
    private Set<String> layoutFieldNames(Long formId, String nodeKey, Integer formVersion) {
        Set<String> names = new HashSet<>();
        if (formId == null || nodeKey == null || nodeKey.isEmpty()) {
            return names;
        }
        try {
            R<org.springblade.formmode.vo.FormLayoutVO> layoutResult =
                fetchLayout(formId, 0, nodeKey, formVersion);
            if (!hasLayout(layoutResult)) {
                return names;
            }
            String layoutJson = layoutResult.getData().getLayoutJson();
            if (layoutJson == null || layoutJson.isEmpty()) {
                return names;
            }
            JsonNode root = OBJECT_MAPPER.readTree(layoutJson);
            collectLayoutFieldNames(root.get("sheets"), "", names);
            JsonNode dts = root.get("detailTables");
            if (dts != null && dts.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> it = dts.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> en = it.next();
                    collectLayoutFieldNames(en.getValue().get("sheets"), "dt" + en.getKey() + "__", names);
                }
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 读取表单布局字段失败，必填校验按权限矩阵全量执行. formId={}, nodeKey={}", formId, nodeKey, e);
            names.clear();
        }
        return names;
    }

    /** 遍历布局 sheets.cellData，收集 fieldMeta.fieldName（带明细表前缀） */
    private void collectLayoutFieldNames(JsonNode sheetsNode, String prefix, Set<String> out) {
        if (sheetsNode == null || !sheetsNode.isObject()) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> it = sheetsNode.fields();
        while (it.hasNext()) {
            JsonNode cellData = it.next().getValue().get("cellData");
            if (cellData == null || !cellData.isObject()) {
                continue;
            }
            Iterator<Map.Entry<String, JsonNode>> rows = cellData.fields();
            while (rows.hasNext()) {
                JsonNode row = rows.next().getValue();
                if (row == null || !row.isObject()) {
                    continue;
                }
                Iterator<Map.Entry<String, JsonNode>> cells = row.fields();
                while (cells.hasNext()) {
                    JsonNode meta = cells.next().getValue().get("fieldMeta");
                    if (meta != null && meta.isObject()) {
                        // 标签/说明单元格不是可填写字段，不应进入「真实字段」集合，
                        // 否则权限矩阵里误配的 label 必填会通过幽灵过滤、进而死锁提交。
                        JsonNode ft = meta.get("fieldType");
                        JsonNode ct = meta.get("cellType");
                        if (ft != null && ("label".equals(ft.asText()) || "desc".equals(ft.asText()))) {
                            continue;
                        }
                        if (ct != null && "label".equals(ct.asText())) {
                            continue;
                        }
                        JsonNode fn = meta.get("fieldName");
                        if (fn != null && fn.isTextual() && !fn.asText().isEmpty()) {
                            out.add(prefix + fn.asText());
                        }
                    }
                }
            }
        }
    }

    /**
     * 是否可操作（有待办任务且办理人为当前用户）
     */
    /**
     * 是否可操作（该节点存在当前用户可办的待办）。
     *
     * <p><b>口径必须与写操作守卫 {@link WfAuthUtil#canOperateTask} 一致。</b>本方法原先只判
     * 「待办办理人 == 当前登录人」，比写守卫多了一道限制：写守卫刻意允许管理员代办
     * （见 {@code canOperateTask} 注释「管理员放行是刻意的」），而这里判 false → 渲染包
     * {@code readonly=true} → 前端 {@code formEditable=false} → 非开始节点的
     * 提交/退回/转发<b>整体隐藏</b>。结果是「后端允许办、前端点不了」。
     * dev 实测：测试页手动提交开始节点后，节点 1 的待办属于 test1/testFind，
     * 用 admin（流程管理员）登录时「提交」消失、只剩「保存」。</p>
     *
     * <p>这里直接复用守卫判定（本人 / 代理链上的原处理人 / 管理员）。真正的写操作仍由
     * {@code WfTaskServiceImpl} 内的 {@code requireOperateTask} 兜底，因此并未放松任何鉴权，
     * 只是让「按钮可见性」与「是否允许写」用同一把尺子。</p>
     */
    private static boolean canOperate(WfTask task) {
        if (task == null) {
            return false;
        }
        if (!Integer.valueOf(WfTask.STATUS_TODO).equals(task.getStatus())) {
            return false;
        }
        return WfAuthUtil.canOperateTask(task);
    }

    private static boolean isEmpty(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String s) {
            return s.trim().isEmpty();
        }
        return false;
    }

    /**
     * 布局级必填校验：读取当前节点布局，解析每个 sheet 的 cellData，
     * 凡 fieldMeta.fieldAttr==3（必填）或 fieldMeta.required==true 的字段，
     * 校验 formData 是否已有值。
     */
    private void collectLayoutRequired(Long formId, String nodeKey, Map<String, Object> formData,
                                       List<String> missing, Integer formVersion) {
        try {
            R<org.springblade.formmode.vo.FormLayoutVO> layoutResult =
                fetchLayout(formId, 0, nodeKey, formVersion);
            if (!hasLayout(layoutResult)) {
                return;
            }
            String layoutJson = layoutResult.getData().getLayoutJson();
            if (layoutJson == null || layoutJson.isEmpty()) {
                return;
            }
            JsonNode root = OBJECT_MAPPER.readTree(layoutJson);
            List<JsonNode> sheets = new ArrayList<>();
            JsonNode sheetsNode = root.get("sheets");
            if (sheetsNode != null && sheetsNode.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> it = sheetsNode.fields();
                while (it.hasNext()) {
                    sheets.add(it.next().getValue());
                }
            } else if (sheetsNode != null && sheetsNode.isArray()) {
                sheetsNode.forEach(sheets::add);
            } else if (root.get("cellData") != null) {
                sheets.add(root);
            }
            Set<String> checked = new HashSet<>();
            for (JsonNode sheet : sheets) {
                String sheetId = sheetIdOf(sheet, root);
                JsonNode cellData = sheet.get("cellData");
                if (cellData == null || !cellData.isObject()) {
                    continue;
                }
                Iterator<Map.Entry<String, JsonNode>> rowIt = cellData.fields();
                while (rowIt.hasNext()) {
                    Map.Entry<String, JsonNode> rowEntry = rowIt.next();
                    JsonNode rowObj = rowEntry.getValue();
                    if (!rowObj.isObject()) {
                        continue;
                    }
                    Iterator<Map.Entry<String, JsonNode>> colIt = rowObj.fields();
                    while (colIt.hasNext()) {
                        Map.Entry<String, JsonNode> colEntry = colIt.next();
                        JsonNode cell = colEntry.getValue();
                        if (!cell.isObject()) {
                            continue;
                        }
                        JsonNode fieldMeta = cell.get("fieldMeta");
                        if (fieldMeta == null || !fieldMeta.isObject()) {
                            continue;
                        }
                        JsonNode cellType = fieldMeta.get("cellType");
                        if (cellType != null && "detailTableMarker".equals(cellType.asText())) {
                            continue;
                        }
                        // 标签/说明类单元格不是可填写字段：即使被误标 required（fieldAttr=3），
                        // 用户在表单里也无法为其赋值，按必填校验会造成提交死锁。跳过。
                        JsonNode fieldType = fieldMeta.get("fieldType");
                        if (fieldType != null && ("label".equals(fieldType.asText())
                            || "desc".equals(fieldType.asText()))) {
                            continue;
                        }
                        if (cellType != null && "label".equals(cellType.asText())) {
                            continue;
                        }
                        boolean required = false;
                        JsonNode fieldAttr = fieldMeta.get("fieldAttr");
                        if (fieldAttr != null && fieldAttr.asInt(0) == 3) {
                            required = true;
                        }
                        JsonNode requiredNode = fieldMeta.get("required");
                        if (requiredNode != null && requiredNode.asBoolean(false)) {
                            required = true;
                        }
                        if (!required) {
                            continue;
                        }
                        JsonNode fieldNameNode = fieldMeta.get("fieldName");
                        String fieldName = fieldNameNode != null ? fieldNameNode.asText() : null;
                        if (fieldName == null || fieldName.isEmpty()) {
                            continue;
                        }
                        if (checked.contains(fieldName)) {
                            continue;
                        }
                        checked.add(fieldName);
                        boolean filled = false;
                        String cellKeyStr = sheetId + "__" + rowEntry.getKey() + "__" + colEntry.getKey();
                        if (!isEmpty(formData.get(cellKeyStr))) {
                            filled = true;
                        }
                        if (!filled && !isEmpty(formData.get(fieldName))) {
                            filled = true;
                        }
                        if (!filled) {
                            missing.add(fieldName);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 布局必填校验解析失败，已降级跳过. formId={}, nodeKey={}", formId, nodeKey, e);
        }
    }

    /**
     * 下发节点表单页边距与移动模板配置（settings.formContent.margin/mobile）。
     * 仅当确实配置时才下发，避免给所有节点附加空对象。
     */
    private void applyFormContentExtras(FormRenderVO vo, WfProcessNode node) {
        java.util.Map<String, Object> margin = WfNodeSettingsUtil.fcSetting(node, "margin");
        if (margin != null && !margin.isEmpty() && Boolean.TRUE.equals(margin.get("custom"))) {
            vo.setFormMargin(margin);
        }
        java.util.Map<String, Object> mobile = WfNodeSettingsUtil.fcSetting(node, "mobile");
        if (mobile != null && !mobile.isEmpty() && mobile.get("templateName") != null) {
            vo.setMobileTemplate(mobile);
        }
    }

    private static String sheetIdOf(JsonNode sheet, JsonNode root) {
        JsonNode id = sheet.get("id");
        if (id != null && !id.asText().isEmpty()) {
            return id.asText();
        }
        JsonNode sheetName = root.get("sheetName");
        if (sheetName != null && !sheetName.asText().isEmpty()) {
            return sheetName.asText();
        }
        return "sheet1";
    }

    /**
     * E9 第二套菜单：按当前登录用户在实例里的扩展待办判定「操作主体」。
     * WfExtTask.type 3=抄送→operatorType=1；4=传阅→operatorType=6；其余（协办/加签等）返回 null。
     */
    private Integer resolveParticipantOperatorType(Long instanceId) {
        Long me = WfAuthUtil.userId();
        if (me == null || me <= 0 || instanceId == null) {
            return null;
        }
        try {
            java.util.List<org.springblade.workflow.entity.WfExtTask> rows = extTaskMapper.selectList(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<org.springblade.workflow.entity.WfExtTask>lambdaQuery()
                    .eq(org.springblade.workflow.entity.WfExtTask::getInstId, instanceId)
                    .eq(org.springblade.workflow.entity.WfExtTask::getAssignee, me)
                    .in(org.springblade.workflow.entity.WfExtTask::getType,
                        org.springblade.workflow.entity.WfExtTask.TYPE_CIRCULATE,
                        org.springblade.workflow.entity.WfExtTask.TYPE_READ)
                    // 已收回的抄送（type=3 且 status=2）不再视为接收人身份
                    .ne(org.springblade.workflow.entity.WfExtTask::getStatus,
                        org.springblade.workflow.entity.WfExtTask.STATUS_REJECT));
            for (org.springblade.workflow.entity.WfExtTask t : rows) {
                if (t.getType() != null && t.getType() == org.springblade.workflow.entity.WfExtTask.TYPE_CIRCULATE) {
                    return org.springblade.workflow.utils.WfNodeSettingsUtil.OT_CC;
                }
                if (t.getType() != null && t.getType() == org.springblade.workflow.entity.WfExtTask.TYPE_READ) {
                    return org.springblade.workflow.utils.WfNodeSettingsUtil.OT_CIRCULATE;
                }
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 接收人身份判定失败（按非接收人处理）. instId={}, err={}", instanceId, e.getMessage());
        }
        return null;
    }

    /** 空对象经全局 null-to-empty 序列化为 {}，布局是否存在必须按主键判定 */
    private static boolean hasLayout(R<org.springblade.formmode.vo.FormLayoutVO> r) {
        return r != null && r.isSuccess() && r.getData() != null && r.getData().getId() != null;
    }

    /**
     * 解析实例绑定的表单结构版本。
     *
     * <p>ACT 读源下 {@code ACT_HI_PROCINST} 没有 form_version 列，{@link ActInstanceConverter#fromAct}
     * 投影出的实例不带版本；此时回查业务表 {@code wf_instance.form_version}（发起时已写入），
     * 避免渲染包丢版本导致旧单按当前结构渲染。</p>
     */
    private Integer resolveInstanceFormVersion(WfInstance inst) {
        if (inst == null) {
            return null;
        }
        Integer version = inst.getFormVersion();
        if (version != null && version > 0) {
            return version;
        }
        if (inst.getId() != null) {
            try {
                Integer raw = instanceMapper.selectFormVersionRaw(inst.getId());
                if (raw != null && raw > 0) {
                    return raw;
                }
            } catch (Exception e) {
                log.warn("[blade-workflow] 回查实例表单版本失败. instId={}, err={}", inst.getId(), e.getMessage());
            }
        }
        return version;
    }

    /**
     * 按表单结构版本读取布局：指定版本走快照布局（快照缺失由 formmode 回退当前布局），
     * 未指定版本时保持原行为读取当前布局。
     */
    private R<org.springblade.formmode.vo.FormLayoutVO> fetchLayout(Long formId, Integer layoutType,
                                                                     String nodeKey, Integer formVersion) {
        if (formVersion != null && formVersion > 0) {
            return formmodeClient.getFormLayoutByVersion(formId, layoutType, nodeKey, formVersion);
        }
        return formmodeClient.getFormLayout(formId, layoutType, nodeKey);
    }

    /** 回显字段裁剪元信息：仅当指定版本的快照存在时填充字段名集合 */
    private void fillSnapshotFieldNames(FormRenderVO vo, Long formId, Integer formVersion) {
        if (vo == null || formId == null || formVersion == null || formVersion <= 0) {
            return;
        }
        try {
            R<org.springblade.formmode.vo.FormSnapshotInfoVO> info =
                formmodeClient.getSnapshotInfo(formId, formVersion);
            if (info != null && info.isSuccess() && info.getData() != null
                && Boolean.TRUE.equals(info.getData().getSnapshotFound())) {
                vo.setFieldNames(info.getData().getFieldNames());
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 读取表单结构版本快照字段失败，回显不做字段裁剪. formId={}, versionNo={}",
                formId, formVersion, e);
        }
    }
}

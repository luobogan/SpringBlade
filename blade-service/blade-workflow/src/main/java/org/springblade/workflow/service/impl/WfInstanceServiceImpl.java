package org.springblade.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.Date;
import java.util.Set;
import java.util.HashSet;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.springblade.workflow.service.helper.WfSeqIdGenerator;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tenant.TenantUtil;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.core.tool.utils.Func;
import org.springblade.formmode.dto.FormDataSaveDTO;
import org.springblade.formmode.feign.IFormmodeClient;
import org.springblade.formmode.dto.FieldDefinitionDTO;
import org.springblade.formmode.vo.FormDataVO;
import org.springblade.workflow.odoc.mapper.WfOdocDocMapper;
import org.springblade.workflow.odoc.entity.WfOdocDoc;
import org.springblade.workflow.vo.WfInstanceResourceVO;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.LinkedHashSet;
import org.springblade.workflow.executor.NodeActionExecutor;
import org.springblade.workflow.dto.FormSaveDTO;
import org.springblade.workflow.dto.OpinionPayloadDTO;
import org.springblade.workflow.dto.OpinionQueryDTO;
import org.springblade.workflow.dto.StartProcessDTO;
import org.springblade.workflow.dto.ValidateDTO;
import org.springblade.workflow.enums.AdvanceSrc;
import org.springblade.workflow.entity.WfApprovalLog;
import org.springblade.workflow.entity.WfDefinitionGray;
import org.springblade.workflow.entity.WfFormSnapshot;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfNodeLink;
import org.springblade.workflow.entity.WfNodeOperator;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.HistoryService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.entity.ActHiProcinst;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.mapper.ActHiProcinstMapper;
import org.springblade.workflow.mapper.WfApprovalLogMapper;
import org.springblade.workflow.mapper.WfDefinitionGrayMapper;
import org.springblade.workflow.mapper.WfFormSnapshotMapper;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfNodeLinkMapper;
import org.springblade.workflow.mapper.WfNodeOperatorMapper;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.mapper.WfProcessNodeMapper;
import org.springblade.workflow.mapper.WfTaskMapper;
import org.springblade.workflow.mapper.WfExtTaskMapper;
import org.springblade.workflow.entity.WfExtTask;
import org.springblade.workflow.resolver.WfOperatorResolver;
import org.springblade.workflow.resolver.WfBpmnExtensionReader;
import org.springblade.workflow.reject.WfRejectManager;
import org.springblade.workflow.util.BpmnExtensionUtil;
import org.springblade.system.user.entity.UserInfo;
import org.springblade.system.user.feign.IUserClient;
import org.springblade.workflow.vo.RejectCandidateVO;
import org.springblade.workflow.vo.RejectCandidatesVO;
import org.springblade.workflow.exception.WfAccessDeniedException;
import org.springblade.workflow.service.IProcessService;
import org.springblade.workflow.service.IWfFormRenderService;
import org.springblade.workflow.service.IWfSubflowService;
import org.springblade.workflow.service.IWfTimeoutService;
import org.springblade.workflow.service.helper.WfWriteHelper;
import org.springblade.workflow.service.helper.WfInstanceActWriter;
import org.springblade.workflow.service.helper.WfTaskActWriter;
import org.springblade.workflow.service.helper.WfApprovalLogActReader;
import org.springblade.workflow.service.helper.ActInstanceConverter;
import org.springblade.workflow.service.helper.WfTaskActReader;
import org.springblade.workflow.service.policy.WfArchiveRecallPolicy;
import org.springblade.workflow.setting.WfProcessFeatureGate;
import org.springblade.workflow.setting.WfProcessSettings;
import org.springblade.workflow.utils.WfAuthUtil;
import org.springblade.workflow.utils.WfNodeSettingsUtil;
import org.springblade.workflow.config.WfRetirementProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springblade.workflow.service.IWfInstanceService;
import org.springblade.workflow.service.IWfMonitorScopeService;
import org.springblade.workflow.vo.ApprovalLogVO;
import org.springblade.workflow.vo.OpinionPageVO;
import org.springblade.workflow.vo.OpinionReplyPageVO;
import org.springblade.workflow.vo.OpinionReplyVO;
import org.springblade.workflow.vo.MonitorInstanceQuery;
import org.springblade.workflow.vo.MonitorBatchResult;
import org.springblade.workflow.vo.MonitorScopeView;
import org.springblade.system.user.feign.IUserClient;
import org.springblade.system.user.vo.UserVO;
import org.springblade.workflow.vo.InstanceFreshVO;
import org.springblade.workflow.vo.InstanceVO;
import org.springblade.workflow.vo.TaskVO;
import org.springblade.workflow.vo.WfNodeOperatorVO;
import org.springblade.workflow.vo.InstanceView;
import org.springblade.workflow.vo.WfProgressView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Comparator;
import java.util.stream.Collectors;

/**
 * 流程实例语义服务实现
 *
 * <p>wf_instance / wf_form_snapshot / wf_approval_log 的写入均在此完成；
 * 引擎侧一律通过 {@link IProcessService} 调用，保证语义层与引擎解耦。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfInstanceServiceImpl implements IWfInstanceService {

    /**
     * 「退回后再提交=直达本节点」的引擎变量名（与 WfTaskServiceImpl 同值）。
     *
     * <p>强制收回是逐级语义，必须清理该标记残留，否则目标节点重新提交时会跳过中间节点直达上次退回点。</p>
     */
    private static final String VAR_RESUBMIT_DIRECT_NODE = "wf_resubmit_direct_node";

    /** 退回后再提交的处理方式：逐级审批（缺省） */
    private static final int REJECT_RESUBMIT_SEQUENTIAL = 1;
    /** 退回后再提交的处理方式：直达本节点（重新提交时跳过中间节点，直接回到执行退回的节点） */
    private static final int REJECT_RESUBMIT_DIRECT = 2;
    /** 退回弹窗操作者列最多展示的姓名数量（超出以「等N人」收尾） */
    private static final int MAX_OPERATOR_NAMES = 3;

    private final WfInstanceMapper instanceMapper;
    private final WfTaskMapper taskMapper;
    /** 扩展任务权威存储（协办/征询意见等非阻塞待办） */
    private final WfExtTaskMapper extTaskMapper;
    private final WfApprovalLogMapper logMapper;
    private final WfFormSnapshotMapper snapshotMapper;
    private final WfProcessDefinitionMapper defMapper;
    private final WfProcessNodeMapper nodeMapper;
    /** flowtable 扩展双轨开关（归档判定等；默认全关=旧行为） */
    private final org.springblade.workflow.config.WfFlowtableCompatProperties compatProperties;
    /** 灰度规则（方案 §4.3：新版本按白名单/比例先行生效，出问题置停用即秒级回退） */
    private final WfDefinitionGrayMapper grayMapper;
    private final IProcessService processService;
    /**
     * 发起端必填守门：/instance/start 此前不做服务端校验，直接调 API 可在必填项缺失时发起成功。
     * 与前端 /form/validate 同口径，覆盖所有调用方（前端/Feign/测试页/API 直调）。
     * @Lazy 避免与 WfFormRenderServiceImpl 依赖 IWfInstanceService 形成循环。
     */
    private final org.springframework.beans.factory.ObjectProvider<IWfFormRenderService> formRenderServiceProvider;
    /** 自由流程步骤/链路级联清理（仅依赖 Mapper，无 Bean 循环） */
    private final org.springblade.workflow.freeflow.WfFreeFlowManager freeFlowManager;
    /** 灰度是否对「单据自动触发」生效（默认 false：单据触发不走灰度，避免生产单据被静默切到灰度版） */
    @Value("${blade.workflow.gray.apply-to-bill-initiated:false}")
    private boolean grayApplyToBillInitiated;
    /** 会签引擎多实例统一灰度门（待办生成/兄弟对账/变量注入与 WfTaskServiceImpl 共用口径） */
    private final org.springblade.workflow.service.helper.WfEngineMiGate engineMiGate;
    /**
     * 双写收口器：生命周期类操作（终结 / 暂停 / 恢复）的「台账 + 引擎」同写入口。
     *
     * <p>引擎调用被固化在收口器方法内部（非可选参数），调用方无法再「只写一边」，
     * 从结构上杜绝历史 P0（撤销/撤回/终止漏调引擎导致的持久漂移）复发。
     * 鉴权与测试态守卫仍在本类，不随之下沉。</p>
     */
    private final WfWriteHelper writeHelper;
    private final WfOperatorResolver operatorResolver;
    private final WfNodeLinkMapper linkMapper;
    private final WfBpmnExtensionReader bpmnReader;
    /**
     * 会签/或签/依次下沉引擎多实例总开关（与 WfTaskServiceImpl / WfDefinitionServiceImpl 同源）。
     * 默认 false。开启后：部署期已注入多实例；本类 advance 须按「每条引擎任务=一人」生成 wf_task，
     * 并关闭被引擎完成条件取消的兄弟待办（按 WfTaskServiceImpl#doApprove 运行时会签门禁）。
     */
    @Value("${blade.workflow.engine-multi-instance.enabled:false}")
    private boolean multiInstanceEnabled;
    /** 定义读源开关（P3-5）：与 rejectManager/task/definition 共用同一 key，默认关；开启后本类节点/出口读取优先 BPMN wf: 扩展，回退 wf_* */
    @Value("${blade.workflow.definition-from-bpmn.enabled:false}")
    private boolean definitionFromBpmn;

    @Autowired
    private WfRetirementProperties retirement = new WfRetirementProperties();
    /** 节点操作组：用于判定会签/依次（{@code wf_node_operator.sign_order}） */
    private final WfNodeOperatorMapper operatorMapper;
    private final NodeActionExecutor nodeActionExecutor;
    private final IFormmodeClient formmodeClient;
    /** 公文正文 Mapper：解析「相关文档」资源条目的标题（与实例服务同模块，无循环依赖） */
    private final WfOdocDocMapper odocDocMapper;
    /** 实例读源切换映射器：读源=act 时从此读原生 ACT_HI_PROCINST */
    private final ActHiProcinstMapper actProcinstMapper;
    /** 实例业务列双写收口器（去 wf_ 表写侧） */
    private final WfInstanceActWriter actWriter;
    /** 任务业务列双写收口器（去 wf_ 表写侧，方案 A1：扩展 ACT_RU_TASK/ACT_HI_TASKINST） */
    private final WfTaskActWriter taskActWriter;
    /** 任务业务列直写器（批次 1：创建任务不再落 wf_task，直接写 ACT 业务列） */
    private final org.springblade.workflow.service.helper.WfTaskActDirectWriter directWriter;
    /** 批次 1：单路径写入开关（direct 零写入 / legacy 回退），默认 direct */
    private final org.springblade.workflow.config.WfLedgerModeProperties ledgerMode;
    /**
     * 实例/审批日志读源开关统一收口到 {@link WfApprovalLogActReader}（与审批日志读源同源，
     * 避免 WfInstanceServiceImpl / WfTestServiceImpl 各自读开关导致漂移）。
     * 切 act 前须先开启 {@code blade.workflow.instance-act-write.enabled} 双写 + 跑 act_backfill.sql，
     * 否则 ACT_* 业务列为空。读侧与写侧独立开关，便于灰度验证。
     */
    private final WfApprovalLogActReader actLogReader;
    /** 任务业务列读器（去 wf_ 表读侧）：nodeOperators / fresh 的任务维度读源=act 由此还原 */
    private final WfTaskActReader taskActReader;
    /** 任务双模式解析器：兼容 bizTaskId 与引擎 Task.getId()（消息中心/待办链接传的可能是后者） */
    private final org.springblade.workflow.service.helper.WfTaskBizResolver taskBizResolver;
    /** 退回候选算法（纯 BPMN 反向 BFS，已剔除引擎停不住的类型）：监控回退复用，零改动 */
    private final WfRejectManager rejectManager;

    /**
     * 子流程服务：与 {@link WfSubflowServiceImpl}（亦注入本服务）存在循环依赖，
     * 故用 {@link Lazy} 延迟注入，避免 BeanCurrentlyInCreationException。
     */
    @Lazy
    @Autowired
    private IWfSubflowService subflowService;

    /**
     * 超时规则服务（多条超时规则）：与 {@link WfTimeoutServiceImpl}（亦注入本服务）存在循环依赖，
     * 故用 {@link Lazy} 延迟注入。
     */
    @Lazy
    @Autowired
    private IWfTimeoutService timeoutService;

    /** 流程级功能设置：标题策略、批量提交、自动处理等统一读取入口 */
    private final WfProcessFeatureGate featureGate;
    private final JdbcTemplate jdbcTemplate;

    /** Flowable 历史服务：强制删除实例时清 ACT_HI_*（运行态由 processService 清） */
    @Autowired
    private HistoryService historyService;

    /** 用户中心：监控列表按发起人ID换真实姓名（Feign 失败降级为空，不阻塞列表） */
    @Autowired
    private IUserClient userClient;

    /** 统一自增ID生成器 */
    @Autowired
    private WfSeqIdGenerator seqIdGenerator;

    /** 监控委托范围：把「运维级全租户可见」按部门/分部/人员委托给指定用户（设计文档 §1.3） */
    @Autowired
    private IWfMonitorScopeService monitorScopeService;

    /** 或签：任一人处理即推进引擎 */
    private static final int SIGN_ANY = 0;
    /** 会签：全部处理人办完后才推进引擎 */
    private static final int SIGN_ALL = 1;
    /** 依次：按批次逐个激活，最后一人处理完才推进引擎 */
    private static final int SIGN_SEQUENCE = 2;

    /**
     * 表单直发（发起流程页）时创建业务数据行，返回其 id 作为 dataId。
     *
     * <p>跨服务调 blade-formmode 的 {@code POST /form-data/save-by-form}：表名取
     * {@code workflow_bill.table_name}（迁移表单表名与表单ID不同，如 2064530495200337922 →
     * {@code formtable_main_5}），字段值按字段名写入真实存在的列。</p>
     *
     * <p>失败返回 null（由调用方回退占位 dataId）：流程仍可正常发起/审批/归档，只是业务表里
     * 没有对应行，异常记 warn 日志，避免表单建模服务抖动把发起流程一起拖垮。</p>
     */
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

    private Long createBusinessData(WfProcessDefinition def, StartProcessDTO dto, Integer formVersion) {
        Long formId = resolveFormId(def, dto);
        if (formId == null) {
            log.warn("[blade-workflow] 发起未携带表单ID，无法创建业务数据，回退占位 dataId");
            return null;
        }
        Map<String, Object> values = new LinkedHashMap<>(16);
        if (dto.getFieldValues() != null) {
            values.putAll(dto.getFieldValues());
        }
        if (dto.getVariables() != null) {
            values.putAll(dto.getVariables());
        }
        try {
            FormDataSaveDTO saveDto = new FormDataSaveDTO();
            saveDto.setFormId(formId);
            saveDto.setFieldValues(values);
            saveDto.setDetailRows(detailRowsOf(values));
            // 表单结构版本：业务行记录实例发起时绑定的版本（明细行同版本）
            saveDto.setFormVersion(formVersion);
            // 工作流发起保存：新建分支无需归属校验，但回填 request_id 时走更新分支，
            // 同样标记工作流上下文以跳过 formmode 创建人校验（审批人/系统回填非创建人场景）。
            saveDto.setWorkflowContext(true);
            R<Long> r = formmodeClient.saveBusinessData(saveDto);
            if (r != null && r.isSuccess() && r.getData() != null) {
                log.info("[blade-workflow] 已创建业务数据行. formId={}, dataId={}", formId, r.getData());
                return r.getData();
            }
            log.warn("[blade-workflow] 创建业务数据失败，回退占位 dataId. formId={}, msg={}",
                formId, r == null ? "null" : r.getMsg());
        } catch (Exception e) {
            log.warn("[blade-workflow] 创建业务数据异常，回退占位 dataId. formId={}", formId, e);
        }
        return null;
    }

    /**
     * 把流程实例ID回填到业务数据行的 {@code request_id}（列必须 BIGINT，装雪花ID）。
     *
     * <p>顺序上必须在实例 insert 之后（此刻才有 instId）；用带 dataId 的保存请求 → 服务端走
     * UPDATE，只更新 request_id 与修改审计列。失败仅告警，不影响已发起的流程。</p>
     *
     * @return 是否回填成功（false = 未回填，会记入 L3 自检标志 {@code requestIdBound=0}）
     */
    private boolean bindRequestId(WfProcessDefinition def, StartProcessDTO dto, Long dataId, Long instId,
                                  Integer formVersion) {
        Long formId = resolveFormId(def, dto);
        if (formId == null || dataId == null || instId == null) {
            return false;
        }
        try {
            FormDataSaveDTO saveDto = new FormDataSaveDTO();
            saveDto.setFormId(formId);
            saveDto.setDataId(dataId);
            saveDto.setRequestId(instId);
            // 回填仅更新 request_id，携带实例版本避免覆盖业务行已有 form_version
            saveDto.setFormVersion(formVersion);
            saveDto.setWorkflowContext(true); // 流程回填：系统行为，跳过 formmode 创建人归属校验
            R<Long> r = formmodeClient.saveBusinessData(saveDto);
            if (r == null || !r.isSuccess()) {
                log.warn("[blade-workflow] 回填 request_id 失败. formId={}, dataId={}, msg={}",
                    formId, dataId, r == null ? "null" : r.getMsg());
                return false;
            }
            log.info("[blade-workflow] 已回填 request_id={} → 业务数据 dataId={}", instId, dataId);
            return true;
        } catch (Exception e) {
            log.warn("[blade-workflow] 回填 request_id 异常. formId={}, dataId={}", formId, dataId, e);
            return false;
        }
    }

    /**
     * 取 Flowable 实际使用的流程 key（= BPMN 的 &lt;process id&gt;），用于自检与按 key 回退启动。
     *
     * <p>导入流程的 {@code stored proc_key} 是派生独立 key（如 comprehensiveApproval_2），但 Flowable
     * 以 BPMN process id（comprehensiveApproval）为流程 key；故发起自检/回退必须用真实 id，否则会
     * 误报「部署不一致」或按 key 启动失败。取不到时退回 stored proc_key（设计器流程二者一致）。</p>
     */
    private static String realFlowKey(WfProcessDefinition def) {
        if (def == null) {
            return null;
        }
        String xml = def.getBpmnXml();
        if (xml != null && !xml.isBlank()) {
            String s = xml.indexOf('<') >= 0 ? xml
                : new String(Base64.getDecoder().decode(xml), StandardCharsets.UTF_8);
            // 与 WfDefinitionServiceImpl.extractProcKey 同口径：设计器导出用 <bpmn:process>，
            // indexOf("<process") 匹配不到 → 回退 stored procKey → 发起自检查不到引擎定义。
            Matcher pm = Pattern.compile("<(?:[A-Za-z_][\\w.-]*:)?process\\b[^>]*>", Pattern.CASE_INSENSITIVE).matcher(s);
            if (pm.find()) {
                Matcher m = Pattern.compile("id\\s*=\\s*\"([^\"]+)\"").matcher(s.substring(pm.start()));
                if (m.find()) {
                    return m.group(1);
                }
            }
        }
        return def.getProcKey();
    }

    /**
     * 正式发起守卫：同一 procKey 版本组内存在未清理的测试实例（{@code is_test=1}）时拒绝发起。
     *
     * <p>测试数据未收尾意味着引擎里可能仍残留测试部署（历史版本与正式共用同一 procKey 部署），
     * 而 Flowable 的 {@code startProcessInstanceByKey} 取「该 key 的最新部署」→ 正式实例会跑到
     * 「关闭校验 + 消毒过」的测试 BPMN。与其静默跑错版本，不如明确提示先清理（见
     * 《测试流程与正式流程一致性规范》§2-L2）。</p>
     */
    private void assertNoPendingTestData(WfProcessDefinition def) {
        if (def == null || def.getProcKey() == null || def.getProcKey().isBlank()) {
            return;
        }
        List<WfProcessDefinition> group = defMapper.selectList(Wrappers.<WfProcessDefinition>lambdaQuery()
            .eq(WfProcessDefinition::getProcKey, def.getProcKey()));
        List<Long> defIds = group.stream().map(WfProcessDefinition::getId)
            .filter(Objects::nonNull).collect(Collectors.toList());
        if (defIds.isEmpty()) {
            return;
        }
        Long cnt = instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
            .in(WfInstance::getDefId, defIds)
            .eq(WfInstance::getIsTest, 1)
            .eq(WfInstance::getIsDeleted, 0));
        if (cnt != null && cnt > 0) {
            throw new ServiceException("存在 " + cnt + " 条未清理的流程测试数据，测试部署可能仍占用正式版本，"
                + "请先在「流程测试」页点击「清理测试数据」后再发起正式流程");
        }
    }

    /** 表单ID：优先调用方传入，缺失时取流程定义绑定的表单 */
    private static Long resolveFormId(WfProcessDefinition def, StartProcessDTO dto) {
        if (dto.getFormId() != null) {
            return dto.getFormId();
        }
        return def == null ? null : def.getFormId();
    }

    /** 表单结构版本：实例/草稿发起时继承流程定义发布时绑定的 form_version。 */
    private static Integer resolveFormVersion(WfProcessDefinition def) {
        if (def != null && def.getFormVersion() != null) {
            return def.getFormVersion();
        }
        return 1;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long start(StartProcessDTO dto) {
        if (dto == null) {
            throw new ServiceException("发起流程参数不能为空");
        }
        // 「提交草稿」= 把草稿实例原地提升：复用 wf_instance 行与业务数据行（避免 uk_biz_key 唯一键冲突）
        boolean promote = dto.getDraftInstId() != null;
        WfProcessDefinition def = resolveDefinition(dto);
        // 「以 Flowable 为唯一事实源」早失败守卫：定义不存在（defId 悬空 / 已被删除）必须立即抛清晰错误，
        // 避免后续 def.getProcKey() 等 NPE 与 formmode 静默吞掉（R-E）。测试态跳过（草稿态也可发起）。
        if (!Boolean.TRUE.equals(dto.getTestFlag()) && def == null) {
            throw new ServiceException("流程定义不存在或已被删除，无法发起流程");
        }

        // 发起端服务端必填守门必须【早于】任何业务数据行创建。
        // 否则缺必填字段时虽然事务回滚 wf_instance/ACT_*，formmode 侧已创建的业务行不会回滚，
        // 留下 request_id 为空的孤儿行（正式 E2E 的缺必填边界场景已暴露该问题）。
        boolean needValidate = !promote && !Boolean.TRUE.equals(dto.getTestFlag())
            && !Boolean.TRUE.equals(dto.getBillInitiated())
            && dto.getFieldValues() != null && !dto.getFieldValues().isEmpty();
        if (needValidate && def != null) {
            ValidateDTO vdto = new ValidateDTO();
            vdto.setDefId(def.getId());
            vdto.setNodeKey(resolveFirstNodeKey(def.getId()));
            vdto.setFormData(dto.getFieldValues());
            java.util.List<org.springblade.workflow.vo.FieldErrorVO> errs = formRenderServiceProvider.getObject().validateFields(vdto);
            if (!errs.isEmpty()) {
                String fields = errs.stream().map(org.springblade.workflow.vo.FieldErrorVO::getFieldName)
                    .distinct().collect(Collectors.joining("、"));
                throw new ServiceException("以下字段为必填： " + fields);
            }
        }

        Long formId = resolveFormId(def, dto);
        Integer formVersion = resolveFormVersion(def);
        Long dataId;
        Long starter;
        String bizKey;
        boolean ownBusinessRow = false;
        WfInstance inst;

        if (promote) {
            // 草稿实例必须存在且仍为草稿态；草稿期合成任务（engineTaskId 为空）稍后删除、由引擎重建
            WfInstance draft = instanceMapper.selectById(dto.getDraftInstId());
            if (draft == null || draft.getStatus() != WfInstance.STATUS_DRAFT) {
                throw new ServiceException("草稿实例不存在或已发起");
            }
            formId = draft.getFormId() != null ? draft.getFormId() : formId;
            starter = draft.getStarter();
            dataId = draft.getDataId();
            // 草稿提升：沿用草稿创建时的版本（草稿已有业务行/快照），不回退到重新发布后的定义版本
            if (draft.getFormVersion() != null) {
                formVersion = draft.getFormVersion();
            }
            if (dataId == null) {
                Long created = createBusinessData(def, dto, formVersion);
                if (created != null) {
                    dataId = created;
                    ownBusinessRow = true;
                } else {
                    dataId = seqIdGenerator.nextId();
                }
            }
            bizKey = draft.getBizKey();
            inst = draft;
        } else {
            // 业务数据ID 语义 = 业务表 formtable_main_N 的行 id（按：流程与单据可互相反查）。
            // 由「单据」发起的调用方会显式传入；「表单直发」（发起流程页）则现场建一条业务数据行。
            // 注意 wf_instance.data_id 为 NOT NULL 且无默认值、uk_biz_key(formId:dataId) 唯一，
            // 故必须有真实行或唯一占位，否则 insert 直接失败/第二次发起撞唯一键。
            dataId = dto.getDataId();
            starter = (dto.getStarter() != null) ? dto.getStarter() : SecureUtil.getUserId();
            if (dataId == null) {
                // 测试态：**绝不建真实业务行**（见方案 V13 / C17）。测试期建的业务行既无
                // request_id（无主），又不会被 cleanupTestData 删除，会永久留在 formtable_main_N，
                // 还会把「表单引用计数」等统计口径带偏。直接用唯一占位 dataId 即可满足
                // data_id NOT NULL 与 uk_biz_key 唯一。
                if (Boolean.TRUE.equals(dto.getTestFlag())) {
                    dataId = seqIdGenerator.nextId();
                } else {
                    Long created = createBusinessData(def, dto, formVersion);
                    if (created != null) {
                        dataId = created;
                        ownBusinessRow = true;
                    } else {
                        // 兜底唯一占位（业务行创建失败时仍要满足 data_id NOT NULL 与 uk_biz_key 唯一）
                        dataId = seqIdGenerator.nextId();
                    }
                }
            }
            bizKey = buildBizKey(formId, dataId);
            inst = new WfInstance();
        }

        Map<String, Object> vars = new HashMap<>(16);
        if (dto.getFieldValues() != null) {
            vars.putAll(dto.getFieldValues());
        }
        if (dto.getVariables() != null) {
            vars.putAll(dto.getVariables());
        }
        // 引擎多实例：进入任一 MI 节点前集合变量须就绪，发起即注入（覆盖首节点即为多实例的场景）。
        injectMiCollectionVars(def.getId(), inst, vars, starter);

        // 引擎 key：测试态由 WfTestServiceImpl 传 procKey + "__test"（测试部署独立 key，见 deployForTest）；
        // 正式发起默认取 BPMN 真实 process id（导入流程 stored proc_key 是派生独立 key，但 Flowable
        // 以 BPMN process id 为流程 key；用派生 key 自检会误报「部署不一致」、回退按 key 启动也会失败）。
        String engineKey = (dto.getEngineKey() != null && !dto.getEngineKey().isBlank())
            ? dto.getEngineKey() : realFlowKey(def);
        boolean test = Boolean.TRUE.equals(dto.getTestFlag());
        // 「以 Flowable 为唯一事实源」权威校验（R-A / R-E）：能否发起由引擎裁定，而非
        // wf_process_definition.status（defId 分支本就不校验 status，是 R-A 根因）。仅正式发起校验。
        // 用 engineKey（= BPMN process id / 测试态 __test key）查引擎，与发起时一致；
        // 过渡兼容：租户回填前引擎行 TENANT_ID_ 为空，按租户查不到时回退「无租户过滤」，避免误杀存量发起。
        if (!test && def != null && engineKey != null && !engineKey.isBlank()) {
            String tenant = (dto.getTenantId() != null && !dto.getTenantId().isBlank())
                ? dto.getTenantId() : def.getTenantId();
            ProcessDefinition pd = processService.latestProcessDefinition(engineKey, tenant);
            if (pd == null) {
                pd = processService.latestProcessDefinition(engineKey, null);
            }
            if (pd == null) {
                throw new ServiceException("引擎中不存在该流程定义(procKey/tenant)，请确认流程已发布");
            }
            if (pd.isSuspended()) {
                throw new ServiceException("流程已撤回/停用，无法发起");
            }
        }
        // 测试残留守卫（R-B）下移至 procDefId 解析之后：仅「按 key 兜底启动」路径需要，
        // 按 pdId 钉版本启动（含单据自动触发）不受测试残留影响，故在此不调用。
        // L3 运行时自检①：引擎 latest 部署 == 本定义记录的 deployment_id。
        // 只有「正式发起 + 定义已落 deployment_id」才判定；测试态走独立 key（procKey__test），
        // latest 天然不是正式部署，故置 NULL（未知）避免误报。
        Integer engineMatched = null;
        if (!test && def.getDeploymentId() != null) {
            String latest = processService.latestDeploymentId(engineKey);
            engineMatched = def.getDeploymentId().equals(latest) ? 1 : 0;
            if (engineMatched == 0) {
                log.warn("[blade-workflow] 引擎 latest 部署与定义记录不一致（正式版本可能被测试/手工部署顶替）. "
                    + "defId={}, procKey={}, def.deploymentId={}, engine.latest={}",
                    def.getId(), def.getProcKey(), def.getDeploymentId(), latest);
            }
        }
        // 发起版本（方案 §3 —— 定义级隔离的技术根）：
        //   优先按「精确的流程定义ID」启动（startProcessInstanceById），与部署时序彻底解耦；
        //   procDefId 为空（存量定义 / 定义尚未回写）→ 回退按 key 启动，向后兼容。
        //   优先级：dto.procDefId > 灰度命中（§4.3）> def.procDefId > engineKey
        String procDefId = (dto.getProcDefId() != null && !dto.getProcDefId().isBlank())
            ? dto.getProcDefId() : def.getProcDefId();
        // R-B 收窄：测试残留守卫仅对「按 key 兜底启动」路径生效（procDefId 为空才会回退按 key 启动）。
        // 按 pdId 钉版本启动与单据自动触发走钉版本，测试部署独立 key 不影响，予以豁免。
        if (!test && (procDefId == null || procDefId.isBlank())) {
            assertNoPendingTestData(def);
        }
        // 灰度路由（方案 §4.3）：仅「正式发起（非测试态）+ 调用方未显式指定版本 + 命中启用中的规则」
        // 才切到灰度版本。命中后实例打 is_gray=1 —— 供 §5.4 巡检⑨ 观察灰度健康度，
        // 出问题时也能按 proc_def_id 精确定位是哪一版在跑、并回溯影响面。
        boolean gray = false;
        // R-C：灰度路由对「单据自动触发」默认豁免（开关 grayApplyToBillInitiated 可开启）。
        // 灰度仍是应用层策略、落点为 Flowable pdId，但单据触发不应被静默切到灰度版本。
        if (!test && (dto.getProcDefId() == null || dto.getProcDefId().isBlank())
            && procDefId != null && !procDefId.isBlank()) {
            boolean billSkipGray = Boolean.TRUE.equals(dto.getBillInitiated()) && !grayApplyToBillInitiated;
            if (!billSkipGray) {
                String grayProcDefId = resolveGrayProcDefId(def.getId(), starter);
                if (grayProcDefId != null && !grayProcDefId.equals(procDefId)) {
                    procDefId = grayProcDefId;
                    gray = true;
                }
            }
        }
        String engineInstId = (procDefId != null && !procDefId.isBlank())
            ? processService.startInstanceById(procDefId, bizKey, vars)
            : processService.startInstance(engineKey, bizKey,
                def != null ? def.getTenantId() : null, vars);

        // R-D：结构化启动日志——记录「哪一版在跑」，便于出事后回溯（procDefId 即 Flowable 版本身份）。
        log.info("[blade-workflow][start] 发起流程: instanceId={}, defId={}, procKey={}, tenant={}, procDefId={}, gray={}, engineMatched={}, billInitiated={}, bizKey={}",
            engineInstId, def != null ? def.getId() : null, engineKey,
            (dto.getTenantId() != null ? dto.getTenantId() : (def != null ? def.getTenantId() : null)),
            procDefId, gray, engineMatched, Boolean.TRUE.equals(dto.getBillInitiated()), bizKey);

        // 首节点先算出来：实例标题模板取自首节点的「标题显示设置」
        String firstNodeKey = resolveFirstNodeKey(def.getId());

        if (promote) {
            // 草稿提升：复用草稿实例行，仅更新运行期字段；草稿合成任务（engineTaskId 为空）删除后由引擎重建
            inst.setEngineInstId(engineInstId);
            inst.setStatus(WfInstance.STATUS_RUNNING);
            inst.setStartTime(new Date());
            // L3 运行时自检②：草稿业务行已存在（dataId 非空），置 1
            inst.setBusinessRowReady((ownBusinessRow || dataId != null) ? 1 : 0);
            inst.setEngineDeploymentMatched(engineMatched);
            // 本次实际使用的定义ID（审计/回滚依据）；草稿提升同样走灰度路由结果
            inst.setProcDefId(procDefId);
            inst.setIsGray(gray ? 1 : 0);
            inst.setFormVersion(formVersion);
            instanceMapper.updateById(inst);
            // 草稿合成待办（无引擎任务）删除后由引擎重建。⚠️ 合成待办的 engine_task_id 在库里存的是
            // 空字符串 ''（见 saveDraft），故必须同时匹配 isNull 与 =''，只用 isNull 会漏删空串行，
            // 造成草稿提升后残留一条无引擎待办（污染待办列表与一致性告警）。
            taskMapper.delete(Wrappers.<WfTask>lambdaQuery()
                .eq(WfTask::getInstId, inst.getId())
                .and(w -> w.isNull(WfTask::getEngineTaskId).or().eq(WfTask::getEngineTaskId, "")));
        } else {
            inst.setEngineInstId(engineInstId);
            inst.setDefId(def.getId());
            inst.setFormId(formId);
            inst.setFormVersion(formVersion);
            inst.setDataId(dataId);
            inst.setTitle(resolveTitle(dto.getTitle(), def.getName(), def.getId(), firstNodeKey, starter, dto.getFieldValues()));
            inst.setBizKey(bizKey);
            inst.setStarter(starter);
            inst.setParentId(dto.getParentId());
            inst.setStartTime(new Date());
            inst.setUrgency(dto.getUrgency() == null ? 0 : dto.getUrgency());
            // 测试态标记：测试产生的实例打 is_test=1，并记下临时部署ID，便于一键清理且不污染正常数据
            inst.setIsTest(test ? 1 : 0);
            inst.setTestDeploymentId(dto.getTestDeploymentId());
            // 本次实际使用的定义ID（审计/灰度/回滚依据）；命中灰度路由时置 is_gray=1（§4.3）
            inst.setProcDefId(procDefId);
            inst.setIsGray(gray ? 1 : 0);
            // L3 运行时自检②：业务数据行是否就绪。单据发起（dataId 已给）= 行本就存在；
            // 表单直发 = 本次现场创建成功；两者都没成 = 用了占位 dataId（业务表里查不到这张单）。
            inst.setBusinessRowReady((ownBusinessRow || dto.getDataId() != null) ? 1 : 0);
            inst.setEngineDeploymentMatched(engineMatched);
            inst.setStatus(WfInstance.STATUS_RUNNING);
            instanceMapper.insert(inst);
        }

        // 去 wf_ 表预热：把业务列双写到原生 ACT_HI_PROCINST（开关关闭时不产生任何 ACT_* 写入）
        actWriter.writeOnStart(inst, engineInstId, WfInstance.STATUS_RUNNING);

        // 表单数据快照（决策 3：数据与布局解耦）
        WfFormSnapshot snap = new WfFormSnapshot();
        snap.setInstId(inst.getId());
        snap.setNodeKey(firstNodeKey);
        snap.setDataJson(JsonUtil.toJson(dto.getFieldValues() == null ? Map.of() : dto.getFieldValues()));
        snapshotMapper.insert(snap);

        // 申请人签字意见（发起页填写）写进第一条「提交」流转记录；为空则记空串
        String startOpinion = (dto.getOpinion() == null) ? "" : dto.getOpinion();
        appendLog(inst.getId(), null, firstNodeKey, starter, WfApprovalLog.LOG_SUBMIT, startOpinion, dto.getOpinionResource());

        // 业务数据回填流程实例ID（request_id，BIGINT）：业务行由本侧创建（表单直发现场建行，
        // 或「先保存草稿再提交」复用 /form/save 返回的业务行）时都需回填，保证单据 ↔ 流程双向反查可用。
        // 单据发起（billInitiated=true，关联由单据侧维护）与测试态（业务行是占位）不回填。
        // L3 运行时自检③：回填结果写回实例，供前端/巡检直接判读（单据发起/测试态不回填，保持 NULL）。
        boolean needBind = formId != null && dataId != null
            && !Boolean.TRUE.equals(dto.getTestFlag())
            && !Boolean.TRUE.equals(dto.getBillInitiated());
        if (needBind) {
            boolean bound = bindRequestId(def, dto, dataId, inst.getId(), formVersion);
            WfInstance patch = new WfInstance();
            patch.setId(inst.getId());
            patch.setRequestIdBound(bound ? 1 : 0);
            instanceMapper.updateById(patch);
            // L3 自检③ 双写回 ACT_*
            actWriter.writeRequestIdBound(engineInstId, bound ? 1 : 0);
        }

        // 方案 B（发起即完成创建任务）：创建节点已是 UserTask 等待态，startInstance 后引擎在其上生成了
        // 真实任务（办理人=创建人）。因创建人已在发起页填完表单并点「发起」，这里由程序立即完成该任务
        // → token 流入第一个审批节点，再由 advance 同步 wf_task / 当前节点。这样既保留「创建节点是真实
        // 等待态、引擎真实流经」（根治语义），又对用户无感、不出现二次填单。
        completeStarterCreateTask(inst, engineInstId, firstNodeKey, vars);

        advance(inst.getId());
        log.info("[blade-workflow] 发起流程成功. instId={}, defId={}, bizKey={}, 自检(业务行={}, request_id={}, 引擎部署={})",
            inst.getId(), def.getId(), bizKey,
            inst.getBusinessRowReady(), (ownBusinessRow ? "回填结果见上" : "无需回填"), engineMatched);
        return inst.getId();
    }

    /**
     * 方案 B：发起时立即完成创建节点（申请人填单）的真实引擎任务。
     *
     * <p>创建节点已从 {@code startEvent} 改为 {@code UserTask(nodeType=0)} 等待态：{@code startInstance}
     * 自动完成薄起点后，引擎在创建节点上生成真实任务并停住（办理人=创建人）。因创建人已在发起页
     * 填完表单点「发起」，此处程序立即完成该任务，使 token 流入第一个审批节点，随后由 {@code advance}
     * 同步 {@code wf_task} / 当前节点 —— 保留「创建节点是真实等待态、引擎真实流经」的根治语义，
     * 同时对用户无感、不出现二次填单。</p>
     *
     * <p>若创建节点上不存在活动引擎任务（如首节点并非创建节点、或创建节点被网关跳过），则不强行
     * complete，直接交给 {@code advance} 正常推进，避免误完成其它节点的任务。</p>
     */
    private void completeStarterCreateTask(WfInstance inst, String engineInstId, String createNodeKey,
                                           Map<String, Object> vars) {
        if (createNodeKey == null || createNodeKey.isEmpty()) {
            return;
        }
        // 仅对真正的「创建节点」(nodeType=0) 自动完成：首节点非创建节点（如直接以审批/多实例节点起步）时，
        // 不应误 complete 其任务。生产流程首节点必为创建节点，此护栏不改变生产行为，仅防止「方案B 发起」
        // 在缺少创建节点的流程里误吞首个审批任务（会签/或签/依次场景验证即此类）。
        WfProcessNode createNode = loadNode(inst.getDefId(), createNodeKey);
        if (createNode == null || createNode.getNodeType() == null || createNode.getNodeType() != 0) {
            return;
        }
        TaskVO createTask = null;
        for (TaskVO t : processService.currentTasks(engineInstId)) {
            if (createNodeKey.equals(t.getTaskDefinitionKey())) {
                createTask = t;
                break;
            }
        }
        if (createTask == null) {
            log.info("[blade-workflow] 发起后创建节点无活动任务，跳过自动完成，由 advance 正常推进. instId={}, createNode={}",
                inst.getId(), createNodeKey);
            return;
        }
        processService.completeTask(createTask.getTaskId(), vars == null ? new HashMap<>(4) : vars);
        log.info("[blade-workflow] 发起即完成创建任务(方案B)：token 流入后续节点. instId={}, createNode={}, engineTaskId={}",
            inst.getId(), createNodeKey, createTask.getTaskId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveDraft(FormSaveDTO dto) {
        if (dto == null) {
            throw new ServiceException("保存草稿参数不能为空");
        }
        WfProcessDefinition def = (dto.getDefId() != null) ? defMapper.selectById(dto.getDefId()) : null;
        if (def == null) {
            throw new ServiceException("流程定义不存在");
        }
        Long formId = dto.getFormId() != null ? dto.getFormId() : def.getFormId();
        Map<String, Object> values = dto.getFieldValues() != null ? dto.getFieldValues() : Map.of();

        // ① 先取既有草稿实例（如有）：用于「测试/生产」判定与复用，并杜绝「删了又复活」
        WfInstance inst = null;
        if (dto.getInstanceId() != null) {
            inst = instanceMapper.selectById(dto.getInstanceId());
            if (inst == null) {
                // 草稿已被删除（待办/我的请求/其他列表删过）→ 不允许保存，杜绝「删了又复活」新建一条
                throw new ServiceException("该草稿已不存在（可能已在待办或其他列表删除），无法保存");
            }
            if (inst.getStatus() != null && inst.getStatus() != WfInstance.STATUS_DRAFT) {
                // 已发起/已处理/已终止等状态的实例不能再当草稿保存
                throw new ServiceException("该流程已发起或已处理，无法再保存草稿");
            }
        }
        // 测试态判定：既有实例一律以自身 is_test 为准（防伪造 testFlag 绕过业务行）；
        // 仅「新建草稿」时才认入参 testFlag（测试页/统一入口 mode=test 会传 true）。
        boolean test = (inst != null)
            ? (inst.getIsTest() != null && inst.getIsTest() == 1)
            : Boolean.TRUE.equals(dto.getTestFlag());
        // 草稿版本：已有草稿沿用其创建时版本；新建草稿继承流程定义当前绑定的版本
        Integer draftFormVersion = (inst != null && inst.getFormVersion() != null)
            ? inst.getFormVersion() : resolveFormVersion(def);

        // ② 业务数据行：生产态才落业务表；测试态沿用占位/既有 dataId，绝不写业务行（V13 / C17）
        Long dataId;
        if (test) {
            dataId = dto.getDataId() != null ? dto.getDataId()
                : (inst != null && inst.getDataId() != null ? inst.getDataId() : seqIdGenerator.nextId());
        } else {
            FormDataSaveDTO saveDto = new FormDataSaveDTO();
            saveDto.setFormId(formId);
            saveDto.setDataId(dto.getDataId());
            saveDto.setFieldValues(values);
            saveDto.setFormVersion(draftFormVersion);
            saveDto.setWorkflowContext(true); // 工作流上下文：跳过 formmode 创建人归属校验
            try {
                R<Long> r = formmodeClient.saveBusinessData(saveDto);
                if (r == null || !r.isSuccess() || r.getData() == null) {
                    throw new ServiceException(r == null ? "表单服务无响应" : r.getMsg());
                }
                dataId = r.getData();
            } catch (ServiceException se) {
                throw se;
            } catch (Exception e) {
                throw new ServiceException("保存草稿业务数据失败：" + e.getMessage());
            }
        }

        // ③ 草稿实例：再次保存则复用、否则新建；无论哪种都保持 status=草稿
        if (inst != null) {
            inst.setDataId(dataId);
            inst.setFormVersion(draftFormVersion);
            instanceMapper.updateById(inst);
        } else {
            inst = new WfInstance();
            inst.setDefId(def.getId());
            inst.setFormId(formId);
            inst.setFormVersion(draftFormVersion);
            inst.setDataId(dataId);
            inst.setTitle(test ? "【测试】" + def.getName() : def.getName());
            inst.setBizKey(buildBizKey(formId, dataId));
            inst.setStarter(SecureUtil.getUserId());
            inst.setStartTime(new Date());
            inst.setStatus(WfInstance.STATUS_DRAFT);
            // 测试草稿打 is_test=1：不进生产任何列表，随 /test/cleanup 一并清理
            inst.setIsTest(test ? 1 : 0);
            instanceMapper.insert(inst);
        }

        // ④ 草稿合成任务（区别于引擎任务）：保证草稿出现在发起人待办。
        //    幂等处理：草稿实例（status=5，尚未发起）不可能存在引擎任务，
        //    故每次保存直接清掉本实例的全部待办再插入一条，确保同一草稿恒为 1 条待办，
        //    避免多次保存（或后端热更新滞后）导致同一草稿在待办里出现多条。
        //    ⚠️ 注意：合成任务的 engine_task_id 在库中实际存为空字符串 ''（非 NULL），
        //    不能用 isNull 判定，否则去重失效、每次保存又插一条。
        String firstNodeKey = resolveFirstNodeKey(def.getId());
        taskMapper.delete(Wrappers.<WfTask>lambdaQuery()
            .eq(WfTask::getInstId, inst.getId()));
        // 【批次 1 / §7.7 决策 A】草稿不再生成 wf_task 合成待办：
        // 由「我的请求」承载（mine 在 act 读源下已把草稿段并入 records+total），
        // 且 engine_task_id 为空的行本就无法直写 ACT。仅保留上面的清理以移除历史遗留行。

        // ⑤ 表单快照：供重新打开草稿时回填表单值（与正式快照同一张表，按 nodeKey 取）。
        //    覆盖写：同一 (instId, nodeKey) 仅保留最新一份，避免重复保存产生多份快照。
        snapshotMapper.delete(Wrappers.<WfFormSnapshot>lambdaQuery()
            .eq(WfFormSnapshot::getInstId, inst.getId())
            .eq(WfFormSnapshot::getNodeKey, firstNodeKey));
        WfFormSnapshot snap = new WfFormSnapshot();
        snap.setInstId(inst.getId());
        snap.setNodeKey(firstNodeKey);
        snap.setDataJson(JsonUtil.toJson(values));
        snapshotMapper.insert(snap);

        return inst.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteDraft(Long id) {
        if (id == null) {
            return false;
        }
        WfInstance inst = instanceMapper.selectById(id);
        if (inst == null) {
            return false;
        }
        // 只能是草稿态：已发起的实例走撤回/终止/作废，不走此删除
        if (inst.getStatus() != null && inst.getStatus() != WfInstance.STATUS_DRAFT) {
            throw new ServiceException("只有草稿才能删除");
        }
        // 记录级鉴权：仅发起人本人（或流程管理员）可删草稿
        WfAuthUtil.requireStarterOrAdmin(inst, "删除草稿");

        Long instId = inst.getId();
        Long formId = inst.getFormId();
        Long dataId = inst.getDataId();

        // ① 子表：合成待办（engineTaskId 为空）/ 表单快照 / 流转记录（草稿通常无，仍兜底清理）
        taskMapper.delete(Wrappers.<WfTask>lambdaQuery()
            .eq(WfTask::getInstId, instId));
        snapshotMapper.delete(Wrappers.<WfFormSnapshot>lambdaQuery()
            .eq(WfFormSnapshot::getInstId, instId));
        logMapper.delete(Wrappers.<WfApprovalLog>lambdaQuery()
            .eq(WfApprovalLog::getInstId, instId));
        // ①-补 自由流程实例级步骤/链路（物理删除，避免孤儿行与唯一键占用）
        freeFlowManager.cleanup(instId);

        // ② 草稿实例本体
        instanceMapper.deleteById(instId);

        // ③ 草稿独占的业务数据行：草稿未发起，业务行不纳入任何正式单据，删之以免孤儿行。
        //    失败仅告警（业务表行缺失/表单服务抖动都不应阻断草稿删除），不影响已删实例。
        if (formId != null && dataId != null) {
            try {
                formmodeClient.deleteBusinessData(formId, dataId);
            } catch (Exception e) {
                log.warn("[blade-workflow] 删除草稿业务数据行失败（已删实例，业务行可能残留）. "
                    + "instId={}, formId={}, dataId={}", instId, formId, dataId, e);
            }
        }
        log.info("[blade-workflow] 草稿已删除. instId={}, formId={}, dataId={}", instId, formId, dataId);
        return true;
    }

    @Override
    public InstanceVO detail(Long id) {
        // 记录级鉴权：只有发起人、参与人（办理人/抄送人）或流程管理员能看实例详情
        WfInstance inst = requireVisible(id, "查看流程详情");
        // 测试态实例在生产入口默认不可见（方案 §6.4 C1 / V3、S2）：
        // 普通参与人（哪怕他名下有测试待办）一律拒绝，防止用测试 instanceId 拼 URL 打开生产办理页；
        // 仅流程管理员放行（S5：管理员需在测试域核查，且只读由办理页保证）。
        if (inst.getIsTest() != null && inst.getIsTest() == 1 && !WfAuthUtil.isAdmin()) {
            throw new WfAccessDeniedException("该流程为测试数据，无权查看");
        }
        // 草稿实例直接走业务表：它从未启动引擎，ACT_HI_PROCINST 里没有行，
        // 若走下面的 act 分支会抛「流程实例不存在(ACT)」—— 这正是「保存草稿后刷新/重开链接
        // 报『该草稿已不存在』」的另一处根因（与 loadInstance 的回退配套）。
        boolean isDraft = inst.getStatus() != null && inst.getStatus() == WfInstance.STATUS_DRAFT;
        if (actRead() && !isDraft) {
            // 读源=act：台账从原生 ACT_HI_PROCINST 取（BUSINESS_ID_=雪花业务ID，与鉴权用的 wf_instance.id 同源）
            ActHiProcinst t = actProcinstMapper.selectOne(ActInstanceConverter.queryByBusinessId(id));
            if (t == null) {
                throw new ServiceException("流程实例不存在(ACT)");
            }
            return toInstanceVO(InstanceView.fromActHiProcinst(t));
        }
        return toInstanceVO(inst);
    }

    @Override
    public IPage<InstanceVO> mine(Long current, Long pageSize, String title, Integer status,
                                 Date beginTime, Date endTime) {
        if (actRead()) {
            // 读源=act：直接扫原生 ACT_HI_PROCINST（STARTER_/IS_TEST_/TITLE_/START_TIME_ 已加列+索引）
            // 状态筛选经 statusCodeName 反向映射为业务终态字符串（BUSINESS_STATUS_）。
            long size = (pageSize == null || pageSize < 1) ? 20 : Math.min(pageSize, 200);
            long cur = (current == null || current < 1) ? 1 : current;
            long from = (cur - 1) * size;
            // 注意：MyBatis-Plus 的 .eq(condition, col, val) 会先求值 val 再判断 condition，
            // 故 statusCodeName(status) 必须在此前用 status!=null 守卫求值，否则对 null 自动拆箱 NPE。
            String businessStatusFilter = status != null ? ActHiProcinst.statusCodeName(status) : null;

            // ACT 主计数（草稿不进 ACT 表）
            long actTotal = actProcinstMapper.selectCount(Wrappers.<ActHiProcinst>lambdaQuery()
                .eq(ActHiProcinst::getTenantId, WfAuthUtil.tenantId())
                .eq(ActHiProcinst::getStarter, WfAuthUtil.userId())
                .eq(ActHiProcinst::getIsTest, 0)
                .like(title != null && !title.isBlank(), ActHiProcinst::getTitle, title)
                .eq(status != null, ActHiProcinst::getBusinessStatus, businessStatusFilter)
                .ge(beginTime != null, ActHiProcinst::getStartTime, beginTime)
                .le(endTime != null, ActHiProcinst::getStartTime, endTime));

            // 草稿计数（仅 status=null 或 status=草稿 时参与合并）
            long draftTotal = 0;
            if (status == null || status == WfInstance.STATUS_DRAFT) {
                draftTotal = instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
                    .eq(WfInstance::getStarter, WfAuthUtil.userId())
                    .eq(WfInstance::getIsTest, 0)
                    .eq(WfInstance::getStatus, WfInstance.STATUS_DRAFT)
                    .like(title != null && !title.isBlank(), WfInstance::getTitle, title));
            }

            long total = actTotal + draftTotal;
            List<InstanceVO> list = new java.util.ArrayList<>();
            // 两源分段取数：草稿段固定排在最前（[0, draftTotal)），ACT 段紧随其后（[draftTotal, total)）。
            // 既不再「顶替」ACT 行（会丢行），也不「超发」（会破坏前端异步分页契约 → 翻页空/前端分页）。
            if (draftTotal > 0 && from < draftTotal) {
                long dTo = Math.min(from + size, draftTotal);
                List<WfInstance> drafts = instanceMapper.selectList(Wrappers.<WfInstance>lambdaQuery()
                    .eq(WfInstance::getStarter, WfAuthUtil.userId())
                    .eq(WfInstance::getIsTest, 0)
                    .eq(WfInstance::getStatus, WfInstance.STATUS_DRAFT)
                    .like(title != null && !title.isBlank(), WfInstance::getTitle, title)
                    .orderByDesc(WfInstance::getStartTime).orderByDesc(WfInstance::getId)
                    .last("LIMIT " + from + "," + (dTo - from)));
                if (drafts != null) drafts.forEach(d -> list.add(toInstanceVO(d)));
            }
            long aFrom = Math.max(0, from - draftTotal);
            long aTo = Math.max(aFrom, from + size - draftTotal);
            long aLen = aTo - aFrom;
            if (aLen > 0) {
                List<ActHiProcinst> acts = actProcinstMapper.selectList(Wrappers.<ActHiProcinst>lambdaQuery()
                    .eq(ActHiProcinst::getTenantId, WfAuthUtil.tenantId())
                    .eq(ActHiProcinst::getStarter, WfAuthUtil.userId())
                    .eq(ActHiProcinst::getIsTest, 0)
                    .like(title != null && !title.isBlank(), ActHiProcinst::getTitle, title)
                    .eq(status != null, ActHiProcinst::getBusinessStatus, businessStatusFilter)
                    .ge(beginTime != null, ActHiProcinst::getStartTime, beginTime)
                    .le(endTime != null, ActHiProcinst::getStartTime, endTime)
                    .orderByDesc(ActHiProcinst::getStartTime).orderByDesc(ActHiProcinst::getId)
                    .last("LIMIT " + aFrom + "," + aLen));
                if (acts != null) acts.forEach(t -> list.add(toInstanceVO(InstanceView.fromActHiProcinst(t))));
            }
            Page<InstanceVO> voPage = new Page<>(cur, size, total);
            voPage.setRecords(list);
            return voPage;
        }
        Page<WfInstance> page = new Page<>(
            (current == null || current < 1) ? 1 : current,
            (pageSize == null || pageSize < 1) ? 20 : Math.min(pageSize, 200));
        IPage<WfInstance> result = instanceMapper.selectPage(page, Wrappers.<WfInstance>lambdaQuery()
            // 「我的请求」= 我发起的：发起人在服务端收口为当前登录人，不接受前端传 starter
            .eq(WfInstance::getStarter, WfAuthUtil.userId())
            // 测试实例不进「我的请求」（方案 §6.4 C1 / V4、S4）：测试发起人多为管理员，
            // 列表会被测试单污染；需查看走 /test/**（测试历史）
            .eq(WfInstance::getIsTest, 0)
            .like(title != null && !title.isBlank(), WfInstance::getTitle, title)
            .eq(status != null, WfInstance::getStatus, status)
            .ge(beginTime != null, WfInstance::getStartTime, beginTime)
            .le(endTime != null, WfInstance::getStartTime, endTime)
            .orderByDesc(WfInstance::getStartTime));
        return result.convert(this::toInstanceVO);
    }

    @Override
    public IPage<InstanceVO> picker(Long current, Long pageSize, String keyword, Long excludeId) {
        long cur = (current == null || current < 1) ? 1 : current;
        long size = (pageSize == null || pageSize < 1) ? 20 : Math.min(pageSize, 200);
        // 候选只允许「当前用户可见」实例：与详情/日志/快照同口径，避免选择器泄露无权流程。
        if (actRead()) {
            List<ActHiProcinst> all = actProcinstMapper.selectList(Wrappers.<ActHiProcinst>lambdaQuery()
                .eq(ActHiProcinst::getTenantId, WfAuthUtil.tenantId())
                .eq(ActHiProcinst::getIsTest, 0)
                .ne(excludeId != null, ActHiProcinst::getBusinessId, excludeId)
                .like(keyword != null && !keyword.isBlank(), ActHiProcinst::getTitle, keyword)
                .orderByDesc(ActHiProcinst::getStartTime));
            List<InstanceVO> visible = new ArrayList<>();
            for (ActHiProcinst t : all) {
                WfInstance inst = loadInstance(t.getBusinessId());
                if (canVisible(inst)) visible.add(toInstanceVO(InstanceView.fromActHiProcinst(t)));
            }
            return pageOf(visible, cur, size);
        }
        List<WfInstance> all = instanceMapper.selectList(Wrappers.<WfInstance>lambdaQuery()
            .eq(WfInstance::getIsTest, 0)
            // 草稿不可被关联（从未真正发起，关联它没有意义）
            .ne(WfInstance::getStatus, WfInstance.STATUS_DRAFT)
            .ne(excludeId != null, WfInstance::getId, excludeId)
            .like(keyword != null && !keyword.isBlank(), WfInstance::getTitle, keyword)
            .orderByDesc(WfInstance::getStartTime));
        List<InstanceVO> visible = new ArrayList<>();
        for (WfInstance inst : all) {
            if (canVisible(inst)) visible.add(toInstanceVO(inst));
        }
        return pageOf(visible, cur, size);
    }

    private IPage<InstanceVO> pageOf(List<InstanceVO> all, long current, long size) {
        Page<InstanceVO> page = new Page<>(current, size, all.size());
        long from = Math.min((current - 1) * size, all.size());
        long to = Math.min(from + size, all.size());
        page.setRecords(new ArrayList<>(all.subList((int) from, (int) to)));
        return page;
    }

    @Override
    public List<WfInstanceResourceVO> resources(Long instId, int type) {
        WfInstance inst = instanceMapper.selectById(instId);
        // 未关联表单/业务行的实例（测试态、占位 dataId）无资源可抽
        if (inst == null || inst.getFormId() == null || inst.getDataId() == null) {
            return List.of();
        }
        Long formId = inst.getFormId();
        Long dataId = inst.getDataId();

        // ① 字段定义：识别哪些字段是「资源类字段」
        List<FieldDefinitionDTO> fields = List.of();
        try {
            R<List<FieldDefinitionDTO>> fr = formmodeClient.getBillFields(formId);
            if (fr != null && fr.isSuccess() && fr.getData() != null) {
                fields = fr.getData();
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 读取字段定义失败，相关资源为空. formId={}", formId, e);
        }

        // ② 业务数据行：字段名 → 值
        Map<String, Object> values = new HashMap<>();
        try {
            R<FormDataVO> dr = formmodeClient.getBusinessData(formId, dataId);
            if (dr != null && dr.isSuccess() && dr.getData() != null && dr.getData().getFieldValues() != null) {
                values = dr.getData().getFieldValues();
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 读取业务数据失败，相关资源为空. instId={} formId={} dataId={}",
                instId, formId, dataId, e);
        }

        // ③ 按资源类型收集 ID（既有规范 数据格式：id 逗号串；多选字段本身也是逗号串）
        Map<Integer, LinkedHashSet<String>> byType = new LinkedHashMap<>();
        for (FieldDefinitionDTO f : fields) {
            Integer rt = resourceTypeOf(f);
            if (rt == null) {
                continue;
            }
            String key = (f.getFielddbname() != null && !f.getFielddbname().isBlank())
                ? f.getFielddbname() : f.getFieldname();
            Object v = key == null ? null : values.get(key);
            if (v == null) {
                continue;
            }
            for (String part : String.valueOf(v).split("[,，]")) {
                String id = part.trim();
                // 只接受纯数字 ID：库中存在把审计列（create_time / update_time）标成
                // 「附件上传(5,2)」的字段定义，其值形如 2026-10-21 10:30:00，
                // 若不校验就会被当成附件资源输出脏数据。
                if (!id.isEmpty() && id.matches("\\d+")) {
                    byType.computeIfAbsent(rt, k -> new LinkedHashSet<>()).add(id);
                }
            }
        }

        // ④ 组装（type=0 全部；否则只出该类型）并解析名称
        List<WfInstanceResourceVO> out = new ArrayList<>();
        for (Map.Entry<Integer, LinkedHashSet<String>> e : byType.entrySet()) {
            int rt = e.getKey();
            if (type != 0 && type != rt) {
                continue;
            }
            for (String id : e.getValue()) {
                WfInstanceResourceVO vo = new WfInstanceResourceVO();
                vo.setResType(rt);
                vo.setResId(id);
                vo.setExtraId(id);
                fillResourceName(vo, rt, id);
                out.add(vo);
            }
        }
        return out;
    }

    /**
     * 判定字段是否为「资源类字段」：1=相关流程 2=相关文档 3=相关附件；非资源字段返回 null。
     *
     * <p>浏览按钮类型（{@code browtype}，既有规范 35+ 编号空间）优先；其次按
     * {@code fieldhtmltype=3 且 fieldtype} 判定；附件上传字段为 {@code fieldhtmltype=5}。</p>
     */
    private Integer resourceTypeOf(FieldDefinitionDTO f) {
        Integer bt = f.getBrowtype();
        if (bt != null) {
            if (bt == 30 || bt == 31 || bt == 32) {
                return 1; // 流程 / 多流程 / 归档流程
            }
            if (bt == 24 || bt == 26) {
                return 2; // 文档 / 多文档
            }
            if (bt == 57) {
                return 3; // 附件
            }
        }
        Integer ht = f.getFieldhtmltype();
        Integer ft = f.getFieldtype();
        if (ht != null && ht == 3 && ft != null) {
            if (ft == 30 || ft == 31 || ft == 32) {
                return 1;
            }
            if (ft == 24 || ft == 26) {
                return 2;
            }
            if (ft == 57) {
                return 3;
            }
        }
        // 附件上传字段
        if (ht != null && ht == 5) {
            return 3;
        }
        return null;
    }

    /** 填充资源名称/创建人/创建时间；取不到时降级用 id，保证条目不丢 */
    private void fillResourceName(WfInstanceResourceVO vo, int rt, String id) {
        try {
            if (rt == 1) {
                WfInstance rel = instanceMapper.selectById(Long.valueOf(id));
                if (rel != null) {
                    vo.setResName(rel.getTitle());
                    vo.setCreator(rel.getStarter() == null ? null : String.valueOf(rel.getStarter()));
                    vo.setCreateTime(rel.getStartTime() == null ? null : String.valueOf(rel.getStartTime()));
                    return;
                }
            } else if (rt == 2) {
                WfOdocDoc doc = odocDocMapper.selectById(Long.valueOf(id));
                if (doc != null) {
                    vo.setResName(doc.getTitle());
                    vo.setCreateTime(doc.getCreateTime() == null ? null : String.valueOf(doc.getCreateTime()));
                    return;
                }
            }
            // 附件（rt==3）：文件名需经文件服务解析，暂以 id 兜底（TODO 接入 blade-file 解析文件名）
        } catch (Exception e) {
            log.warn("[blade-workflow] 解析相关资源名称失败 resType={} resId={}", rt, id, e);
        }
        if (vo.getResName() == null || vo.getResName().isBlank()) {
            vo.setResName(id);
        }
    }

    @Override
    public InstanceVO getByBiz(Long formId, Long dataId) {
        if (actRead()) {
            // 读源=act：直接扫原生 ACT_HI_PROCINST（BUSINESS_KEY_=formId:dataId，已加列+索引）
            ActHiProcinst t = actProcinstMapper.selectOne(Wrappers.<ActHiProcinst>lambdaQuery()
                .eq(ActHiProcinst::getTenantId, WfAuthUtil.tenantId())
                .eq(ActHiProcinst::getBizKey, buildBizKey(formId, dataId))
                .eq(ActHiProcinst::getIsTest, 0)
                .last("LIMIT 1"));
            if (t == null) {
                return null;
            }
            // 记录级鉴权（复用 wf_instance 双写保真的 id/starter，避免暴露参与人探测面）
            WfInstance stub = new WfInstance();
            stub.setId(t.getBusinessId());
            stub.setStarter(t.getStarter());
            if (!canVisible(stub)) {
                log.warn("[blade-workflow] 忽略越权的按业务反查(act). businessId={}, starter={}, current={}",
                    t.getBusinessId(), t.getStarter(), WfAuthUtil.userId());
                return null;
            }
            return toInstanceVO(InstanceView.fromActHiProcinst(t));
        }
        WfInstance inst = instanceMapper.selectOne(Wrappers.<WfInstance>lambdaQuery()
            .eq(WfInstance::getBizKey, buildBizKey(formId, dataId))
            // 测试实例不参与「按业务数据反查」（方案 §6.4 C1）：单据侧反查只应看到正式流程
            .eq(WfInstance::getIsTest, 0)
            .last("LIMIT 1"));
        if (inst == null) {
            return null;
        }
        // 记录级鉴权：按业务数据反查流程时，非参与人返回空而不是抛错——
        // 既不把「这条数据有没有流程」变成探测手段，也不打断表单页展示。
        if (!canVisible(inst)) {
            log.warn("[blade-workflow] 忽略越权的按业务反查. instId={}, starter={}, current={}",
                inst.getId(), inst.getStarter(), WfAuthUtil.userId());
            return null;
        }
        return toInstanceVO(inst);
    }

    @Override
    public int countByForm(Long formId) {
        if (formId == null) {
            return 0;
        }
        if (actRead()) {
            // 读源=act：直接扫原生 ACT_HI_PROCINST（FORM_ID_ 已加列+索引）
            Long count = actProcinstMapper.selectCount(Wrappers.<ActHiProcinst>lambdaQuery()
                .eq(ActHiProcinst::getTenantId, WfAuthUtil.tenantId())
                .eq(ActHiProcinst::getFormId, formId)
                // 测试实例不计入「表单引用计数」（方案 §6.4 C1）
                .eq(ActHiProcinst::getIsTest, 0));
            return count == null ? 0 : count.intValue();
        }
        Long count = instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
            .eq(WfInstance::getFormId, formId)
            // 测试实例不计入「表单引用计数」（方案 §6.4 C1）：该计数用于删除表单前的绑定校验，
            // 被测试实例抬高会导致表单删不掉
            .eq(WfInstance::getIsTest, 0));
        return count == null ? 0 : count.intValue();
    }

    /**
     * 实例加载（读源路由）：act=原生 ACT_HI_PROCINST（按 BUSINESS_ID_ 反查，业务列由双写器写回）；
     * wf=遗留 wf_instance。返回的 {@link WfInstance} 仅填充鉴权与下游所需字段，status 由 ACT 原生
     * BUSINESS_STATUS_ 经 {@link ActHiProcinst#statusCode} 映射（与 wf_instance.status 同语义），
     * 使 canView/fresh/logs/detail 等在切源后行为一致。默认 wf，零行为变化。
     */
    private WfInstance loadInstance(Long instId) {
        if (instId == null) {
            return null;
        }
        if (actRead()) {
            ActHiProcinst t = actProcinstMapper.selectOne(ActInstanceConverter.queryByBusinessId(instId));
            if (t != null) {
                WfInstance stub = new WfInstance();
                stub.setId(t.getBusinessId());
                stub.setStarter(t.getStarter());
                stub.setStatus(ActHiProcinst.statusCode(t.getBusinessStatus()));
                stub.setCurrentNodeKey(t.getCurrentNodeKey());
                stub.setIsTest(t.getIsTest());
                stub.setDefId(t.getDefId());
                stub.setEngineInstId(t.getId());
                return stub;
            }
            // ⚠️ 草稿实例在引擎表里「天生不存在」：ACT_HI_PROCINST 要等流程 start 才建行，
            //    而草稿（status=草稿）由 saveDraft 只写业务表 wf_instance、从未启动引擎。
            //    旧逻辑此处直接 return null → 读源=act 时草稿一律被判「流程实例不存在」，
            //    前端表现为**保存草稿后刷新/重开带 instanceId 的链接即报「该草稿已不存在」**，
            //    草稿根本无法续填（保存成功却提示草稿不存在）。
            //    故 act 查不到时回退业务表，但**只认草稿**：非草稿实例以引擎表为权威，
            //    业务表有而引擎表无属异常（如引擎侧已物理清理），仍视为不存在，避免误读陈旧数据。
            WfInstance draft = instanceMapper.selectById(instId);
            if (draft != null && draft.getStatus() != null
                && draft.getStatus() == WfInstance.STATUS_DRAFT) {
                return draft;
            }
            return null;
        }
        return instanceMapper.selectById(instId);
    }

    @Override
    public boolean canView(Long instId) {
        return canVisible(loadInstance(instId));
    }

    @Override
    public List<ApprovalLogVO> logs(Long instId) {
        // 记录级鉴权：只有发起人、参与人（办理人/抄送人）或流程管理员能看流转记录
        WfInstance inst = requireVisible(instId, "查看流转记录");
        List<WfApprovalLog> logs = actRead() ? readApprovalLogsFromAct(inst)
            : logMapper.selectList(Wrappers.<WfApprovalLog>lambdaQuery()
                .eq(WfApprovalLog::getInstId, instId)
                .orderByAsc(WfApprovalLog::getOperateTime));
        // E9 主/子/平行流程：把有权限看到的主流程、子流程、兄弟子流程意见聚合进同一列表，
        // 并打上运行时 flowType；当前实例自身的意见仍属于“签字意见”。
        logs.addAll(readRelatedApprovalLogs(instId));

        // 节点信息 → 运行时消费：按「当前节点」的「表单日志查看范围」过滤可见节点的日志。
        // null = 不限制（保持既有行为）。
        WfProcessNode curNode = (inst == null || inst.getCurrentNodeKey() == null) ? null
            : loadNodeReadOnly(inst.getDefId(), inst.getCurrentNodeKey());
        List<String> visibleNodeKeys = WfNodeSettingsUtil.formLogVisibleNodeKeys(curNode);

        // 节点信息 → 运行时消费：签字意见「显示范围」服务端收口（前端 visibleLogs 只是即时反馈，
        // 直接调 /logs 接口本来能拿到全部意见 → 越权）。口径与前端 InstanceFlow 一致：
        //   viewNodeMode=none → 全部隐藏；=list → 按意见所属 nodeKey 白名单；=all → 不限制。
        // notSeeEachOther：同节点只可见本人意见；管理员豁免，发起人与其他参与人一样受约束。
        String opinionViewMode = WfNodeSettingsUtil.signOpinionViewMode(curNode);
        List<String> opinionViewNodeKeys = WfNodeSettingsUtil.signOpinionViewNodeKeys(curNode);
        boolean opinionNotSeeEachOther = WfNodeSettingsUtil.signOpinionNotSeeEachOther(curNode)
            && !WfAuthUtil.isAdmin();
        Long opinionViewer = WfAuthUtil.userId();

        // 节点级「签字意见数据保护」：受保护操作（或全部操作）的意见对非管理员隐藏。
        // 配置存 ext_json.settings.dataProtect，与 dataProtectFields 同一分组；管理员豁免。
        boolean opinionProtected = WfNodeSettingsUtil.dataProtectOpinion(curNode) && !WfAuthUtil.isAdmin();
        List<String> opinionProtectedOps = WfNodeSettingsUtil.dataProtectOps(curNode);

        // 预取「出口 from→to」一次，用于算每条日志的「下一节点办理人」（接收人）。
        // 聚合所有出口；网关多出口时合并各目标节点的办理人（近似，避免逐条走运行时网关分支）。
        Map<String, List<String>> fromTo = new LinkedHashMap<>();
        // 节点 → 类型：用于「接收人」聚合时跳过非审批类节点（开始/归档等），只展示「下一个审批人」
        Map<String, Integer> nodeTypeMap = new HashMap<>();
        // 节点 → 节点对象：用于判定「会签/依次」（本节点未签完时接收人＝本节点待签人）
        Map<String, WfProcessNode> nodeMap = new HashMap<>();
        if (inst != null) {
            for (WfNodeLink lk : loadLinks(inst.getDefId())) {
                if (lk.getFromNodeKey() == null) {
                    continue;
                }
                fromTo.computeIfAbsent(lk.getFromNodeKey(), k -> new ArrayList<>()).add(lk.getToNodeKey());
            }
            for (WfProcessNode n : loadNodes(inst.getDefId())) {
                if (n == null || n.getNodeKey() == null) {
                    continue;
                }
                nodeTypeMap.put(n.getNodeKey(), n.getNodeType());
                nodeMap.put(n.getNodeKey(), n);
            }
        }
        Long starter = (inst != null) ? inst.getStarter() : null;
        // 各节点「已签的人」（正常流转仅 提交/通过 计入）：升序遍历累计，供会签节点算「还有谁没签」
        Map<String, Set<Long>> nodeSigned = new HashMap<>();
        // 节点签法缓存（0 或签 / 1 会签 / 2 依次）：避免每条日志都查一次 wf_node_operator
        Map<String, Integer> signOrderCache = new HashMap<>();

        // 开始节点（nodeType=0）的「提交」日志：仅当流程**确实离开过**开始节点后，才算一次「流转意见」。
        // 判据：流程仍停在开始节点、且这条就是最新一条日志 —— 说明这是本轮「尚未提交出去的填表动作」，
        // 不计入流转意见。
        // ⚠️ 不能写成「只要停在开始节点，就把开始节点的日志全部隐藏」：「退回发起人」会让流程再次停在
        //    开始节点（status 仍是运行中），那样会把历史各轮已提交的意见一起藏掉 ——
        //    表现为「退回之后流程信息里意见都没了」（实测反馈）。
        String startNodeKey = (inst != null) ? findStartNodeKey(inst.getDefId()) : null;
        String curNodeKey = (inst != null) ? inst.getCurrentNodeKey() : null;
        boolean atStartNode = startNodeKey != null && startNodeKey.equals(curNodeKey);

        List<ApprovalLogVO> result = new ArrayList<>(logs.size());
        for (int i = 0; i < logs.size(); i++) {
            WfApprovalLog l = logs.get(i);
            // 仍是「停在开始节点 + 最新一条」= 本轮未提交的填表动作 → 不计入流转意见；
            // 其余开始节点日志（历史各轮已提交的）照常展示。
            boolean isPendingStartFill = atStartNode && startNodeKey != null
                && startNodeKey.equals(l.getNodeKey()) && i == logs.size() - 1;
            if (isPendingStartFill) {
                continue;
            }
            if (visibleNodeKeys != null && !visibleNodeKeys.contains(l.getNodeKey())) {
                continue;
            }
            // 签字意见显示范围：服务端过滤（必须在 fillApprovalLogNames 清空 operator 之前）
            if ("none".equals(opinionViewMode)) {
                continue;
            }
            if ("list".equals(opinionViewMode) && !opinionViewNodeKeys.contains(l.getNodeKey())) {
                continue;
            }
            if (opinionNotSeeEachOther && l.getNodeKey() != null
                && l.getNodeKey().equals(curNode == null ? null : curNode.getNodeKey())
                && (opinionViewer == null || !opinionViewer.equals(l.getOperator()))) {
                continue;
            }
            ApprovalLogVO vo = new ApprovalLogVO();
            vo.setId(l.getId());
            vo.setLogUuid(l.getLogUuid());
            vo.setNodeKey(l.getNodeKey());
            vo.setNodeName(resolveNodeName(inst == null ? null : inst.getDefId(), l.getNodeKey()));
            vo.setOperator(l.getOperator());
            vo.setLogType(l.getLogType());
            vo.setLogTypeName(logTypeName(l.getLogType()));
            vo.setFlowType(l.getFlowType() == null ? "main" : l.getFlowType());
            vo.setParentInstId(l.getParentInstId());
            vo.setParallelGroup(l.getParallelGroup());
            vo.setHasSignature(false);
            // 签字意见数据保护：按 protectedOps 映射日志类型，命中则隐藏意见文本（保留流转记录本身）
            if (opinionProtected) {
                String logOp = opinionOpOfLog(l.getLogType());
                if (opinionProtectedOps.isEmpty() || opinionProtectedOps.contains(logOp)) {
                    vo.setOpinion("[受保护]");
                } else {
                    vo.setOpinion(l.getOpinion());
                }
            } else {
                vo.setOpinion(l.getOpinion());
            }
            vo.setRouteDecision(l.getRouteDecision());
            vo.setOperateTime(l.getOperateTime());
            // 正常流转仅 提交(2)/通过(0) 视为一次「签」：先累计本条操作人，供会签节点算「还有谁没签」
            if (l.getNodeKey() != null && l.getOperator() != null
                && (WfApprovalLog.LOG_SUBMIT.equals(l.getLogType())
                    || WfApprovalLog.LOG_APPROVE.equals(l.getLogType()))) {
                nodeSigned.computeIfAbsent(l.getNodeKey(), k -> new LinkedHashSet<>()).add(l.getOperator());
            }

            Set<Long> handlerIds = new LinkedHashSet<>();
            List<String> archiveNames = new ArrayList<>();

            // ① 会签/依次节点：接收人＝本节点「还没签的人」（按：会签逐人审批时，
            //    每条通过记录的接收人是本节点其余待签人，而非下一个节点的人）；
            //    本节点全部签完（无可签人）才回落到 ② 的「下一个节点办理人」。
            boolean selfPending = false;
            if (inst != null && l.getNodeKey() != null) {
                int selfSignOrder = signOrderCache.computeIfAbsent(l.getNodeKey(),
                    k -> resolveSignOrder(nodeMap.get(k)));
                if (selfSignOrder == SIGN_ALL || selfSignOrder == SIGN_SEQUENCE) {
                    List<Long> nodeHandlers = resolveHandlers(inst.getDefId(), l.getNodeKey(),
                        instId, starter, l.getOperator());
                    Set<Long> signed = nodeSigned.get(l.getNodeKey());
                    for (Long uid : nodeHandlers) {
                        if (uid != null && (signed == null || !signed.contains(uid))) {
                            handlerIds.add(uid);
                        }
                    }
                    selfPending = !handlerIds.isEmpty();
                }
            }

            // ② 本节点已签完（或本身非会签）→ 「接收人」＝本节点出口指向的【下一个审批节点】的操作者
            //    （聚合；网关多出口合并）。开始(0)跳过；归档(3)/结束节点不显示其办理人（常为「创建人本人」，
            //    会误显为接收人），改为显示节点名（如「归档」），因为它不是「接收审批的人」。
            //    用已有的 WfOperatorResolver 把部门/角色/人员/创建人等配置解析成具体的办理人用户ID，
            //    交由前端用人员字典显示姓名（后端只给 ID，避免额外批量查姓名）。
            if (!selfPending && inst != null) {
                List<String> tos = fromTo.get(l.getNodeKey());
                if (tos != null) {
                    for (String to : tos) {
                        Integer toType = nodeTypeMap.get(to);
                        if (toType != null && toType == 0) {
                            continue; // 开始节点不是接收人
                        }
                        if (toType != null && toType == 3) {
                            // 归档/结束节点：优先取该节点「节点信息 → 操作者」里配置的办理人；
                            // 未配置操作者时才回退显示节点名（如「归档」），避免完全空白
                            List<Long> endIds = resolveHandlers(inst.getDefId(), to, instId, starter, l.getOperator());
                            if (!endIds.isEmpty()) {
                                handlerIds.addAll(endIds);
                            } else {
                                String nm = resolveNodeName(inst.getDefId(), to);
                                archiveNames.add((nm != null && !nm.trim().isEmpty()) ? nm.trim() : "归档");
                            }
                            continue;
                        }
                        try {
                            List<Long> ids = operatorResolver.resolve(
                                inst.getDefId(), to, instId, starter, l.getOperator());
                            if (ids != null) {
                                handlerIds.addAll(ids);
                            }
                        } catch (Exception e) {
                            log.warn("[blade-workflow] 解析下一节点办理人失败，已跳过. nodeKey={}", to, e);
                        }
                    }
                }
            }
            // 有具体办理人时清掉节点名兜底：前端优先展示 nextHandlerNames，
            // 若两者并存会把办理人盖掉（网关多出口中「既有结束节点又有审批节点」的场景）
            if (!handlerIds.isEmpty()) {
                archiveNames.clear();
            }
            vo.setNextHandlerIds(handlerIds.isEmpty() ? "" :
                handlerIds.stream().map(String::valueOf).collect(Collectors.joining(",")));
            vo.setNextHandlerNames(archiveNames.isEmpty() ? null : String.join(",", archiveNames));
            result.add(vo);
        }
        appendArchiveRecord(inst, result);
        fillOpinionExt(result);
        filterOpinionByViewUsers(result);
        fillApprovalLogNames(result);
        return result;
    }

    @Override
    public OpinionPageVO opinionPage(Long instId, OpinionQueryDTO query) {
        List<ApprovalLogVO> source = logs(instId);
        OpinionQueryDTO q = query == null ? new OpinionQueryDTO() : query;
        String tab = StringUtil.isBlank(q.getTab()) ? "all" : q.getTab().trim();
        String keyword = lower(q.getKeyword());
        String operator = lower(q.getOperator());
        String operatorName = lower(q.getOperatorName());
        String dept = lower(q.getDept());
        String nodeKey = lower(q.getNodeKey());
        Long currentUserId = WfAuthUtil.userId();
        Date startTime = parseQueryDate(q.getStartTime(), false);
        Date endTime = parseQueryDate(q.getEndTime(), true);

        List<ApprovalLogVO> filtered = new ArrayList<>();
        for (ApprovalLogVO vo : source) {
            if (!matchesTab(vo, tab, currentUserId)) continue;
            if (keyword != null && !containsLower(vo.getOpinion(), keyword)
                && !containsLower(vo.getNodeName(), keyword)
                && !containsLower(vo.getOperatorName(), keyword)) continue;
            if (operator != null && !operator.equals(lower(strVal(vo.getOperator())))) continue;
            if (operatorName != null && !operatorName.equals(lower(vo.getOperatorName()))) continue;
            if (dept != null && !lower(vo.getOperatorDesc()).contains(dept)) continue;
            if (nodeKey != null && !nodeKey.equals(lower(vo.getNodeKey()))) continue;
            if (startTime != null && (vo.getOperateTime() == null || vo.getOperateTime().before(startTime))) continue;
            if (endTime != null && (vo.getOperateTime() == null || vo.getOperateTime().after(endTime))) continue;
            filtered.add(vo);
        }

        int current = q.getCurrent() == null || q.getCurrent() < 1 ? 1 : q.getCurrent();
        int size = q.getSize() == null || q.getSize() < 1 ? 20 : Math.min(q.getSize(), 100);
        int from = Math.min((current - 1) * size, filtered.size());
        int to = Math.min(from + size, filtered.size());
        OpinionPageVO page = new OpinionPageVO();
        page.setTotal((long) filtered.size());
        page.setCurrent((long) current);
        page.setSize((long) size);
        page.setRecords(new ArrayList<>(filtered.subList(from, to)));
        return page;
    }

    private boolean matchesTab(ApprovalLogVO vo, String tab, Long currentUserId) {
        if ("all".equals(tab)) return true;
        if ("atMe".equals(tab)) {
            if (currentUserId == null || vo.getMentionUserIds() == null) return false;
            return vo.getMentionUserIds().stream().anyMatch(id -> String.valueOf(currentUserId).equals(strVal(id)));
        }
        return tab.equals(vo.getFlowType() == null ? "main" : vo.getFlowType());
    }

    private static String lower(String s) {
        return StringUtil.isBlank(s) ? null : s.toLowerCase();
    }

    private static boolean containsLower(String value, String keyword) {
        String v = lower(value);
        return v != null && v.contains(keyword);
    }

    private static Date parseQueryDate(String s, boolean endOfDay) {
        if (StringUtil.isBlank(s)) return null;
        try {
            String text = s.trim();
            if (text.length() == 10) text += endOfDay ? " 23:59:59" : " 00:00:00";
            return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse(text);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 一次性把流转意见里的操作人/接收人 ID 解析成姓名后下发，并把 ID 字段清空。
     *
     * <p>只在 logs 接口调用一次 Feign 批量查询（不是逐条查人），额外开销可忽略；
     * 这样前端不再需要先渲染裸 ID 再异步补姓名，接口响应本身也不再暴露用户主键。</p>
     */
    private void fillApprovalLogNames(List<ApprovalLogVO> result) {
        if (result == null || result.isEmpty()) {
            return;
        }
        Set<Long> need = new LinkedHashSet<>();
        for (ApprovalLogVO vo : result) {
            if (vo.getOperator() != null && vo.getOperator() > 0) {
                need.add(vo.getOperator());
            }
            String ids = vo.getNextHandlerIds();
            if (ids != null && !ids.trim().isEmpty()) {
                for (String s : ids.split(",")) {
                    try {
                        long id = Long.parseLong(s.trim());
                        if (id > 0) {
                            need.add(id);
                        }
                    } catch (NumberFormatException ignored) {
                        // 历史脏数据里可能混有非数字，忽略即可
                    }
                }
            }
        }
        Map<Long, UserVO> users = loadUserMap(need);

        for (ApprovalLogVO vo : result) {
            Long op = vo.getOperator();
            if (op != null && op == 0L) {
                vo.setOperatorName("系统");
            } else {
                UserVO u = op == null ? null : users.get(op);
                if (u != null) {
                    vo.setOperatorName(u.getRealName() != null ? u.getRealName()
                        : (u.getAccount() != null ? u.getAccount() : "未知人员"));
                    vo.setOperatorDesc(Stream.of(u.getDeptName(), u.getRoleName())
                        .filter(s -> s != null && !s.trim().isEmpty())
                        .distinct()
                        .collect(Collectors.joining(" · ")));
                } else {
                    vo.setOperatorName("未知人员");
                }
            }
            vo.setOperator(null);

            String names = vo.getNextHandlerNames();
            if ((names == null || names.trim().isEmpty()) && vo.getNextHandlerIds() != null) {
                List<String> resolved = new ArrayList<>();
                for (String s : vo.getNextHandlerIds().split(",")) {
                    try {
                        UserVO u = users.get(Long.parseLong(s.trim()));
                        String nm = u == null ? null
                            : (u.getRealName() != null ? u.getRealName() : u.getAccount());
                        if (nm != null && !nm.trim().isEmpty()) {
                            resolved.add(nm.trim());
                        }
                    } catch (NumberFormatException ignored) {
                        // 忽略脏数据
                    }
                }
                names = resolved.isEmpty() ? null : String.join("、", resolved);
            }
            vo.setNextHandlerNames(names);
            vo.setNextHandlerIds(null);
        }
    }

    /** 一次 Feign 批量查询：用户ID → 用户展示信息；失败返回空 Map，调用方降级为「未知人员」 */
    private Map<Long, UserVO> loadUserMap(Set<Long> ids) {
        Map<Long, UserVO> users = new HashMap<>();
        if (ids == null || ids.isEmpty()) {
            return users;
        }
        try {
            String csv = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
            R<List<UserVO>> r = userClient.names(csv);
            if (r != null && r.isSuccess() && r.getData() != null) {
                for (UserVO u : r.getData()) {
                    if (u != null && u.getId() != null) {
                        users.put(u.getId(), u);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 批量查询用户展示信息失败", e);
        }
        return users;
    }

    /** 用户ID → 展示姓名（查不到时返回「未知人员」，绝不回退成 ID） */
    private String userNameOf(Long id, Map<Long, UserVO> users) {
        if (id == null) return "未知人员";
        UserVO u = users.get(id);
        if (u == null) return "未知人员";
        if (u.getRealName() != null && !u.getRealName().trim().isEmpty()) return u.getRealName().trim();
        if (u.getAccount() != null && !u.getAccount().trim().isEmpty()) return u.getAccount().trim();
        return "未知人员";
    }

    @Override
    public List<OpinionReplyVO> opinionReplies(String logUuid) {
        return opinionRepliesPage(logUuid, null, 1, 10000).getRecords();
    }

    @Override
    public OpinionReplyPageVO opinionRepliesPage(String logUuid, Long parentReplyId, Integer current, Integer size) {
        OpinionReplyPageVO page = new OpinionReplyPageVO();
        if (StringUtil.isBlank(logUuid)) return page;
        int currentPage = current == null || current < 1 ? 1 : current;
        int pageSize = size == null || size < 1 ? 5 : Math.min(size, 100);
        String parentSql = " AND parent_reply_id=?";
        if (parentReplyId == null || parentReplyId == 0) parentReplyId = 0L;
        List<Object> countArgs = new ArrayList<>();
        countArgs.add(logUuid);
        countArgs.add(parentReplyId == null ? 0L : parentReplyId);
        Long total = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM wf_approval_log_reply WHERE log_uuid=?" + parentSql, countArgs.toArray(), Long.class);
        page.setTotal(total == null ? 0 : total);
        page.setCurrent((long) currentPage);
        page.setSize((long) pageSize);

        List<Object> listArgs = new ArrayList<>(countArgs);
        listArgs.add((currentPage - 1) * pageSize);
        listArgs.add(pageSize);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
            "SELECT * FROM wf_approval_log_reply WHERE log_uuid=?" + parentSql
                + " ORDER BY is_pinned DESC, operate_time ASC LIMIT ?,?", listArgs.toArray());
        page.setRecords(buildOpinionReplyVOs(logUuid, rows));
        return page;
    }

    private List<OpinionReplyVO> buildOpinionReplyVOs(String logUuid, List<Map<String, Object>> rows) {
        List<OpinionReplyVO> result = new ArrayList<>();
        if (rows == null || rows.isEmpty()) return result;
        Set<Long> operatorIds = new HashSet<>();
        Set<String> ids = new HashSet<>();
        for (Map<String, Object> row : rows) {
            Long operator = longVal(row.get("operator"));
            if (operator != null) operatorIds.add(operator);
            Long id = longVal(row.get("id"));
            if (id != null) ids.add(String.valueOf(id));
        }
        Map<Long, UserVO> users = loadUserMap(operatorIds);
        Long currentUserId = WfAuthUtil.userId();
        Map<String, List<Long>> atMap = new HashMap<>();
        Map<String, List<Long>> forwardMap = new HashMap<>();
        Map<String, List<String>> attachMap = new HashMap<>();
        Map<String, List<String>> docMap = new HashMap<>();
        Map<String, List<String>> flowMap = new HashMap<>();
        if (!ids.isEmpty()) {
            String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
            List<Object> args = new ArrayList<>(ids);
            args.add(0, logUuid);
            try {
                for (Map<String, Object> row : jdbcTemplate.queryForList(
                    "SELECT target_id, at_user_id, forward_resource FROM wf_approval_log_at"
                        + " WHERE log_uuid=? AND target_type='reply' AND target_id IN (" + marks + ")", args.toArray())) {
                    String target = strVal(row.get("target_id"));
                    Long userId = longVal(row.get("at_user_id"));
                    if (target != null && userId != null) {
                        if ("forward".equals(strVal(row.get("forward_resource")))) {
                            forwardMap.computeIfAbsent(target, k -> new ArrayList<>()).add(userId);
                        } else {
                            atMap.computeIfAbsent(target, k -> new ArrayList<>()).add(userId);
                        }
                    }
                }
                for (Map<String, Object> row : jdbcTemplate.queryForList(
                    "SELECT target_id, file_id FROM wf_approval_log_attach"
                        + " WHERE log_uuid=? AND target_type='reply' AND target_id IN (" + marks + ")", args.toArray())) {
                    String target = strVal(row.get("target_id"));
                    String fileId = strVal(row.get("file_id"));
                    if (target != null && fileId != null) {
                        attachMap.computeIfAbsent(target, k -> new ArrayList<>()).add(fileId);
                    }
                }
                for (Map<String, Object> row : jdbcTemplate.queryForList(
                    "SELECT target_id, doc_id FROM wf_approval_log_doc"
                        + " WHERE log_uuid=? AND target_type='reply' AND target_id IN (" + marks + ")", args.toArray())) {
                    String target = strVal(row.get("target_id"));
                    String docId = strVal(row.get("doc_id"));
                    if (target != null && docId != null) docMap.computeIfAbsent(target, k -> new ArrayList<>()).add(docId);
                }
                for (Map<String, Object> row : jdbcTemplate.queryForList(
                    "SELECT target_id, related_inst_id FROM wf_approval_log_flow"
                        + " WHERE log_uuid=? AND target_type='reply' AND target_id IN (" + marks + ")", args.toArray())) {
                    String target = strVal(row.get("target_id"));
                    String relatedId = strVal(row.get("related_inst_id"));
                    if (target != null && relatedId != null) flowMap.computeIfAbsent(target, k -> new ArrayList<>()).add(relatedId);
                }
            } catch (Exception e) {
                log.warn("[流转意见] 读取回复关联失败: {}", e.getMessage());
            }
        }
        for (Map<String, Object> row : rows) {
            OpinionReplyVO vo = new OpinionReplyVO();
            vo.setId(longVal(row.get("id")));
            vo.setLogUuid(strVal(row.get("log_uuid")));
            vo.setParentReplyId(longVal(row.get("parent_reply_id")));
            vo.setReplyType(strVal(row.get("reply_type")));
            vo.setContent(strVal(row.get("content")));
            vo.setQuoteUuid(strVal(row.get("quote_uuid")));
            boolean anonymous = intVal(row.get("is_anonymous")) != null && intVal(row.get("is_anonymous")) == 1;
            vo.setIsAnonymous(anonymous);
            vo.setOperatorName(anonymous ? "讨论者" : userNameOf(longVal(row.get("operator")), users));
            vo.setOperateTime(dateVal(row.get("operate_time")));
            vo.setLikeCount(intVal(row.get("like_count")) == null ? 0 : intVal(row.get("like_count")));
            vo.setReplyCount(intVal(row.get("reply_count")) == null ? 0 : intVal(row.get("reply_count")));
            vo.setIsPinned(intVal(row.get("is_pinned")) != null && intVal(row.get("is_pinned")) == 1);
            String id = vo.getId() == null ? null : String.valueOf(vo.getId());
            if (id != null) {
                vo.setAtUserIds(atMap.getOrDefault(id, new ArrayList<>()));
                vo.setForwardUserIds(forwardMap.getOrDefault(id, new ArrayList<>()));
                vo.setAttachmentIds(attachMap.getOrDefault(id, new ArrayList<>()));
                vo.setDocIds(docMap.getOrDefault(id, new ArrayList<>()));
                vo.setRelatedInstIds(flowMap.getOrDefault(id, new ArrayList<>()));
            }
            vo.setSpeechAttachment(strVal(row.get("speech_attachment")));
            vo.setRemarkLocation(strVal(row.get("remark_location")));
            vo.setSignatureFileId(strVal(row.get("signature_file_id")));
            vo.setSealId(strVal(row.get("seal_id")));
            vo.setSealImg(strVal(row.get("seal_img")));
            if (currentUserId != null && vo.getId() != null) {
                List<Map<String, Object>> reactions = jdbcTemplate.queryForList(
                    "SELECT kind FROM wf_approval_log_reaction WHERE target_type='reply' AND target_id=? AND user_id=?",
                    String.valueOf(vo.getId()), currentUserId);
                for (Map<String, Object> reaction : reactions) {
                    String kind = strVal(reaction.get("kind"));
                    if ("like".equals(kind)) vo.setIsLiked(true);
                    if ("collect".equals(kind)) vo.setIsCollected(true);
                }
            }
            result.add(vo);
        }
        return result;
    }

    @Override
    public OpinionReplyVO addOpinionReply(String logUuid, OpinionPayloadDTO dto) {
        if (StringUtil.isBlank(logUuid) || dto == null || StringUtil.isBlank(dto.getContent())) {
            throw new ServiceException("回复内容不能为空");
        }
        String tenantId = TenantUtil.getTenantId();
        if (!StringUtil.isBlank(dto.getClientOpId())) {
            List<Map<String, Object>> done = jdbcTemplate.queryForList(
                "SELECT target_id FROM wf_approval_log_client_op WHERE tenant_id=? AND client_op_id=? AND target_type='reply'",
                tenantId, dto.getClientOpId());
            if (!done.isEmpty()) {
                Long oldId = longVal(done.get(0).get("target_id"));
                if (oldId != null) {
                    return opinionReplies(logUuid).stream().filter(r -> oldId.equals(r.getId())).findFirst().orElse(null);
                }
            }
        }
        List<Map<String, Object>> extRows = jdbcTemplate.queryForList(
            "SELECT inst_id FROM wf_approval_log_ext WHERE log_uuid=?", logUuid);
        if (extRows.isEmpty()) {
            throw new ServiceException("意见不存在");
        }
        Long instId = longVal(extRows.get(0).get("inst_id"));
        requireVisible(instId, "回复意见");
        String replyType = StringUtil.isBlank(dto.getReplyType()) ? "comment" : dto.getReplyType();
        // E9 口径：同一操作人对同一条意见的引用只允许一次，重复提交返回原引用而不是新建楼层。
        if ("quote".equals(replyType) && !StringUtil.isBlank(dto.getQuoteUuid())) {
            List<Map<String, Object>> quoted = jdbcTemplate.queryForList(
                "SELECT id FROM wf_approval_log_reply WHERE log_uuid=? AND quote_uuid=?"
                    + " AND operator=? AND reply_type='quote' ORDER BY id ASC LIMIT 1",
                logUuid, dto.getQuoteUuid(), WfAuthUtil.userId());
            if (!quoted.isEmpty()) {
                Long oldId = longVal(quoted.get(0).get("id"));
                if (oldId != null) {
                    List<Map<String, Object>> old = jdbcTemplate.queryForList("SELECT * FROM wf_approval_log_reply WHERE id=?", oldId);
                    List<OpinionReplyVO> built = buildOpinionReplyVOs(logUuid, old);
                    return built.isEmpty() ? null : built.get(0);
                }
            }
        }
        int anonymous = Boolean.TRUE.equals(dto.getAnonymous()) ? 1 : 0;
        org.springblade.workflow.dto.OpinionResourceDTO resource = dto.getOpinionResource();
        jdbcTemplate.update(
            "INSERT INTO wf_approval_log_reply(log_uuid, parent_reply_id, reply_type, content, quote_uuid, operator, operate_time, is_anonymous, tenant_id, client_op_id,"
                + " speech_attachment, remark_location, signature_file_id, seal_id, seal_img)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            logUuid, dto.getParentReplyId() == null ? 0 : dto.getParentReplyId(), replyType,
            dto.getContent(), dto.getQuoteUuid(),
            WfAuthUtil.userId(), new Date(), anonymous, tenantId, dto.getClientOpId(),
            resource == null ? null : resource.getSpeechAttachment(),
            resource == null ? null : resource.getRemarkLocation(),
            resource == null ? null : resource.getSignatureFileId(),
            resource == null ? null : resource.getSealId(),
            resource == null ? null : resource.getSealImg());
        Long id = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

        Set<Long> atUserIds = new HashSet<>();
        if (dto.getAtUserIds() != null) atUserIds.addAll(dto.getAtUserIds());
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("@(\\d+)").matcher(dto.getContent());
        while (m.find()) {
            try { atUserIds.add(Long.valueOf(m.group(1))); } catch (NumberFormatException ignored) { }
        }
        for (Long userId : atUserIds) {
            jdbcTemplate.update(
                "INSERT IGNORE INTO wf_approval_log_at(log_uuid, at_user_id, forward_resource, tenant_id, target_type, target_id)"
                    + " VALUES(?,?,?,?,?,?)",
                logUuid, userId, "at", tenantId, "reply", String.valueOf(id));
        }
        if (dto.getForwardUserIds() != null) {
            for (Long userId : dto.getForwardUserIds()) {
                jdbcTemplate.update(
                    "INSERT IGNORE INTO wf_approval_log_at(log_uuid, at_user_id, forward_resource, tenant_id, target_type, target_id)"
                        + " VALUES(?,?,?,?,?,?)",
                    logUuid, userId, "forward", tenantId, "reply", String.valueOf(id));
            }
        }
        List<Long> replyAttachmentIds = new ArrayList<>();
        if (dto.getAttachmentIds() != null) replyAttachmentIds.addAll(dto.getAttachmentIds());
        if (resource != null && resource.getAttachmentIds() != null) replyAttachmentIds.addAll(resource.getAttachmentIds());
        for (Long fileId : replyAttachmentIds) {
            jdbcTemplate.update(
                "INSERT IGNORE INTO wf_approval_log_attach(log_uuid, file_id, tenant_id, target_type, target_id)"
                    + " VALUES(?,?,?,?,?)",
                logUuid, fileId, tenantId, "reply", String.valueOf(id));
        }
        if (resource != null && resource.getDocIds() != null) {
            for (Long docId : resource.getDocIds()) {
                jdbcTemplate.update(
                    "INSERT IGNORE INTO wf_approval_log_doc(log_uuid, doc_id, tenant_id, target_type, target_id) VALUES(?,?,?,?,?)",
                    logUuid, docId, tenantId, "reply", String.valueOf(id));
            }
        }
        if (resource != null && resource.getRelatedInstIds() != null) {
            for (Long relatedId : resource.getRelatedInstIds()) {
                jdbcTemplate.update(
                    "INSERT IGNORE INTO wf_approval_log_flow(log_uuid, related_inst_id, relation, tenant_id, target_type, target_id) VALUES(?,?,?,?,?,?)",
                    logUuid, relatedId, "main", tenantId, "reply", String.valueOf(id));
            }
        }
        if (resource != null && resource.getSignatureFileId() != null) {
            jdbcTemplate.update(
                "INSERT INTO wf_approval_log_sign(log_uuid, sign_type, file_id, tenant_id, target_type, target_id) VALUES(?,?,?,?,?,?)",
                logUuid, "handwritten", resource.getSignatureFileId(), tenantId, "reply", String.valueOf(id));
        }
        if (resource != null && (resource.getSealId() != null || !StringUtil.isBlank(resource.getSealImg()))) {
            jdbcTemplate.update(
                "INSERT INTO wf_approval_log_sign(log_uuid, sign_type, seal_id, seal_img, tenant_id, target_type, target_id) VALUES(?,?,?,?,?,?,?)",
                logUuid, "eseal", resource.getSealId(), resource.getSealImg(), tenantId, "reply", String.valueOf(id));
        }
        if (dto.getParentReplyId() != null) {
            jdbcTemplate.update("UPDATE wf_approval_log_reply SET reply_count=reply_count+1 WHERE id=?", dto.getParentReplyId());
        }
        if (!StringUtil.isBlank(dto.getClientOpId())) {
            try {
                jdbcTemplate.update(
                    "INSERT INTO wf_approval_log_client_op(client_op_id, log_uuid, tenant_id, target_type, target_id) VALUES(?,?,?,?,?)",
                    dto.getClientOpId(), logUuid, tenantId, "reply", String.valueOf(id));
            } catch (DuplicateKeyException ignored) {
                // 并发重复提交：保留数据库已有的第一条，不重复写业务关联
            }
        }
        if (id == null) return null;
        List<Map<String, Object>> created = jdbcTemplate.queryForList(
            "SELECT * FROM wf_approval_log_reply WHERE id=?", id);
        List<OpinionReplyVO> built = buildOpinionReplyVOs(logUuid, created);
        return built.isEmpty() ? null : built.get(0);
    }

    @Override
    public Boolean setOpinionReaction(String targetType, String targetId, String kind, boolean on) {
        if (!java.util.Arrays.asList("like", "collect", "pin").contains(kind)) {
            throw new ServiceException("不支持的操作类型");
        }
        Long userId = WfAuthUtil.userId();
        if (on) {
            jdbcTemplate.update(
                "INSERT IGNORE INTO wf_approval_log_reaction(target_type, target_id, user_id, kind, tenant_id) VALUES(?,?,?,?,?)",
                targetType, targetId, userId, kind, TenantUtil.getTenantId());
            if ("pin".equals(kind)) {
                if ("reply".equals(targetType)) {
                    jdbcTemplate.update("UPDATE wf_approval_log_reply SET is_pinned=1 WHERE id=?", Long.valueOf(targetId));
                } else if ("log".equals(targetType)) {
                    jdbcTemplate.update("UPDATE wf_approval_log_ext SET is_pinned=1 WHERE log_uuid=?", targetId);
                }
            }
        } else {
            jdbcTemplate.update(
                "DELETE FROM wf_approval_log_reaction WHERE target_type=? AND target_id=? AND user_id=? AND kind=?",
                targetType, targetId, userId, kind);
            if ("pin".equals(kind)) {
                if ("reply".equals(targetType)) {
                    jdbcTemplate.update("UPDATE wf_approval_log_reply SET is_pinned=0 WHERE id=?", Long.valueOf(targetId));
                } else if ("log".equals(targetType)) {
                    jdbcTemplate.update("UPDATE wf_approval_log_ext SET is_pinned=0 WHERE log_uuid=?", targetId);
                }
            }
        }
        return on;
    }

    private Long longVal(Object value) {
        if (value == null) return null;
        if (value instanceof Number) return ((Number) value).longValue();
        try {
            return Long.valueOf(String.valueOf(value));
        } catch (Exception e) {
            return null;
        }
    }

    private Date dateVal(Object value) {
        if (value == null) return null;
        if (value instanceof Date) return (Date) value;
        if (value instanceof java.time.LocalDateTime) {
            return Date.from(((java.time.LocalDateTime) value).atZone(java.time.ZoneId.systemDefault()).toInstant());
        }
        if (value instanceof java.time.LocalDate) {
            return Date.from(((java.time.LocalDate) value).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant());
        }
        if (value instanceof CharSequence) {
            String text = value.toString().trim();
            if (text.isEmpty()) return null;
            try {
                return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse(text);
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    /** 逐条意见可见人：表中无记录=不额外限制；有记录时按白名单收口，管理员豁免。 */
    private void filterOpinionByViewUsers(List<ApprovalLogVO> result) {
        if (WfAuthUtil.isAdmin() || result == null || result.isEmpty()) {
            return;
        }
        List<String> uuids = result.stream()
            .map(ApprovalLogVO::getLogUuid)
            .filter(u -> u != null && !u.isEmpty())
            .distinct()
            .collect(Collectors.toList());
        if (uuids.isEmpty()) {
            return;
        }
        String marks = String.join(",", Collections.nCopies(uuids.size(), "?"));
        try {
            List<Map<String, Object>> restrictedRows = jdbcTemplate.queryForList(
                "SELECT DISTINCT log_uuid FROM wf_approval_log_view_user WHERE log_uuid IN (" + marks + ")",
                uuids.toArray());
            if (restrictedRows.isEmpty()) {
                return;
            }
            Set<String> restricted = restrictedRows.stream()
                .map(r -> strVal(r.get("log_uuid")))
                .filter(v -> v != null)
                .collect(Collectors.toSet());
            Long userId = WfAuthUtil.userId();
            List<Object> args = new ArrayList<>(uuids);
            args.add(userId);
            List<Map<String, Object>> allowedRows = jdbcTemplate.queryForList(
                "SELECT DISTINCT log_uuid FROM wf_approval_log_view_user WHERE log_uuid IN (" + marks + ")"
                    + " AND (user_id = ? OR user_id = -1)",
                args.toArray());
            Set<String> allowed = allowedRows.stream()
                .map(r -> strVal(r.get("log_uuid")))
                .filter(v -> v != null)
                .collect(Collectors.toSet());
            result.removeIf(vo -> vo.getLogUuid() != null
                && restricted.contains(vo.getLogUuid())
                && !allowed.contains(vo.getLogUuid()));
        } catch (Exception e) {
            log.warn("[流转意见] 读取逐条可见人失败，按不限制处理: {}", e.getMessage());
        }
    }

    /** 批量填充 E9 流转意见扩展字段，避免逐条查询。 */
    private void fillOpinionExt(List<ApprovalLogVO> result) {
        if (result == null || result.isEmpty()) {
            return;
        }
        // E9 卡片互动字段必须先给确定值：历史意见没有 logUuid，会提前返回，
        // 若在这里不初始化，前端会拿到 null（被全局序列化成 -1）。
        for (ApprovalLogVO vo : result) {
            vo.setReplyCount(0);
            vo.setLikeCount(0);
            vo.setIsLiked(false);
            vo.setIsCollected(false);
            vo.setIsPinned(false);
        }
        List<String> uuids = result.stream()
            .map(ApprovalLogVO::getLogUuid)
            .filter(u -> u != null && !u.isEmpty())
            .distinct()
            .collect(Collectors.toList());
        if (uuids.isEmpty()) {
            return;
        }
        String marks = String.join(",", Collections.nCopies(uuids.size(), "?"));
        Map<String, Map<String, Object>> extMap = new HashMap<>();
        try {
            for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT * FROM wf_approval_log_ext WHERE log_uuid IN (" + marks + ")", uuids.toArray())) {
                extMap.put(String.valueOf(row.get("log_uuid")), row);
            }
        } catch (Exception e) {
            log.warn("[流转意见] 读取扩展表失败，沿用基础字段: {}", e.getMessage());
            return;
        }

        Map<String, List<String>> attachMap = queryOpinionRelation("wf_approval_log_attach", "file_id", uuids, marks);
        Map<String, List<String>> docMap = queryOpinionRelation("wf_approval_log_doc", "doc_id", uuids, marks);
        Map<String, List<String>> flowMap = queryOpinionRelation("wf_approval_log_flow", "related_inst_id", uuids, marks);
        Map<String, List<String>> mentionMap = queryOpinionRelation("wf_approval_log_at", "at_user_id", uuids, marks);

        Map<String, Integer> replyCounts = new HashMap<>();
        Map<String, Integer> likeCounts = new HashMap<>();
        Map<String, Set<String>> myReactions = new HashMap<>();
        Long currentUserId = WfAuthUtil.userId();
        try {
            for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT log_uuid, COUNT(*) AS c FROM wf_approval_log_reply WHERE log_uuid IN (" + marks + ") GROUP BY log_uuid",
                uuids.toArray())) {
                replyCounts.put(strVal(row.get("log_uuid")), intVal(row.get("c")));
            }
            for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT target_id, COUNT(*) AS c FROM wf_approval_log_reaction WHERE target_type='log' AND kind='like'"
                    + " AND target_id IN (" + marks + ") GROUP BY target_id", uuids.toArray())) {
                likeCounts.put(strVal(row.get("target_id")), intVal(row.get("c")));
            }
            if (currentUserId != null) {
                List<Object> reactionArgs = new ArrayList<>(uuids);
                reactionArgs.add(currentUserId);
                for (Map<String, Object> row : jdbcTemplate.queryForList(
                    "SELECT target_id, kind FROM wf_approval_log_reaction WHERE target_type='log'"
                        + " AND target_id IN (" + marks + ") AND user_id=?", reactionArgs.toArray())) {
                    String target = strVal(row.get("target_id"));
                    String kind = strVal(row.get("kind"));
                    if (target != null && kind != null) {
                        myReactions.computeIfAbsent(target, k -> new HashSet<>()).add(kind);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[流转意见] 读取回复/互动统计失败，按0处理: {}", e.getMessage());
        }

        for (ApprovalLogVO vo : result) {
            String uuid = vo.getLogUuid();
            if (uuid == null) {
                continue;
            }
            Map<String, Object> row = extMap.get(uuid);
            if (row != null) {
                vo.setRemarkQuote(strVal(row.get("remark_quote")));
                vo.setFullTextAnnotation(strVal(row.get("fulltext_annotation")));
                vo.setSpeechAttachment(strVal(row.get("speech_attachment")));
                vo.setRemarkLocation(strVal(row.get("remark_location")));
                vo.setSignSource(strVal(row.get("sign_source")));
                vo.setClientIp(strVal(row.get("client_ip")));
                vo.setOperatorDept(strVal(row.get("operator_dept")));
                vo.setOperatorSub(strVal(row.get("operator_sub")));
                vo.setOperatorJob(strVal(row.get("operator_job")));
                vo.setSecLevel(intVal(row.get("sec_level")));
                vo.setReceiverSnapshot(strVal(row.get("receiver_snapshot")));
                String flowType = strVal(row.get("flow_type"));
                // main 是缺省分类，不覆盖运行时聚合标记的 sub/parallel。
                if ("sub".equals(flowType) || "parallel".equals(flowType)) {
                    vo.setFlowType(flowType);
                }
                String extParent = strVal(row.get("parent_inst_id"));
                if (extParent != null) vo.setParentInstId(extParent);
                String extGroup = strVal(row.get("parallel_group"));
                if (extGroup != null) vo.setParallelGroup(extGroup);
                int handwriting = intVal(row.get("has_handwriting")) == null ? 0 : intVal(row.get("has_handwriting"));
                int eseal = intVal(row.get("has_eseal")) == null ? 0 : intVal(row.get("has_eseal"));
                vo.setHasSignature(handwriting == 1 || eseal == 1);
            }
            vo.setAttachmentIds(attachMap.getOrDefault(uuid, new ArrayList<>()));
            vo.setDocIds(docMap.getOrDefault(uuid, new ArrayList<>()));
            vo.setRelatedInstIds(flowMap.getOrDefault(uuid, new ArrayList<>()));
            List<String> mentions = mentionMap.getOrDefault(uuid, new ArrayList<>());
            if (mentions.isEmpty() && vo.getOpinion() != null) {
                Matcher matcher = Pattern.compile("@(\\d+)").matcher(vo.getOpinion());
                while (matcher.find()) {
                    mentions.add(matcher.group(1));
                }
            }
            vo.setMentionUserIds(mentions);
            vo.setReplyCount(replyCounts.getOrDefault(uuid, 0));
            vo.setLikeCount(likeCounts.getOrDefault(uuid, 0));
            Set<String> reactions = myReactions.getOrDefault(uuid, new HashSet<>());
            vo.setIsLiked(reactions.contains("like"));
            vo.setIsCollected(reactions.contains("collect"));
            // E9 口径：置顶是全局状态，不按当前用户区分。
            vo.setIsPinned(row != null && intVal(row.get("is_pinned")) != null && intVal(row.get("is_pinned")) == 1);
        }
    }

    private Map<String, List<String>> queryOpinionRelation(String table, String column,
                                                            List<String> uuids, String marks) {
        Map<String, List<String>> result = new HashMap<>();
        try {
            String sql = "SELECT log_uuid, " + column + " AS v FROM " + table
                + " WHERE log_uuid IN (" + marks + ")";
            for (Map<String, Object> row : jdbcTemplate.queryForList(sql, uuids.toArray())) {
                String uuid = strVal(row.get("log_uuid"));
                String value = strVal(row.get("v"));
                if (uuid != null && value != null) {
                    result.computeIfAbsent(uuid, k -> new ArrayList<>()).add(value);
                }
            }
        } catch (Exception e) {
            log.warn("[流转意见] 读取关系表 {} 失败，按空处理: {}", table, e.getMessage());
        }
        return result;
    }

    private String strVal(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Integer intVal(Object value) {
        if (value == null) return null;
        if (value instanceof Number) return ((Number) value).intValue();
        try {
            return Integer.valueOf(String.valueOf(value));
        } catch (Exception e) {
            return null;
        }
    }

    /** E9 风格流转意见需要的操作中文名；未知类型原样返回，便于前端降级展示。 */
    private String logTypeName(String logType) {
        if (logType == null) {
            return "操作";
        }
        switch (logType) {
            case "0":
                return "通过";
            case "2":
                return "提交";
            case "3":
                return "退回";
            case "7":
                return "转发";
            case "9":
                return "批注";
            case "a":
                return "意见征询";
            case "b":
                return "回复";
            case "h":
                return "转办";
            case "s":
                return "督办";
            case "t":
                return "抄送";
            case "w":
                return "抄送收回";
            case "y":
                return "批示";
            case "e":
                return "强制归档";
            case "event":
                return "系统事件";
            default:
                return logType;
        }
    }

    /**
     * 补一条「归档」流转记录（<b>读侧合成，不写库</b>）。
     *
     * <p><b>为什么补</b>：归档节点是 endEvent、引擎不会为它生成待办，因此也不会有审批记录 ——
     * 实例走完最后一步后，流转意见里只剩最后一个审批节点的记录，看不到「归档」这一步；
     * 而流程图 / 节点信息是按设计态把归档节点画出来的（还带节点信息里配置的操作者），
     * 两边对不上（实测反馈：测试跑完后流转意见没有归档节点信息，流程图却有归档节点的人员）。
     * 这里用实例真实的 {@code end_time} 与「最后一条真实记录的操作人」合成一条只读记录，
     * 让流转意见与流程图口径一致。</p>
     *
     * <p><b>为什么不落库</b>：归档不是某个人的审批动作，写进 {@code wf_approval_log} 会污染
     * 「正常流转仅认定 提交(2)/通过(0)」的统计口径；且读侧合成能让<b>历史实例立刻可见</b>，
     * 不需要回刷数据。</p>
     */
    private void appendArchiveRecord(WfInstance inst, List<ApprovalLogVO> result) {
        if (inst == null || inst.getStatus() == null
            || inst.getStatus() != WfInstance.STATUS_APPROVED || result.isEmpty()) {
            return;
        }
        String archiveKey = null;
        String archiveName = null;
        for (WfProcessNode n : loadNodes(inst.getDefId())) {
            if (n == null) {
                continue;
            }
            if (n.getNodeType() != null && n.getNodeType() == 3 && n.getNodeKey() != null) {
                archiveKey = n.getNodeKey();
                archiveName = (n.getNodeName() != null && !n.getNodeName().trim().isEmpty())
                    ? n.getNodeName().trim() : "归档";
                break;
            }
        }
        if (archiveKey == null) {
            return;
        }
        for (ApprovalLogVO vo : result) {
            if (archiveKey.equals(vo.getNodeKey())) {
                return; // 已有真实归档记录（个别流程会在归档节点留痕）则不重复补
            }
        }
        ApprovalLogVO last = result.get(result.size() - 1);
        ApprovalLogVO vo = new ApprovalLogVO();
        vo.setNodeKey(archiveKey);
        vo.setNodeName(archiveName);
        // 归档人：优先按归档节点配置的操作者解析（典型为 opType=17 创建人本人 → 发起人），
        // 与归档节点上一节点的「接收人」口径一致；解析不到时退回最后一条真实记录的操作人。
        Long archiveOperator = last.getOperator();
        try {
            Long starter = inst.getStarter() != null ? inst.getStarter() : last.getOperator();
            List<Long> ids = operatorResolver.resolve(
                inst.getDefId(), archiveKey, inst.getId(), starter, starter);
            if (ids != null && !ids.isEmpty()) {
                archiveOperator = ids.get(0);
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 解析归档节点操作者失败，退回最后办理人. instId={}, nodeKey={}, {}",
                inst.getId(), archiveKey, e.getMessage());
        }
        vo.setOperator(archiveOperator);
        vo.setLogType(WfApprovalLog.LOG_APPROVE);
        vo.setLogTypeName("归档");
        vo.setFlowType("main");
        vo.setHasSignature(false);
        // 归档时间：优先实例 end_time；读源=act 时 loadInstance 返回的 stub 不带 end_time，
        // 退化为「最后一条真实记录的时间」——归档紧接其后发生，取值仍真实且可用。
        vo.setOperateTime(inst.getEndTime() != null ? inst.getEndTime() : last.getOperateTime());
        vo.setNextHandlerIds("");
        result.add(vo);
    }

    /**
     * 审批日志读源=act：从原生 ACT_HI_COMMENT 还原（{@code syncCommentToEngine} 把 nodeKey/operator/opinion
     * 编码进 MESSAGE_，TYPE_ 保留 logType）。前置：须开启 {@code blade.workflow.approval-comment.enabled}
     * 双写且历史评论已回填，否则仅见双写开启后的记录（旧 wf_approval_log 不自动同步）。
     */
    /**
     * 读取当前实例关联的主流程/子流程/平行流程意见。
     *
     * <p>权限按 E9 口径挂在触发子流程的主流程节点上（isread/isreadMainwf/isreadParallelwf），
     * 管理员豁免；节点白名单为空表示全部节点可见。</p>
     */
    private List<WfApprovalLog> readRelatedApprovalLogs(Long instId) {
        Map<Long, String[]> related = new LinkedHashMap<>();
        try {
            for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT main_inst_id, sub_inst_id, main_node_key FROM wf_subflow_request WHERE main_inst_id=? AND is_deleted=0",
                instId)) {
                Object sub = row.get("sub_inst_id");
                Object main = row.get("main_inst_id");
                if (sub != null && !String.valueOf(sub).equals(String.valueOf(instId))) {
                    related.put(((Number) sub).longValue(), new String[]{
                        "sub", String.valueOf(main), String.valueOf(main), strVal(row.get("main_node_key"))});
                }
            }
            List<Map<String, Object>> parents = jdbcTemplate.queryForList(
                "SELECT main_inst_id, main_node_key FROM wf_subflow_request WHERE sub_inst_id=? AND is_deleted=0 LIMIT 1",
                instId);
            if (!parents.isEmpty() && parents.get(0).get("main_inst_id") != null) {
                Long mainInstId = ((Number) parents.get(0).get("main_inst_id")).longValue();
                String mainNodeKey = strVal(parents.get(0).get("main_node_key"));
                related.put(mainInstId, new String[]{"main", null, null, mainNodeKey});
                for (Map<String, Object> row : jdbcTemplate.queryForList(
                    "SELECT sub_inst_id, main_node_key FROM wf_subflow_request WHERE main_inst_id=? AND is_deleted=0",
                    mainInstId)) {
                    Object sub = row.get("sub_inst_id");
                    if (sub == null || String.valueOf(sub).equals(String.valueOf(instId))) continue;
                    related.put(((Number) sub).longValue(), new String[]{
                        "parallel", String.valueOf(mainInstId), String.valueOf(mainInstId),
                        strVal(row.get("main_node_key"))});
                }
            }
        } catch (Exception e) {
            log.warn("[流转意见] 读取主子流程关系失败，按当前实例意见返回: {}", e.getMessage());
            return new ArrayList<>();
        }

        List<WfApprovalLog> result = new ArrayList<>();
        for (Map.Entry<Long, String[]> entry : related.entrySet()) {
            WfInstance relatedInst = loadInstance(entry.getKey());
            if (relatedInst == null || !canVisible(relatedInst)) continue;
            String[] meta = entry.getValue();
            String flowType = meta[0];
            Long mainInstId = "main".equals(flowType) ? entry.getKey() : longVal(meta[1]);
            String mainNodeKey = meta[3];
            WfInstance mainInst = mainInstId == null ? null : loadInstance(mainInstId);
            WfProcessNode configNode = (mainInst == null || mainNodeKey == null || mainNodeKey.isEmpty())
                ? null : loadNodeReadOnly(mainInst.getDefId(), mainNodeKey);
            if (!canReadRelatedFlow(configNode, flowType)) continue;

            List<WfApprovalLog> relatedLogs = actRead() ? readApprovalLogsFromAct(relatedInst)
                : logMapper.selectList(Wrappers.<WfApprovalLog>lambdaQuery()
                    .eq(WfApprovalLog::getInstId, entry.getKey())
                    .orderByAsc(WfApprovalLog::getOperateTime));
            for (WfApprovalLog l : relatedLogs) {
                if (!canReadRelatedNode(configNode, flowType, l.getNodeKey())) continue;
                l.setFlowType(flowType);
                l.setParentInstId(meta[1]);
                l.setParallelGroup(meta[2]);
                result.add(l);
            }
        }
        return result;
    }

    private boolean canReadRelatedFlow(WfProcessNode configNode, String flowType) {
        if (WfAuthUtil.isAdmin()) return true;
        if (configNode == null) return false;
        if ("sub".equals(flowType)) return WfNodeSettingsUtil.subflowReadChildWf(configNode) == 1;
        if ("main".equals(flowType)) return WfNodeSettingsUtil.subflowReadMainWf(configNode) == 1;
        if ("parallel".equals(flowType)) return WfNodeSettingsUtil.subflowReadParallelWf(configNode) == 1;
        return false;
    }

    private boolean canReadRelatedNode(WfProcessNode configNode, String flowType, String nodeKey) {
        if (WfAuthUtil.isAdmin() || configNode == null || nodeKey == null) return true;
        List<String> nodes;
        if ("sub".equals(flowType)) nodes = WfNodeSettingsUtil.subflowReadChildWfNodes(configNode);
        else if ("main".equals(flowType)) nodes = WfNodeSettingsUtil.subflowReadMainWfNodes(configNode);
        else if ("parallel".equals(flowType)) nodes = WfNodeSettingsUtil.subflowReadParallelWfNodes(configNode);
        else nodes = new ArrayList<>();
        return nodes == null || nodes.isEmpty() || nodes.contains(nodeKey);
    }

    private List<WfApprovalLog> readApprovalLogsFromAct(WfInstance inst) {
        return actLogReader.readFromAct(inst.getEngineInstId(), inst.getId());
    }

    /**
     * 兼容保留：委托到 {@link WfApprovalLogActReader#parseActComment}（与写侧对称，单一契约源）。
     * 解析失败（非本模块写入的评论 / 格式异常）返回 null，由调用方跳过，避免污染流转意见。
     */
    static WfApprovalLog parseActComment(String message, String type, Date time) {
        return WfApprovalLogActReader.parseActComment(message, type, time);
    }

    /**
     * 解析节点的签批方式（{@link #SIGN_ANY 或签} / {@link #SIGN_ALL 会签} / {@link #SIGN_SEQUENCE 依次}）。
     *
     * <p>与 {@code WfTaskServiceImpl#resolveSignOrder} 同口径：节点级
     * {@code wf_process_node.sign_order} 与操作组级 {@code wf_node_operator.sign_order} 两层取更严格者
     * —— 「节点信息 → 操作者 → 添加操作组」里选的会签/依次只写 wf_node_operator，节点级往往仍是默认 0。</p>
     */
    private int resolveSignOrder(WfProcessNode node) {
        int nodeLevel = (node == null || node.getSignOrder() == null) ? SIGN_ANY : node.getSignOrder();
        boolean all = nodeLevel == SIGN_ALL;
        boolean sequence = nodeLevel == SIGN_SEQUENCE;
        if (node != null && node.getId() != null) {
            // wf_ 源：节点来自 wf_process_node，id 非空，按 nodeId 读操作组签序
            List<WfNodeOperator> ops = operatorMapper.selectList(Wrappers.<WfNodeOperator>lambdaQuery()
                .eq(WfNodeOperator::getNodeId, node.getId()));
            if (ops != null) {
                for (WfNodeOperator op : ops) {
                    Integer so = op.getSignOrder();
                    if (so == null) {
                        continue;
                    }
                    if (so == SIGN_ALL) {
                        all = true;
                    } else if (so == SIGN_SEQUENCE) {
                        sequence = true;
                    }
                }
            }
        } else if (node != null && definitionFromBpmn) {
            // T-10 B4 #4：BPMN 源 node.id 恒为 null，旧逻辑 node.getId()!=null 分支永远不进
            // → 操作组级会签/依次被静默丢失。改为按 nodeKey 从 BPMN 扩展读取操作者签序（修复 bug）
            // 2026-11-22 补 node!=null：定义已删的历史实例在 act 读源下仍能加载，但节点表已空，
            // nodeMap.get() 返回 null；此前直接 node.getDefId() 触发 NPE 使 /instance/{id}/logs 500。
            try {
                List<BpmnExtensionUtil.WfOperatorExt> ops = bpmnReader.operators(node.getDefId(), node.getNodeKey());
                if (ops != null) {
                    for (BpmnExtensionUtil.WfOperatorExt op : ops) {
                        Integer so = parseSignOrder(op.signOrder);
                        if (so == null) {
                            continue;
                        }
                        if (so == SIGN_ALL) {
                            all = true;
                        } else if (so == SIGN_SEQUENCE) {
                            sequence = true;
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[blade-workflow] 解析操作组级签序(BPMN)失败，忽略. nodeKey={}", node.getNodeKey(), e);
            }
        }
        if (all) {
            return SIGN_ALL;
        }
        return sequence ? SIGN_SEQUENCE : SIGN_ANY;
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

    /** 解析节点配置的办理人（部门/角色/人员/创建人等展开为用户ID）；异常返回空，不影响流转记录展示 */
    private List<Long> resolveHandlers(Long defId, String nodeKey, Long instId, Long starter, Long currentOperator) {
        try {
            List<Long> ids = operatorResolver.resolve(defId, nodeKey, instId, starter, currentOperator);
            return ids == null ? List.of() : ids;
        } catch (Exception e) {
            log.warn("[blade-workflow] 解析节点办理人失败，已跳过. nodeKey={}", nodeKey, e);
            return List.of();
        }
    }

    @Override
    public String snapshot(Long instId, String nodeKey) {
        // 记录级鉴权：快照是业务单据的完整字段值，只有参与人/管理员能取
        requireVisible(instId, "查看表单快照");
        WfFormSnapshot snap = snapshotMapper.selectOne(Wrappers.<WfFormSnapshot>lambdaQuery()
            .eq(WfFormSnapshot::getInstId, instId)
            .eq(WfFormSnapshot::getNodeKey, nodeKey)
            .orderByDesc(WfFormSnapshot::getCreateTime)
            .last("LIMIT 1"));
        return snap == null ? null : snap.getDataJson();
    }

    /**
     * 界面新鲜度复检：识别「流程已回退 / 被他人流转 / 已归档撤回，但界面仍显示原节点」。
     *
     * <p>判定顺序（先粗后细）：</p>
     * <ol>
     *   <li>实例存在性 + 记录级鉴权（与 detail 同口径；实例已删除会抛「流程实例不存在」）；</li>
     *   <li>实例已终结（归档 / 不通过 / 撤回撤销）→ 过期；</li>
     *   <li>界面节点是否仍是活动节点 → 否则过期（典型：回退后当前节点已变，界面仍停在原节点）。</li>
     * </ol>
     *
     * <p>⚠️ 第 3 步不能简化为「界面节点 == 实例当前节点」：并行网关分叉后
     * {@code current_node_key} 只记其中一条分支的节点，另一条分支上的合法办理会被误判。
     * 故叠加「该节点上仍有待办任务」兜底，保证并行 / 会签 / 依次审批不误报。</p>
     */
    @Override
    public InstanceFreshVO fresh(Long instId, String nodeKey, Long taskId) {
        InstanceFreshVO vo = new InstanceFreshVO();
        vo.setInstanceId(instId);
        if (instId == null) {
            vo.setExists(false);
            vo.setNodeActive(false);
            vo.setStale(true);
            vo.setStaleReason("缺少流程实例参数，无法确认流程状态，请刷新页面后重试");
            return vo;
        }
        // 记录级鉴权（含存在性）：实例已删除时会抛「流程实例不存在」，前端据此判定本页失效
        WfInstance inst = requireVisible(instId, "复检流程状态");

        Integer status = inst.getStatus();
        vo.setExists(true);
        vo.setInstanceStatus(status);
        vo.setCurrentNodeKey(inst.getCurrentNodeKey());
        vo.setCurrentNodeName(nodeNameOf(inst.getDefId(), inst.getCurrentNodeKey()));

        // 界面所在节点：显式入参 > 界面持有的任务所属节点 > 实例当前节点
        String uiNodeKey = (nodeKey != null && !nodeKey.isEmpty()) ? nodeKey : null;
        if (uiNodeKey == null && taskId != null) {
            // ★ taskId 可能是 bizTaskId（办理页）也可能是引擎 Task.getId()（消息中心/审批页链接）。
            // 旧代码在 act 读源下直接 findNodeKeyByBizIdFromAct(taskId) 用 queryForObject，
            // 传引擎 ID 时查 0 行抛 EmptyResultDataAccessException → fresh 500、渲染包为空、
            // 办理页菜单与另一条 URL 不一致。改用双模式 resolver，与 requireTodoTask 同口径。
            WfTask uiTask = taskBizResolver.resolve(taskId);
            if (uiTask != null && uiTask.getNodeKey() != null && !uiTask.getNodeKey().isEmpty()) {
                uiNodeKey = uiTask.getNodeKey();
            }
        }
        boolean uiNodeKnown = uiNodeKey != null && !uiNodeKey.isEmpty();
        if (!uiNodeKnown) {
            uiNodeKey = inst.getCurrentNodeKey();
        }
        vo.setNodeKey(uiNodeKey);
        vo.setNodeName(nodeNameOf(inst.getDefId(), uiNodeKey));

        // ① 实例已终结：界面无论停在哪个节点都已失效（归档页只应只读查看，不应再办理）
        //    ⚠️ 与「归档复活」的耦合：本判定按 status 走，而归档实例被「强制收回 / 监控回退」复活后
        //    status 会被翻回 RUNNING(0)、current_node_key 置为复活落点，并由 advance 在该节点生成 TODO 待办
        //    → 本分支自然不再命中，页面即可正常保存与办理。故「归档→收回」的翻转无需在此额外放行，
        //    判定键保持 status 不变（不得放宽 REJECTED / CANCELED 的拒绝）。
        if (status != null && (status == WfInstance.STATUS_APPROVED
            || status == WfInstance.STATUS_REJECTED || status == WfInstance.STATUS_CANCELED)) {
            vo.setNodeActive(false);
            vo.setStale(true);
            vo.setStaleReason("该流程已" + terminalText(status)
                + "，本页显示的是过期状态，请刷新页面查看最新结果");
            return vo;
        }

        // ② 草稿态（发起页续填）：实例未进引擎，不存在「节点已流转」，仅存在性有效
        if (status != null && status == WfInstance.STATUS_DRAFT) {
            vo.setNodeActive(true);
            vo.setStale(false);
            return vo;
        }

        // ②.5 界面持有的任务已办结（提交/退回/转办后在旧页签、未刷新的列表里再次打开）：
        //     这不是「界面太久没刷新」——刷新也回不到可办理状态，只能从「待办」打开最新任务。
        //     提示必须与此区分，否则用户会照着「请刷新」反复操作却毫无变化。
        if (taskId != null) {
            // 同样用双模式解析：引擎 ID 传进来时不能再按 bizTaskId countOne（会误判为"已办结"）
            WfTask uiTask = taskBizResolver.resolve(taskId);
            boolean uiTaskDone = uiTask != null
                && !Integer.valueOf(WfTask.STATUS_TODO).equals(uiTask.getStatus());
            if (uiTaskDone) {
                String curText = (vo.getCurrentNodeName() == null || vo.getCurrentNodeName().isEmpty())
                    ? "" : "，流程当前节点为「" + vo.getCurrentNodeName() + "」";
                vo.setNodeActive(false);
                vo.setStale(true);
                vo.setStaleReason("该任务已办结（已提交/退回/转办），本页仅可查看历史内容" + curText
                    + "；请在「待办」中打开最新任务办理");
                return vo;
            }
        }

        // ③ 界面节点是否仍是活动节点（并行分支安全）
        boolean nodeActive = !uiNodeKnown || isNodeStillActive(inst, uiNodeKey);
        vo.setNodeActive(nodeActive);
        if (nodeActive) {
            vo.setStale(false);
            return vo;
        }

        String cur = inst.getCurrentNodeKey();
        String curText = (cur == null || cur.isEmpty())
            ? "" : (cur.equals(vo.getCurrentNodeName()) ? "「" + cur + "」" : "「" + vo.getCurrentNodeName() + "」");
        vo.setStale(true);
        vo.setStaleReason("流程已不在「" + vo.getNodeName() + "」节点"
            + "（可能已被退回或被他人流转），"
            + (curText.isEmpty() ? "该流程已结束" : "当前节点为" + curText)
            + "，本页数据已过期，请刷新页面后重新操作");
        return vo;
    }

    /**
     * 界面节点是否仍是该实例的活动节点。
     *
     * <p>口径：等于实例当前节点，或该节点上仍有待办（{@code wf_task.status=0}）任务。
     * 后一条是并行网关分叉场景的关键——否则另一条分支上的合法页面会被误判为过期。</p>
     */
    private boolean isNodeStillActive(WfInstance inst, String uiNodeKey) {
        if (uiNodeKey == null || uiNodeKey.isEmpty()) {
            return true; // 判定不出来就不误报
        }
        if (uiNodeKey.equals(inst.getCurrentNodeKey())) {
            return true;
        }
        if (taskActReader.actRead() && inst.getEngineInstId() != null) {
            // 读源=act：并行分支安全——该节点在 ACT_RU_TASK 仍有待办即活动
            return taskActReader.countActiveNodeTasksFromAct(inst.getEngineInstId(), uiNodeKey) > 0;
        }
        Long todo = taskMapper.selectCount(Wrappers.<WfTask>lambdaQuery()
            .eq(WfTask::getInstId, inst.getId())
            .eq(WfTask::getNodeKey, uiNodeKey)
            .eq(WfTask::getStatus, WfTask.STATUS_TODO));
        return todo != null && todo > 0;
    }

    /** 节点Key → 节点名称（查不到或异常时回退节点Key，复检路径绝不因此抛错） */
    private String nodeNameOf(Long defId, String nodeKey) {
        if (defId == null || nodeKey == null || nodeKey.isEmpty()) {
            return nodeKey;
        }
        try {
            // T-10 B4：经 gated loadNodeReadOnly（definitionFromBpmn 走 BPMN、retirement 关时回退 wf_process_node）
            WfProcessNode node = loadNodeReadOnly(defId, nodeKey);
            return (node != null && node.getNodeName() != null && !node.getNodeName().isEmpty())
                ? node.getNodeName() : nodeKey;
        } catch (Exception e) {
            log.warn("[blade-workflow] 复检取节点名称失败，回退节点Key. defId={}, nodeKey={}", defId, nodeKey, e);
            return nodeKey;
        }
    }

    /** 终结状态的中文表述（复检提示语用） */
    private String terminalText(int status) {
        switch (status) {
            case WfInstance.STATUS_APPROVED:
                return "归档结束";
            case WfInstance.STATUS_REJECTED:
                return "不通过结束";
            case WfInstance.STATUS_CANCELED:
                return "撤回/撤销";
            default:
                return "结束";
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean withdraw(Long instId, String opinion) {
        // 记录级鉴权：只有发起人本人（或流程管理员）能撤回自己的申请
        WfAuthUtil.requireStarterOrAdmin(instanceMapper.selectById(instId), "撤回");
        return terminate(instId, WfInstance.STATUS_CANCELED, opinion, "撤回");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean stop(Long instId) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        // 记录级鉴权：只有发起人本人（或流程管理员）能终止自己的申请
        WfAuthUtil.requireSelfOrAdmin(inst.getStarter(), "终止");
        assertNotTestInst(inst, "终止");
        // 方案C 阶段3：状态改由引擎事件（ENTITY_SUSPENDED）反写，业务不再显式写 status；
        // 监听开关关闭、或 engineInstId 为空（引擎不派发事件）时由 WfWriteHelper 兜底显式写。
        // 引擎挂起调用本身必留 —— 它是产生事件的动作，删了就不会有反写。
        writeHelper.suspend(inst);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean resume(Long instId) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        // 记录级鉴权：原实现只有方法级角色门，任何 workflow 角色都能恢复「任意」实例（含正式实例），
        // 属越权 —— 补齐为与 stop 同口径（见方案 V15 / C19）
        WfAuthUtil.requireSelfOrAdmin(inst.getStarter(), "恢复");
        assertNotTestInst(inst, "恢复");
        // 方案C 阶段3：状态改由引擎事件（ENTITY_ACTIVATED）反写，业务不再显式写 status；
        // 监听开关关闭、或 engineInstId 为空（引擎不派发事件）时由 WfWriteHelper 兜底显式写。
        // 引擎激活调用本身必留 —— 它是产生事件的动作，删了就不会有反写。
        writeHelper.activate(inst);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean cancel(Long instId, String opinion) {
        // 记录级鉴权：原实现完全没有鉴权（只有方法级角色门），任何 workflow 角色都能撤销
        // 「任意」实例 —— 与 resume 同源的越权项，补齐为与 withdraw 同口径（见方案 V15 / C19）
        WfAuthUtil.requireStarterOrAdmin(instanceMapper.selectById(instId), "撤销");
        return terminate(instId, WfInstance.STATUS_CANCELED, opinion, "撤销");
    }

    // ------------------------------------------------------------------ 流程监控（管理员视角）

    /**
     * 流程监控列表：管理员全租户检索。
     *
     * <p>复用 {@link #picker} 同构的读源切换（{@link #actRead()}），默认读 {@code wf_instance} 业务镜像
     * （列齐备，可直接筛 defId/starter/status/时间/L3 异常）；act 读源走 {@code ACT_HI_PROCINST}。
     * 超时与异常维度分别经 {@code wf_task} 过期子查与 L3 自检列过滤，结果 {@link InstanceVO} 已带
     * {@code defName}/L3 三列/{@code isTest}，并补 {@code overdue}/{@code anomalyTags}。</p>
     */
    @Override
    public IPage<InstanceVO> monitorList(Long current, Long pageSize, MonitorInstanceQuery condition) {
        long cur = (current == null || current < 1) ? 1 : current;
        long size = (pageSize == null || pageSize < 1) ? 20 : Math.min(pageSize, 200);
        final MonitorInstanceQuery q = (condition == null) ? new MonitorInstanceQuery() : condition;

        // §1.3 委托监控：管理员看全租户；委托人（被授权用户）只看授权范围；无委托的普通用户返回空。
        // 数据范围由 wf_monitor_scope 解析得到（发起人集合 + 流程定义集合），服务层兜底，避免越权。
        Long me = WfAuthUtil.userId();
        boolean admin = WfAuthUtil.isAdmin();
        MonitorScopeView scope = admin ? null : monitorScopeService.resolve(me);
        if (!admin && (scope == null || !scope.isHasAny())) {
            return new Page<InstanceVO>(cur, size);
        }

        if (actRead()) {
            // 读源=act。ACT_HI_PROCINST 同一 business_id（=wf_instance.id）可能因「发起 / 退回重启」产生多行，
            // 实例的「当前状态」必须由该 business_id 最新一行（START_TIME_ 最大）决定。本分支采用
            // 「全量候选行 → 全局去重取最新行（当前状态）→ 内存统一过滤 → 内存分页」，
            // 避免「先按状态过滤再去重」导致同一实例在不同状态筛选下被算成不同状态（口径分裂），
            // 也避免分页内去重因多行跨页而取错「当前状态」。
            // ⚠️ 超时（wf_task）/ 异常（wf_instance 业务列）维度无法在 ACT_HI_PROCINST 表达，其约束经
            //   computeMonitorIdRestriction 以实例ID集合下推到 BUSINESS_KEY_。
            // act 读源无 is_deleted 列，复用 wf 读源同源「非删除实例ID」集合约束 BUSINESS_KEY_，与看板口径一致。
            List<Long> validIds = nonDeletedInstanceIds(scope);
            if (validIds.isEmpty()) {
                return new Page<InstanceVO>(cur, size);
            }
            List<Long> idRestriction = computeMonitorIdRestriction(q, validIds);
            if (idRestriction == null) {
                idRestriction = validIds;
            } else {
                idRestriction = intersectIds(idRestriction, validIds);
                if (idRestriction.isEmpty()) {
                    return new Page<InstanceVO>(cur, size);
                }
            }
            // 流程名称/流程定义 → defId 列表（下推 SQL）；名称模糊无匹配则直接空集
            List<Long> defIds = resolveMonitorDefIds(q);
            if (Func.isNotBlank(q.getDefName()) && (defIds == null || defIds.isEmpty())) {
                return new Page<InstanceVO>(cur, size);
            }
            // 1) 拉全量候选行：状态不下推 SQL（状态须基于全局去重后的当前状态）；
            //    其余可表达维度（租户/测试态/标题/时间/流程定义/发起人/当前节点/紧急度/实例ID约束）下推 SQL 粗过滤
            List<ActHiProcinst> rows = actProcinstMapper.selectList(
                monitorActQueryWrapper(q, null, idRestriction, defIds).orderByDesc(ActHiProcinst::getStartTime));
            // 2) 全局去重：每个 business_id 保留 START_TIME_ 最新行 → 当前状态实例全集
            rows.sort((a, b) -> Long.compare(
                b.getStartTime() == null ? 0L : b.getStartTime().getTime(),
                a.getStartTime() == null ? 0L : a.getStartTime().getTime()));
            LinkedHashMap<Long, ActHiProcinst> latest = new LinkedHashMap<>();
            for (ActHiProcinst t : rows) {
                latest.putIfAbsent(t.getBusinessId(), t);
            }
            List<InstanceVO> all = latest.values().stream()
                .map(t -> toInstanceVO(InstanceView.fromActHiProcinst(t)))
                .collect(Collectors.toList());
            // 3) 富化（超时 / 异常 / 发起人姓名 / 流程名称等）
            IPage<InstanceVO> tmp = new Page<>();
            tmp.setRecords(all);
            enrichMonitor(tmp);
            List<InstanceVO> enriched = tmp.getRecords();
            // 4) 状态维度（基于当前状态）内存过滤
            if (q.getStatuses() != null && !q.getStatuses().isEmpty()) {
                enriched = enriched.stream()
                    .filter(v -> q.getStatuses().contains(v.getStatus()))
                    .collect(Collectors.toList());
            }
            // 5) 超时 / 异常维度（仅作用于已启动实例；草稿无待办、与异常卡片口径解耦，于草稿合并处排除）
            if (q.getOverdue() != null || (q.getAnomalyTypes() != null && !q.getAnomalyTypes().isEmpty())) {
                enriched = enriched.stream()
                    .filter(v -> (q.getOverdue() == null || Boolean.TRUE.equals(v.getOverdue()))
                        && (q.getAnomalyTypes() == null || !Collections.disjoint(anomalyCodes(v), q.getAnomalyTypes())))
                    .collect(Collectors.toList());
            }
            // 6) 草稿并入（草稿仅存 wf_instance，ACT 无行）；仅当筛选含草稿（statuses 含5或为null）且非超时/异常维度
            List<InstanceVO> combined = new ArrayList<>(enriched);
            boolean draftAllowed = (q.getStatuses() == null || q.getStatuses().isEmpty()
                    || q.getStatuses().contains(WfInstance.STATUS_DRAFT))
                && q.getOverdue() == null
                && (q.getAnomalyTypes() == null || q.getAnomalyTypes().isEmpty());
            if (draftAllowed) {
                var draftQ = Wrappers.<WfInstance>lambdaQuery()
                    .eq(WfInstance::getIsDeleted, 0)
                    .eq(WfInstance::getStatus, WfInstance.STATUS_DRAFT)
                    .eq(q.getIsTest() != null, WfInstance::getIsTest, q.getIsTest())
                    .like(q.getKeyword() != null && !q.getKeyword().isBlank(), WfInstance::getTitle, q.getKeyword())
                    .ge(q.getBeginTime() != null, WfInstance::getStartTime, q.getBeginTime())
                    .le(q.getEndTime() != null, WfInstance::getStartTime, q.getEndTime())
                    .in(defIds != null && !defIds.isEmpty(), WfInstance::getDefId, defIds)
                    .eq(q.getStarter() != null, WfInstance::getStarter, q.getStarter())
                    .in(Func.isNotBlank(q.getStartersStr()), WfInstance::getStarter, Func.toLongList(q.getStartersStr()))
                    .eq(q.getCurrentNodeKey() != null && !q.getCurrentNodeKey().isBlank(), WfInstance::getCurrentNodeKey, q.getCurrentNodeKey())
                    .eq(q.getUrgent() != null, WfInstance::getUrgency, q.getUrgent());
                if (scope != null) {
                    if (!scope.isAllDefs()) draftQ.in(WfInstance::getDefId, scope.getDefIds());
                    draftQ.in(WfInstance::getStarter, scope.getStarterIds());
                }
                List<WfInstance> drafts = instanceMapper.selectList(draftQ.orderByDesc(WfInstance::getStartTime));
                if (drafts != null && !drafts.isEmpty()) {
                    drafts.forEach(d -> combined.add(toInstanceVO(d)));
                }
            }
            // 7) 内存分页（与全部过滤口径一致，total 即过滤后全集大小，翻页无错位）
            long total = combined.size();
            int from = (int) ((cur - 1) * size);
            List<InstanceVO> pageRecs = combined.stream()
                .skip(from).limit(size).collect(Collectors.toList());
            IPage<InstanceVO> voPage = new Page<>(cur, size);
            voPage.setRecords(pageRecs);
            voPage.setTotal(total);
            return voPage;
        }

        // 读源=wf（默认）：直接查 wf_instance，所有筛选列齐备
        List<Long> idRestriction = computeMonitorIdRestriction(q, null);
        if (idRestriction != null && idRestriction.isEmpty()) {
            return new Page<InstanceVO>(cur, size);
        }
        List<Long> defIds = resolveMonitorDefIds(q);
        if (Func.isNotBlank(q.getDefName()) && (defIds == null || defIds.isEmpty())) {
            return new Page<InstanceVO>(cur, size);
        }
        LambdaQueryWrapper<WfInstance> wq = Wrappers.<WfInstance>lambdaQuery()
            .eq(q.getIsTest() != null, WfInstance::getIsTest, q.getIsTest())
            .eq(q.getCurrentNodeKey() != null && !q.getCurrentNodeKey().isBlank(), WfInstance::getCurrentNodeKey, q.getCurrentNodeKey())
            .in(q.getStatuses() != null && !q.getStatuses().isEmpty(), WfInstance::getStatus, q.getStatuses())
            .like(q.getKeyword() != null && !q.getKeyword().isBlank(), WfInstance::getTitle, q.getKeyword())
            .eq(q.getUrgent() != null, WfInstance::getUrgency, q.getUrgent())
            .ge(q.getBeginTime() != null, WfInstance::getStartTime, q.getBeginTime())
            .in(Func.isNotBlank(q.getStartersStr()), WfInstance::getStarter, Func.toLongList(q.getStartersStr()))
            .le(q.getEndTime() != null, WfInstance::getStartTime, q.getEndTime())
            .in(idRestriction != null, WfInstance::getId, idRestriction)
            // 显式过滤已逻辑删实例（@TableLogic 在本查询链未生效）：已删数据不出现在监控列表
            .eq(WfInstance::getIsDeleted, 0);
        if (scope != null) {
            // 委托人：范围覆盖所有定义则不限制 defId；否则限定到授权定义集合；并限定发起人集合
            if (!scope.isAllDefs()) {
                wq.in(WfInstance::getDefId, scope.getDefIds());
            }
            wq.in(WfInstance::getStarter, scope.getStarterIds());
        } else {
            wq.in(defIds != null && !defIds.isEmpty(), WfInstance::getDefId, defIds)
                .eq(q.getStarter() != null, WfInstance::getStarter, q.getStarter());
        }
        Page<WfInstance> page = new Page<>(cur, size);
        IPage<WfInstance> result = instanceMapper.selectPage(page, wq);
        IPage<InstanceVO> voPage = result.convert(this::toInstanceVO);
        enrichMonitor(voPage);
        return voPage;
    }

    /** 监控 act 读源主查询的过滤 wrapper（不含排序，调用方按需追加）；与 wf 读源口径一致。
     *  ACT_HI_PROCINST 冗余了 DEF_ID_/STARTER_/CURRENT_NODE_KEY_/URGENCY_ 列，可全部下推 SQL，
     *  避免「内存后置过滤 → total 虚高 / 分页错位」。defName 无对应列，由调用方先解析为 defIds 列表下推。 */
    private LambdaQueryWrapper<ActHiProcinst> monitorActQueryWrapper(
        MonitorInstanceQuery q, List<String> statusCodes, List<Long> idRestriction, List<Long> defIds) {
        return Wrappers.<ActHiProcinst>lambdaQuery()
            .eq(ActHiProcinst::getTenantId, WfAuthUtil.tenantId())
            .eq(q.getIsTest() != null, ActHiProcinst::getIsTest, q.getIsTest())
            .in(statusCodes != null && !statusCodes.isEmpty(), ActHiProcinst::getBusinessStatus, statusCodes)
            .like(q.getKeyword() != null && !q.getKeyword().isBlank(), ActHiProcinst::getTitle, q.getKeyword())
            .ge(q.getBeginTime() != null, ActHiProcinst::getStartTime, q.getBeginTime())
            .le(q.getEndTime() != null, ActHiProcinst::getStartTime, q.getEndTime())
            .in(defIds != null && !defIds.isEmpty(), ActHiProcinst::getDefId, defIds)
            .eq(q.getStarter() != null, ActHiProcinst::getStarter, q.getStarter())
            .in(Func.isNotBlank(q.getStartersStr()), ActHiProcinst::getStarter, Func.toLongList(q.getStartersStr()))
            .eq(q.getCurrentNodeKey() != null && !q.getCurrentNodeKey().isBlank(), ActHiProcinst::getCurrentNodeKey, q.getCurrentNodeKey())
            .eq(q.getUrgent() != null, ActHiProcinst::getUrgency, q.getUrgent())
            .in(idRestriction != null && !idRestriction.isEmpty(), ActHiProcinst::getBusinessId, idRestriction);
    }

    /** 监控 act 读源下 ACT_HI_PROCINST 无 is_deleted 列，无法在 SQL 内排除已逻辑删实例；
     *  此处复用 wf 读源同源的「非删除业务实例ID」集合（带委托范围），供 act 主查询约束 BUSINESS_KEY_，
     *  使列表与看板（wf_instance 口径）一致。 */
    private List<Long> nonDeletedInstanceIds(MonitorScopeView scope) {
        LambdaQueryWrapper<WfInstance> wq = Wrappers.<WfInstance>lambdaQuery()
            .select(WfInstance::getId)
            .eq(WfInstance::getIsDeleted, 0);
        if (scope != null) {
            if (!scope.isAllDefs()) {
                wq.in(WfInstance::getDefId, scope.getDefIds());
            }
            wq.in(WfInstance::getStarter, scope.getStarterIds());
        }
        return instanceMapper.selectObjs(wq).stream().map(this::toLong).collect(Collectors.toList());
    }

    /**
     * 计算「超时 + 异常」交叠后的实例ID约束（用于主查询下推）；无约束返回 null。
     *
     * @param actScopeInstIds act 读源下的实例范围限定（非删除实例ID集合）；null = 不限定。
     *                          wf 读源不需要（超时子查询本身按 wf_task 走），传 null。
     */
    private List<Long> computeMonitorIdRestriction(MonitorInstanceQuery q, List<Long> actScopeInstIds) {
        List<Long> result = null;
        if (q.getAnomalyTypes() != null && !q.getAnomalyTypes().isEmpty()) {
            List<Integer> at = q.getAnomalyTypes();
            List<Long> ids = instanceMapper.selectObjs(Wrappers.<WfInstance>lambdaQuery()
                .select(WfInstance::getId)
                .and(w -> {
                    boolean first = true;
                    if (at.contains(1)) { w.eq(WfInstance::getBusinessRowReady, 0); first = false; }
                    if (at.contains(2)) { if (!first) { w.or(); } w.eq(WfInstance::getRequestIdBound, 0); first = false; }
                    if (at.contains(3)) { if (!first) { w.or(); } w.eq(WfInstance::getEngineDeploymentMatched, 0); }
                })).stream().map(this::toLong).collect(Collectors.toList());
            result = intersectIds(result, ids);
        }
        if (Boolean.TRUE.equals(q.getOverdue())) {
            // 【③ 读点翻源】超时维度：读源=act 走 ACT_RU_TASK.DUE_DATE_，不再读 wf_task。
            // 口径与 wf 侧严格一致（DUE_DATE_ 是 wf_task.due_time 的投影，同样取 status=0 的运行中任务）。
            List<Long> ids;
            if (taskActReader.actRead()) {
                ids = taskActReader.overdueInstanceIdsFromAct(new Date(), actScopeInstIds);
            } else {
                ids = taskMapper.selectObjs(Wrappers.<WfTask>lambdaQuery()
                    .select(WfTask::getInstId)
                    .eq(WfTask::getStatus, WfTask.STATUS_TODO)
                    .lt(WfTask::getDueTime, new Date())
                    .groupBy(WfTask::getInstId)).stream().map(this::toLong).collect(Collectors.toList());
            }
            result = intersectIds(result, ids);
        }
        return result;
    }

    /**
     * MyBatis-Plus {@code selectObjs} 对 MySQL BIGINT 常返回 {@link java.math.BigInteger}
     * （直接强转 Long 会抛 ClassCastException），统一按字符串解析为 Long。
     */
    private Long toLong(Object o) {
        return o == null ? null : Long.valueOf(o.toString());
    }

    private List<Long> intersectIds(List<Long> a, List<Long> b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        Set<Long> set = new HashSet<>(b);
        return a.stream().filter(set::contains).collect(Collectors.toList());
    }

    /** 流程定义名称模糊 + 显式 defId → 解析为匹配的 defId 列表（取交集；显式下拉优先）。
     *  用于 act / wf 双读源把「流程名称/流程定义」筛选统一下推 SQL，避免内存过滤导致 total 与分页失真。 */
    private List<Long> resolveMonitorDefIds(MonitorInstanceQuery q) {
        List<Long> ids = null;
        if (q.getDefName() != null && !q.getDefName().isBlank()) {
            ids = defMapper.selectObjs(Wrappers.<WfProcessDefinition>lambdaQuery()
                .select(WfProcessDefinition::getId)
                .like(WfProcessDefinition::getName, q.getDefName()))
                .stream().map(this::toLong).collect(Collectors.toList());
        }
        // 多选流程定义：与流程名称模糊结果取交集；无名称条件时直接作为筛选集合
        if (q.getDefIds() != null && !q.getDefIds().isEmpty()) {
            List<Long> selected = q.getDefIds().stream().filter(java.util.Objects::nonNull).distinct().collect(Collectors.toList());
            if (ids == null) {
                ids = selected;
            } else {
                ids = ids.stream().filter(selected::contains).collect(Collectors.toList());
            }
        }
        if (q.getDefId() != null) {
            if (ids == null) {
                ids = new ArrayList<>();
            }
            // 显式单选优先：最终仅保留 defId（若与名称模糊/多选不一致则以此为准）
            boolean matched = ids.stream().anyMatch(id -> id.equals(q.getDefId()));
            ids = ids.stream().filter(id -> id.equals(q.getDefId())).collect(Collectors.toList());
            if (!matched) {
                ids.add(q.getDefId());
            }
        }
        return ids;
    }

    /**
     * 批量补异常业务列（业务行缺失 / requestId未回填 / 部署漂移）与 overdue（wf_task 过期）。
     * act 读源下 InstanceVO 来自 ACT_HI_PROCINST，缺 wf_instance 业务列，必须回查补齐：
     * 否则 anomalyTags 列不显示、内存后置过滤（anomalyCodes）也判定为空。
     */
    private void enrichMonitor(IPage<InstanceVO> voPage) {
        List<InstanceVO> records = voPage.getRecords();
        if (records == null || records.isEmpty()) {
            return;
        }
        List<Long> ids = records.stream().map(InstanceVO::getId).collect(Collectors.toList());
        // 异常业务列回查 wf_instance：act 读源缺这些列，wf 读源覆盖赋值也无副作用（值同源）。
        Map<Long, WfInstance> instMap = instanceMapper.selectList(Wrappers.<WfInstance>lambdaQuery()
            .select(WfInstance::getId, WfInstance::getBusinessRowReady, WfInstance::getRequestIdBound, WfInstance::getEngineDeploymentMatched)
            .in(WfInstance::getId, ids)).stream()
            .collect(Collectors.toMap(WfInstance::getId, e -> e, (a, b) -> a));
        for (InstanceVO vo : records) {
            WfInstance ei = instMap.get(vo.getId());
            if (ei != null) {
                vo.setBusinessRowReady(ei.getBusinessRowReady());
                vo.setRequestIdBound(ei.getRequestIdBound());
                vo.setEngineDeploymentMatched(ei.getEngineDeploymentMatched());
            }
        }
        for (InstanceVO vo : records) {
            List<String> tags = new ArrayList<>();
            if (vo.getBusinessRowReady() != null && vo.getBusinessRowReady() == 0) {
                tags.add("业务行缺失");
            }
            if (vo.getRequestIdBound() != null && vo.getRequestIdBound() == 0) {
                tags.add("requestId未回填");
            }
            if (vo.getEngineDeploymentMatched() != null && vo.getEngineDeploymentMatched() == 0) {
                tags.add("部署漂移");
            }
            vo.setAnomalyTags(tags.isEmpty() ? null : tags);
        }
        // 发起人姓名：页内按ID去重后逐个查（与「谁批的」同源；失败降级为空，不阻塞列表）
        Map<Long, String> nameCache = new LinkedHashMap<>();
        for (InstanceVO vo : records) {
            Long starter = vo.getStarter();
            if (starter == null || starter <= 0) {
                continue;
            }
            if (!nameCache.containsKey(starter)) {
                nameCache.put(starter, fetchUserName(starter));
            }
            vo.setStarterName(nameCache.get(starter));
        }
        // 【③ 读点翻源】overdue 标记：读源=act 走 ACT_RU_TASK.DUE_DATE_（限定在页内实例范围），不读 wf_task
        List<Long> overdueIds;
        if (taskActReader.actRead()) {
            overdueIds = taskActReader.overdueInstanceIdsFromAct(new Date(), ids);
        } else {
            overdueIds = taskMapper.selectObjs(Wrappers.<WfTask>lambdaQuery()
                .select(WfTask::getInstId)
                .in(WfTask::getInstId, ids)
                .eq(WfTask::getStatus, WfTask.STATUS_TODO)
                .lt(WfTask::getDueTime, new Date())
                .groupBy(WfTask::getInstId)).stream().map(this::toLong).collect(Collectors.toList());
        }
        Set<Long> ov = new HashSet<>(overdueIds);
        for (InstanceVO vo : records) {
            vo.setOverdue(ov.contains(vo.getId()));
        }
        // 当前待办任务ID：供任务级监管动作（转办 /task/{id}/forward、催办 /task/{id}/urge）使用。
        // 会签等多待办场景取最小 ID 的一条，保证「有唯一可操作目标」。
        // 【草稿移出待办 · 方案 A】排除草稿实例的合成待办：草稿无引擎任务，转办/催办对它无意义，
        //   若挂上 taskId 会让监管动作对草稿实例产生「可催办」的假象。
        Map<Long, Long> taskIdMap;
        if (taskActReader.actRead()) {
            // 【③ 读点翻源】当前待办 taskId：读源=act 走 ACT_RU_TASK.BIZ_TASK_ID_（= wf_task.id）。
            // 多待办取最小 id，与 wf 侧 orderByAsc(id) 取第一条同口径；草稿天然不在 ACT（无引擎任务）。
            taskIdMap = taskActReader.pendingTaskIdsByInstanceFromAct(ids);
        } else {
            taskIdMap = new LinkedHashMap<>();
            List<WfTask> pending = taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                .select(WfTask::getId, WfTask::getInstId)
                .in(WfTask::getInstId, ids)
                .eq(WfTask::getStatus, WfTask.STATUS_TODO)
                .notExists("SELECT 1 FROM wf_instance i WHERE i.id = inst_id "
                    + "AND i.status = " + WfInstance.STATUS_DRAFT + " AND i.is_deleted = 0")
                .orderByAsc(WfTask::getId));
            for (WfTask t : pending) {
                if (t.getInstId() != null && !taskIdMap.containsKey(t.getInstId())) {
                    taskIdMap.put(t.getInstId(), t.getId());
                }
            }
        }
        for (InstanceVO vo : records) {
            vo.setTaskId(taskIdMap.get(vo.getId()));
        }
    }

    /** 按用户ID换真实姓名（失败降级为 null，不抛异常阻塞列表） */
    private String fetchUserName(Long id) {
        try {
            org.springblade.core.tool.api.R<org.springblade.system.user.entity.UserInfo> r = userClient.userInfo(id);
            if (r != null && r.getData() != null && r.getData().getUser() != null
                && r.getData().getUser().getId() != null) {
                String n = r.getData().getUser().getRealName();
                return n != null ? n : null;
            }
        } catch (Exception ignore) {
            // 单个用户查询失败不影响整列展示
        }
        return null;
    }

    /** L3 异常类型集合（与 anomalyTypes 编码 1/2/3 对应） */
    private List<Integer> anomalyCodes(InstanceVO v) {
        List<Integer> codes = new ArrayList<>();
        if (v.getBusinessRowReady() != null && v.getBusinessRowReady() == 0) {
            codes.add(1);
        }
        if (v.getRequestIdBound() != null && v.getRequestIdBound() == 0) {
            codes.add(2);
        }
        if (v.getEngineDeploymentMatched() != null && v.getEngineDeploymentMatched() == 0) {
            codes.add(3);
        }
        return codes;
    }

    /**
     * 强制归档(强制办结)：复用 {@code terminate}(intent=APPROVED)，由引擎事件反写终态并关闭残留待办，保留历史。
     *
     * <p><b>归档管理策略（流程级，对标 既有规范 {@code workflow_base.isoverrb/isoveriv}）</b>：
     * 仅当该流程<b>显式配置</b>了归档策略时才按配置裁决（未配置 = 保持既有行为，避免误伤存量流程）：
     * 「允许强制归档」关闭 → 拒绝；当前节点不在「可归档节点范围」内 → 拒绝。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean forceArchive(Long instId, String opinion) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        if (WfInstance.STATUS_APPROVED == inst.getStatus()) {
            return true;
        }
        // 归档策略强校验（前端显隐之外的后端闸门：隐藏的按钮接口同样不可越权调用）
        // 口径：未配置 = 保持既有行为（允许）；显式关闭「允许强制归档」→ 拒绝；当前节点不在范围内 → 拒绝
        WfArchiveRecallPolicy policy = archivePolicy(inst.getDefId());
        if (!policy.isForceArchiveEnabled()) {
            throw new ServiceException("该流程未开启「允许强制归档」，无法强制归档");
        }
        if (!policy.isNodeArchiveApplicable(resolveCurrentNodeKey(inst))) {
            throw new ServiceException("当前节点不在该流程的「可归档节点范围」内，无法强制归档");
        }
        return terminate(instId, WfInstance.STATUS_APPROVED, opinion, "强制归档");
    }

    /**
     * 读取流程的「归档 / 撤回」策略（流程级）。
     *
     * <p>数据源：{@code wf_process_definition.archive_manage / recall_manage} 两列 JSON，
     * 由「流程设计 → 归档与撤回」页签录入、{@code GET /wf/definition/{id}} 回读。
     * <b>监控端不另存配置</b> —— 前端显隐与后端强校验都用这一份（单一事实源）。</p>
     *
     * <p>定义不存在时返回空策略（= 全部关闭），不抛异常阻断监管动作。</p>
     */
    private WfArchiveRecallPolicy archivePolicy(Long defId) {
        WfProcessDefinition def = loadDef(defId);
        if (def == null) {
            return WfArchiveRecallPolicy.empty();
        }
        return WfArchiveRecallPolicy.of(def.getArchiveManage(), def.getRecallManage());
    }

    /** 按定义ID取流程定义（不存在返回 null，不抛异常） */
    private WfProcessDefinition loadDef(Long defId) {
        if (defId == null) {
            return null;
        }
        return defMapper.selectById(defId);
    }

    /**
     * 强制删除实例：先逻辑删 wf_instance/wf_task/wf_approval_log（使方案C 投影器回写 no-op），
     * 再清引擎运行态 + 历史（ACT_HI_*）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean forceDelete(Long instId) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            return false;
        }
        // ① 先逻辑删业务行（@TableLogic：投影器 findInstance 自动过滤 → 回写 no-op）
        instanceMapper.deleteById(instId);
        taskMapper.delete(Wrappers.<WfTask>lambdaQuery().eq(WfTask::getInstId, instId));
        logMapper.delete(Wrappers.<WfApprovalLog>lambdaQuery().eq(WfApprovalLog::getInstId, instId));
        // ①-补 清表单快照（按实例），避免 forceDelete 后残留孤儿快照
        snapshotMapper.delete(Wrappers.<WfFormSnapshot>lambdaQuery().eq(WfFormSnapshot::getInstId, instId));
        // ①-补 自由流程实例级步骤/链路（物理删除，防孤儿行与唯一键占用）
        freeFlowManager.cleanup(instId);
        // ② 清引擎运行态；③ 清历史（容错：已完成实例运行态/历史可能已不存在，
        //    必须 try-catch，否则异常会使整个 @Transactional 回滚 → 实例完全未删）
        if (inst.getEngineInstId() != null) {
            try {
                processService.deleteProcessInstance(inst.getEngineInstId(), "强制删除");
            } catch (Exception e) {
                log.warn("[blade-workflow] 删除引擎运行态失败（可能已完成）. engineInstId={}", inst.getEngineInstId(), e);
            }
            try {
                historyService.deleteHistoricProcessInstance(inst.getEngineInstId());
            } catch (Exception e) {
                log.warn("[blade-workflow] 删除历史实例失败（可能已无）. engineInstId={}", inst.getEngineInstId(), e);
            }
        }
        return true;
    }

    /**
     * 强制收回(收回重填)：默认原地回退到「创建/申请人填单」节点（方案 A）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean forceRecall(Long instId, String opinion) {
        return forceRecallTo(instId, null, opinion);
    }

    /**
     * 强制收回（方案A 原地回退）：把引擎 token 从当前节点移回目标节点（缺省=创建节点），
     * 实例保持运行、ID 与流转历史连续，为目标节点重建待办（创建节点办理人=发起人）。
     *
     * <p>引擎侧与 {@code WfTaskServiceImpl#reject} 同一链路：先关闭当前未办任务并留痕，
     * 再 moveActivity 把 token 移回目标节点，最后 advance(REJECT) 按引擎当前活动任务重建待办。
     * 创建节点在新模型下已是 UserTask（nodeType=0），引擎可停在等待态并派发真实待办。</p>
     */

    /**
     * 收集「监管动作关待办」前需收尾的 wf_task 行。
     *
     * <p>【③ 读点翻源】读源=act：以引擎 {@code ACT_RU_TASK} 当前活跃任务为权威
     * （{@code BIZ_TASK_ID_} → {@code wf_task.id}）；这些任务即将被随后的 {@code moveActivity} 删除，
     * 须先把台账行收尾为 DONE 并 {@code sync} 到 {@code ACT_HI_TASKINST}，否则 HI 行的
     * {@code BUSINESS_STATUS_} 会停在 TODO 漂移。写侧仍落 wf_task 台账（updateById + sync）。</p>
     *
     * <p>回退策略：act 读源下，若 {@code ACT_RU_TASK} 能取到活跃任务则<b>仅</b>关这些（精确）；
     * 若取不到（归档态无运行态 / 纯台账残留），回退到 {@code wf_task.status=TODO}
     * （保证归档残留待办仍被收尾，行为不变）。运行中态下 wf_task 的「幽灵待办」不在此关，
     * 因 act 读源下用户侧读 ACT、不可见，且其清理属漂移修复职责而非监管动作。</p>
     */
    private List<WfTask> collectPendingCloseTasks(Long instId) {
        // direct 模式：wf_task 为空 → selectBatchIds 返回空 → 监管动作（强制收回/监控回退）前的
        // 待办收尾与 ACT BUSINESS_STATUS_ 收口完全不发生。直接以 ACT_RU_TASK 活跃任务为准。
        if (ledgerMode.isDirect()) {
            return taskActReader.activeTasksFromAct(instId, null, null, false);
        }
        if (taskActReader.actRead()) {
            java.util.LinkedHashSet<Long> bizIds = taskActReader.pendingCloseBizIdsFromAct(instId);
            if (!bizIds.isEmpty()) {
                return taskMapper.selectBatchIds(bizIds);
            }
            // RU 为空（归档态无运行态 / 纯台账残留）→ 回退 wf_task.TODO，保证归档残留待办仍被收尾
        }
        return taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
            .eq(WfTask::getInstId, instId)
            .eq(WfTask::getStatus, WfTask.STATUS_TODO));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean forceRecallTo(Long instId, String targetNodeKey, String opinion) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        // 归档态（status=APPROVED）：归档已删除引擎运行态，无法原地回退 → 走「复活」路径
        boolean archived = inst.getStatus() != null && inst.getStatus() == WfInstance.STATUS_APPROVED;
        if (!archived && inst.getStatus() != WfInstance.STATUS_RUNNING
            && inst.getStatus() != WfInstance.STATUS_SUSPENDED) {
            throw new ServiceException("仅运行中或暂停中的实例可强制收回");
        }
        // 撤回管理策略强校验（对标 既有规范 workflow_base.isoverrb）
        WfArchiveRecallPolicy policy = archivePolicy(inst.getDefId());
        if (archived) {
            // 新能力：必须显式开启「归档后允许强制收回」，否则拒绝
            if (!policy.isRecallFromArchiveEnabled()) {
                throw new ServiceException("该流程未开启「归档后允许强制收回」，无法强制收回已归档实例");
            }
        } else if (!policy.isRecallEnabled()) {
            // 既有能力：缺省保持原有行为，仅当流程显式关闭「允许强制收回」时拒绝
            throw new ServiceException("该流程未开启「允许强制收回」，无法强制收回");
        }
        if (!archived && inst.getEngineInstId() == null) {
            throw new ServiceException("实例无引擎运行态，无法原地回退");
        }
        // 暂停态先恢复运行态：引擎挂起时 moveActivity 无法推进（归档态无待办，不适用）
        if (!archived && inst.getStatus() == WfInstance.STATUS_SUSPENDED) {
            writeHelper.activate(inst);
        }

        String currentNodeKey = archived ? null : resolveCurrentNodeKey(inst);
        String target = (targetNodeKey == null || targetNodeKey.isBlank())
            ? resolveCreateNodeKey(inst.getDefId()) : targetNodeKey;
        if (target == null || target.isBlank()) {
            throw new ServiceException("未找到收回目标节点：流程缺少「创建」节点且未指定 targetNodeKey");
        }
        if (!archived && target.equals(currentNodeKey)) {
            throw new ServiceException("目标节点与当前节点相同，无需收回");
        }
        // 目标合法性硬校验：节点必须真实存在于流程定义，且必须是「引擎能停住」的 UserTask
        // （创建0/审批1/提交2）。归档(3)/等待(5)/自动(6)/网关(7) 不是等待态，token 移过去会立刻沿出口
        // 流出，表现为「收回了但节点没变」；落在网关上还会按条件重选分支（可能跳回原节点）。
        WfProcessNode targetNode = requireRecallTargetNode(inst.getDefId(), target);
        Long admin = WfAuthUtil.userId();
        // 「是否在本实例办理过」：既是越级回退的告警依据，也是落点范围「history/specified」的判定输入
        boolean targetPassed = recallTargetPassed(inst, targetNode);
        // 强制收回落点范围校验（流程级 recall_manage.recallTargetScope）：
        // create=仅创建节点 / history=已办+创建 / all=任意可停节点 / specified=指定清单。
        // 缺省 all → 不改变既有行为（越级回退仍放行，仅按范围收紧时才拦）。
        String scope = policy.getRecallTargetScope();
        boolean isCreateTarget = target.equals(resolveCreateNodeKey(inst.getDefId()));
        boolean inSpecified = policy.getRecallTargetNodeKeys().contains(target);
        if (!WfArchiveRecallPolicy.scopeAllows(scope, isCreateTarget, targetPassed, inSpecified)) {
            throw new ServiceException("收回目标节点不在该流程允许的落点范围内（范围=" + scope + "）：" + target);
        }
        // 「是否在本实例办理过」只告警不拦截：现有前端候选是全流程创建/审批节点（含尚未走到的后续节点），
        // 硬拦截会让既有「强制收回」回归；越级回退是监管动作的既定能力，改为 warn 留痕以便追溯。
        if (!archived && !targetPassed) {
            log.warn("[blade-workflow] 强制收回目标节点未在本实例办理过（越级回退，放行但留痕）: instId={}, from={}, to={}, operator={}",
                instId, currentNodeKey, target, admin);
        }
        // ① 关闭当前节点未办任务（收回即强制办结当前待办），同步 ACT_HI_TASKINST
        //    归档态无未办待办（归档时已被 terminate 关闭），故跳过。
        if (!archived) {
            Date now = new Date();
            for (WfTask t : collectPendingCloseTasks(instId)) {
                t.setStatus(WfTask.STATUS_DONE);
                t.setOperateTime(now);
                // 批次 1：不再更新 wf_task 台账，sync 已委托直写器写 ACT 业务列
                taskActWriter.sync(t);
            }
        }
        // ② 留痕：无独立「收回」日志类型，复用退回(3)，意见前缀标注为管理员强制收回
        //    归档态无「离开的节点」，落点记目标节点。
        recordLog(instId, archived ? target : currentNodeKey, admin, WfApprovalLog.LOG_REJECT,
            "[强制收回]" + (opinion == null ? "" : opinion));
        // ③ 引擎回退：token 移回目标节点，实例不终止
        Map<String, Object> vars = new LinkedHashMap<>();
        // 引擎多实例：目标节点可能是 MI 节点，进入前集合变量必须就绪，否则引擎按 0 实例展开 →
        // 目标节点被「瞬间完成」静默跳过（与 WfTaskServiceImpl#reject、本类异常兜底同口径）。
        injectMiCollectionVars(inst.getDefId(), inst, vars,
            inst.getStarter() != null ? inst.getStarter() : admin);
        if (archived) {
            // 归档态：运行态已被归档删除，无法原地 moveActivity → 改为「在目标节点新建运行态」
            reviveArchivedAt(inst, target, vars);
        } else {
            // 清「退回后再提交=直达本节点」的残留标记：强制收回是逐级语义，残留会让目标节点重新提交时
            // 跳过中间节点直达上次退回点（与 WfTaskServiceImpl#reject 逐级模式一致）。
            try {
                processService.removeVariables(inst.getEngineInstId(), List.of(VAR_RESUBMIT_DIRECT_NODE));
            } catch (Exception e) {
                log.warn("[blade-workflow] 清理「直达本节点」标记失败（忽略）: instId={}, err={}", instId, e.getMessage());
            }
            processService.moveActivity(inst.getEngineInstId(), currentNodeKey, target, vars);
        }
        // ④ 按引擎当前活动任务同步 wf_task / 当前节点，为目标节点生成待办
        //    REJECT 语义：收回链路的「流程异常处理」兜底不生效（按「退回忽略异常处理」）
        advance(instId, inst.getStarter() != null ? inst.getStarter() : admin, null, null, AdvanceSrc.REJECT);
        return true;
    }

    @Override
    public String withdrawableNode(Long instId) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null || inst.getStatus() == null || inst.getStatus() != WfInstance.STATUS_RUNNING) {
            return null;
        }
        Long me = WfAuthUtil.userId();
        if (me == null) {
            return null;
        }
        // 用专用查询：END_TIME_ 非空=已办结，且校验该节点之后未被他人重新办理
        String myLastNode = taskActReader.lastHandledNodeByUserFromAct(instId, me);
        if (myLastNode == null || myLastNode.equals(resolveCurrentNodeKey(inst))) {
            return null;
        }
        return myLastNode;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String withdrawByHandler(Long instId, String opinion) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        if (inst.getStatus() == null || inst.getStatus() != WfInstance.STATUS_RUNNING) {
            throw new ServiceException("仅运行中的实例可撤回（已归档/终止的请走监控回退）");
        }
        String target = withdrawableNode(instId);
        if (target == null) {
            throw new ServiceException("您在该流程中没有可撤回的已办节点（或该节点之后已由他人重新办理）");
        }
        String currentNodeKey = resolveCurrentNodeKey(inst);
        if (inst.getEngineInstId() == null) {
            throw new ServiceException("实例无引擎运行态，无法撤回");
        }
        requireRecallTargetNode(inst.getDefId(), target); // 必须是引擎能停住的 UserTask

        Long me = WfAuthUtil.userId();
        // ① 关闭当前节点未办任务并同步 ACT 业务列
        for (WfTask t : collectPendingCloseTasks(instId)) {
            t.setStatus(WfTask.STATUS_DONE);
            t.setOperateTime(new Date());
            taskActWriter.sync(t);
        }
        // ② 留痕：复用退回日志类型，前缀标注为办理人撤回
        recordLog(instId, currentNodeKey, me, WfApprovalLog.LOG_REJECT,
            "[审批人撤回]" + (opinion == null ? "" : opinion));
        // ③ 引擎回退：与 forceRecallTo/reject 同一链路（不经过监管策略闸门）
        Map<String, Object> vars = new LinkedHashMap<>();
        injectMiCollectionVars(inst.getDefId(), inst, vars, me);
        try {
            processService.removeVariables(inst.getEngineInstId(), List.of(VAR_RESUBMIT_DIRECT_NODE));
        } catch (Exception e) {
            log.warn("[blade-workflow] 审批人撤回清理直达标记失败（忽略）: instId={}, err={}", instId, e.getMessage());
        }
        processService.moveActivity(inst.getEngineInstId(), currentNodeKey, target, vars);
        // ④ 重建目标节点待办
        advance(instId, me, null, null, AdvanceSrc.REJECT);
        log.info("[blade-workflow] 审批人撤回完成. instId={}, from={}, to={}, operator={}",
            instId, currentNodeKey, target, me);
        return target;
    }

    /**
     * 归档实例复活：在目标节点新建引擎运行态，并把实例状态翻回运行中。
     *
     * <p><b>为什么必须新建运行态（而非「复活」已删运行态）</b>：归档走
     * {@code terminate} → {@code processService.deleteProcessInstance}，引擎运行态已被销毁；
     * Flowable 的 {@code ProcessInstanceModification} 只能作用于<b>活</b>运行态，
     * 已结束的流程实例无法 resume。故归档回退的唯一可行路径 =「新建运行态 + token 停在目标节点 +
     * 重定向 {@code engineInstId}」。</p>
     *
     * <p><b>语义</b>：按「解除归档后重新流转」——{@code wf_instance.id} 与 {@code bizKey} 保持不变
     * （同一请求重新打开，审计链连续），仅引擎实例 ID 变化；旧运行态的 ACT_HI 行（APPROVED）保留作审计。
     * {@code WfInstanceActWriter} 按 engineInstId 写 {@code ACT_HI_PROCINST}，新旧行天然隔离、互不覆盖。</p>
     *
     * <p>归档时待办已被 terminate 关闭，故本方法<b>不关待办、不调 moveActivity</b>；
     * 待办由随后的 {@code advance} 按新运行态的活动任务统一生成。</p>
     *
     * @param inst          归档实例（就地更新 engineInstId / status / 当前节点）
     * @param targetNodeKey 复活落点（必须是引擎能停住的 UserTask：创建/审批/提交）
     * @param vars          流程变量（已含 MI 集合变量）
     */
    private void reviveArchivedAt(WfInstance inst, String targetNodeKey, Map<String, Object> vars) {
        // ① 定位引擎流程定义：优先用实例当初实际跑的那一版（proc_def_id），避免跑错版本；
        //    存量实例该列可能为空 → 回退「该 procKey 的最新部署」。
        String procDefId = inst.getProcDefId();
        if (procDefId == null || procDefId.isBlank()) {
            WfProcessDefinition def = loadDef(inst.getDefId());
            String procKey = (def == null) ? null : def.getProcKey();
            procDefId = (procKey == null || procKey.isBlank())
                ? null : processService.latestProcDefId(procKey, inst.getTenantId());
        }
        if (procDefId == null || procDefId.isBlank()) {
            throw new ServiceException("归档实例复活失败：流程定义未部署到引擎，无法重建运行态");
        }
        // ② 在目标节点新建运行态（正常发起 → token 移到目标节点；bizKey 沿用原实例，保持同一请求）
        String oldEngineInstId = inst.getEngineInstId();
        String newEngineInstId = processService.startInstanceAtActivity(procDefId, inst.getBizKey(), targetNodeKey, vars);
        // ③ 台账翻回运行中
        //    ⚠️ 必须用显式 UPDATE（而非 updateById）：MP updateById 默认 NOT_NULL 策略会**跳过 null 字段**，
        //    setEndTime(null) 不落库 → end_time 残留归档时间，实例已回运行态却带着结束时间。
        inst.setEngineInstId(newEngineInstId);
        inst.setStatus(WfInstance.STATUS_RUNNING);
        inst.setEndTime(null);
        inst.setCurrentNodeKey(targetNodeKey);
        inst.setProcDefId(procDefId);
        instanceMapper.update(Wrappers.<WfInstance>lambdaUpdate()
            .eq(WfInstance::getId, inst.getId())
            .set(WfInstance::getEngineInstId, newEngineInstId)
            .set(WfInstance::getStatus, WfInstance.STATUS_RUNNING)
            .set(WfInstance::getEndTime, null)
            .set(WfInstance::getCurrentNodeKey, targetNodeKey)
            .set(WfInstance::getProcDefId, procDefId));
        // ④ 去 wf_ 表预热：按新 engineInstId 写回 ACT_HI_PROCINST 业务列（旧归档行保留，不覆盖）
        actWriter.writeOnStart(inst, newEngineInstId, WfInstance.STATUS_RUNNING);
        log.info("[blade-workflow] 归档实例已复活为运行态. instId={}, oldEngineInstId={}, newEngineInstId={}, target={}",
            inst.getId(), oldEngineInstId, newEngineInstId, targetNodeKey);
    }

    /**
     * 强制收回目标节点的硬校验：① 节点必须真实存在于流程定义（防脏 key / 目标节点已被删）；② 必须是
     * 「引擎能停住」的 UserTask（创建0/审批1/提交2）。
     *
     * <p>归档(3)/等待(5)/自动(6)/网关(7) 不是等待态，token 移过去会立刻沿出口流出，表现为「收回了但节点
     * 没变」；落在网关上还会按条件重选分支（可能跳回原节点）。剔除口径与 {@code WfRejectManager} 一致，
     * 但对 nodeType 未配置（null）的节点保守放行，避免误伤既有流程。</p>
     */
    private WfProcessNode requireRecallTargetNode(Long defId, String targetNodeKey) {
        WfProcessNode node = loadNodes(defId).stream()
            .filter(n -> targetNodeKey.equals(n.getNodeKey()))
            .findFirst()
            .orElse(null);
        if (node == null) {
            throw new ServiceException("收回目标节点不存在于流程定义：" + targetNodeKey);
        }
        Integer type = node.getNodeType();
        if (type != null && type != 0 && type != 1 && type != 2) {
            throw new ServiceException("收回目标节点不是可停留的办理节点（创建/审批/提交）：" + targetNodeKey);
        }
        return node;
    }

    /**
     * 目标节点是否属于「本实例已办理过的节点」——越级回退判定（只作告警依据，不拦截）。
     *
     * <p>「已办理」= 本实例 {@code wf_task} 台账里出现过的 node_key 集合（每办理过一个节点就留下一条台账，
     * 与「谁办理过」的业务语义一致）。⚠️ 不能用 {@code wf_approval_log}：该表在「去 wf_ 表」改造后
     * <b>已停写</b>（审批意见真源改为 {@code ACT_HI_COMMENT}），实测全表 0 行，用它判定会永远读不到数据、
     * 使本告警形同虚设。</p>
     *
     * <p>既有「强制收回」的前端候选是全流程创建/审批节点（含尚未走到的后续节点），若在此硬拦截会造成既有
     * 功能回归，故只 warn 留痕；台账读不到（为空）时按「通过」处理，不阻断监管动作。</p>
     */
    private boolean recallTargetPassed(WfInstance inst, WfProcessNode targetNode) {
        // 创建节点始终允许（发起人重填场景）
        if (targetNode.getNodeType() != null && targetNode.getNodeType() == 0) {
            return true;
        }
        try {
            // 【③ 读点翻源】读源=act 走 ACT_HI_TASKINST ∪ ACT_RU_TASK 的 TASK_DEF_KEY_，不读 wf_task。
            // 口径与 wf 侧一致：同样【无 status 过滤】（本实例「出现过」的节点）。
            // ⚠️ 空集合同样按「通过」处理（照搬 wf 侧语义：台账读不到 → 不阻断监管动作）。
            if (taskActReader.actRead()) {
                Set<String> keys = taskActReader.passedNodeKeysFromAct(inst.getId());
                if (keys.isEmpty()) {
                    return true;
                }
                return keys.contains(targetNode.getNodeKey());
            }
            List<Object> passed = taskMapper.selectObjs(Wrappers.<WfTask>lambdaQuery()
                .select(WfTask::getNodeKey)
                .eq(WfTask::getInstId, inst.getId())
                .isNotNull(WfTask::getNodeKey));
            if (passed == null || passed.isEmpty()) {
                return true;
            }
            return passed.stream().anyMatch(o -> targetNode.getNodeKey().equals(String.valueOf(o)));
        } catch (Exception e) {
            log.warn("[blade-workflow] 读取本实例已办理节点失败（跳过越级回退告警）: instId={}, err={}",
                inst.getId(), e.getMessage());
            return true;
        }
    }

    /**
     * 流程监控「异常」聚合计数。
     *
     * <p>全部走 {@code COUNT}（不拉实体），其中超时按去重后的实例数统计（同一实例多待办只算一次）。
     * L3 三列用 {@code =0} 精确匹配：{@code NULL} 是「存量未自检」，按 §11.6 不算异常。</p>
     */
    @Override
    public Map<String, Object> monitorAnomalySummary() {
        // §1.3 委托监控：委托人只看授权范围的异常计数
        Long me = WfAuthUtil.userId();
        MonitorScopeView scope = WfAuthUtil.isAdmin() ? null : monitorScopeService.resolve(me);
        List<Long> scopedIds = null;
        if (scope != null) {
            if (!scope.isHasAny()) {
                Map<String, Object> empty = new LinkedHashMap<>();
                empty.put("overdue", 0L);
                empty.put("businessRowMissing", 0L);
                empty.put("requestIdUnbound", 0L);
                empty.put("deploymentDrift", 0L);
                empty.put("testInstances", 0L);
                return empty;
            }
            LambdaQueryWrapper<WfInstance> sq = Wrappers.<WfInstance>lambdaQuery();
            if (!scope.isAllDefs()) {
                sq.in(WfInstance::getDefId, scope.getDefIds());
            }
            sq.in(WfInstance::getStarter, scope.getStarterIds());
            scopedIds = instanceMapper.selectObjs(sq.select(WfInstance::getId)).stream()
                .map(this::toLong).collect(Collectors.toList());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        // 【③ 读点翻源】超时计数：读源=act 走 ACT_RU_TASK.DUE_DATE_（COUNT DISTINCT 实例），不读 wf_task
        long overdue;
        if (taskActReader.actRead()) {
            overdue = taskActReader.countOverdueInstancesFromAct(new Date(), scopedIds);
        } else {
            overdue = taskMapper.selectObjs(Wrappers.<WfTask>lambdaQuery()
                .select(WfTask::getInstId)
                .eq(WfTask::getStatus, WfTask.STATUS_TODO)
                .lt(WfTask::getDueTime, new Date())
                .in(scopedIds != null, WfTask::getInstId, scopedIds)
                .groupBy(WfTask::getInstId)).size();
        }
        data.put("overdue", overdue);
        data.put("businessRowMissing", instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
            .eq(WfInstance::getBusinessRowReady, 0)
            .in(scopedIds != null, WfInstance::getId, scopedIds)));
        data.put("requestIdUnbound", instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
            .eq(WfInstance::getRequestIdBound, 0)
            .in(scopedIds != null, WfInstance::getId, scopedIds)));
        data.put("deploymentDrift", instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
            .eq(WfInstance::getEngineDeploymentMatched, 0)
            .in(scopedIds != null, WfInstance::getId, scopedIds)));
        data.put("testInstances", instanceMapper.selectCount(Wrappers.<WfInstance>lambdaQuery()
            .eq(WfInstance::getIsTest, 1)
            .in(scopedIds != null, WfInstance::getId, scopedIds)));
        return data;
    }

    /**
     * 流程监控看板统计：状态分布 / 超时 / 异常 / 按流程定义分布 / 平均耗时。
     *
     * <p>委托监控：委托人按 {@code wf_monitor_scope} 授权范围统计；管理员看全租户。全部走计数/聚合，
     * 不拉全量实体（仅在按流程定义分布时按 id 聚合后映射名称）。</p>
     */
    @Override
    public Map<String, Object> monitorStats() {
        Long me = WfAuthUtil.userId();
        boolean admin = WfAuthUtil.isAdmin();
        MonitorScopeView scope = admin ? null : monitorScopeService.resolve(me);
        List<Long> scopedIds = null;
        if (scope != null) {
            if (!scope.isHasAny()) {
                Map<String, Object> empty = new LinkedHashMap<>();
                empty.put("total", 0L);
                empty.put("statusCounts", new long[]{0L, 0L, 0L, 0L, 0L, 0L});
                empty.put("running", 0L);
                empty.put("overdue", 0L);
                empty.put("anomalyTotal", 0L);
                empty.put("byDef", Collections.emptyList());
                empty.put("avgDurationMinutes", 0.0);
                return empty;
            }
            LambdaQueryWrapper<WfInstance> sq = Wrappers.<WfInstance>lambdaQuery();
            if (!scope.isAllDefs()) sq.in(WfInstance::getDefId, scope.getDefIds());
            sq.in(WfInstance::getStarter, scope.getStarterIds());
            // 与 monitorList 一致：排除已逻辑删实例（聚合查询 @TableLogic 未生效）
            sq.eq(WfInstance::getIsDeleted, 0);
            scopedIds = instanceMapper.selectObjs(sq.select(WfInstance::getId)).stream()
                .map(this::toLong).collect(Collectors.toList());
        }

        LambdaQueryWrapper<WfInstance> base = Wrappers.<WfInstance>lambdaQuery();
        if (scopedIds != null) base.in(WfInstance::getId, scopedIds);
        // 与 monitorList 一致：显式过滤已逻辑删实例（@TableLogic 在此聚合查询未生效），
        // 否则统计看板会把已删实例也算进 total/状态分布/按流程定义分布，与列表对不上
        base.eq(WfInstance::getIsDeleted, 0);
        base.select(WfInstance::getId, WfInstance::getStatus, WfInstance::getDefId,
            WfInstance::getStartTime, WfInstance::getEndTime,
            WfInstance::getBusinessRowReady, WfInstance::getRequestIdBound, WfInstance::getEngineDeploymentMatched);

        List<WfInstance> all = instanceMapper.selectList(base);

        long[] statusCounts = new long[6];
        Map<Long, long[]> byDefMap = new LinkedHashMap<>();
        long anomalyTotal = 0L;
        long durationSum = 0L;
        long durationCnt = 0L;
        for (WfInstance w : all) {
            int s = w.getStatus() == null ? WfInstance.STATUS_DRAFT : w.getStatus();
            if (s >= 0 && s <= 5) statusCounts[s]++;
            long[] d = byDefMap.computeIfAbsent(w.getDefId(), k -> new long[2]);
            d[0]++;
            if (s == WfInstance.STATUS_RUNNING) d[1]++;
            if (w.getBusinessRowReady() != null && w.getBusinessRowReady() == 0) anomalyTotal++;
            if (w.getRequestIdBound() != null && w.getRequestIdBound() == 0) anomalyTotal++;
            if (w.getEngineDeploymentMatched() != null && w.getEngineDeploymentMatched() == 0) anomalyTotal++;
            if (w.getEndTime() != null && w.getStartTime() != null) {
                durationSum += (w.getEndTime().getTime() - w.getStartTime().getTime());
                durationCnt++;
            }
        }

        // 【③ 读点翻源】超时计数：读源=act 走 ACT_RU_TASK.DUE_DATE_（COUNT DISTINCT 实例），不读 wf_task
        long overdue;
        if (taskActReader.actRead()) {
            overdue = taskActReader.countOverdueInstancesFromAct(new Date(), scopedIds);
        } else {
            overdue = taskMapper.selectObjs(Wrappers.<WfTask>lambdaQuery()
                .select(WfTask::getInstId)
                .eq(WfTask::getStatus, WfTask.STATUS_TODO)
                .lt(WfTask::getDueTime, new Date())
                .in(scopedIds != null, WfTask::getInstId, scopedIds)
                .groupBy(WfTask::getInstId)).size();
        }

        List<Map<String, Object>> byDef = new ArrayList<>();
        if (!byDefMap.isEmpty()) {
            List<WfProcessDefinition> defs = defMapper.selectList(
                Wrappers.<WfProcessDefinition>lambdaQuery().in(WfProcessDefinition::getId, byDefMap.keySet()));
            Map<Long, String> names = new LinkedHashMap<>();
            defs.forEach(d -> names.put(d.getId(), d.getName()));
            for (Map.Entry<Long, long[]> e : byDefMap.entrySet()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("defId", e.getKey());
                m.put("defName", names.getOrDefault(e.getKey(), "未知流程"));
                m.put("count", e.getValue()[0]);
                m.put("running", e.getValue()[1]);
                byDef.add(m);
            }
            byDef.sort((a, b) -> Long.compare((Long) b.get("count"), (Long) a.get("count")));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", (long) all.size());
        data.put("statusCounts", statusCounts);
        data.put("running", statusCounts[0]);
        data.put("overdue", overdue);
        data.put("anomalyTotal", anomalyTotal);
        data.put("byDef", byDef);
        data.put("avgDurationMinutes", durationCnt > 0
            ? Math.round((double) durationSum / durationCnt / 60000.0 * 10.0) / 10.0 : 0.0);
        return data;
    }

    /**
     * 监控级「可回退节点」查询：返回本实例已办理过的节点 + 创建节点（结构与运行时交集）。
     *
     * <p>候选 = {@code WfRejectManager} 的结构候选（BPMN 反向 BFS，已剔除 3/5/6/7 引擎停不住的类型）
     * ∩ {@code 已办理过(wf_task 台账 node_key) ∪ 创建节点}，按离当前节点由近及远排序（算法已保证）。</p>
     *
     * <p>与任务级 {@code rejectNodes} 的区别：任务级候选是「该任务可退的纯结构上游」；监控级额外叠加
     * 「必须本实例走过」的运行时约束，避免监管把单子退到尚未到达的节点。</p>
     */
    @Override
    public RejectCandidatesVO monitorRejectableNodes(Long instId) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        if (isTestInstance(inst)) {
            throw new ServiceException("测试实例不支持回退");
        }
        // ⚠️ 归档态（status=APPROVED）：引擎运行态已删、current_node_key 为空（办结时清空），无「当前节点」
        //    → 反向 BFS 无起点。候选改为「已办理过节点 ∪ 创建节点」（与 monitorRejectTo 归档硬校验同口径），
        //    否则本接口直接 400「无法确定当前节点」，归档回退 / 强制收回在界面上根本走不下去。
        boolean archived = inst.getStatus() != null && inst.getStatus() == WfInstance.STATUS_APPROVED;
        String currentNodeKey = resolveCurrentNodeKey(inst);
        if (!archived && (currentNodeKey == null || currentNodeKey.isBlank())) {
            throw new ServiceException("无法确定当前节点，无法回退");
        }
        List<WfProcessNode> finalNodes;
        if (archived) {
            finalNodes = archivedCandidates(inst.getDefId(), instId);
        } else {
            WfProcessNode currentNode = loadNode(inst.getDefId(), currentNodeKey);
            // 结构候选（纯 BPMN 反向 BFS，已剔除 3/5/6/7）
            List<WfProcessNode> structCandidates = rejectManager.computeRejectableNodes(
                inst.getDefId(), currentNodeKey, currentNode);
            // 运行时「已办理过」节点集：wf_task 台账 node_key（该表仍在写，比 wf_approval_log 可靠）
            Set<String> passed = loadPassedNodeKeys(instId);
            String createNodeKey = resolveCreateNodeKey(inst.getDefId());
            // 交集：结构候选中「已办理过」或「创建节点」
            finalNodes = structCandidates.stream()
                .filter(n -> passed.contains(n.getNodeKey())
                    || (createNodeKey != null && createNodeKey.equals(n.getNodeKey())))
                .collect(Collectors.toList());
        }

        RejectCandidatesVO vo = new RejectCandidatesVO();
        vo.setType(2); // 选择退回：弹窗显式选节点（监控回退不允许误退，始终让用户点选）
        vo.setDefaultNodeKey(finalNodes.isEmpty() ? null : finalNodes.get(0).getNodeKey());
        vo.setRemind(true);
        vo.setChangeNode(false); // 监控候选已固定，不允许改节点
        Long admin = WfAuthUtil.userId();
        List<RejectCandidateVO> nodes = new ArrayList<>();
        for (WfProcessNode n : finalNodes) {
            RejectCandidateVO c = new RejectCandidateVO();
            c.setNodeKey(n.getNodeKey());
            c.setNodeName(n.getNodeName());
            c.setNodeType(n.getNodeType());
            c.setOperators(resolveNodeOperatorNames(inst, n, admin));
            nodes.add(c);
        }
        vo.setNodes(nodes);
        return vo;
    }

    /**
     * 归档实例的回退候选：已办理过的节点（按最近一次办理由近及远）+ 创建节点（末位，「重填」语义）。
     *
     * <p>归档态没有「当前节点」，无法做反向 BFS；候选直接取 wf_task 台账（DONE）里真实走过的节点，
     * 并按 {@code requireRecallTargetNode} 同口径过滤引擎停不住的类型（剔除 3 归档 / 5 等待 / 6 自动 /
     * 7 网关，nodeType 未配置保守放行），保证弹窗里选得到的项回退时一定能通过硬校验。</p>
     */
    private List<WfProcessNode> archivedCandidates(Long defId, Long instId) {
        // 【③ 读点翻源】读源=act：已办节点取 ACT_HI_TASKINST 的 BUSINESS_STATUS_='DONE' 行（按 END_TIME_ 倒序）；
        // wf 侧为 status=DONE(2) 的行按 id 倒序 —— 集合等价，顺序仅影响候选弹窗展示次序。
        Collection<String> doneNodeKeys;
        if (taskActReader.actRead()) {
            doneNodeKeys = taskActReader.doneNodeKeysFromAct(instId);
        } else {
            // 按任务 id 倒序 ≈ 最近办理在前；LinkedHashMap putIfAbsent 保序去重（每节点取最近一次）
            List<WfTask> doneTasks = taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                .eq(WfTask::getInstId, instId)
                .eq(WfTask::getStatus, WfTask.STATUS_DONE)
                .isNotNull(WfTask::getNodeKey)
                .orderByDesc(WfTask::getId));
            Map<String, WfTask> latest = new LinkedHashMap<>();
            for (WfTask t : doneTasks) {
                if (t.getNodeKey() != null && !t.getNodeKey().isBlank()) {
                    latest.putIfAbsent(t.getNodeKey(), t);
                }
            }
            doneNodeKeys = latest.keySet();
        }
        Map<String, WfProcessNode> nodeMap = loadNodes(defId).stream()
            .collect(Collectors.toMap(WfProcessNode::getNodeKey, n -> n, (a, b) -> a));
        List<WfProcessNode> out = new ArrayList<>();
        for (String key : doneNodeKeys) {
            WfProcessNode n = nodeMap.get(key);
            if (n == null) {
                continue;
            }
            if (n.getNodeType() != null && n.getNodeType() != 0 && n.getNodeType() != 1
                && n.getNodeType() != 2) {
                continue;
            }
            out.add(n);
        }
        String createNodeKey = resolveCreateNodeKey(defId);
        if (createNodeKey != null) {
            WfProcessNode create = nodeMap.get(createNodeKey);
            if (create != null && !out.contains(create)) {
                out.add(create);
            }
        }
        return out;
    }

    /**
     * 监控级「回退到指定节点」：把实例回退到已办理过的节点或创建节点（实例保持运行、不终止）。
     *
     * <p>引擎侧与 {@code WfTaskServiceImpl#reject} / {@code forceRecallTo} 同链路：关闭当前未办任务 →
     * 留痕 → injectMiCollectionVars → moveActivity → advance(REJECT) → 节点后附加操作（退回时触发）。</p>
     *
     * <p>区别于任务级 reject：① 目标必须 ∈「已办理过 ∪ 创建节点」（硬校验，候选由服务端下发，不会出现越级选项）；
     * ② 留痕人记当前操作人（监管动作，与「强制收回」一致，任务级记节点接收人）；③ 意见必填。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean monitorRejectTo(Long instId, String targetNodeKey, String opinion, Integer resubmitMode,
                                   boolean runPreOperate) {
        if (opinion == null || opinion.isBlank()) {
            throw new ServiceException("回退意见必填（监管留痕，便于审计）");
        }
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        if (isTestInstance(inst)) {
            throw new ServiceException("测试实例不支持回退");
        }
        // 归档态（status=APPROVED）：归档已删除引擎运行态，无「当前待办节点」→ 走复活路径
        boolean archived = inst.getStatus() != null && inst.getStatus() == WfInstance.STATUS_APPROVED;
        WfArchiveRecallPolicy policy = archivePolicy(inst.getDefId());
        String currentNodeKey;
        if (archived) {
            // 新能力：必须显式开启「归档后允许流程干预」（对标 既有规范 workflow_base.isoveriv），否则拒绝
            if (!policy.isInterveneFromArchiveEnabled()) {
                throw new ServiceException("该流程未开启「归档后允许流程干预」，无法回退已归档实例");
            }
            currentNodeKey = null;
        } else {
            if (!policy.isRejectEnabled()) {
                // 既有能力：缺省保持原有行为，仅当流程显式关闭「允许监控回退」时拒绝
                throw new ServiceException("该流程未开启「允许监控回退」，无法回退");
            }
            currentNodeKey = resolveCurrentNodeKey(inst);
            if (currentNodeKey == null || currentNodeKey.isBlank()) {
                throw new ServiceException("无法确定当前节点，无法回退");
            }
        }
        if (targetNodeKey == null || targetNodeKey.isBlank()) {
            throw new ServiceException("回退目标节点不能为空");
        }
        // 目标合法性硬校验：节点真实存在 + 引擎可停住（nodeType 0/1/2）
        WfProcessNode targetNode = requireRecallTargetNode(inst.getDefId(), targetNodeKey);
        if (!archived && targetNodeKey.equals(currentNodeKey)) {
            throw new ServiceException("目标节点与当前节点相同，无需回退");
        }
        // 「已办理过 + 创建节点」硬校验（监控回退口径，比强制收回更严）
        Set<String> passed = loadPassedNodeKeys(instId);
        String createNodeKey = resolveCreateNodeKey(inst.getDefId());
        if (!passed.contains(targetNodeKey) && !(createNodeKey != null && createNodeKey.equals(targetNodeKey))) {
            throw new ServiceException("回退目标节点不是本实例已办理过的节点（仅允许退到已办理节点或创建节点）：" + targetNodeKey);
        }
        Long admin = WfAuthUtil.userId();
        // 暂停态：与「强制收回」一致，先 activate 解除暂停（副作用：实例回到运行中）
        if (inst.getStatus() != null && inst.getStatus() == WfInstance.STATUS_SUSPENDED) {
            writeHelper.activate(inst);
        }
        // ① 关闭当前节点全部 TODO 待办（监管语义：整单收回该节点办理权），并同步业务列
        for (WfTask t : collectPendingCloseTasks(instId)) {
            t.setStatus(WfTask.STATUS_DONE);
            t.setOperateTime(new Date());
            // 批次 1：不再更新 wf_task 台账，sync 已委托直写器写 ACT 业务列
            taskActWriter.sync(t);
        }
        // ② 留痕：记录当前操作人（管理员），意见前缀标注为监控回退
        //    归档态无「离开的节点」，落点记目标节点。
        recordLog(instId, archived ? targetNodeKey : currentNodeKey, admin, WfApprovalLog.LOG_REJECT,
            "[监控回退]" + opinion);
        // ③ 引擎回退：token 移回目标节点，实例不终止
        Map<String, Object> vars = new LinkedHashMap<>();
        // 引擎多实例：目标节点可能是 MI 节点，进入前集合变量必须就绪（与 reject / forceRecallTo 同口径）
        injectMiCollectionVars(inst.getDefId(), inst, vars,
            inst.getStarter() != null ? inst.getStarter() : admin);
        // 逐级/直达：默认逐级（清残留），直达则写标记
        //    归档态无「离开的节点」→ 直达标记无意义，一律按逐级处理
        int rm = (archived) ? REJECT_RESUBMIT_SEQUENTIAL
            : ((resubmitMode != null) ? resubmitMode : REJECT_RESUBMIT_SEQUENTIAL);
        if (rm == REJECT_RESUBMIT_DIRECT) {
            vars.put(VAR_RESUBMIT_DIRECT_NODE, currentNodeKey);
        } else {
            try {
                processService.removeVariables(inst.getEngineInstId(), List.of(VAR_RESUBMIT_DIRECT_NODE));
            } catch (Exception e) {
                log.warn("[blade-workflow] 清理「直达本节点」标记失败（忽略）: instId={}, err={}", instId, e.getMessage());
            }
        }
        if (archived) {
            // 归档态：运行态已被归档删除，无法原地 moveActivity → 改为「在目标节点新建运行态」
            reviveArchivedAt(inst, targetNodeKey, vars);
        } else {
            processService.moveActivity(inst.getEngineInstId(), currentNodeKey, targetNodeKey, vars);
        }
        // ④ 按引擎当前活动任务同步 wf_task / 当前节点，为目标节点生成待办
        //    runPreOperate=false 时跳过目标节点的「节点前附加操作」（监管退回到指定节点的开关控制）
        advance(instId, inst.getStarter() != null ? inst.getStarter() : admin, null, null,
            AdvanceSrc.REJECT, runPreOperate);
        // ⑤ 节点后附加操作（仅执行勾选「退回时触发」的条目；退回语义，与任务级 reject 一致）
        //    归档态无「离开的节点」→ 跳过
        if (!archived) {
            WfProcessNode currentNode = loadNode(inst.getDefId(), currentNodeKey);
            if (currentNode != null) {
                nodeActionExecutor.execute(inst, currentNode, NodeActionExecutor.PHASE_POST, admin, true);
            }
        }
        return true;
    }

    /** 是否测试实例（is_test=1）：测试实例禁止监控回退，避免破坏测试数据 */
    private boolean isTestInstance(WfInstance inst) {
        return inst.getIsTest() != null && inst.getIsTest() == 1;
    }

    /** 本实例「已办理过」的节点 Key 集合（wf_task 台账 node_key；该表仍在写） */
    private Set<String> loadPassedNodeKeys(Long instId) {
        // 【③ 读点翻源】读源=act 走 ACT_HI_TASKINST ∪ ACT_RU_TASK 的 TASK_DEF_KEY_，不读 wf_task。
        // 口径与 wf 侧严格一致：**无 status 过滤**（本实例「出现过」的节点，含当前待办与协办/抄送/传阅），
        // 翻源不得改变语义 —— 否则监控回退的落点范围会被收窄。
        if (taskActReader.actRead()) {
            return taskActReader.passedNodeKeysFromAct(instId);
        }
        List<Object> keys = taskMapper.selectObjs(Wrappers.<WfTask>lambdaQuery()
            .select(WfTask::getNodeKey)
            .eq(WfTask::getInstId, instId)
            .isNotNull(WfTask::getNodeKey));
        Set<String> set = new HashSet<>();
        if (keys != null) {
            for (Object o : keys) {
                if (o != null) {
                    set.add(String.valueOf(o));
                }
            }
        }
        return set;
    }

    /**
     * 解析候选节点的当前操作者姓名（退回弹窗「操作者」列展示用，与 WfTaskServiceImpl 同口径）。
     *
     * <p>创建节点(0) = 发起人本人；其余节点走 {@link WfOperatorResolver#resolve}（与流转 advance 生成待办同一口径）。
     * 解析失败 / 为空返回 {@code null}（前端显示 -）：绝不抛异常阻塞回退弹窗。</p>
     */
    private String resolveNodeOperatorNames(WfInstance inst, WfProcessNode node, Long currentOperator) {
        try {
            List<Long> ids;
            if (node.getNodeType() != null && node.getNodeType() == 0) {
                ids = inst.getStarter() == null ? List.of() : List.of(inst.getStarter());
            } else {
                ids = operatorResolver.resolve(inst.getDefId(), node.getNodeKey(), inst.getId(),
                    inst.getStarter(), currentOperator);
            }
            if (ids == null || ids.isEmpty()) {
                return null;
            }
            List<String> names = new ArrayList<>();
            for (Long id : ids) {
                if (id == null || id <= 0 || names.size() >= MAX_OPERATOR_NAMES) {
                    continue;
                }
                try {
                    R<UserInfo> r = userClient.userInfo(id);
                    if (r != null && r.getData() != null && r.getData().getUser() != null
                        && r.getData().getUser().getId() != null
                        && r.getData().getUser().getRealName() != null) {
                        names.add(r.getData().getUser().getRealName());
                    }
                } catch (Exception ignore) {
                    // 单个用户查询失败不影响整列展示
                }
            }
            if (names.isEmpty()) {
                return null;
            }
            String joined = String.join("、", names);
            return ids.size() > MAX_OPERATOR_NAMES ? joined + " 等" + ids.size() + "人" : joined;
        } catch (Exception e) {
            log.debug("[blade-workflow] 解析回退候选节点操作者失败. defId={}, nodeKey={}",
                inst.getDefId(), node.getNodeKey(), e);
            return null;
        }
    }

    /** 当前节点Key：优先取未办任务所在节点，回退实例表当前节点 */
    private String resolveCurrentNodeKey(WfInstance inst) {
        // direct 模式：wf_task 为空 → 恒回退 inst.getCurrentNodeKey()（单一值），
        // 并行分支/多待办时与真实活跃节点不一致 → 强制归档范围判定、监控回退落点可能出错。
        List<WfTask> todos = ledgerMode.isDirect()
            ? taskActReader.activeTasksFromAct(inst.getId(), null, null, false)
            : taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                .eq(WfTask::getInstId, inst.getId())
                .eq(WfTask::getStatus, WfTask.STATUS_TODO));
        if (!todos.isEmpty() && todos.get(0).getNodeKey() != null && !todos.get(0).getNodeKey().isBlank()) {
            return todos.get(0).getNodeKey();
        }
        return inst.getCurrentNodeKey();
    }

    /** 创建/申请人填单节点Key（nodeType=0）：「收回重填」的默认落点 */
    private String resolveCreateNodeKey(Long defId) {
        List<WfProcessNode> nodes = loadNodes(defId);
        if (nodes != null) {
            for (WfProcessNode n : nodes) {
                if (n.getNodeType() != null && n.getNodeType() == 0) {
                    return n.getNodeKey();
                }
            }
        }
        return null;
    }

    /**
     * 批量监管动作（stop/resume/archive/recall/delete）：逐条隔离，返回成功/失败汇总。
     *
     * <p>不包整批事务：单条失败仅计入 failed，不影响其余；每条动作自身带事务边界。</p>
     */
    @Override
    public MonitorBatchResult batchMonitorAction(List<Long> ids, String action) {
        MonitorBatchResult r = new MonitorBatchResult();
        List<String> success = new ArrayList<>();
        Map<String, String> failed = new LinkedHashMap<>();
        if (ids == null || ids.isEmpty()) {
            r.setSuccess(success);
            r.setFailed(failed);
            return r;
        }
        for (Long id : ids) {
            try {
                switch (action) {
                    case "stop":
                        stop(id);
                        break;
                    case "resume":
                        resume(id);
                        break;
                    case "archive":
                        forceArchive(id, "批量强制归档");
                        break;
                    case "recall":
                        forceRecall(id, "批量强制收回");
                        break;
                    case "delete":
                        forceDelete(id);
                        break;
                    default:
                        throw new ServiceException("未知批量动作: " + action);
                }
                success.add(String.valueOf(id));
            } catch (Exception e) {
                failed.put(String.valueOf(id), e.getMessage());
            }
        }
        r.setSuccess(success);
        r.setFailed(failed);
        return r;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void advance(Long instId) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            return;
        }
        advance(instId, inst.getStarter(), null, null, AdvanceSrc.START);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void advance(Long instId, Long currentOperator) {
        advance(instId, currentOperator, null, null, AdvanceSrc.SUBMIT);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void advance(Long instId, Long currentOperator, String overrideNodeKey, Long overrideAssignee) {
        advance(instId, currentOperator, overrideNodeKey, overrideAssignee, AdvanceSrc.SUBMIT);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void advance(Long instId, Long currentOperator, String overrideNodeKey, Long overrideAssignee, AdvanceSrc src) {
        advanceInternal(instId, currentOperator, overrideNodeKey, overrideAssignee, null,
            AdvanceSrc.of(src), new LinkedHashSet<>(), true);
    }

    /**
     * 退回 / 监管退回到指定节点等场景用：在 {@link #advance(Long, Long, String, Long, AdvanceSrc)} 基础上，
     * 提供 {@code runPreOperate} 开关控制是否执行目标（新激活）节点的「节点前附加操作」。
     * 缺省 true（与常规流转一致）；退回时若希望跳过前附加操作（避免重复触发业务副作用）可传 false。
     */
    @Transactional(rollbackFor = Exception.class)
    public void advance(Long instId, Long currentOperator, String overrideNodeKey, Long overrideAssignee,
                        AdvanceSrc src, boolean runPreOperate) {
        advanceInternal(instId, currentOperator, overrideNodeKey, overrideAssignee, null,
            AdvanceSrc.of(src), new LinkedHashSet<>(), runPreOperate);
    }

    /**
     * 推进实例主体（多目标指定流转专用：按节点 Key 分别指定操作者）。
     *
     * @param overrideAssignees 节点Key → 指定操作者ID（仅对该节点的待办生效；未列出的节点按自身设置解析）
     */
    @Transactional(rollbackFor = Exception.class)
    public void advance(Long instId, Long currentOperator, Map<String, Long> overrideAssignees, AdvanceSrc src) {
        advanceInternal(instId, currentOperator, null, null, overrideAssignees,
            AdvanceSrc.of(src), new LinkedHashSet<>(), true);
    }

    /**
     * 推进实例主体。
     *
     * <p>{@code fallbackVisited} 记录「因异常兜底被自动跳过」的节点 Key，用于防止
     * 多个节点连续无操作者时无限递归：同一节点只兜底一次，二次命中直接回退原有行为。</p>
     */
    /** 跨网关流转时生成可读路由说明，写入流转意见的 routeDecision 字段 */
    private String describeGatewayRoute(Long defId, String from, String to) {
        if (defId == null || from == null || to == null) {
            return null;
        }
        List<WfProcessNode> nodes = loadNodes(defId);
        List<WfNodeLink> links = loadLinks(defId);
        for (WfProcessNode gw : nodes) {
            if (!Integer.valueOf(7).equals(gw.getNodeType())) {
                continue;
            }
            boolean incoming = links.stream().anyMatch(l -> from.equals(l.getFromNodeKey())
                && gw.getNodeKey().equals(l.getToNodeKey()));
            if (!incoming) {
                continue;
            }
            WfNodeLink chosen = links.stream()
                .filter(l -> gw.getNodeKey().equals(l.getFromNodeKey()) && to.equals(l.getToNodeKey()))
                .findFirst().orElse(null);
            if (chosen == null) {
                continue;
            }
            String label = gw.getNodeName() == null || gw.getNodeName().isBlank()
                ? gw.getNodeKey() : gw.getNodeName();
            String outlet = (chosen.getConditionCn() != null && !chosen.getConditionCn().isBlank())
                ? chosen.getConditionCn()
                : ((chosen.getConditionExpr() != null && !chosen.getConditionExpr().isBlank())
                    ? chosen.getConditionExpr() : "无条件");
            return "网关【" + label + "】→ 出口【" + outlet + "】"
                + (Integer.valueOf(1).equals(chosen.getIsDefault()) ? "（默认出口）" : "");
        }
        return null;
    }

    private void advanceInternal(Long instId, Long currentOperator, String overrideNodeKey,
                                 Long overrideAssignee, Map<String, Long> overrideAssignees,
                                 AdvanceSrc src, Set<String> fallbackVisited, boolean runPreOperate) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            return;
        }
        List<TaskVO> engineTasks = processService.currentTasks(inst.getEngineInstId());

        // 引擎无活动任务 → 流程结束
        if (engineTasks.isEmpty()) {
            // ── 引擎 active 但未结束：绝不归档（无关于 archive-signal 开关）──
            // 典型场景：排他网关带 camunda:asyncAfter=true，财务审核提交后引擎把后续流转挂到
            // 异步作业，此刻 ACT_RU_TASK 为空但实例仍 active。旧轨（archive-signal=false）
            // 只看「无 UserTask」就置 APPROVED，导致付款/回查节点被整体跳过、流程假归档。
            // 正确性缺陷修复：无论开关如何，只要引擎实例仍 active 就不归档，保持 RUNNING
            // 由后续 advance / 异步作业继续执行到真正的结束事件。
            if (!processService.isProcessInstanceEnded(inst.getEngineInstId())) {
                String waitNode = processService.activeWaitActivityId(inst.getEngineInstId());
                String shownNode = waitNode == null ? inst.getCurrentNodeKey() : waitNode;
                inst.setCurrentNodeKey(shownNode);
                instanceMapper.updateById(inst);
                actWriter.writeCurrentNodeKey(inst.getEngineInstId(), shownNode);
                log.info("[archive-guard] 引擎仍 active（无UserTask但有异步作业/等待态），不归档. instId={}, waitNode={}",
                    instId, shownNode);
                return;
            }
            // ── 双轨开关 archive-signal（2026-11-17，flowtable 扩展安全垫）──
            // 旧轨(false)：沿用下方「ACT_RU_TASK 空即归档」全部原逻辑，逐字节保留。
            // 新轨(true)：ReceiveTask/Timer 等「引擎仍 active 但无 UserTask」的等待态不得归档，
            //            否则误置终态且 actWriter.writeLifecycle 双写不可逆。
            // （上面的无条件守卫已覆盖 active 场景，此处保留开关语义兼容既有调用方）
            String lastNodeKey = inst.getCurrentNodeKey();
            // 子流程：全部归档才能提交 —— 主流程若仍有未归档子流程，暂缓归档（保持进行中）
            if (subflowService.holdForSubflow(instId)) {
                log.info("[blade-workflow] 主流程因「全部归档才能提交」暂缓归档，等待子流程. instId={}", instId);
                return;
            }
            inst.setStatus(WfInstance.STATUS_APPROVED);
            inst.setEndTime(new Date());
            inst.setCurrentNodeKey("");
            instanceMapper.updateById(inst);
            // 去 wf_ 表预热：归档终态 + 当前节点双写回 ACT_*
            actWriter.writeLifecycle(inst.getEngineInstId(), WfInstance.STATUS_APPROVED, inst.getEndTime());
            actWriter.writeCurrentNodeKey(inst.getEngineInstId(), "");
            // 归档补一条流转意见：否则「流转意见」里只有各办理节点，看不到最终归档这一步。
            appendArchiveLog(inst, lastNodeKey);
            // 节点信息 → 运行时消费：归档后子流程触发（settings.subflow.trigger=afterArchive）
            // 测试态：跳过附加操作/子流程副作用，避免污染真实业务数据（按istest）
            if (inst.getIsTest() == null || inst.getIsTest() != 1) {
                if (lastNodeKey != null && !lastNodeKey.isEmpty()) {
                    nodeActionExecutor.triggerSubflow(inst, loadNode(inst.getDefId(), lastNodeKey),
                        NodeActionExecutor.TRIGGER_AFTER_ARCHIVE, inst.getStarter());
                }
            }
            // 子流程归档回调：本实例为子流程时，回写关系并推进主流程
            if (inst.getParentId() != null) {
                subflowService.onSubflowArchived(inst.getId());
            }
            return;
        }

        String nodeKey = engineTasks.get(0).getTaskDefinitionKey();
        String oldNodeKey = inst.getCurrentNodeKey();
        boolean nodeChanged = !nodeKey.equals(oldNodeKey);
        if (nodeChanged) {
            inst.setCurrentNodeKey(nodeKey);
        }
        instanceMapper.updateById(inst);
        // 去 wf_ 表预热：当前节点双写回 ACT_*（每次流转同步，幂等）
        actWriter.writeCurrentNodeKey(inst.getEngineInstId(), inst.getCurrentNodeKey());
        if (nodeChanged && (inst.getIsTest() == null || inst.getIsTest() != 1)) {
            // 离开旧节点 → 关闭其上残留的协办/征询待办（非阻塞，随节点推进一并清掉）
            if (oldNodeKey != null && !oldNodeKey.isEmpty()) {
                closeCoadjutantTasks(instId, oldNodeKey);
                // 出口级附加操作：离开 oldNode → 进入 nodeKey 时执行（按连线附加操作）
                nodeActionExecutor.executeLink(inst, inst.getDefId(), oldNodeKey, nodeKey, inst.getStarter());
                // 网关跨节点流转留痕：把命中的出口/默认出口写入流转意见，便于解释"为什么走这里"
                String routeDecision = describeGatewayRoute(inst.getDefId(), oldNodeKey, nodeKey);
                if (routeDecision != null) {
                    Long logOperator = currentOperator != null ? currentOperator : inst.getStarter();
                    writeHelper.appendLog(instId, null, nodeKey, logOperator,
                        WfApprovalLog.LOG_COMMENT, routeDecision, routeDecision);
                }
            }
            // 新节点激活 → 执行「节点前附加操作」（受「流程异常处理」策略保护）
            // 测试态：跳过附加操作副作用；runPreOperate=false（如监控退回到指定节点时关闭）可跳过，
            // 避免退回场景下对目标节点重复触发业务副作用
            if (runPreOperate) {
                nodeActionExecutor.execute(inst, loadNode(inst.getDefId(), nodeKey),
                    NodeActionExecutor.PHASE_PRE, inst.getStarter());
            }
        }

        for (TaskVO t : engineTasks) {
            String tk = t.getTaskDefinitionKey();
            // 引擎多实例节点：每条引擎任务 = 一人，直接生成一条 wf_task（取引擎 assignee），
            // 避免再按「节点操作者」展开导致 N×N 重复。完成条件驱动的放行由引擎负责。
            if (isEngineMultiInstance(inst, tk)) {
                Long a = parseAssignee(t.getAssignee());
                if (a != null && a != 0L) {
                    if (!existsTask(instId, t.getTaskId(), a)) {
                        insertTask(inst, t, a, tk);
                    }
                } else {
                    // 引擎未给办理人：创建节点（申请人填单）回退到发起人，保证退回重提交时
                    // 前端 /task/todo 能按发起人查到 taskId、办理页可编辑（否则 assignee=null
                    // 生成无人可办的占位待办 → 流程永久卡在创建节点，端到端测试实测）。
                    Long fallback = null;
                    WfProcessNode terminalNode = loadNode(inst.getDefId(), tk);
                    if (terminalNode != null && Integer.valueOf(0).equals(terminalNode.getNodeType())
                        && inst.getStarter() != null) {
                        fallback = inst.getStarter();
                        log.warn("[blade-workflow] 创建节点多实例任务未给办理人，回退发起人: "
                                + "instId={}, nodeKey={}, starter={}", instId, tk, fallback);
                    }
                    if (!existsTask(instId, t.getTaskId(), fallback)) {
                        insertTask(inst, t, fallback, tk);
                    }
                }
                createCoadjutantTasks(inst, t, tk);
                continue;
            }
            // ⓪ 「指定流转」：用户手工指定的下一节点，其操作者以用户选择为准（模式1）；
            //    多目标模式（模式3）下按节点Key指定操作者（overrideAssignees）。
            Long override = overrideAssignee;
            if (override == null && overrideAssignees != null) {
                override = overrideAssignees.get(tk);
            }
            if (overrideNodeKey != null && overrideNodeKey.equals(tk) && override != null) {
                if (!existsTask(instId, t.getTaskId(), override)) {
                    insertTask(inst, t, override, tk);
                }
                continue;
            }
            if (override != null) {
                // 多目标：该节点被显式指定了操作者，直接生成该待办并跳过常规解析
                if (!existsTask(instId, t.getTaskId(), override)) {
                    insertTask(inst, t, override, tk);
                }
                continue;
            }
            // ① 优先按「节点操作者」展开：一个节点可生成多条待办（或签/会签/依次由 WfTaskServiceImpl 推进门禁控制）
            List<Long> assignees = operatorResolver.resolve(inst.getDefId(), tk, instId, inst.getStarter(), currentOperator);
            Long engineAssignee = parseAssignee(t.getAssignee());
            boolean engineHasAssignee = engineAssignee != null && engineAssignee != 0L;
            // ①.5 解析不到操作者、且引擎也没给办理人 → 按「流程异常处理」兜底（仅提交链路）
            if (assignees.isEmpty() && !engineHasAssignee
                && applyExceptionFallback(inst, tk, src, fallbackVisited, currentOperator)) {
                // 兜底已把引擎 token 移到别处 → 重新读引擎活动任务并同步（visited 防环，深度有限）
                advanceInternal(instId, currentOperator, null, null, null, AdvanceSrc.SUBMIT, fallbackVisited, true);
                return;
            }
            if (assignees.isEmpty()) {
                WfProcessNode emptyNode = loadNode(inst.getDefId(), tk);
                String nodeLabel = (emptyNode != null && emptyNode.getNodeName() != null && !emptyNode.getNodeName().isBlank())
                    ? emptyNode.getNodeName() + "(" + tk + ")" : tk;
                Integer emptyType = emptyNode == null ? null : emptyNode.getNodeType();
                // 终端/非办理节点（创建0 / 归档3 / 网关7）：解析不到操作者不阻断流转。
                // ★ 创建节点（nodeType=0）特殊处理：创建节点 = 申请人填单，办理人就是发起人。
                //   退回发起人重提交场景下，opType=4(所有人) 解析可能因用户服务抖动返回空，
                //   旧逻辑生成 assignee=null 的占位待办 → 前端 /task/todo 按当前用户查不到 taskId
                //   → 办理页只读、无提交按钮 → 流程永久卡在创建节点（端到端测试实测）。
                //   这里显式回退到发起人，保证退回后发起人能重新提交。
                if (emptyType != null && (emptyType == 0 || emptyType == 3 || emptyType == 7)) {
                    Long terminalAssignee = engineAssignee;
                    if (emptyType == 0 && terminalAssignee == null && inst.getStarter() != null) {
                        terminalAssignee = inst.getStarter();
                        log.warn("[blade-workflow] 创建节点未解析到操作者，回退发起人作为办理人（退回重提交链路）: "
                                + "instId={}, nodeKey={}, starter={}", instId, tk, terminalAssignee);
                    }
                    if (!existsTask(instId, t.getTaskId(), terminalAssignee)) {
                        if (terminalAssignee == null) {
                            log.error("[blade-workflow] 终端/网关节点未解析到操作者，已生成占位待办（无人可办，需人工介入）: "
                                    + "instId={}, nodeKey={}, engineAssignee={}", instId, tk, engineAssignee);
                        }
                        insertTask(inst, t, terminalAssignee, tk);
                    }
                    continue;
                }
                // ② 可办理节点（审批/会签/或签/依次等）解析不到操作者且未配兜底 → 2026-10-09 拍板：
                // 阻断当前提交并抛错点名下个节点，绝不允许「静默生成无人待办」或「无声推进」。
                // 事务回滚，当前节点保持原状（卡在当前节点），用户完善配置或配「流程异常处理」后可重试。
                log.error("[blade-workflow] 可办理节点未解析到操作者且未配置「流程异常处理」兜底，阻断提交: "
                        + "instId={}, nodeKey={}, engineAssignee={}", instId, tk, engineAssignee);
                try {
                    appendLog(inst.getId(), null, tk, WfAuthUtil.systemId(), WfApprovalLog.LOG_SUPERVISE,
                        "节点「" + nodeLabel + "」未解析到操作者（操作者可能已离职/未配置），且未配置「流程异常处理」，"
                            + "流程已阻断在当前节点");
                } catch (Exception logEx) {
                    log.warn("[blade-workflow] 写「未解析到操作者」留痕失败: instId={}, nodeKey={}, {}", instId, tk, logEx.getMessage());
                }
                throw new org.springblade.core.log.exception.ServiceException(
                    "流程流转被阻止：下一节点「" + nodeLabel + "」未解析到任何办理人"
                        + "（操作者可能已离职/未配置），且未配置「流程异常处理」。"
                        + "当前节点提交未推进，请完善该节点办理人设置或为其配置「流程异常处理」后再提交。");
            }
            for (Long uid : assignees) {
                // 幂等键改为 (engineTaskId, assignee)，否则同节点第二人会被 engineTaskId 去重掉
                if (existsTask(instId, t.getTaskId(), uid)) {
                    continue;
                }
                insertTask(inst, t, uid, tk);
            }
            // ③ 协办/征询意见人：本节点解析到办理人时，非阻塞地给协办人生成「协办」待办（知会，不门禁流转）
            createCoadjutantTasks(inst, t, tk);
        }
        // 引擎多实例对账：关闭被完成条件取消的兄弟待办（如或签首办即过，引擎取消其余 MI 任务，
        // 这些任务的引擎行已消失，advance 不会再生成，但其 wf_task 残留待办须在此收口）。
        // direct 模式无需这段对账：ACT_RU_TASK 本身即唯一事实源，不存在「台账有行、引擎已删」的幽灵待办；
        // 被引擎删除的 MI 子任务由 WfStateProjector.onTaskDeleted 直接把 ACT_HI_TASKINST
        // 的 BUSINESS_STATUS_ 收口为 FINISHED（见批次 2 D2）。读空表只会白跑一次无意义查询。
        if (engineMiGate.useEngineMiForInstance(inst) && !ledgerMode.isDirect()) {
            java.util.Map<String, java.util.Set<String>> activeByNode = engineTasks.stream()
                .filter(t -> isEngineMultiInstance(inst, t.getTaskDefinitionKey()))
                .collect(java.util.stream.Collectors.groupingBy(
                    TaskVO::getTaskDefinitionKey,
                    java.util.stream.Collectors.mapping(TaskVO::getTaskId, java.util.stream.Collectors.toSet())));
            for (java.util.Map.Entry<String, java.util.Set<String>> e : activeByNode.entrySet()) {
                List<WfTask> pendings = taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                    .eq(WfTask::getInstId, instId)
                    .eq(WfTask::getNodeKey, e.getKey())
                    .eq(WfTask::getStatus, WfTask.STATUS_TODO));
                for (WfTask tk2 : pendings) {
                    if (tk2.getEngineTaskId() != null && !e.getValue().contains(tk2.getEngineTaskId())) {
                        tk2.setStatus(WfTask.STATUS_DONE);
                        tk2.setOperateTime(new Date());
                        // 批次 1：不再更新 wf_task 台账；引擎侧任务已消失的残留待办状态直接同步到 ACT_*
                        taskActWriter.sync(tk2);
                    }
                }
            }
        }
        // 运行期兜底：引擎任务与业务待办一致性告警（只记录、绝不阻断事务）
        warnIfEngineTaskMismatch(inst, engineTasks);
    }

    /**
     * 运行期兜底告警：校验「引擎当前活动 userTask」与「业务 wf_task 待办」是否对应，
     * 不一致仅 {@code log.warn}，<b>绝不抛异常、绝不阻断事务</b>（推进/退回都在业务事务内，
     * 抛异常会回滚用户操作）。
     *
     * <p>背景：drift_check.sql 的「A 类漂移」（引擎有任务、业务缺 wf_task → 用户看不到该待办）
     * 此前只能靠人工跑脚本发现，静默期长；此处把该校验运行期化，漂移即时可见。</p>
     *
     * <p>注：旧模型曾需排除「退回发起人 → 等待重新提交」中间态（当时引擎停在第一个审批节点、
     * 业务侧只有 engine_task_id 为空的合成待办）。创建节点改为 UserTask 真实等待态后，退回发起人
     * 时引擎停在创建节点且有<b>真实</b> wf_task 对应，不再存在该漂移态，故无需任何排除。</p>
     *
     * @param inst        当前实例
     * @param engineTasks 引擎当前活动任务（advanceInternal 内已取得；TaskQuery 只返回 userTask，无需再判类型）
     */
    private void warnIfEngineTaskMismatch(WfInstance inst, List<TaskVO> engineTasks) {
        try {
            if (inst == null || engineTasks == null || engineTasks.isEmpty()) {
                return;
            }
            // 一次性查出本实例待办并取 engine_task_id 集合，避免逐条查库（N+1）
            java.util.Set<String> bound;
            if (ledgerMode.isDirect()) {
                // direct 模式：wf_task 为空 → 旧口径恒得空集 → 每个引擎任务都被误报「A类漂移」。
                // 改判据：该引擎任务的 ACT 行是否已绑定业务待办（BIZ_TASK_ID_ 非空）。
                bound = taskActReader.boundEngineTaskIdsFromAct(inst.getId());
            } else {
                List<WfTask> todos = taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                    .eq(WfTask::getInstId, inst.getId())
                    .eq(WfTask::getStatus, WfTask.STATUS_TODO));
                bound = todos.stream()
                    .map(WfTask::getEngineTaskId)
                    .filter(id -> id != null && !id.isEmpty())
                    .collect(java.util.stream.Collectors.toSet());
            }
            for (TaskVO t : engineTasks) {
                String tid = t.getTaskId();
                if (tid != null && !tid.isEmpty() && !bound.contains(tid)) {
                    log.warn("[blade-workflow] 引擎任务与业务待办不一致（A类漂移，用户看不到该待办）. "
                            + "instId={}, engineTaskId={}, nodeKey={}",
                        inst.getId(), tid, t.getTaskDefinitionKey());
                }
            }
        } catch (Exception e) {
            // 兜底告警自身绝不能影响业务事务
            log.warn("[blade-workflow] 任务一致性兜底告警失败（忽略）. instId={}",
                inst == null ? null : inst.getId(), e);
        }
    }

    /**
     * 判定某节点是否由引擎多实例驱动（与 WfDefinitionServiceImpl 部署期注入口径一致）。
     * 开关关闭 → 永不；开关开启 → 仅审批/提交类节点（nodeType ∈ {1,2}）走引擎多实例。
     */
    private boolean isEngineMultiInstance(WfInstance inst, String nodeKey) {
        // 统一灰度门：全局开关 + 定义ID白名单 + 节点类型，一处判定。
        if (inst == null || inst.getDefId() == null || nodeKey == null) {
            return false;
        }
        // T-10 B4：经 gated loadNodeReadOnly（definitionFromBpmn 走 BPMN、retirement 关时回退 wf_process_node）
        WfProcessNode node = loadNodeReadOnly(inst.getDefId(), nodeKey);
        return engineMiGate.useEngineMi(inst, node, nodeKey);
    }

    /**
     * 把全部 MI 节点的集合变量 {@code wfMiAssignees_<nodeKey> = List<Long>} 注入流转变量，
     * 保证进入任一多实例节点前集合已就绪（引擎据此逐人展开）。幂等、持久。
     */
    private void injectMiCollectionVars(Long defId, WfInstance inst, Map<String, Object> vars, Long currentOperator) {
        // 与推进门禁共用灰度门（实例级），避免「待办按灰度生成、MI 变量按全局注入」错配。
        if (!engineMiGate.useEngineMiForInstance(inst) || vars == null || defId == null) {
            return;
        }
        try {
            // T-10 B4：经 gated loadNodes（definitionFromBpmn 走 BPMN、retirement 关时回退 wf_process_node）
            List<WfProcessNode> nodes = loadNodes(defId);
            for (WfProcessNode n : nodes) {
                if (n.getNodeType() == null || (n.getNodeType() != 1 && n.getNodeType() != 2)) {
                    continue;
                }
                String nk = n.getNodeKey();
                if (nk == null || nk.isBlank()) {
                    continue;
                }
                Long instId = (inst == null) ? null : inst.getId();
                // ⚠️ start() 在 inst.setStarter(...) 之前（甚至 inst=new WfInstance() 尚未赋字段时）
                // 就调用本方法——因为集合变量必须先于引擎启动就绪。此时 inst.getStarter() 为 null，
                // 若直接采用，opType=18/41（创建人上级/主管）会走 leaderId(null) 静默返回空集合，
                // 引擎 MI 节点拿到空集合 → 0 个实例 → 节点被静默跳过
                // （2026-10-09 实测：「部门上级审批」紧跟创建节点时被整体跳过即此根因）。
                // 发起场景下 currentOperator 形参就是发起人，作为 starter 回退语义完全一致；
                // doApprove 场景（WfTaskServiceImpl 同名方法）inst 来自库、starter 必非空，不受影响。
                Long starter = (inst != null && inst.getStarter() != null) ? inst.getStarter() : currentOperator;
                List<Long> assignees = operatorResolver.resolve(defId, nk, instId, starter, currentOperator);
                if (assignees == null) {
                    assignees = List.of();
                }
                vars.put("wfMiAssignees_" + nk, new ArrayList<>(assignees));
            }
        } catch (Exception e) {
            log.warn("[WfInstanceServiceImpl] 注入多实例集合变量失败（忽略）: {}", e.getMessage(), e);
        }
    }

    /** 给本节点的协办/征询意见人生成「协办」待办（非阻塞；测试态跳过） */
    private void createCoadjutantTasks(WfInstance inst, TaskVO t, String nodeKey) {
        if (inst.getIsTest() != null && inst.getIsTest() == 1) {
            return;
        }
        List<Long> coadjutants = operatorResolver.resolveCoadjutants(inst.getDefId(), nodeKey);
        for (Long uid : coadjutants) {
            if (uid == null || uid <= 0) {
                continue;
            }
            // 按（实例+节点+协办人）去重，而非按引擎任务去重 —— 引擎多实例下同一节点有多条引擎任务，
            // 若按引擎任务去重会产生重复协办待办；按节点去重保证每个协办人每节点仅一条。
            long coadExists = extTaskMapper.selectCount(Wrappers.<WfExtTask>lambdaQuery()
                .eq(WfExtTask::getInstId, inst.getId())
                .eq(WfExtTask::getNodeKey, nodeKey)
                .eq(WfExtTask::getAssignee, uid)
                .eq(WfExtTask::getType, WfExtTask.TYPE_COADJUTANT)
                .eq(WfExtTask::getStatus, WfExtTask.STATUS_PENDING));
            if (coadExists > 0) {
                continue;
            }
            WfExtTask task = new WfExtTask();
            task.setInstId(inst.getId());
            task.setEngineTaskId(t.getTaskId());
            task.setNodeKey(nodeKey);
            task.setAssignee(uid);
            task.setType(WfExtTask.TYPE_COADJUTANT);
            task.setStatus(WfExtTask.STATUS_PENDING);
            task.setTitle(inst.getTitle());
            task.setIsTest(inst.getIsTest() == null ? 0 : inst.getIsTest());
            task.setReceiveTime(new Date());
            extTaskMapper.insert(task);
        }
    }

    /** 关闭某节点残留的协办/征询待办（节点推进/归档时调用，避免孤儿待办） */
    private void closeCoadjutantTasks(Long instId, String nodeKey) {
        List<WfExtTask> pending = extTaskMapper.selectList(Wrappers.<WfExtTask>lambdaQuery()
            .eq(WfExtTask::getInstId, instId)
            .eq(WfExtTask::getNodeKey, nodeKey)
            .eq(WfExtTask::getType, WfExtTask.TYPE_COADJUTANT)
            .eq(WfExtTask::getStatus, WfExtTask.STATUS_PENDING));
        for (WfExtTask tk : pending) {
            tk.setStatus(WfExtTask.STATUS_DONE);
            tk.setOperateTime(new Date());
            extTaskMapper.updateById(tk);
        }
    }

    /**
     * 「流程异常处理」兜底：当前节点解析不到操作者（且引擎也未给办理人）时，按节点配置把流程自动推进到别处。
     *
     * <p>按{@code useExceptionHandle / exceptionHandleWay}：</p>
     * <ul>
     *   <li>way=1 自动流转至下一节点：按 {@code wf_node_link} 的首个下游节点跳转；</li>
     *   <li>way=2 提交至指定节点：跳到配置的 {@code exceptionHandle.targetNodeKey}；</li>
     *   <li>way=3 由用户指定操作者：本端无法自动决定 → 不兜底，保持既有行为（引擎 assignee / 0 占位）。</li>
     * </ul>
     *
     * <p>门禁与安全：退回链路不生效；创建/归档/网关与分叉合并类节点不适用（见
     * {@code WfNodeSettingsUtil#exceptionFallbackApplicable}）；同一节点只兜底一次（{@code visited} 防环）；
     * 目标节点缺失或不合法时不兜底，一律回退原有行为，绝不让兜底本身成为新的故障源。</p>
     *
     * @return true 表示兜底成功且已移动引擎 token（调用方需重新读取活动任务并同步）
     */
    private boolean applyExceptionFallback(WfInstance inst, String nodeKey, AdvanceSrc src, Set<String> visited, Long currentOperator) {
        if (src.isReject()) {
            // 退回链路：目标节点由退回逻辑决定，异常兜底不参与（按）
            return false;
        }
        WfProcessNode node = loadNode(inst.getDefId(), nodeKey);
        int way = WfNodeSettingsUtil.exceptionFallbackWay(node);
        if (way == WfNodeSettingsUtil.FALLBACK_NONE) {
            return false;
        }
        if (!visited.add(nodeKey)) {
            log.warn("[blade-workflow] 异常兜底跳过（该节点已兜底过一次，防环）: instId={}, nodeKey={}", inst.getId(), nodeKey);
            return false;
        }

        String target;
        if (way == WfNodeSettingsUtil.FALLBACK_NEXT_NODE) {
            target = resolveNextNodeKey(inst.getDefId(), nodeKey);
        } else if (way == WfNodeSettingsUtil.FALLBACK_ASSIGN_NODE) {
            target = WfNodeSettingsUtil.exceptionFallbackTargetNodeKey(node);
        } else {
            // way=3「由用户指定操作者」需要人工介入，本端无法自动决定
            log.warn("[blade-workflow] 异常兜底方式=由用户指定操作者，本端不自动流转: instId={}, nodeKey={}", inst.getId(), nodeKey);
            return false;
        }
        if (target == null || target.isBlank() || loadNode(inst.getDefId(), target) == null) {
            log.warn("[blade-workflow] 异常兜底目标节点不合法，回退原有行为: instId={}, nodeKey={}, target={}",
                inst.getId(), nodeKey, target);
            return false;
        }

        // 目标节点可能是 MI：moveActivity 前必须注入集合变量，否则守卫（或引擎 0 实例）会拦截/跳过目标节点
        Map<String, Object> fallbackVars = new HashMap<>(4);
        injectMiCollectionVars(inst.getDefId(), inst, fallbackVars, currentOperator);
        processService.moveActivity(inst.getEngineInstId(), nodeKey, target, fallbackVars);
        appendLog(inst.getId(), null, nodeKey, WfAuthUtil.systemId(), WfApprovalLog.LOG_SUPERVISE,
            "节点未解析到操作者，按「流程异常处理」自动流转至节点 " + target);
        log.warn("[blade-workflow] 异常兜底触发: instId={}, from={}, to={}, way={}", inst.getId(), nodeKey, target, way);
        return true;
    }

    /**
     * 出口连线（定义源收口）：开关 {@code blade.workflow.definition-from-bpmn.enabled} 开启时
     * 读引擎部署模型（{@link WfBpmnExtensionReader#links} 含折叠连线），空/异常回退 {@code wf_node_link}。
     */
    private List<WfNodeLink> loadLinks(Long defId) {
        if (definitionFromBpmn) {
            try {
                List<WfNodeLink> links = bpmnReader.links(defId);
                if (links != null && !links.isEmpty()) {
                    return links;
                }
            } catch (Exception e) {
                log.warn("[blade-workflow] 定义读源=BPMN 取出口失败，回退 wf_node_link. defId={}, {}", defId, e.getMessage());
            }
        }
        // T-14 退役：主开关开启时禁用 wf_node_link 回退读（BPMN 为唯一源；草稿/缺扩展按空返回）。
        if (!retirement.isEnabled()) {
            return linkMapper.selectList(Wrappers.<WfNodeLink>lambdaQuery().eq(WfNodeLink::getDefId, defId));
        }
        return new ArrayList<>();
    }

    /**
     * 节点配置（定义源收口）：开关开启时读引擎部署模型（{@link WfBpmnExtensionReader#nodes}），
     * 空/异常回退 {@code wf_process_node}。
     */
    private List<WfProcessNode> loadNodes(Long defId) {
        if (definitionFromBpmn) {
            try {
                List<WfProcessNode> nodes = bpmnReader.nodes(defId);
                if (nodes != null && !nodes.isEmpty()) {
                    return nodes;
                }
            } catch (Exception e) {
                log.warn("[blade-workflow] 定义读源=BPMN 取节点失败，回退 wf_process_node. defId={}, {}", defId, e.getMessage());
            }
        }
        // T-14 退役：主开关开启时禁用 wf_process_node 回退读（BPMN 为唯一源；草稿/缺扩展按空返回）。
        if (!retirement.isEnabled()) {
            return nodeMapper.selectList(Wrappers.<WfProcessNode>lambdaQuery().eq(WfProcessNode::getDefId, defId));
        }
        return new ArrayList<>();
    }

    /** 开始节点 key（nodeType=0）：定义源=BPMN 时从 nodes 里取，回退 wf_process_node */
    private String findStartNodeKey(Long defId) {
        if (defId == null) {
            return null;
        }
        if (definitionFromBpmn) {
            try {
                for (WfProcessNode n : bpmnReader.nodes(defId)) {
                    if (n.getNodeType() != null && n.getNodeType() == 0) {
                        return n.getNodeKey();
                    }
                }
            } catch (Exception e) {
                log.warn("[blade-workflow] 定义读源=BPMN 取开始节点失败，回退 wf_process_node. defId={}, {}", defId, e.getMessage());
            }
        }
        // T-14 退役：主开关开启时禁用 wf_process_node 回退读（BPMN 为唯一源；草稿/缺扩展返回 null）。
        if (!retirement.isEnabled()) {
            WfProcessNode startNode = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
                .eq(WfProcessNode::getDefId, defId)
                .eq(WfProcessNode::getNodeType, 0)
                .last("LIMIT 1"));
            return startNode == null ? null : startNode.getNodeKey();
        }
        return null;
    }

    /** 节点（只读收口）：开关开启时读 BPMN wf:node，回退 wf_process_node；高风险 write 路径仍用 {@link #loadNode} */
    private WfProcessNode loadNodeReadOnly(Long defId, String nodeKey) {
        if (defId == null || nodeKey == null) {
            return null;
        }
        if (definitionFromBpmn) {
            try {
                WfProcessNode node = bpmnReader.node(defId, nodeKey);
                if (node != null) {
                    return node;
                }
            } catch (Exception e) {
                log.warn("[blade-workflow] 定义读源=BPMN 取节点失败，回退 wf_process_node. defId={}, nodeKey={}, {}", defId, nodeKey, e.getMessage());
            }
        }
        // T-14 退役：主开关开启时禁用 wf_process_node 回退读（BPMN 为唯一源；草稿/缺扩展返回 null）。
        if (!retirement.isEnabled()) {
            return nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
                .eq(WfProcessNode::getDefId, defId)
                .eq(WfProcessNode::getNodeKey, nodeKey)
                .last("LIMIT 1"));
        }
        return null;
    }

    /**
     * 取节点在出口上的首个下游节点（按 {@code sortOrder} 升序）。
     *
     * <p>多出口（含网关）时取第一条并记 warn——「自动流转至下一节点」本身即兜底语义，
     * 不做条件求值；条件分流由引擎在 token 到达网关时自行判定。</p>
     */
    private String resolveNextNodeKey(Long defId, String nodeKey) {
        if (defId == null || nodeKey == null) {
            return null;
        }
        List<WfNodeLink> links = loadLinks(defId).stream()
            .filter(l -> nodeKey.equals(l.getFromNodeKey()))
            .sorted(Comparator.comparingInt(l -> l.getSortOrder() == null ? Integer.MAX_VALUE : l.getSortOrder()))
            .collect(Collectors.toList());
        if (links.isEmpty()) {
            return null;
        }
        if (links.size() > 1) {
            log.warn("[blade-workflow] 异常兜底（自动流转下一节点）存在多个下游出口，取第一条: defId={}, nodeKey={}, count={}",
                defId, nodeKey, links.size());
        }
        return links.get(0).getToNodeKey();
    }

    /** 待办是否已存在（assignee 为 null 时只按引擎任务判重） */
    private boolean existsTask(Long instId, String engineTaskId, Long assignee) {
        return existsTask(instId, engineTaskId, assignee, null);
    }

    /** 待办是否已存在（可附加 status 过滤，如协办待办判重） */
    private boolean existsTask(Long instId, String engineTaskId, Long assignee, Integer status) {
        // direct 模式：wf_task 不落行 → 旧实现恒 false → 每轮 advance 都重新 insertTask
        // 生成新的 BIZ_TASK_ID_ 覆盖 ACT 行，用户手上待办 id 漂移（提交报「任务不存在」）。
        // 改为按 ACT_RU_TASK 判重。
        if (ledgerMode.isDirect()) {
            return taskActReader.existsTaskFromAct(instId, engineTaskId, assignee, status);
        }
        LambdaQueryWrapper<WfTask> q = Wrappers.<WfTask>lambdaQuery()
            .eq(WfTask::getInstId, instId)
            .eq(WfTask::getEngineTaskId, engineTaskId);
        if (assignee != null) {
            q.eq(WfTask::getAssignee, assignee);
        }
        if (status != null) {
            q.eq(WfTask::getStatus, status);
        }
        Long count = taskMapper.selectCount(q);
        return count != null && count > 0;
    }

    /**
     * 生成一条待办：顺带按节点「超时设置」写入 dueTime（供超时任务扫描）。
     *
     * <p>【去 wf_ 表 · 批次 1 / 2026-11-10】方法名沿用（6 个调用点零改动），但实现已改为
     * <b>不再向 {@code wf_task} 插入行</b>：用 {@code seqIdGenerator.nextId()} 预生成业务任务 id，
     * 经 {@link org.springblade.workflow.service.helper.WfTaskActDirectWriter} 直写
     * {@code ACT_HI_TASKINST}/{@code ACT_RU_TASK} 的 10 个业务列。
     * 列表 VO 的 {@code BIZ_TASK_ID_} 契约与操作链 id 语义保持不变。</p>
     */
    private void insertTask(WfInstance inst, TaskVO t, Long assignee, String nodeKey) {
        WfTask probe = new WfTask();
        Date due = resolveDueTime(inst.getDefId(), nodeKey, probe, inst);

        if (ledgerMode.isLegacy()) {
            // 回退路径：恢复旧链路（落 wf_task 行 + sync），供批次 1 上线异常时秒级回退。
            // 与 direct 互斥，任意时刻只有一个写入路径生效，不是双写。
            WfTask legacy = new WfTask();
            legacy.setInstId(inst.getId());
            legacy.setEngineTaskId(t.getTaskId());
            legacy.setNodeKey(nodeKey);
            legacy.setAssignee(assignee);
            legacy.setIsTest(inst.getIsTest() == null ? 0 : inst.getIsTest());
            legacy.setStatus(WfTask.STATUS_TODO);
            legacy.setReceiveTime(new Date());
            legacy.setDueTime(due);
            taskMapper.insert(legacy);
            taskActWriter.sync(legacy);
            return;
        }

        org.springblade.workflow.service.helper.TaskBizRecord rec =
            new org.springblade.workflow.service.helper.TaskBizRecord();
        rec.setBizTaskId(seqIdGenerator.nextId());
        rec.setEngineTaskId(t.getTaskId());
        rec.setInstId(inst.getId());
        rec.setNodeKey(nodeKey);
        rec.setAssignee(assignee);
        rec.setIsTest(inst.getIsTest() == null ? 0 : inst.getIsTest());
        rec.setStatus(WfTask.STATUS_TODO);
        rec.setReceiveTime(new Date());
        rec.setDueTime(due);
        rec.setTenantId(inst.getTenantId());
        directWriter.writeFull(rec);
    }

    /**
     * 实例标题：调用方指定则优先；否则套用首节点「标题显示设置」的模板；模板缺失则回退流程名。
     *
     * <p>支持占位符：{@code {流程名称}} / {@code {创建人}} / {@code {发起人}} / {@code {日期}}。
     * ⚠️ 本模块无用户中心 Feign，{@code {创建人}} 只能落到用户ID（待接入用户中心后可换成姓名）。</p>
     */
    private String resolveTitle(String given, String defName, Long defId, String firstNodeKey,
                                Long starter, Map<String, Object> fieldValues) {
        if (given != null && !given.isEmpty()) {
            return given;
        }
        WfProcessSettings.FunctionSettings f = featureGate.function(defId);
        // 流程级「使用默认标题」优先于节点模板
        if (Boolean.TRUE.equals(f.getDefaultName())) {
            return defName;
        }
        // 流程级标题设置：1=标题字段，2=自定义模板
        Integer titleSet = f.getTitleSet();
        if (titleSet != null && titleSet == 1 && f.getTitleField() != null && !f.getTitleField().isBlank()) {
            String title = joinTitleFields(f.getTitleField(), fieldValues);
            if (!title.isBlank()) {
                return title;
            }
        }
        String tpl = titleSet != null && titleSet == 2 ? f.getTitlecustemp() : null;
        if (tpl == null || tpl.isBlank()) {
            WfProcessNode node = (defId == null || firstNodeKey == null) ? null
                : loadNodeReadOnly(defId, firstNodeKey);
            tpl = WfNodeSettingsUtil.titleTemplate(node);
        }
        if (tpl == null || tpl.isBlank()) {
            return defName;
        }
        return formatTitleTemplate(tpl, defName, starter);
    }

    private String joinTitleFields(String fieldKeys, Map<String, Object> fieldValues) {
        List<String> parts = new ArrayList<>();
        for (String key : fieldKeys.split("[,，]")) {
            String k = key.trim();
            if (k.isEmpty() || fieldValues == null || !fieldValues.containsKey(k)) {
                continue;
            }
            Object v = fieldValues.get(k);
            if (v != null && !String.valueOf(v).isBlank()) {
                parts.add(String.valueOf(v).trim());
            }
        }
        return String.join("、", parts);
    }

    private String formatTitleTemplate(String tpl, String defName, Long starter) {
        String starterText = starter == null ? "" : String.valueOf(starter);
        String title = tpl
            .replace("{流程名称}", defName == null ? "" : defName)
            .replace("{创建人}", starterText)
            .replace("{发起人}", starterText)
            .replace("{日期}", new SimpleDateFormat("yyyy-MM-dd").format(new Date()));
        return title.isBlank() ? defName : title;
    }

    /** 按节点超时规则计算截止时间；无规则回退旧 settings.timeout.hours；未配置返回 null */
    private Date resolveDueTime(Long defId, String nodeKey, WfTask task, WfInstance inst) {
        return timeoutService.resolveDueTime(defId, nodeKey, task, inst);
    }

    /**
     * 按 defId + nodeKey 取节点（取不到返回 null）。
     *
     * <p>读源切换收口：与 {@link #loadNodes(Long)} / {@link #findStartNodeKey(Long)} 统一委托
     * {@link #loadNodeReadOnly(Long, String)}。此前本方法直接查 {@code wf_process_node}，
     * 在 {@code definition-from-bpmn.enabled=true} 时，设计器改 BPMN 并发布刷新 proc_def_id 后，
     * 8 处运行期调用仍会读到旧表节点（nodeKey/nodeType/extJson 与流程图不一致，T-14 退役开启后更会直接取空）。
     * 默认配置（开关关闭且未退役）下 loadNodeReadOnly 仍回退同一条 nodeMapper 查询，行为完全等价。</p>
     *
     * <p>8 处调用均只读取 nodeType / nodeName / extJson 或传给 rejectManager、nodeActionExecutor，
     * 不依赖 BPMN 节点没有的数据库主键 id，故可安全收口。</p>
     */
    private WfProcessNode loadNode(Long defId, String nodeKey) {
        return loadNodeReadOnly(defId, nodeKey);
    }

    // ------------------------------------------------------------------ 私有方法

    /**
     * 记录级鉴权：能否查看该实例 —— 发起人本人、该实例的参与人（本人有任务记录，
     * 含办理人 / 被抄送 / 被传阅）或流程管理员；否则 403。
     *
     * <p><b>为什么必须有这一层</b>：{@code /instance/**} 的角色门已放开为「登录即可」
     * （普通员工要能用「我的请求」看自己的申请、看流转记录与流程图），只靠
     * {@code @PreAuth} 时任何登录用户猜个 id 就能读到别人的单据。这里把
     * 「能不能读这一条」收口到参与人。</p>
     *
     * @param instId 实例ID
     * @param action 动作名（拼进 403 提示，如「查看流程详情」）
     * @return 实例实体，调用方可直接复用（避免重复查询）
     */
    private WfInstance requireVisible(Long instId, String action) {
        WfInstance inst = loadInstance(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        if (canVisible(inst)) {
            return inst;
        }
        log.warn("[blade-workflow] 越权拦截：{} 非参与人. instId={}, starter={}, current={}",
            action, instId, inst.getStarter(), WfAuthUtil.userId());
        throw new WfAccessDeniedException("无权" + action
            + "：只有流程发起人、参与人（办理人/抄送人）或流程管理员可以查看");
    }

    /**
     * 当前用户能否看到该实例：发起人本人 / 参与人（本人有任务记录，含办理人、被抄送、
     * 被传阅）/ 流程管理员。
     *
     * <p>拆出布尔版本是为了「按业务数据反查」这种不该抛错的场景复用：查不到或无权限
     * 一律返回空，既不泄露也不打断页面。</p>
     */
    private boolean canVisible(WfInstance inst) {
        if (inst == null) {
            return false;
        }
        if (WfAuthUtil.isSelfOrAdmin(inst.getStarter())) {
            return true;
        }
        Long me = WfAuthUtil.userId();
        if (me == null) {
            return false;
        }
        // §1.3 委托监控：被授权用户可见其授权范围内的实例（即使非发起/办理人）
        if (isInMonitorScope(me, inst.getDefId(), inst.getStarter())) {
            return true;
        }
        // 【③ 读点翻源】act 读源：办理人先查 ACT（RU + HI 的 ASSIGNEE_/BIZ_ASSIGNEE_，引擎权威、无漂移）；
        // 抄送/传阅/退回发起人等纯台账行（引擎无任务、WfTaskActWriter#sync 跳过）在 ACT 不可靠，
        // 故未命中时回退查 wf_task（全 status 兜底）。并集 ⊇ 原 wf 分支 → 不会误判「不可见」。
        if (taskActReader.actRead() && taskActReader.isParticipantFromAct(inst.getId(), me)) {
            return true;
        }
        Long count = taskMapper.selectCount(Wrappers.<WfTask>lambdaQuery()
            .eq(WfTask::getInstId, inst.getId())
            .eq(WfTask::getAssignee, me));
        if (count != null && count > 0) {
            return true;
        }
        // 被征询人不是 wf_task 办理人，只有 wf_ext_task 行；E9 口径下征询参与人同样可见流程表单。
        // 已收回的抄送（type=3 且 status=2）不再计入参与人（收回后接收人不再可见）。
        Long extCount = extTaskMapper.selectCount(Wrappers.<WfExtTask>lambdaQuery()
            .eq(WfExtTask::getInstId, inst.getId())
            .eq(WfExtTask::getAssignee, me)
            .and(w -> w.ne(WfExtTask::getType, WfExtTask.TYPE_CIRCULATE)
                .or().ne(WfExtTask::getStatus, WfExtTask.STATUS_REJECT)));
        return extCount != null && extCount > 0;
    }

    /** §1.3：当前用户是否被授权监控该实例（按 wf_monitor_scope 的范围判定） */
    private boolean isInMonitorScope(Long userId, Long defId, Long starter) {
        if (monitorScopeService == null || userId == null || starter == null) {
            return false;
        }
        MonitorScopeView sv = monitorScopeService.resolve(userId);
        if (sv == null || !sv.isHasAny()) {
            return false;
        }
        if (!sv.isAllDefs() && (defId == null || !sv.getDefIds().contains(defId))) {
            return false;
        }
        return sv.getStarterIds().contains(starter);
    }

    /**
     * 灰度路由（方案 §4.3）：判断本次发起是否命中灰度，命中则返回<b>灰度版本</b>的
     * {@code processDefinitionId}。
     *
     * <p>取该定义下「启用中」的规则（多条时按 id 倒序，取第一条命中的）：
     * {@code whitelist} 白名单、{@code ratio} 比例两类策略真正参与判定；
     * {@code dept}/{@code role} 需要拉取用户组织信息，当前按「未命中」处理
     * （保留策略位，接入组织接口后放开，规则表已留好字段）。</p>
     *
     * <p><b>为什么比例策略用「用户ID 取模」而不是随机数</b>：同一用户每次发起必须恒定落在同一侧，
     * 否则刷新一次就换了版本 —— 灰度观察与问题定位都无从谈起。</p>
     *
     * @param defId   流程定义ID（版本组锚点）
     * @param starter 发起人（灰度命中的判定主体）
     * @return 灰度 procDefId；未命中 / 无规则 / 规则全部停用 → {@code null}（调用方回退正式版本）
     */
    private String resolveGrayProcDefId(Long defId, Long starter) {
        if (defId == null || starter == null) {
            return null;
        }
        List<WfDefinitionGray> rules;
        try {
            rules = grayMapper.selectList(Wrappers.<WfDefinitionGray>lambdaQuery()
                .eq(WfDefinitionGray::getDefId, defId)
                .eq(WfDefinitionGray::getStatus, WfDefinitionGray.STATUS_ENABLED)
                .orderByDesc(WfDefinitionGray::getId));
        } catch (Exception e) {
            // 灰度为可选能力：规则表未建（未执行迁移 017）时绝不能影响正式发起
            log.warn("[blade-workflow] 灰度规则查询失败（跳过灰度，按正式版本发起）. defId={}, err={}",
                defId, e.getMessage());
            return null;
        }
        if (rules == null || rules.isEmpty()) {
            return null;
        }
        for (WfDefinitionGray rule : rules) {
            if (StringUtil.isBlank(rule.getGrayProcDefId())) {
                continue;
            }
            if (isGrayHit(rule, starter)) {
                log.info("[blade-workflow] 发起命中灰度. defId={}, starter={}, strategy={}, grayProcDefId={}",
                    defId, starter, rule.getStrategy(), rule.getGrayProcDefId());
                return rule.getGrayProcDefId();
            }
        }
        return null;
    }

    /** 单条灰度规则的命中判定（口径见 {@link #resolveGrayProcDefId}） */
    private boolean isGrayHit(WfDefinitionGray rule, Long starter) {
        String strategy = StringUtil.isBlank(rule.getStrategy())
            ? WfDefinitionGray.STRATEGY_WHITELIST : rule.getStrategy();
        if (WfDefinitionGray.STRATEGY_RATIO.equals(strategy)) {
            Integer ratio = rule.getRatio();
            if (ratio == null || ratio <= 0) {
                return false;
            }
            if (ratio >= 100) {
                return true;
            }
            // 稳定散列：floorMod 避免负数取模落到负区间
            return Math.floorMod(starter, 100L) < ratio;
        }
        // whitelist / dept / role：当前都按「scope_value 里含该用户ID」判定
        // （dept/role 待接入组织接口后改为按部门/角色匹配）
        if (StringUtil.isBlank(rule.getScopeValue())) {
            return false;
        }
        for (String s : rule.getScopeValue().split(",")) {
            if (s.trim().equals(String.valueOf(starter))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 测试态守卫：拒绝在测试实例上执行终态类操作（撤回 / 终止 / 恢复 / 撤销，方案 §6.4 C19）。
     *
     * <p>测试实例的收尾动作是「清理测试数据」，而不是被当成正式单据撤回/终止/恢复；
     * 否则测试残留会以「已撤销 / 已暂停」的形态留在生产库里，既污染统计也难以被发现。</p>
     */
    private void assertNotTestInst(WfInstance inst, String action) {
        if (inst != null && inst.getIsTest() != null && inst.getIsTest() == 1) {
            throw new ServiceException("测试流程不支持「" + action
                + "」：请在流程测试页点击「清理测试数据」结束本次测试");
        }
    }

    private boolean terminate(Long instId, int status, String opinion, String action) {
        WfInstance inst = instanceMapper.selectById(instId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        // 测试态：撤回 / 撤销 会终结实例并关闭其全部待办 —— 测试实例不走这条收尾路径（C19）
        assertNotTestInst(inst, action);
        // 方案C 阶段3：终态与关待办改由引擎事件（PROCESS_CANCELLED）反写，业务不再显式写；
        // 期望终态通过 wf_instance.pending_status（intent）告知事件，以区分「不通过(2)」与「撤销(3)」。
        // 监听开关关闭、或 engineInstId 为空（引擎不派发事件）时由 WfWriteHelper 兜底显式写。
        // deleteProcessInstance 必留 —— 它是产生事件的动作，删了就不会有反写。
        return writeHelper.terminate(inst, status, opinion, action);
    }

    private WfProcessDefinition resolveDefinition(StartProcessDTO dto) {
        if (dto.getDefId() != null) {
            WfProcessDefinition def = defMapper.selectById(dto.getDefId());
            if (def != null) {
                return def;
            }
        }
        if (dto.getProcKey() == null || dto.getProcKey().isEmpty()) {
            throw new ServiceException("流程定义Key(procKey)与定义ID(defId)不能同时为空");
        }
        WfProcessDefinition def = defMapper.selectOne(Wrappers.<WfProcessDefinition>lambdaQuery()
            .eq(WfProcessDefinition::getProcKey, dto.getProcKey())
            .eq(WfProcessDefinition::getStatus, 1)
            .orderByDesc(WfProcessDefinition::getVersion)
            .last("LIMIT 1"));
        if (def == null) {
            throw new ServiceException("未找到已发布的流程定义: " + dto.getProcKey());
        }
        return def;
    }

    private String resolveFirstNodeKey(Long defId) {
    	// 收口到 gated loadNodes（开关开启读 BPMN 节点、关闭回退 wf_process_node），与 T-10/T-14 读源切换一致
    	List<WfProcessNode> nodes = loadNodes(defId);
    	if (nodes == null || nodes.isEmpty()) {
    		return "";
    	}
    	WfProcessNode first = null;
    	for (WfProcessNode n : nodes) {
    		int so = n.getSortOrder() == null ? Integer.MAX_VALUE : n.getSortOrder();
    		if (first == null || so < (first.getSortOrder() == null ? Integer.MAX_VALUE : first.getSortOrder())) {
    			first = n;
    		}
    	}
    	return first == null ? "" : first.getNodeKey();
    }

    /**
     * 节点名解析（必须带 defId）。
     *
     * <p>⚠️ 不能只按 nodeKey 查：bpmn-js 生成的 id（Activity_xxx / Gateway_xxx / Event_xxx）
     * 在不同流程间会重复，同一个 nodeKey 会命中别的流程的节点，导致流转意见/实例头显示
     * 串味节点名（例：A 流程的「业务领导」显示成 B 流程里同名 key 的节点名）。</p>
     */
    /** 审批日志类型 → 操作码（用于签字意见数据保护的 protectedOps 匹配） */
    private String opinionOpOfLog(String logType) {
        if (logType == null) {
            return "";
        }
        return switch (logType) {
            case "0" -> "approve";
            case "2" -> "submit";
            case "3" -> "reject";
            case "7" -> "forward";
            case "a" -> "consult";
            case "b" -> "consultReply";
            case "h" -> "transfer";
            case "t" -> "circulate";
            case "w" -> "circulateRetract";
            default -> logType;
        };
    }

    private String resolveNodeName(Long defId, String nodeKey) {
        if (nodeKey == null || nodeKey.isEmpty()) {
            return "";
        }
        WfProcessNode node = loadNodeReadOnly(defId, nodeKey);
        return node == null ? nodeKey : node.getNodeName();
    }

    /** 读源切换：把统一中间态 {@link InstanceView} 装配为 {@link InstanceVO}（wf / act 共用，零行为差异） */
    private InstanceVO toInstanceVO(InstanceView v) {
        InstanceVO vo = new InstanceVO();
        vo.setId(v.getId());
        vo.setDefId(v.getDefId());
        vo.setFormId(v.getFormId());
        vo.setDataId(v.getDataId());
        vo.setTitle(v.getTitle());
        vo.setBizKey(v.getBizKey());
        vo.setStatus(v.getStatus());
        vo.setCurrentNodeKey(v.getCurrentNodeKey());
        vo.setCurrentNodeName(resolveNodeName(v.getDefId(), v.getCurrentNodeKey()));
        vo.setStarter(v.getStarter());
        vo.setStartTime(v.getStartTime());
        vo.setEndTime(v.getEndTime());
        vo.setUrgency(v.getUrgency());
        // 测试态标记透出（C3）：前端据此识别「这是测试单」并置只读 / 加「测试」标识
        vo.setIsTest(v.getIsTest());
        // L3 运行时自检标志（发起时写入，随详情/我的请求返回前端）
        vo.setBusinessRowReady(v.getBusinessRowReady());
        vo.setRequestIdBound(v.getRequestIdBound());
        vo.setEngineDeploymentMatched(v.getEngineDeploymentMatched());
        WfProcessDefinition def = defMapper.selectById(v.getDefId());
        if (def != null) {
            vo.setDefName(def.getName());
        }
        return vo;
    }

    /** 兼容遗留：WfInstance → InstanceView → InstanceVO（读源=wf 时走此路径） */
    private InstanceVO toInstanceVO(WfInstance inst) {
        return toInstanceVO(InstanceView.fromWfInstance(inst));
    }

    /** 实例/日志读源是否切到原生 ACT（去 wf_ 表），统一收口到 {@link WfApprovalLogActReader}。 */
    private boolean actRead() {
        return actLogReader.actRead();
    }

    /**
     * 流程归档时补一条流转意见。
     *
     * <p>nodeKey 取归档节点（nodeType=3）；未配置归档节点时退回「最后经过的节点」。
     * 操作人记 0（系统）、意见固定「流程归档」，与前端「流转意见」的节点名/动作标签展示对应。</p>
     */
    /**
     * 流程实例进度图（四色，纯 ACT_HI）。
     *
     * <p>只读 {@code ACT_HI_ACTINST} 算四个集合 + 实例状态，供前端 BPMN Viewer 直接 addMarker：</p>
     * <ul>
     *   <li>unfinished：endTime == null 的活动（进行中/当前节点）→ 蓝；</li>
     *   <li>finished：endTime != null 的<b>活动</b>（剔除仍在进行中的，会签边界）→ 绿；</li>
     *   <li>finishedSequenceFlow：endTime != null 的<b>连线</b>（条件网关实际走的分支）→ 绿；</li>
     *   <li>rejected：仅实例为「不通过(2)」时，取最后一条退回日志的节点 → 红，并从 finished 移除（不又绿又红）。</li>
     * </ul>
     *
     * <p>取消/拒绝态的 EndEvent 去绿由前端按 {@code instanceStatus}（2/3）在 Viewer 内完成，
     * 本方法不识别 EndEvent。</p>
     *
     * <p>草稿 / 未部署到引擎（engineInstId 为空）的实例无轨迹，仅返回 BPMN + 实例状态。</p>
     */
    @Override
    public WfProgressView progress(Long id) {
        // 记录级鉴权：进度图同详情，仅发起人/参与人/管理员可见
        WfInstance inst = requireVisible(id, "查看流程进度图");
        WfProgressView view = new WfProgressView();
        Integer status = inst.getStatus();
        view.setInstanceStatus(status);

        // BPMN：用实例实际使用的流程定义（defId → wf_definition.bpmn_xml，原始 XML），
        // 即发起时的那一版，非 procKey 取最新（老单不串图，按文章）。
        WfProcessDefinition def = (inst.getDefId() != null) ? defMapper.selectById(inst.getDefId()) : null;
        String bpmn = (def != null) ? def.getBpmnXml() : null;
        view.setBpmnXml(bpmn);

        String engineInstId = inst.getEngineInstId();
        if (engineInstId == null || bpmn == null) {
            // 未部署到引擎 / 无 BPMN：无历史轨迹可算，仅返回 BPMN + 状态
            return view;
        }

        // 纯 ACT_HI：历史活动实例（已按开始时间升序），含 startEvent / userTask / 网关 / sequenceFlow / endEvent
        List<HistoricActivityInstance> acts = processService.historicActivities(engineInstId);
        // 拒绝点节点 Key（仅不通过态有值）；取消态的 procEnd 用于识别「被强行关闭」活动
        String rejectNodeKey = (WfInstance.STATUS_REJECTED == status) ? lastRejectNodeKey(inst) : null;
        Date procEnd = null;
        if (WfInstance.STATUS_CANCELED == status) {
            HistoricProcessInstance procInst = processService.historicProcess(engineInstId);
            procEnd = (procInst != null) ? procInst.getEndTime() : null;
        }
        // 四色计算抽成纯函数（见 fillActivityColors），便于无引擎 / 无鉴权的单测直接断言集合。
        // audit 历史不记录 sequenceFlow 实例，故把 BPMN 连线定义一并传入，由已激活节点序列反推「已走连线」。
        List<SeqFlow> flows = parseSequenceFlows(bpmn);
        fillActivityColors(view, acts, status, rejectNodeKey, procEnd, flows);
        // 临时排查日志：确认进度图是否产出「已走连线」（定位连线不上色问题，定位后可删）
        log.info("[WfProgress] instId={}, isTest={}, status={}, engineInstId={}, nodeActs={}, seqFlows={}, finishedNodes={}, finishedSeq={}",
            id, inst.getIsTest(), status, engineInstId, acts.size(), flows.size(),
            view.getFinishedActivityIds(), view.getFinishedSequenceFlowIds());
        return view;
    }

    /**
     * 进度图四色集合计算（纯函数，与引擎 / 鉴权无关，便于单测断言）。
     *
     * <p>四个集合语义：</p>
     * <ul>
     *   <li>unfinished（蓝）：ACT_HI 中 endTime==null 的活动（当前节点 / 并行未结束分支）；</li>
     *   <li>finished（绿）：已结束活动；finishedSeq（绿）：已走 sequenceFlow（条件网关实际分支）；</li>
     *   <li>会签 / 并行边界：同一 activityId 可能既有已结束又有进行中记录，从 finished 移除仍在进行中的；</li>
     *   <li>rejected（红，仅不通过态）：最后一条退回日志节点，从 finished 移除（避免又绿又红）；</li>
     *   <li>cancelled（灰，仅取消态且无 EndEvent）：被强行关闭 / 仍在运行的活动——
     *       其 endTime 为空（删除时仍在运行）或≈流程结束时刻（Flowable 删除事务补 endTime）；
     *       开始 / 连线 / 网关不参与；若取消流经 EndEvent 则交给前端按 instanceStatus 纠偏。</li>
     * </ul>
     *
     * @param view           进度图视图（直接写入五个集合）
     * @param acts           历史活动实例（含 startEvent / userTask / 网关 / sequenceFlow / endEvent）
     * @param status         实例状态（0运行中 1通过 2不通过 3撤销 4暂停）
     * @param rejectNodeKey  拒绝点节点 Key（不通过态由 lastRejectNodeKey 提供，其余为 null）
     * @param procEnd        流程实例结束时刻（取消态由 ACT_HI_PROCINST 提供，用于比对被强行关闭活动）
     */
    static void fillActivityColors(WfProgressView view, List<HistoricActivityInstance> acts,
                                   Integer status, String rejectNodeKey, Date procEnd) {
        fillActivityColors(view, acts, status, rejectNodeKey, procEnd, null);
    }

    /**
     * 同 {@link #fillActivityColors(WfProgressView, List, Integer, String, Date)}，额外按 BPMN 连线定义
     * 反推「已走连线」（audit 历史不记录 sequenceFlow 实例时使用；full 历史已含显式 sequenceFlow 记录则二者取并集）。
     *
     * @param seqFlows BPMN 全部 sequenceFlow 的 (id / sourceRef / targetRef)；null 或空则退回仅按历史里的显式 sequenceFlow 记录
     */
    static void fillActivityColors(WfProgressView view, List<HistoricActivityInstance> acts,
                                   Integer status, String rejectNodeKey, Date procEnd,
                                   List<SeqFlow> seqFlows) {
        Set<String> unfinished = new LinkedHashSet<>();
        Set<String> finished = new LinkedHashSet<>();
        Set<String> finishedSeq = new LinkedHashSet<>();
        for (HistoricActivityInstance hai : acts) {
            String aid = hai.getActivityId();
            if (aid == null) {
                continue;
            }
            if (hai.getEndTime() == null) {
                // 进行中（当前节点 / 并行未结束分支）
                unfinished.add(aid);
            } else if ("sequenceFlow".equals(hai.getActivityType())) {
                // 已走连线（条件网关实际分支）
                finishedSeq.add(aid);
            } else {
                // 已结束活动
                finished.add(aid);
            }
        }
        // 会签 / 并行边界：同一 activityId 可能既有已结束又有进行中记录，
        // 从 finished 移除仍在进行中的，保证「当前审」优先于「有人已同意」。
        finished.removeAll(unfinished);

        // 拒绝点 / 取消态 在本地集合上维护，最后一次性 set 进 view（避免列表与集合不同步）
        Set<String> rejected = new LinkedHashSet<>();
        Set<String> cancelled = new LinkedHashSet<>();

        // 拒绝点（红）：仅不通过(2) 时生效，从 finished 移除避免又绿又红
        if (WfInstance.STATUS_REJECTED == status && rejectNodeKey != null) {
            rejected.add(rejectNodeKey);
            finished.remove(rejectNodeKey);
        }

        // 中途取消置灰：取消态(3) 且流程没流经 EndEvent（走 deleteProcessInstance 终止，无 endEvent 历史），
        // 被强行关闭 / 仍在运行的活动不能显绿，需置灰（cancel）。
        // 识别信号：这些活动的 endTime 要么仍为空（删除时仍在运行），要么等于流程实例结束时刻
        // （Flowable 在删除事务里给运行中的活动补 endTime）。已正常完成（endTime 远早于取消时刻）的节点保持绿；
        // 开始 / 连线 / 网关不参与置灰，避免误灰。若取消走的是「到达 EndEvent」的干净路径，则交给前端按
        // instanceStatus(3) 把 EndEvent 改灰（文章规则），本分支不介入。
        if (WfInstance.STATUS_CANCELED == status) {
            boolean hasEndEvent = false;
            for (HistoricActivityInstance hai : acts) {
                if ("endEvent".equals(hai.getActivityType())) {
                    hasEndEvent = true;
                    break;
                }
            }
            if (!hasEndEvent) {
                for (HistoricActivityInstance hai : acts) {
                    String type = hai.getActivityType();
                    if (type == null || "startEvent".equals(type) || "sequenceFlow".equals(type)
                        || "exclusiveGateway".equals(type) || "parallelGateway".equals(type)
                        || "inclusiveGateway".equals(type) || "eventBasedGateway".equals(type)
                        || "complexGateway".equals(type)) {
                        continue;
                    }
                    Date end = hai.getEndTime();
                    // 删除时仍在运行（endTime 空）＝被强行关闭；或删除事务补的 endTime（≈ 流程结束时刻）
                    boolean inFlight = (end == null)
                        || (procEnd != null && Math.abs(end.getTime() - procEnd.getTime()) <= 1000);
                    if (inFlight && hai.getActivityId() != null) {
                        cancelled.add(hai.getActivityId());
                    }
                }
                // 从 进行中 / 已完成 移除，统一置灰（cancel），避免又绿 / 又蓝又灰
                unfinished.removeAll(cancelled);
                finished.removeAll(cancelled);
            }
        }

        // audit 历史不记录 sequenceFlow 实例：用「已激活节点 + BPMN 连线(source→target)」反推已走连线。
        // 反推规则（在「已激活子图」内按目标看入边，并用祖先可达性消歧）：
        //   · 仅保留两端节点都已激活的 flow 作为候选；
        //   · 对每个目标节点，其多条入边中，若某入边起点是「另一条入边起点」的祖先（在已激活子图可达），
        //     说明真正抵达目标的是那条更下游的入边，故抑制该祖先入边——
        //     以此排除「排他网关未走分支在汇聚点被误标」（如 无需付款default 与 需付款 同时变绿）。
        //   线性 / 排他分支 / 并行 fork / 并行 merge 均可正确判定。
        if (seqFlows != null && !seqFlows.isEmpty()) {
            // ① 已激活节点集合（排除连线自身）
            Set<String> activated = new LinkedHashSet<>();
            for (HistoricActivityInstance hai : acts) {
                String t = hai.getActivityType();
                if (t == null || "sequenceFlow".equals(t)) {
                    continue;
                }
                if (hai.getActivityId() != null) {
                    activated.add(hai.getActivityId());
                }
            }
            // ② 已激活子图邻接表：仅两端皆激活的 flow，用于祖先可达性判断
            Map<String, List<String>> adj = new HashMap<>();
            for (SeqFlow f : seqFlows) {
                if (activated.contains(f.sourceRef) && activated.contains(f.targetRef)) {
                    adj.computeIfAbsent(f.sourceRef, k -> new ArrayList<>()).add(f.targetRef);
                }
            }
            // ③ 按目标聚合入边；抑制「是其它入边起点祖先」的入边
            Map<String, List<SeqFlow>> byTarget = new LinkedHashMap<>();
            for (SeqFlow f : seqFlows) {
                if (activated.contains(f.sourceRef) && activated.contains(f.targetRef)) {
                    byTarget.computeIfAbsent(f.targetRef, k -> new ArrayList<>()).add(f);
                }
            }
            for (List<SeqFlow> inFlows : byTarget.values()) {
                if (inFlows.size() == 1) {
                    finishedSeq.add(inFlows.get(0).id);
                    continue;
                }
                for (SeqFlow f : inFlows) {
                    boolean ancestorOfAnother = false;
                    for (SeqFlow g : inFlows) {
                        // f 的起点可达 g 的起点 ⇒ f 的起点是更高层的祖先，抵到目标的是 g，抑制 f
                        if (g != f && reachable(adj, f.sourceRef, g.sourceRef)) {
                            ancestorOfAnother = true;
                            break;
                        }
                    }
                    if (!ancestorOfAnother) {
                        finishedSeq.add(f.id);
                    }
                }
            }
        }

        view.setUnfinishedActivityIds(new ArrayList<>(unfinished));
        view.setFinishedActivityIds(new ArrayList<>(finished));
        view.setFinishedSequenceFlowIds(new ArrayList<>(finishedSeq));
        view.setRejectedActivityIds(new ArrayList<>(rejected));
        view.setCancelledActivityIds(new ArrayList<>(cancelled));
    }

    /**
     * BPMN 连线三元组（sequenceFlow 的 id / sourceRef / targetRef），供反推已走连线。
     */
    private static final class SeqFlow {
        private final String id;
        private final String sourceRef;
        private final String targetRef;

        private SeqFlow(String id, String sourceRef, String targetRef) {
            this.id = id;
            this.sourceRef = sourceRef;
            this.targetRef = targetRef;
        }
    }

    /**
     * 从 BPMN XML 抽取全部 sequenceFlow 的 (id / sourceRef / targetRef)，用于反推已走连线。
     * 容忍命名空间前缀（{@code bpmn:sequenceFlow} / {@code sequenceFlow}）与属性书写顺序。
     */
    private static List<SeqFlow> parseSequenceFlows(String bpmnXml) {
        List<SeqFlow> out = new ArrayList<>();
        if (bpmnXml == null || bpmnXml.isEmpty()) {
            return out;
        }
        Matcher tag = Pattern.compile("<(?:[\\w.-]+:)?sequenceFlow\\b[^>]*>").matcher(bpmnXml);
        while (tag.find()) {
            String s = tag.group();
            String id = seqAttr(s, "id");
            String src = seqAttr(s, "sourceRef");
            String dst = seqAttr(s, "targetRef");
            if (id != null && src != null && dst != null) {
                out.add(new SeqFlow(id, src, dst));
            }
        }
        return out;
    }

    /** 在单个 sequenceFlow 开标签内取某属性值（属性以空白分隔，避免误匹配其它属性名里的子串）。 */
    private static String seqAttr(String tag, String name) {
        Matcher m = Pattern.compile("(?:^|\\s)" + Pattern.quote(name) + "\\s*=\\s*\"([^\"]*)\"").matcher(tag);
        return m.find() ? m.group(1) : null;
    }

    /** 在「已激活子图」中 from 是否可达 to（用于判断同一目标各入边起点间的祖先关系）。 */
    private static boolean reachable(Map<String, List<String>> adj, String from, String to) {
        if (from.equals(to)) {
            return true;
        }
        Set<String> visited = new LinkedHashSet<>();
        List<String> stack = new ArrayList<>();
        stack.add(from);
        while (!stack.isEmpty()) {
            String cur = stack.remove(stack.size() - 1);
            if (!visited.add(cur)) {
                continue;
            }
            List<String> nexts = adj.get(cur);
            if (nexts != null) {
                for (String next : nexts) {
                    if (next.equals(to)) {
                        return true;
                    }
                    if (!visited.contains(next)) {
                        stack.add(next);
                    }
                }
            }
        }
        return false;
    }

    /**
     * 取实例最后一条退回（logType=3）日志的节点 Key，作为「拒绝点」红色高亮。
     *
     * <p>本系统退回/不通过是 {@code AdvanceSrc.REJECT} 走令牌移动（非 Flowable 任务删除），
     * ACT_HI 无「rejected」删除原因，故从审批日志反推。读源=act 时日志来自 ACT_HI_COMMENT，
     * 与 {@code logs()} 同源；读源=wf（默认）时从 {@code wf_approval_log} 取。</p>
     */
    private String lastRejectNodeKey(WfInstance inst) {
        List<WfApprovalLog> logs;
        if (actRead() && inst.getEngineInstId() != null) {
            logs = actLogReader.readFromAct(inst.getEngineInstId(), inst.getId());
        } else {
            logs = logMapper.selectList(Wrappers.<WfApprovalLog>lambdaQuery()
                .eq(WfApprovalLog::getInstId, inst.getId())
                .orderByAsc(WfApprovalLog::getOperateTime));
        }
        // 倒序找最后一条退回日志的节点（nodeKey 非空）
        for (int i = logs.size() - 1; i >= 0; i--) {
            WfApprovalLog l = logs.get(i);
            if (WfApprovalLog.LOG_REJECT.equals(l.getLogType()) && l.getNodeKey() != null) {
                return l.getNodeKey();
            }
        }
        return null;
    }

    /**
     * 节点操作者情况（流程图节点悬浮「操作者」面板 + 节点下方「谁办了」）。
     *
     * <p>口径见 {@link WfNodeOperatorVO}：已操作 / 已查看（待办打开过）/ 未操作。</p>
     */
    @Override
    public Map<String, WfNodeOperatorVO> nodeOperators(Long instId) {
        Map<String, WfNodeOperatorVO> result = new LinkedHashMap<>();
        if (instId == null) {
            return result;
        }
        // 记录级鉴权：流程图「操作者」面板会暴露办理人名单，同样只对参与人开放
        WfInstance inst = requireVisible(instId, "查看节点操作者");

        // ① 待办任务：按状态归组（读源=act 时从 ACT_RU_TASK/ACT_HI_TASKINST 还原，与 todo/done 同源）
        if (taskActReader.actRead() && inst != null && inst.getEngineInstId() != null) {
            for (WfTaskActReader.NodeOpRow t : taskActReader.nodeOperatorTasksFromAct(inst.getEngineInstId())) {
                if (t.getNodeKey() == null || t.getNodeKey().isEmpty() || t.getAssignee() == null) {
                    continue;
                }
                WfNodeOperatorVO vo = result.computeIfAbsent(t.getNodeKey(), k -> new WfNodeOperatorVO());
                int st = (t.getStatus() == null) ? WfTask.STATUS_TODO : t.getStatus();
                if (st == WfTask.STATUS_TODO) {
                    // 待办：打开过待办 → 已查看；从未打开 → 未操作
                    if (t.getViewTime() != null) {
                        addOperatorId(vo.getViewed(), t.getAssignee());
                    } else {
                        addOperatorId(vo.getTodo(), t.getAssignee());
                    }
                } else if (st == WfTask.STATUS_DONE || st == WfTask.STATUS_FINISHED
                    || st == WfTask.STATUS_AUTO_SUBMIT || st == WfTask.STATUS_COADJUTANT) {
                    addOperatorId(vo.getHandled(), t.getAssignee());
                }
                // 抄送(8) / 传阅(11) 属知会性质，不计入「操作者」面板
            }
        } else {
            List<WfTask> tasks = taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                .eq(WfTask::getInstId, instId)
                .orderByAsc(WfTask::getId));
            for (WfTask t : tasks) {
                if (t.getNodeKey() == null || t.getNodeKey().isEmpty() || t.getAssignee() == null) {
                    continue;
                }
                WfNodeOperatorVO vo = result.computeIfAbsent(t.getNodeKey(), k -> new WfNodeOperatorVO());
                int st = (t.getStatus() == null) ? WfTask.STATUS_TODO : t.getStatus();
                if (st == WfTask.STATUS_TODO) {
                    if (t.getViewTime() != null) {
                        addOperatorId(vo.getViewed(), t.getAssignee());
                    } else {
                        addOperatorId(vo.getTodo(), t.getAssignee());
                    }
                } else if (st == WfTask.STATUS_DONE || st == WfTask.STATUS_FINISHED
                    || st == WfTask.STATUS_AUTO_SUBMIT || st == WfTask.STATUS_COADJUTANT) {
                    addOperatorId(vo.getHandled(), t.getAssignee());
                }
            }
        }

        // ② 审批日志：真实办理人（加签/转办/退回等不一定留下本人 task 行，靠日志补齐）
        // 读源=act 时改从 ACT_HI_COMMENT 还原（与 logs() 同源，统一收口到 WfApprovalLogActReader）
        List<WfApprovalLog> logs = (actRead() && inst != null && inst.getEngineInstId() != null)
            ? actLogReader.readFromAct(inst.getEngineInstId(), inst.getId())
            : logMapper.selectList(Wrappers.<WfApprovalLog>lambdaQuery()
                .eq(WfApprovalLog::getInstId, instId)
                .orderByAsc(WfApprovalLog::getId));
        for (WfApprovalLog l : logs) {
            Long op = l.getOperator();
            // 0 = 系统（引擎自动推进/归档），不是人，不进分组
            if (op == null || op == 0L || l.getNodeKey() == null || l.getNodeKey().isEmpty()) {
                continue;
            }
            WfNodeOperatorVO vo = result.computeIfAbsent(l.getNodeKey(), k -> new WfNodeOperatorVO());
            addOperatorId(vo.getHandled(), op);
            // 已操作的人从「已查看 / 未操作」里摘掉（或签时其余人待办会被强制办结）
            vo.getTodo().remove(op);
            vo.getViewed().remove(op);
        }

        // ③ 创建节点（nodeType=0）：补录发起人为该节点已办。
        //    方案B 下发起时由 completeStarterCreateTask 程序 complete 创建任务的真实引擎任务，
        //    **不在 wf_task 留下任何行**；且 act 读源下该节点的 ACT_HI_COMMENT 无 USER_ID_
        //    （blade 从未给创建任务的引擎任务设置办理人，办理人是 advance 按 wf:operator 解析后
        //    写入 wf_task 的）→ ② 的日志归组在 act 读源下补不上发起人，故这里是唯一兜底。
        //    wf 读源下 ② 已含 starter，此处 addOperatorId 为幂等去重，不会重复计。
        if (inst != null && inst.getStarter() != null) {
        	Long did = inst.getDefId();
        	WfProcessNode startNode = null;
        	if (did != null) {
        		for (WfProcessNode n : loadNodes(did)) {
        			if (n.getNodeType() != null && n.getNodeType() == 0) {
        				startNode = n;
        				break;
        			}
        		}
        	}
        	if (startNode != null && startNode.getNodeKey() != null && !startNode.getNodeKey().isEmpty()) {
                WfNodeOperatorVO vo = result.computeIfAbsent(startNode.getNodeKey(), k -> new WfNodeOperatorVO());
                addOperatorId(vo.getHandled(), inst.getStarter());
                vo.getTodo().remove(inst.getStarter());
                vo.getViewed().remove(inst.getStarter());
            }
        }
        fillNodeOperatorNames(result);
        return result;
    }

    /** 批量把节点操作者 ID 解析为姓名，ID 列表仍留在内存供内部去重，但不再序列化下发 */
    private void fillNodeOperatorNames(Map<String, WfNodeOperatorVO> result) {
        if (result == null || result.isEmpty()) {
            return;
        }
        Set<Long> need = new LinkedHashSet<>();
        result.values().forEach(vo -> {
            need.addAll(vo.getHandled());
            need.addAll(vo.getViewed());
            need.addAll(vo.getTodo());
        });
        Map<Long, UserVO> users = loadUserMap(need);
        result.values().forEach(vo -> {
            vo.getHandled().forEach(id -> vo.getHandledNames().add(userNameOf(id, users)));
            vo.getViewed().forEach(id -> vo.getViewedNames().add(userNameOf(id, users)));
            vo.getTodo().forEach(id -> vo.getTodoNames().add(userNameOf(id, users)));
        });
    }

    /** 去重追加（保持首次出现顺序） */
    private static void addOperatorId(List<Long> ids, Long id) {
        if (id != null && !ids.contains(id)) {
            ids.add(id);
        }
    }

    private void appendArchiveLog(WfInstance inst, String lastNodeKey) {
        String nodeKey = (lastNodeKey == null) ? "" : lastNodeKey;
        WfProcessNode archive = null;
        try {
            for (WfProcessNode n : loadNodes(inst.getDefId())) {
            	if (n.getNodeType() != null && n.getNodeType() == 3) {
            		archive = n;
            		break;
            	}
            }
            if (archive != null && archive.getNodeKey() != null && !archive.getNodeKey().isEmpty()) {
            	nodeKey = archive.getNodeKey();
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 查询归档节点失败，流转意见退回最后经过节点. instId={}", inst.getId(), e);
        }
        // 归档人：优先按归档节点（nodeType=3）配置的「操作者」解析（典型配置为「创建人本人」→ 发起人）。
        // ⚠️ 不能写死 0（系统）：归档节点上明明配置了办理人（上一节点的「接收人」就是解析它得到的），
        //    若这里固定记系统，流转意见的归档那行会显示「系统」，与节点配置的归档人不一致。
        // 解析不到（未配操作者 / 类型不可解析）时的兜底链：最后一位实际办理人 → 发起人 → 系统(0)。
        //    手工新建的流程常不会给 endEvent 配操作者（它是纯连接器、不生成任务），若无兜底，
        //    归档行会一律显示「系统」，对用户毫无意义；退到「最后办理人」最贴近真实语义。
        Long operator = 0L;
        if (archive != null) {
            try {
                List<Long> ids = operatorResolver.resolve(
                    inst.getDefId(), nodeKey, inst.getId(), inst.getStarter(), inst.getStarter());
                if (ids != null && !ids.isEmpty()) {
                    operator = ids.get(0);
                }
            } catch (Exception e) {
                log.warn("[blade-workflow] 解析归档节点办理人失败，转按最后办理人/发起人兜底. instId={}", inst.getId(), e);
            }
        }
        if (operator == null || operator == 0L) {
            operator = lastDoneOperator(inst.getId());
        }
        if (operator == null || operator == 0L) {
            operator = inst.getStarter() != null ? inst.getStarter() : 0L;
        }
        appendLog(inst.getId(), null, nodeKey, operator, WfApprovalLog.LOG_APPROVE, "流程归档");
    }

    /**
     * 取本实例<b>最后一位实际办理人</b>（最近一条已办/办结待办的办理人），用于归档人兜底。
     *
     * <p>归档节点（endEvent）不生成引擎任务、其操作者仅用于记「归档人」；手工新建的流程通常不会
     * 配它。此时若直接记 0（系统），流转意见的归档行对用户毫无意义。退到「最后一位实际办理人」最贴近
     * 真实语义（谁把流程推到归档的就算谁归档）。</p>
     *
     * @return 办理人 id；无已办记录或查不到时返回 {@code null}（由调用方继续兜底到发起人）
     */
    private Long lastDoneOperator(Long instId) {
        if (instId == null) {
            return null;
        }
        try {
            // direct 模式：wf_task 为空 → 恒 null → 归档人错误回退到发起人。改读 ACT_HI_TASKINST。
            if (ledgerMode.isDirect()) {
                return taskActReader.lastDoneOperatorFromAct(instId);
            }
            List<WfTask> done = taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                .eq(WfTask::getInstId, instId)
                .in(WfTask::getStatus, WfTask.STATUS_DONE, WfTask.STATUS_FINISHED)
                .isNotNull(WfTask::getAssignee)
                .orderByDesc(WfTask::getId)
                .last("LIMIT 1"));
            if (done != null && !done.isEmpty()) {
                return done.get(0).getAssignee();
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 查询最后办理人失败，归档人回退发起人. instId={}, {}", instId, e.getMessage());
        }
        return null;
    }

    private void appendLog(Long instId, Long taskId, String nodeKey, Long operator,
                           String logType, String opinion) {
        appendLog(instId, taskId, nodeKey, operator, logType, opinion, null);
    }

    private void appendLog(Long instId, Long taskId, String nodeKey, Long operator,
                           String logType, String opinion, org.springblade.workflow.dto.OpinionResourceDTO resource) {
        // 唯一实现收敛在 WfWriteHelper，避免同名日志写入逻辑在多处分散
        writeHelper.appendLog(instId, taskId, nodeKey, operator, logType, opinion, null, resource);
    }

    @Override
    public void recordLog(Long instId, String nodeKey, Long operator, String logType, String opinion) {
        appendLog(instId, null, nodeKey, operator, logType, opinion);
    }

    private static Long parseAssignee(String assignee) {
        if (assignee == null || assignee.isEmpty()) {
            return 0L;
        }
        try {
            return Long.valueOf(assignee);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String buildBizKey(Long formId, Long dataId) {
        return formId + ":" + dataId;
    }

}

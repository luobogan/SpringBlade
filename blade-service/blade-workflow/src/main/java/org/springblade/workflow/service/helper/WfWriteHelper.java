package org.springblade.workflow.service.helper;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.workflow.dto.OpinionResourceDTO;
import org.springblade.workflow.entity.WfApprovalLog;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.mapper.WfApprovalLogMapper;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfTaskMapper;
import org.springblade.workflow.service.IProcessService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springblade.workflow.config.WfRetirementProperties;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 工作流「双写收口器」——生命周期类操作的唯一写入口（方案 A）。
 *
 * <p>背景：{@code wf_*} 业务台账与 {@code ACT_*} 引擎表是两套数据。凡改变实例
 * <b>生命周期状态</b>的操作（终结 / 暂停 / 恢复），必须<b>同时</b>写两侧，
 * 只写一侧即产生漂移（历史 P0：撤销/撤回/终止只改 {@code wf_instance}，引擎里
 * {@code ACT_RU_EXECUTION} 仍挂着运行态 → 业务已终态、引擎仍运行）。</p>
 *
 * <p>本类把「台账写 + 引擎写」封装成<b>原子的一组动作</b>：调用方只需表达意图
 * （{@link #terminate} / {@link #suspend} / {@link #activate}），无法再「只写一边」——
 * 引擎调用是方法内的固定步骤，不是可选参数，从结构上杜绝漏写。</p>
 *
 * <p><b>事务</b>：本类无 {@code @Transactional}（与 {@link IProcessService} 同策略），
 * 由调用方的 {@code @Transactional} 提供事务；引擎调用以 {@code REQUIRED} 加入同一事务，
 * 前提是 {@code ACT_*} 与 {@code wf_*} 共用同一 DataSource（见治理文档 §4）。</p>
 *
 * <p><b>不做的事</b>：不含鉴权 / 测试态守卫等业务规则（仍在 Service 层）；
 * 不覆盖 OA 独占写（协办/抄送/传阅、草稿、审批轨迹、表单快照仍由业务代码显式写）——
 * 那些在引擎里没有对应物，本就不存在「两次写」。</p>
 *
 * @see org.springblade.workflow.service.impl.WfInstanceServiceImpl
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WfWriteHelper {

    private final WfInstanceMapper instanceMapper;
    private final WfTaskMapper taskMapper;
    private final WfApprovalLogMapper logMapper;
    /** 任务业务列双写收口器（去 wf_ 表写侧，方案 A1：扩展 ACT_RU_TASK/ACT_HI_TASKINST） */
    private final WfTaskActWriter taskActWriter;
    /** ACT 任务读取器（按 BIZ_TASK_ID_ 反查引擎任务ID） */
    private final WfTaskActReader taskActReader;
    private final IProcessService processService;
    /** 去 wf_ 表预热：生命周期状态同步写回原生 ACT_HI_PROCINST（开关关闭时无操作） */
    private final WfInstanceActWriter actWriter;
    /** 台账写入模式（direct=不落 wf_task）：关待办循环须改读 ACT */
    private final org.springblade.workflow.config.WfLedgerModeProperties ledgerMode;
    private final JdbcTemplate jdbcTemplate;

    /**
     * 审批轨迹下沉开关（迁移阶段2「双写校验」）：开启后 {@link #appendLog} 在写 wf_approval_log 的同时，
     * 把意见同步到引擎 {@code ACT_HI_COMMENT}（taskService.addComment）。默认 false。
     * <p>读侧暂未切换（全模块约 28+ 处读取仍走 wf_approval_log），故本开关当前仅做<b>双写预热</b>，
     * 不影响现有读路径；读侧切到 {@code HistoryService.createCommentQuery} 需运行时回归，列为后续阶段（P3-4/P6）。</p>
     *
     * <p><b>P3-4 默认开启</b>：写侧以 {@code ACT_HI_COMMENT} 为权威存储（补齐 nodeKey/operator 维度，见 {@link #syncCommentToEngine}），
     * 现有读路径仍走 {@code wf_approval_log}，双写期间两表并存、零漂移；读侧切换与 {@code wf_approval_log} 停写随 P6 退役完成。</p>
     */
    @Value("${blade.workflow.approval-comment.enabled:true}")
    private boolean approvalCommentEnabled;

    /**
     * P6「停写 {@code wf_approval_log}」开关（迁移阶段3 退役 {@code wf_approval_log} 为读源）：
     * 默认 {@code true}（双写，零行为变化）。置 {@code false} 后，{@link #appendLog} 仅在
     * <b>ACT 同步失败</b>（归档/挂起等 {@code AddCommentCmd} 硬校验场景，引擎侧静默丢弃）时
     * 仍保留 {@code wf_approval_log} 一行作读源=act 的兜底填充，避免意见丢失；
     * 正常审批意见（ACT 已落账）则不再写 {@code wf_approval_log}，实现「去冗余写」。
     *
     * <p>⚠️ 本开关关闭时，{@code WfApprovalLogActReader#readFromAct} 的兜底合并
     * （{@code mergeMissingFromWf}）仍依赖这些「缺口填充行」才能补全归档/挂起意见，
     * 故<b>缺口填充行始终写入</b>，绝不可因关闭开关而整体停写导致读源丢单。</p>
     */
    @Value("${blade.workflow.approval-log-write.enabled:true}")
    private boolean approvalLogWriteEnabled;

    @Autowired
    private WfRetirementProperties retirement = new WfRetirementProperties();

    private static final ObjectMapper COMMENT_MAPPER = new ObjectMapper();

    /**
     * 方案C 台账事件反写开关 —— 与 {@code WfEngineEventListener} 的
     * {@code @ConditionalOnProperty(name="blade.workflow.ledger-listener.enabled", havingValue="true", matchIfMissing=false)}
     * <b>同源</b>，两处判断不会不一致。
     *
     * <p>{@code true}（监听在）→ 本类<b>不写</b> {@code wf_instance.status} / {@code end_time}，
     * 也不手工关待办，改由 {@code ENTITY_SUSPENDED} / {@code ENTITY_ACTIVATED} / {@code PROCESS_CANCELLED}
     * 事件经 {@code WfStateProjector} 反写（单一写入源）。</p>
     *
     * <p>{@code false}（监听不在）→ 保留原显式写，回退方案A。</p>
     *
     * <p><b>为什么必须保留这个兜底</b>：治理文档 §7 承诺「关闭开关即回方案A 显式双写」。若直接删除业务写，
     * 关掉监听开关后 {@code wf_instance.status} 将<b>完全不被更新</b>（引擎挂起/激活照常发生），
     * 暂停/恢复/终止会<b>静默失效</b> —— 等于埋了个只在关开关时才爆的雷。</p>
     */
    @Value("${blade.workflow.ledger-listener.enabled:false}")
    private boolean ledgerListenerEnabled;

    /**
     * 终结实例（撤销 / 撤回 / 不通过等终态）：终态 + 关待办 + 流转日志 + 引擎删实例。
     *
     * <p><b>写入源（方案C 阶段3）</b>：
     * <ul>
     *   <li>{@code ledgerListenerEnabled=true} 且引擎实例存在 → 状态/关待办<b>不再由本类写</b>，
     *       改由 {@code PROCESS_CANCELLED} 事件经 {@code WfStateProjector} 反写；
     *       本类改为在调引擎<b>之前</b>写入 {@code pending_status} intent，告诉事件派生哪个终态 ——
     *       该事件只有「取消」语义，分不清「不通过(2)」与「撤销(3)」。</li>
     *   <li>否则（开关关闭，或 {@code engineInstId} 为空导致不会派发事件）→ 沿用原显式写兜底。</li>
     * </ul>
     * </p>
     *
     * @param inst    已加载的实例（调用方已完成鉴权与测试态守卫）
     * @param status  目标终态（{@link WfInstance#STATUS_APPROVED} / {@link WfInstance#STATUS_REJECTED} / {@link WfInstance#STATUS_CANCELED}）
     * @param opinion 意见（可为空）
     * @param action  动作名，用于日志与引擎删除原因
     * @return 恒 true（与收敛前语义一致）
     */
    public boolean terminate(WfInstance inst, int status, String opinion, String action) {
        boolean eventDriven = eventDriven(inst);
        if (eventDriven) {
            // ① 先落 intent（必须在调引擎之前，否则事件到达时读不到）
            markPendingStatus(inst.getId(), status);
        } else {
            // 兜底：开关关闭，或 engineInstId 为空（引擎不会派发事件）→ 显式写
            inst.setStatus(status);
            inst.setEndTime(new Date());
            instanceMapper.updateById(inst);
            closePendingTasks(inst.getId());
        }
        appendLog(inst.getId(), null, inst.getCurrentNodeKey(), SecureUtil.getUserId(),
            WfApprovalLog.LOG_SUPERVISE, action + "：" + (opinion == null ? "" : opinion));

        // ★ 终态统一清「当前节点」：正常归档路径 advanceInternal 会清 current_node_key，
        // 但本 terminate 路径（撤销 / 终止 / 强制归档）此前只写 status+endTime，
        // 导致归档/撤销后详情头仍显示旧节点（与「已归档」状态自相矛盾）。
        // 注意顺序：必须在上面 appendLog 之后清（日志需要记录归属节点）。
        // 用 UpdateWrapper 显式置空串：eventDriven 路径下 inst 实体的 status 尚未写入，
        // 不能在这里用 updateById(inst) 写全量字段。
        instanceMapper.update(null, com.baomidou.mybatisplus.core.toolkit.Wrappers.<WfInstance>lambdaUpdate()
            .set(WfInstance::getCurrentNodeKey, "")
            .eq(WfInstance::getId, inst.getId()));
        // ACT 读源下详情头按引擎侧的 currentNodeKey 回显，业务侧清了还不够，同步清引擎侧
        actWriter.writeCurrentNodeKey(inst.getEngineInstId(), "");

        // 同步终结引擎运行态实例（必留：这是产生 PROCESS_CANCELLED 事件的动作本身）
        processService.deleteProcessInstance(inst.getEngineInstId(), action);
        // 去 wf_ 表预热：终态写回 ACT_HI_PROCINST（开关关闭时无操作）
        actWriter.writeLifecycle(inst.getEngineInstId(), status, new Date());
        if (eventDriven) {
            // ② 兜底校验：事件反写若未生效（如监听异常被引擎侧吞掉），补写并关待办
            ensureApplied(inst.getId(), status, true);
        }
        return true;
    }

    /**
     * 暂停实例：{@code status=暂停(4)} + 流转日志 + 引擎挂起实例（触发 {@code ENTITY_SUSPENDED}）。
     *
     * <p>开关开启且引擎实例存在时，状态改由事件反写（写入源说明见 {@link #terminate}）。</p>
     */
    public void suspend(WfInstance inst) {
        boolean eventDriven = eventDriven(inst);
        if (!eventDriven) {
            inst.setStatus(WfInstance.STATUS_SUSPENDED);
            instanceMapper.updateById(inst);
        }
        appendLog(inst.getId(), null, inst.getCurrentNodeKey(), SecureUtil.getUserId(),
            WfApprovalLog.LOG_SUPERVISE, "暂停流程");
        // 同步挂起引擎运行态实例（必留：这是产生 ENTITY_SUSPENDED 事件的动作本身）
        processService.suspendProcessInstance(inst.getEngineInstId());
        // 去 wf_ 表预热：暂停态写回 ACT_HI_PROCINST（开关关闭时无操作）
        actWriter.writeLifecycle(inst.getEngineInstId(), WfInstance.STATUS_SUSPENDED, null);
        if (eventDriven) {
            ensureApplied(inst.getId(), WfInstance.STATUS_SUSPENDED, false);
        }
    }

    /**
     * 恢复实例：{@code status=运行中(0)} + 流转日志 + 引擎激活实例（触发 {@code ENTITY_ACTIVATED}）。
     *
     * <p>开关开启且引擎实例存在时，状态改由事件反写（写入源说明见 {@link #terminate}）。</p>
     */
    public void activate(WfInstance inst) {
        boolean eventDriven = eventDriven(inst);
        if (!eventDriven) {
            inst.setStatus(WfInstance.STATUS_RUNNING);
            instanceMapper.updateById(inst);
        }
        appendLog(inst.getId(), null, inst.getCurrentNodeKey(), SecureUtil.getUserId(),
            WfApprovalLog.LOG_SUPERVISE, "恢复流程");
        // 同步激活引擎运行态实例（必留：这是产生 ENTITY_ACTIVATED 事件的动作本身）
        processService.activateProcessInstance(inst.getEngineInstId());
        // 去 wf_ 表预热：恢复运行态写回 ACT_HI_PROCINST（开关关闭时无操作）
        actWriter.writeLifecycle(inst.getEngineInstId(), WfInstance.STATUS_RUNNING, null);
        if (eventDriven) {
            ensureApplied(inst.getId(), WfInstance.STATUS_RUNNING, false);
        }
    }

    // ---------------- 方案C 阶段3 支撑方法 ----------------

    /**
     * 是否走「事件驱动」写入：开关开启 <b>且</b> 引擎实例ID 非空。
     *
     * <p>{@code engineInstId} 为空/空白时 {@code ProcessServiceImpl} 会直接 return、
     * <b>不派发任何事件</b>（见 {@code ProcessServiceImpl:303-305}），此时必须走显式写兜底，
     * 否则实例会永久停留在「运行中」。</p>
     */
    private boolean eventDriven(WfInstance inst) {
        String engineInstId = inst == null ? null : inst.getEngineInstId();
        return ledgerListenerEnabled && engineInstId != null && !engineInstId.isBlank();
    }

    /** 写入期望终态 intent（{@code PROCESS_CANCELLED} 据此派生 2不通过 / 3撤销） */
    private void markPendingStatus(Long instId, int status) {
        WfInstance patch = new WfInstance();
        patch.setId(instId);
        patch.setPendingStatus(status);
        instanceMapper.updateById(patch);
    }

    /**
     * 兜底校验：事件驱动下若引擎事件未把台账改到目标态（监听异常被引擎侧吞掉等），补写之，
     * 避免台账<b>静默</b>停留在旧状态 —— 这是事件驱动相比显式写最主要的风险。
     */
    private void ensureApplied(Long instId, int targetStatus, boolean terminal) {
        WfInstance cur = instanceMapper.selectById(instId);
        if (cur == null) {
            return;
        }
        if (cur.getStatus() == null || cur.getStatus() != targetStatus) {
            log.warn("[WfWriteHelper] 引擎事件未反写目标态，兜底补写. instId={}, target={}, actual={}",
                instId, targetStatus, cur.getStatus());
            WfInstance patch = new WfInstance();
            patch.setId(instId);
            patch.setStatus(targetStatus);
            if (terminal) {
                patch.setEndTime(new Date());
            }
            instanceMapper.updateById(patch);
            if (terminal) {
                closePendingTasks(instId);
            }
        }
        if (cur.getPendingStatus() != null) {
            // 必须用 UpdateWrapper 显式置 NULL：updateById 只更新非 null 字段，
            // 传全 null 实体会拼出无 SET 子句的 UPDATE → SQL 语法错误（详见 WfStateProjector#clearPendingStatus）
            instanceMapper.update(null, Wrappers.<WfInstance>lambdaUpdate()
                .setSql("pending_status = NULL")
                .eq(WfInstance::getId, instId));
        }
    }

    /** 关闭实例上所有未完成任务（含协办/征询待办，避免孤儿待办） */
    private void closePendingTasks(Long instId) {
        // direct 模式：wf_task 为空 → tasks 恒空 → terminate 的非事件驱动兜底关待办完全失效，
        // 残留任务的 ACT BUSINESS_STATUS_ 永远停在 TODO。改读 ACT_HI_TASKINST 的未结束行。
        List<WfTask> tasks = ledgerMode.isDirect()
            ? taskActReader.residualTasksFromAct(instId)
            : taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                .eq(WfTask::getInstId, instId)
                .in(WfTask::getStatus, WfTask.STATUS_TODO, WfTask.STATUS_COADJUTANT));
        for (WfTask t : tasks) {
            t.setStatus(WfTask.STATUS_FINISHED);
            t.setOperateTime(new Date());
            // 批次 1：不再更新 wf_task 台账（下方 sync 已委托直写器写 ACT）
            // 关闭实例残留待办 → 子状态 FINISHED 同步到 ACT_*
            taskActWriter.sync(t);
        }
    }

    /**
     * 追加流转记录（全模块唯一实现：Service 层的 {@code appendLog} 委托至此，避免同名逻辑分散）。
     */
    public void appendLog(Long instId, Long taskId, String nodeKey, Long operator,
                          String logType, String opinion) {
        appendLog(instId, taskId, nodeKey, operator, logType, opinion, null);
    }

    /** 带网关路由决策说明的流转记录；决策说明经 ACT_HI_COMMENT JSON 传递 */
    public void appendLog(Long instId, Long taskId, String nodeKey, Long operator,
                          String logType, String opinion, String routeDecision) {
        appendLog(instId, taskId, nodeKey, operator, logType, opinion, routeDecision, null);
    }

    /** 带意见资源的流转记录写入：附件/文档/相关流程/语音/位置/签章 */
    public void appendLog(Long instId, Long taskId, String nodeKey, Long operator,
                          String logType, String opinion, String routeDecision, OpinionResourceDTO resource) {
        WfApprovalLog approvalLog = new WfApprovalLog();
        approvalLog.setInstId(instId);
        approvalLog.setTaskId(taskId);
        approvalLog.setNodeKey(nodeKey == null ? "" : nodeKey);
        approvalLog.setOperator(operator);
        approvalLog.setLogType(logType);
        approvalLog.setOpinion(opinion == null ? "" : opinion);
        approvalLog.setRouteDecision(routeDecision);
        String logUuid = UUID.randomUUID().toString().replace("-", "");
        approvalLog.setLogUuid(logUuid);
        approvalLog.setOperateTime(new Date());
        boolean actOk = false;
        if (approvalCommentEnabled) {
            actOk = syncCommentToEngine(instId, taskId, nodeKey, operator, logType, opinion, routeDecision, logUuid);
        }
        // E9 主/子/平行流程分类：当前实例若为子流程，从 wf_subflow_request 取父流程与分组。
        String flowType = "main";
        String parentInstId = null;
        String parallelGroup = null;
        try {
            List<Map<String, Object>> subRows = jdbcTemplate.queryForList(
                "SELECT main_inst_id FROM wf_subflow_request WHERE sub_inst_id=? AND is_deleted=0 LIMIT 1",
                instId);
            if (!subRows.isEmpty()) {
                Object main = subRows.get(0).get("main_inst_id");
                if (main != null) {
                    flowType = "sub";
                    parentInstId = String.valueOf(main);
                    parallelGroup = String.valueOf(main);
                }
            }
        } catch (Exception e) {
            log.warn("[WfWriteHelper] 读取子流程归属失败，按主流程处理: {}", e.getMessage());
        }
        String tenantId = SecureUtil.getTenantId();
        try {
            jdbcTemplate.update(
                "INSERT IGNORE INTO wf_approval_log_ext(log_uuid, inst_id, log_type, node_key, sign_source, tenant_id, flow_type, parent_inst_id, parallel_group,"
                    + " speech_attachment, remark_location, has_handwriting, has_eseal)"
                    + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                logUuid, instId, logType, nodeKey == null ? "" : nodeKey, "api", tenantId,
                flowType, parentInstId, parallelGroup,
                resource == null ? null : resource.getSpeechAttachment(),
                resource == null ? null : resource.getRemarkLocation(),
                resource != null && resource.getSignatureFileId() != null ? 1 : 0,
                resource != null && (resource.getSealId() != null || !StringUtil.isBlank(resource.getSealImg())) ? 1 : 0);
        } catch (Exception e) {
            log.warn("[WfWriteHelper] 写入意见扩展表失败（忽略，不影响主流程）: {}", e.getMessage());
        }
        writeOpinionResources(logUuid, instId, tenantId, resource);
        // E9 @人解析：正文 atsome="@数字" 与显式 atUserIds 走同一套关联表
        try {
            Set<String> atUserIds = new HashSet<>();
            Matcher matcher = Pattern.compile("@(\\d+)").matcher(opinion == null ? "" : opinion);
            while (matcher.find()) {
                atUserIds.add(matcher.group(1));
            }
            for (String atUserId : atUserIds) {
                jdbcTemplate.update(
                    "INSERT IGNORE INTO wf_approval_log_at(log_uuid, at_user_id, tenant_id, target_type, target_id) VALUES(?,?,?,?,?)",
                    logUuid, Long.valueOf(atUserId), tenantId, "log", logUuid);
            }
        } catch (Exception e) {
            log.warn("[WfWriteHelper] 写入意见@人关系失败（忽略，不影响主流程）: {}", e.getMessage());
        }
        // P6 停写策略：默认(开关开)仍双写 wf_approval_log；开关关时仅在 ACT 同步失败
        // （归档/挂起等 AddCommentCmd 硬校验场景）保留 wf 行作读源=act 的兜底填充，避免意见丢失。
        // T-14 退役：主开关开启时彻底不写 wf_approval_log（读源=act 为唯一源，合并已禁用）。
        if (!retirement.isEnabled() && (approvalLogWriteEnabled || !actOk)) {
            logMapper.insert(approvalLog);
        }
    }

    /**
     * 双写引擎审批意见（开关开启时调用）。把 wf_* 主键解析为引擎 id 后调用 addComment，
     * 失败仅记日志、不阻断业务（引擎意见是预热，不影响台账权威）。
     *
     * <p><b>维度补齐（P3-4）</b>：{@code ACT_HI_COMMENT} 原生没有 {@code nodeKey} 列，而审批日志 UI 的
     * 「可见节点过滤 / 下一节点接收人」都依赖 {@code nodeKey}。故将 {@code nodeKey/operator/wfTaskId/opinion/ts}
     * 编码为 JSON 写进 {@code MESSAGE_}，{@code TYPE_} 仍保留 {@code logType}（按 RequestLogType）。
     * 这样读侧切到 {@code HistoryService.createCommentQuery} 时可直接还原全部维度，无需再加列。</p>
     */
    private boolean syncCommentToEngine(Long instId, Long wfTaskId, String nodeKey, Long operator,
                                     String logType, String opinion) {
        return syncCommentToEngine(instId, wfTaskId, nodeKey, operator, logType, opinion, null, null);
    }

    private boolean syncCommentToEngine(Long instId, Long wfTaskId, String nodeKey, Long operator,
                                     String logType, String opinion, String routeDecision) {
        return syncCommentToEngine(instId, wfTaskId, nodeKey, operator, logType, opinion, routeDecision, null);
    }

    private boolean syncCommentToEngine(Long instId, Long wfTaskId, String nodeKey, Long operator,
                                     String logType, String opinion, String routeDecision, String logUuid) {
        try {
            WfInstance inst = instanceMapper.selectById(instId);
            if (inst == null || inst.getEngineInstId() == null) {
                return false;
            }
            String procInstId = inst.getEngineInstId();
            String engineTaskId = null;
            if (wfTaskId != null) {
                // 【去 wf_ 表 · 2026-11-09】优先按 BIZ_TASK_ID_ 反查 ACT 取引擎任务ID，
                // 不再依赖 wf_task.engine_task_id；查不到（如台账尚未投影）再回退台账。
                try {
                    // P1-T1-4: 以流程实例所属租户反查引擎任务，保证 ACT 查询带 TENANT_ID_
                    final String instTenant = inst.getTenantId();
                    engineTaskId = org.springblade.common.tenant.TenantContext.runAs(
                        instTenant, "wf:resolveEngineTask:" + wfTaskId,
                        () -> taskActReader.findEngineTaskIdByBizId(wfTaskId));
                } catch (Exception e) {
                    log.warn("[WfWriteHelper] BIZ_TASK_ID_ 反查引擎任务失败，回退 wf_task 台账. wfTaskId={}, {}",
                        wfTaskId, e.getMessage());
                }
                if (engineTaskId == null) {
                    WfTask wfTask = taskMapper.selectById(wfTaskId);
                    if (wfTask != null) {
                        engineTaskId = wfTask.getEngineTaskId();
                    }
                }
                // 合成待办（退回发起人重提交等）engine_task_id 为空串而非 NULL：
                // 空串传给 AddCommentCmd 会按 taskId 去查任务 → FlowableObjectNotFoundException（被吞，评论静默丢失），
                // 故空串归一为 null（AddCommentCmd 仅对非 null taskId 做任务校验）。
                if (engineTaskId != null && engineTaskId.isBlank()) {
                    engineTaskId = null;
                }
            }
            Map<String, Object> payload = new LinkedHashMap<>(8);
            payload.put("nodeKey", nodeKey == null ? "" : nodeKey);
            payload.put("operator", operator == null ? 0L : operator);
            payload.put("wfTaskId", wfTaskId == null ? 0L : wfTaskId);
            payload.put("opinion", opinion == null ? "" : opinion);
            if (routeDecision != null && !routeDecision.isBlank()) {
                payload.put("routeDecision", routeDecision);
            }
            if (logUuid != null && !logUuid.isBlank()) {
                payload.put("uuid", logUuid);
            }
            payload.put("ts", System.currentTimeMillis());
            String message = COMMENT_MAPPER.writeValueAsString(payload);
            processService.addComment(engineTaskId, procInstId, logType, message);
            return true;
        } catch (Exception e) {
            log.warn("[WfWriteHelper] 审批意见双写引擎失败（忽略，不影响台账）: {}", e.getMessage());
            return false;
        }
    }

    private void writeOpinionResources(String logUuid, Long instId, String tenantId, OpinionResourceDTO resource) {
        if (resource == null) return;
        try {
            if (resource.getAttachmentIds() != null) {
                for (Long fileId : resource.getAttachmentIds()) {
                    jdbcTemplate.update(
                        "INSERT IGNORE INTO wf_approval_log_attach(log_uuid, file_id, tenant_id, target_type, target_id)"
                            + " VALUES(?,?,?,?,?)", logUuid, fileId, tenantId, "log", logUuid);
                }
            }
            if (resource.getDocIds() != null) {
                for (Long docId : resource.getDocIds()) {
                    jdbcTemplate.update(
                        "INSERT IGNORE INTO wf_approval_log_doc(log_uuid, doc_id, tenant_id) VALUES(?,?,?)",
                        logUuid, docId, tenantId);
                }
            }
            if (resource.getRelatedInstIds() != null) {
                for (Long relatedId : resource.getRelatedInstIds()) {
                    jdbcTemplate.update(
                        "INSERT IGNORE INTO wf_approval_log_flow(log_uuid, related_inst_id, relation, tenant_id) VALUES(?,?,?,?)",
                        logUuid, relatedId, "main", tenantId);
                }
            }
            if (resource.getSignatureFileId() != null) {
                jdbcTemplate.update(
                    "INSERT INTO wf_approval_log_sign(log_uuid, sign_type, file_id, tenant_id) VALUES(?,?,?,?)",
                    logUuid, "handwritten", resource.getSignatureFileId(), tenantId);
            }
            if (resource.getSealId() != null || !StringUtil.isBlank(resource.getSealImg())) {
                jdbcTemplate.update(
                    "INSERT INTO wf_approval_log_sign(log_uuid, sign_type, seal_id, seal_img, tenant_id) VALUES(?,?,?,?,?)",
                    logUuid, "eseal", resource.getSealId(), resource.getSealImg(), tenantId);
            }
        } catch (Exception e) {
            log.warn("[WfWriteHelper] 写入意见资源失败（忽略，不影响主流程）: {}", e.getMessage());
        }
    }
}

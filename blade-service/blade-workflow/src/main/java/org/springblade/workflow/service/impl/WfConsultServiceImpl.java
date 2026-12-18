package org.springblade.workflow.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.secure.utils.AuthUtil;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.message.constant.MessageConstant;
import org.springblade.message.dto.NoticeBizStateDTO;
import org.springblade.message.dto.NoticeSendDTO;
import org.springblade.message.feign.INoticeClient;
import org.springblade.workflow.dto.ConsultDTO;
import org.springblade.workflow.dto.ConsultReplyDTO;
import org.springblade.workflow.entity.WfApprovalLog;
import org.springblade.workflow.entity.WfExtTask;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.mapper.WfExtTaskMapper;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.service.IProcessService;
import org.springblade.workflow.service.IWfConsultService;
import org.springblade.workflow.service.helper.WfTaskBizResolver;
import org.springblade.workflow.service.helper.WfWriteHelper;
import org.springblade.workflow.utils.WfAuthUtil;
import org.springblade.workflow.utils.WfNodeSettingsUtil;
import org.springblade.system.user.feign.IUserClient;
import org.springblade.system.user.vo.UserVO;
import org.springblade.workflow.vo.ConsultStatusVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 意见征询服务实现（E9 consult* 六个码）。
 *
 * <p><b>引擎交互原则</b>（doc/md/E9工作流操作菜单对照分析 §9）：被征询人回复待办只写
 * {@code wf_ext_task.TYPE_CONSULT}，<b>不建引擎任务、不改引擎 ASSIGNEE_、宿主 token 不动</b>；
 * "征询中"用引擎变量 {@code wfConsulting_<bizTaskId>} 记录待回复人数，配合
 * {@code WfTaskServiceImpl.requireTodoTask} 的门禁阻断宿主提交。全部回复/收回后清变量放行。
 * 这样天然规避超时扫描（wf_ext_task 不进 ACT_RU_TASK）、幽灵清理、direct 模式兼容问题。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfConsultServiceImpl implements IWfConsultService {

    private final WfExtTaskMapper extTaskMapper;
    private final WfInstanceMapper instanceMapper;
    private final org.springblade.workflow.mapper.WfProcessNodeMapper nodeMapper;
    private final IProcessService processService;
    private final WfTaskBizResolver bizResolver;
    /** 消息中心通知客户端：征询发出/回复/收回的通知投递与状态回写 */
    private final INoticeClient noticeClient;
    /** 流转意见唯一写入口：征询 a/b 与普通审批意见共用 ACT_HI_COMMENT 意见源（E9 口径） */
    private final WfWriteHelper writeHelper;
    /** 用户中心：重复发出征询时把待回复人ID翻译成姓名 */
    private final IUserClient userClient;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean consult(Long taskId, ConsultDTO dto) {
        WfTask host = requireHost(taskId, "发出征询");
        if (dto == null || dto.getAssignees() == null || dto.getAssignees().isEmpty()) {
            throw new ServiceException("被征询人不能为空");
        }
        List<Long> assignees = dto.getAssignees().stream().filter(Objects::nonNull).distinct().toList();
        if (assignees.isEmpty()) {
            throw new ServiceException("被征询人不能为空");
        }
        WfInstance inst = instanceMapper.selectById(host.getInstId());
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        // 同一宿主任务已有未回复的征询 → 拒绝重复发出（E9 亦不允许对征询中的记录再征询）
        List<WfExtTask> pending = pendingRows(host);
        if (!pending.isEmpty()) {
            throw new ServiceException("当前任务已有未回复的意见征询（" + pending.size() + " 人）："
                + pendingConsultNames(pending) + "，请先等待回复或收回");
        }
        String needFeedback = Boolean.TRUE.equals(dto.getNeedFeedback()) ? "1" : "0";
        java.util.Map<Long, Long> assigneeExtTaskIds = new java.util.LinkedHashMap<>();
        for (Long uid : assignees) {
            WfExtTask row = new WfExtTask();
            row.setInstId(inst.getId());
            row.setEngineTaskId(host.getEngineTaskId()); // 仅作关联，扩展行不进 ACT
            row.setBizTaskId(host.getId());
            row.setNodeKey(host.getNodeKey());
            row.setAssignee(uid);
            row.setType(WfExtTask.TYPE_CONSULT);
            row.setStatus(WfExtTask.STATUS_PENDING);
            row.setTitle(inst.getTitle());
            row.setIsTest(inst.getIsTest() == null ? 0 : inst.getIsTest());
            row.setExtJson("{\"needFeedback\":" + needFeedback + "}");
            row.setOpinion(dto.getOpinion());
            row.setReceiveTime(new Date());
            extTaskMapper.insert(row);
            assigneeExtTaskIds.put(uid, row.getId());
        }
        // E9 RequestLogType.CONSULTATION('a')：发出征询本身也是一条流转意见，与被征询人回复('b')同表不同 logType
        writeHelper.appendLog(inst.getId(), host.getId(), host.getNodeKey(), AuthUtil.getUserId(),
            WfApprovalLog.LOG_CONSULT, dto.getOpinion());
        // 写门禁变量：待回复人数 > 0
        processService.setProcessVariable(inst.getEngineInstId(), IWfConsultService.gateVarName(host.getId()), assignees.size());
        // 消息中心：给被征询人发「征询回复」通知（bizRefId=扩展行ID，前端据此直接回复）；
        // 给宿主办理人发一条汇总「征询待回复」通知（bizRefId=宿主引擎任务ID，前端可收回）。
        // 通知失败不回滚征询事务（尽力而为，与 WfProcessNoticeListener 同口径）。
        notifyConsultSent(inst, host, assigneeExtTaskIds, needFeedback);
        log.info("[blade-workflow] 意见征询发出. instId={}, hostTaskId={}, 人数={}, needFeedback={}",
            inst.getId(), host.getId(), assignees.size(), needFeedback);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean reply(Long taskId, ConsultReplyDTO dto) {
        WfTask host = requireHost(taskId, "征询回复");
        WfExtTask mine = myPendingConsult(host);
        if (mine == null) {
            throw new ServiceException("当前用户没有待回复的意见征询");
        }
        // 意见必填：复用节点配置（WfNodeSettingsUtil 默认含 consultReply）
        WfInstance inst = instanceMapper.selectById(host.getInstId());
        boolean mustInput = inst != null && WfNodeSettingsUtil.opinionRequiredByOp(
            nodeMapper.selectOne(Wrappers.<org.springblade.workflow.entity.WfProcessNode>lambdaQuery()
                .eq(org.springblade.workflow.entity.WfProcessNode::getDefId, inst.getDefId())
                .eq(org.springblade.workflow.entity.WfProcessNode::getNodeKey, host.getNodeKey())
                .last("LIMIT 1")), "consultReply");
        if (mustInput && StringUtil.isBlank(dto == null ? null : dto.getOpinion())) {
            throw new ServiceException("请填写征询回复意见");
        }
        mine.setStatus(WfExtTask.STATUS_DONE);
        mine.setOpinion(dto == null ? null : dto.getOpinion());
        mine.setOperateTime(new Date());
        extTaskMapper.updateById(mine);
        // E9 RequestLogType.REPLY('b')：征询回复写入流转意见，前端「流转意见」按节点/时间即可看到
        writeHelper.appendLog(host.getInstId(), host.getId(), host.getNodeKey(), AuthUtil.getUserId(),
            WfApprovalLog.LOG_CONSULT_REPLY, dto == null ? null : dto.getOpinion());
        clearGateIfAllReplied(host, inst);
        // 消息中心：该被征询人的回复通知回写为已处理；若全部回复，宿主汇总通知也回写
        markConsultNoticeHandled(mine, "WF_CONSULT");
        if (countPending(host) == 0) {
            markConsultNoticeHandled(host, "WF_CONSULT_OWNER");
        }
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean retract(Long taskId) {
        WfTask host = requireHost(taskId, "征询收回");
        // 权限：宿主任务办理人本人或流程管理员
        WfAuthUtil.requireOperateTask(host, "征询收回");
        List<WfExtTask> pending = pendingRows(host);
        for (WfExtTask row : pending) {
            row.setStatus(WfExtTask.STATUS_REJECT); // 2=已收回
            row.setOperateTime(new Date());
            extTaskMapper.updateById(row);
        }
        WfInstance inst = instanceMapper.selectById(host.getInstId());
        if (inst != null) {
            processService.removeVariables(inst.getEngineInstId(), List.of(IWfConsultService.gateVarName(host.getId())));
        }
        // 消息中心：被收回的征询通知 + 宿主汇总通知均回写为已处理
        for (WfExtTask row : pending) {
            markConsultNoticeHandled(row, "WF_CONSULT");
        }
        markConsultNoticeHandled(host, "WF_CONSULT_OWNER");
        log.info("[blade-workflow] 意见征询收回. instId={}, hostTaskId={}, 收回{}人",
            host.getInstId(), host.getId(), pending.size());
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean transfer(Long taskId, ConsultReplyDTO dto) {
        WfTask host = requireHost(taskId, "征询转办");
        // 征询转办的操作主体是「被征询人」本人（E9 forwardflag=5 要求 isremark=1 & takisremark=2），
        // 不是宿主任务办理人 —— 不能用 requireOperateTask(host) 校验（会把被征询人 403 拒绝）。
        // 权限由下方 myPendingConsult() 按当前登录人查自己的待回复征询行来保证。
        if (dto == null || dto.getAssignee() == null) {
            throw new ServiceException("征询转办目标人不能为空");
        }
        WfExtTask mine = myPendingConsult(host);
        if (mine == null) {
            throw new ServiceException("当前用户没有可转办的意见征询");
        }
        mine.setOriginalUser(mine.getAssignee());
        mine.setAssignee(dto.getAssignee());
        // 征询转办弹窗只选目标人，不提供说明输入；dto.opinion 是办理页「签字意见」的残留值（多为空），
        // 若直接覆盖会把被征询的问题正文（ext_task.opinion）抹掉，转办后的新被征询人看不到原问题。
        // 故转办保持原征询意见不变（仅当原值为空且本次显式带了说明时才补写）。
        if (StringUtil.isBlank(mine.getOpinion()) && StringUtil.isNotBlank(dto.getOpinion())) {
            mine.setOpinion(dto.getOpinion());
        }
        extTaskMapper.updateById(mine);
        return true;
    }

    @Override
    public ConsultStatusVO status(Long taskId) {
        WfTask host = requireHost(taskId, "查询征询状态");
        ConsultStatusVO vo = new ConsultStatusVO();
        // 下发流程定位信息：消息中心不能只给回复框，还要能打开流程表单（与 E9 流程提醒一致）
        vo.setTaskId(host.getId());
        vo.setInstanceId(host.getInstId());
        vo.setNodeKey(host.getNodeKey());
        WfInstance inst = host.getInstId() == null ? null : instanceMapper.selectById(host.getInstId());
        if (inst != null) {
            vo.setDefId(inst.getDefId());
            vo.setTitle(inst.getTitle());
        }
        List<WfExtTask> rows = extTaskMapper.selectList(Wrappers.<WfExtTask>lambdaQuery()
            .eq(WfExtTask::getBizTaskId, host.getId())
            .eq(WfExtTask::getType, WfExtTask.TYPE_CONSULT)
            .orderByAsc(WfExtTask::getReceiveTime));
        int pending = 0;
        List<ConsultStatusVO.ConsultantVO> consultants = new ArrayList<>();
        for (WfExtTask row : rows) {
            if (row.getStatus() != null && row.getStatus() == WfExtTask.STATUS_PENDING) {
                pending++;
            }
            ConsultStatusVO.ConsultantVO c = new ConsultStatusVO.ConsultantVO();
            c.setUserId(row.getAssignee());
            c.setStatus(row.getStatus());
            c.setOpinion(row.getOpinion());
            consultants.add(c);
        }
        vo.setConsulting(pending > 0);
        vo.setPendingCount(pending);
        vo.setConsultants(consultants);
        // extJson 形如 {"needFeedback":1}，用 contains 而非 equals（equals 永远 false 的老 bug）
        vo.setNeedFeedback(!rows.isEmpty() && rows.get(0).getExtJson() != null
            && rows.get(0).getExtJson().contains("\"needFeedback\":1"));
        return vo;
    }

    // ---- 内部辅助 ----

    /**
     * 征询发出后的消息中心通知（尽力而为，失败不回滚征询事务）。
     *
     * <p>被征询人通知用 {@code WF_CONSULT} + 扩展行ID：前端拿到后可直接调
     * {@code POST /consult/{extTaskId}/reply} 回复（后端 requireHost 兼容扩展行ID反查宿主）。
     * 宿主通知用 {@code WF_CONSULT_OWNER} + 引擎任务ID：前端可跳办理页或调收回接口。</p>
     */
    private void notifyConsultSent(WfInstance inst, WfTask host,
                                   java.util.Map<Long, Long> assigneeExtTaskIds, String needFeedback) {
        try {
            String title = StringUtil.isBlank(inst.getTitle()) ? "流程征询" : inst.getTitle();
            String feedback = "1".equals(needFeedback) ? "需反馈" : "不需反馈";
            for (java.util.Map.Entry<Long, Long> e : assigneeExtTaskIds.entrySet()) {
                if (e.getValue() == null) {
                    continue;
                }
                NoticeSendDTO dto = new NoticeSendDTO();
                dto.setTenantId(inst.getTenantId());
                dto.setUserIds(List.of(e.getKey()));
                dto.setContentType(4);
                dto.setContent("请您对「" + title + "」发表意见（" + feedback + "）");
                dto.setBizRefType("WF_CONSULT");
                dto.setBizRefId(String.valueOf(e.getValue()));
                noticeClient.sendToUsers(dto);
            }
            // 宿主汇总通知：一条即可，不按被征询人数刷屏
            if (host.getEngineTaskId() != null) {
                NoticeSendDTO owner = new NoticeSendDTO();
                owner.setTenantId(inst.getTenantId());
                owner.setUserIds(List.of(WfAuthUtil.userId()));
                owner.setContentType(4);
                owner.setContent("您发出的征询等待 " + assigneeExtTaskIds.size() + " 人回复：「" + title + "」");
                owner.setBizRefType("WF_CONSULT_OWNER");
                owner.setBizRefId(host.getEngineTaskId());
                noticeClient.sendToUsers(owner);
            }
        } catch (Exception ex) {
            log.warn("[blade-workflow] 征询通知投递失败（不影响征询事务）. instId={}, err={}",
                inst.getId(), ex.getMessage());
        }
    }

    /** 把征询相关通知回写为已处理（bizState=1），失败仅记日志。 */
    private void markConsultNoticeHandled(Object ref, String bizRefType) {
        try {
            String bizRefId = null;
            String tenantId = null;
            if (ref instanceof WfExtTask ext) {
                bizRefId = ext.getId() == null ? null : String.valueOf(ext.getId());
            } else if (ref instanceof WfTask task) {
                // 宿主通知的 bizRefId 用的是引擎任务ID（发通知时写入的），回写必须同口径
                bizRefId = task.getEngineTaskId();
            }
            if (bizRefId == null) {
                return;
            }
            WfInstance inst = instanceMapper.selectById(ref instanceof WfExtTask ext ? ext.getInstId()
                : ((WfTask) ref).getInstId());
            if (inst != null && inst.getTenantId() != null) {
                tenantId = String.valueOf(inst.getTenantId());
            }
            NoticeBizStateDTO biz = new NoticeBizStateDTO();
            biz.setTenantId(tenantId);
            biz.setBizRefType(bizRefType);
            biz.setBizRefId(bizRefId);
            biz.setBizState(MessageConstant.BIZ_STATE_HANDLED);
            noticeClient.markBizState(biz);
        } catch (Exception ex) {
            log.warn("[blade-workflow] 征询通知状态回写失败（忽略）. type={}, err={}", bizRefType, ex.getMessage());
        }
    }

    private WfTask requireHost(Long taskId, String action) {
        WfTask task = bizResolver.resolve(taskId);
        if (task == null) {
            // 兼容：待办列表里征询回复行的 id 是 wf_ext_task.id（而非宿主 bizTaskId），
            // 按它反查到宿主任务，前端两种 id 都能用。
            WfExtTask ext = extTaskMapper.selectById(taskId);
            if (ext != null && ext.getBizTaskId() != null) {
                task = bizResolver.resolve(ext.getBizTaskId());
            }
        }
        if (task == null) {
            throw new ServiceException("任务不存在（可能已办结），无法" + action);
        }
        return task;
    }

    private List<WfExtTask> pendingRows(WfTask host) {
        return extTaskMapper.selectList(Wrappers.<WfExtTask>lambdaQuery()
            .eq(WfExtTask::getBizTaskId, host.getId())
            .eq(WfExtTask::getType, WfExtTask.TYPE_CONSULT)
            .eq(WfExtTask::getStatus, WfExtTask.STATUS_PENDING));
    }

    /**
     * 待回复人姓名：一次 Feign 批量查询，失败降级为用户ID，保证提醒始终能列人。
     */
    private String pendingConsultNames(List<WfExtTask> pending) {
        List<Long> ids = pending.stream()
            .map(WfExtTask::getAssignee)
            .filter(Objects::nonNull)
            .distinct()
            .sorted()
            .toList();
        if (ids.isEmpty()) {
            return "未知人员";
        }
        Map<Long, String> names = new LinkedHashMap<>();
        ids.forEach(id -> names.put(id, String.valueOf(id)));
        try {
            String csv = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
            R<List<UserVO>> r = userClient.names(csv);
            if (r != null && r.isSuccess() && r.getData() != null) {
                for (UserVO u : r.getData()) {
                    if (u == null || u.getId() == null) {
                        continue;
                    }
                    String name = u.getName() != null && !u.getName().isBlank() ? u.getName() : u.getAccount();
                    if (name != null && !name.isBlank()) {
                        names.put(u.getId(), name);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 查询征询待回复人姓名失败（降级为ID）. {}", e.getMessage());
        }
        return ids.stream().map(names::get).collect(Collectors.joining("、"));
    }

    private long countPending(WfTask host) {
        return extTaskMapper.selectCount(Wrappers.<WfExtTask>lambdaQuery()
            .eq(WfExtTask::getBizTaskId, host.getId())
            .eq(WfExtTask::getType, WfExtTask.TYPE_CONSULT)
            .eq(WfExtTask::getStatus, WfExtTask.STATUS_PENDING));
    }

    private WfExtTask myPendingConsult(WfTask host) {
        Long me = AuthUtil.getUserId();
        if (me == null) {
            throw new ServiceException("未获取到当前登录用户");
        }
        List<WfExtTask> rows = extTaskMapper.selectList(Wrappers.<WfExtTask>lambdaQuery()
            .eq(WfExtTask::getBizTaskId, host.getId())
            .eq(WfExtTask::getType, WfExtTask.TYPE_CONSULT)
            .eq(WfExtTask::getAssignee, me)
            .eq(WfExtTask::getStatus, WfExtTask.STATUS_PENDING)
            .last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void clearGateIfAllReplied(WfTask host, WfInstance inst) {
        long pending = countPending(host);
        if (pending == 0 && inst != null) {
            // 全部回复 → 清门禁变量，宿主任务恢复可提交
            processService.removeVariables(inst.getEngineInstId(), List.of(IWfConsultService.gateVarName(host.getId())));
            log.info("[blade-workflow] 意见征询全部回复，放行宿主任务. instId={}, hostTaskId={}",
                inst.getId(), host.getId());
        } else if (inst != null) {
            // 更新剩余人数（便于监控/排查）
            processService.setProcessVariable(inst.getEngineInstId(), IWfConsultService.gateVarName(host.getId()), (int) pending);
        }
    }

}

package org.springblade.workflow.freeflow;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.workflow.dto.ApproveDTO;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.entity.WfExtTask;
import org.springblade.workflow.entity.WfFreeNode;
import org.springblade.workflow.mapper.WfFreeNodeMapper;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.mapper.WfTaskMapper;
import org.springblade.workflow.mapper.WfExtTaskMapper;
import org.springblade.workflow.service.IProcessService;
import org.springblade.workflow.service.IWfInstanceService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自由流程推进器。
 *
 * <p>采用「静态节点池绑定 + 实例级步骤编排 + 影子节点装饰」方案：不启用真免模型引擎，
 * 仍由 Flowable 持有运行态（避免 {@code instance-read-source=act} 下实例隐形），
 * 但每一步的显示名 / 办理人 / 会签方式 / 角色标记来自 {@code wf_free_node}。</p>
 *
 * <p>推进复用既有能力：中间步 {@code moveActivity} 池内迁移 + {@code advance} 生成待办；
 * 末步 {@code completeTask} 走 EndEvent，由既有 {@code advanceInternal} 的空任务分支归档，
 * 保证归档日志、终态双写、子流程回调等既有语义不丢失。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfFreeFlowDriver implements IWfFreeFlowDriver {

    private final WfFreeFlowManager manager;
    private final WfFreeNodeResolver resolver;
    private final WfFreeNodeMapper freeNodeMapper;
    private final WfProcessDefinitionMapper defMapper;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springblade.workflow.service.helper.WfSeqIdGenerator seqIdGenerator;

    private final IProcessService processService;
    private final IWfInstanceService instanceService;
    private final WfTaskMapper taskMapper;
    /** 自由流程步骤显示名的权威存储（type=7 装饰行，按 bizTaskId 关联宿主待办） */
    private final WfExtTaskMapper extTaskMapper;
    /** 批次 1：并列待办不再 insert wf_task，改为直写 ACT 业务列 */
    private final org.springblade.workflow.service.helper.WfTaskActWriter taskActWriter;
    /** 【去 wf_ 表 · 批次 2】direct 模式下 wf_task 为空，首人待办/判重/装饰行宿主须改读 ACT */
    private final org.springblade.workflow.service.helper.WfTaskActReader taskActReader;
    private final org.springblade.workflow.config.WfLedgerModeProperties ledgerMode;

    /** 特性开关：默认关闭，isFree=0 的流程零行为变化，可一键回退 */
    @Value("${blade.workflow.free-flow.enabled:false}")
    private boolean enabled;

    @Override
    public boolean isEnabled(WfInstance inst) {
        if (!enabled || inst == null || inst.getDefId() == null) {
            return false;
        }
        // 测试态（/formmode/test）走定义态自动推进链路，不进入自由流程分支，
        // 否则测试实例没有编排步骤会直接抛错，且静态节点覆盖率口径会失真。
        if (inst.getIsTest() != null && inst.getIsTest() == 1) {
            return false;
        }
        WfProcessDefinition def = defMapper.selectById(inst.getDefId());
        return def != null && def.getIsFree() != null && def.getIsFree() == 1;
    }

    @Override
    public WfFreeNodeContext context(WfInstance inst) {
        return isEnabled(inst)
            ? WfFreeNodeContext.load(freeNodeMapper, inst.getId())
            : WfFreeNodeContext.empty();
    }

    @Override
    public FreeAdvanceResult submit(WfInstance inst, WfTask task, ApproveDTO dto, Long operator,
                                    Map<String, Object> vars, WfFreeNodeContext context) {
        if (context == null || context.isEmpty()) {
            throw new ServiceException("当前流程未设置自由流程步骤，请先在「流转设定」中编排步骤");
        }
        WfFreeNode current = context.byNodeKey(task.getNodeKey());
        if (current == null) {
            throw new ServiceException("当前节点未关联自由流程步骤，请重新设置流转");
        }
        WfFreeNode next = context.nextOf(current);
        List<Long> assignees = next == null ? Collections.emptyList() : resolveAssignees(dto, next);
        if (next != null && assignees.isEmpty()) {
            throw new ServiceException("下一步「" + next.getNodeName() + "」未指定办理人");
        }

        current.setNodeStatus(1);
        freeNodeMapper.updateById(current);

        Map<String, Object> flowVars = vars == null ? new LinkedHashMap<>() : vars;
        if (next == null) {
            // 末步：completeTask 走 EndEvent → currentTasks 为空 → 既有 advanceInternal 归档
            processService.completeTask(task.getEngineTaskId(), flowVars);
            instanceService.advance(inst.getId(), operator);
            log.info("[free-flow] 末步提交，流程归档. instId={}, nodeKey={}", inst.getId(), task.getNodeKey());
            return FreeAdvanceResult.finished();
        }

        // 多人集合变量：MI 节点按集合展开；非 MI 节点由 appendExtraAssignees 生成并列待办
        flowVars.put("wfMiAssignees_" + next.getNodeKey(), new ArrayList<>(assignees));
        processService.moveActivity(inst.getEngineInstId(), task.getNodeKey(), next.getNodeKey(), flowVars);
        instanceService.advance(inst.getId(), operator, next.getNodeKey(), assignees.get(0));
        appendExtraAssignees(inst, next, assignees);
        // 首人待办由 advance 生成、ext_json 为空；统一补写，避免「首人静态名、他人自定义名」
        stampTaskExtJson(inst, next);
        log.info("[free-flow] 步骤推进. instId={}, from={}, to={}, assignees={}",
            inst.getId(), task.getNodeKey(), next.getNodeKey(), assignees.size());
        return FreeAdvanceResult.advanced(next.getNodeKey(), assignees.size());
    }

    @Override
    public void onReject(Long instId, String targetNodeKey) {
        // 退回后把目标步骤及之后的步骤重新置为「未流转」，
        // 否则重新提交仍按 flowOrder 一路前进，退回语义静默失效。
        manager.resetFrom(instId, targetNodeKey);
    }

    /** 办理人优先级：本次提交自选 > 步骤编排预设 */
    private List<Long> resolveAssignees(ApproveDTO dto, WfFreeNode next) {
        if (dto != null && dto.getNextAssigneeIds() != null && !dto.getNextAssigneeIds().isEmpty()) {
            return new ArrayList<>(dto.getNextAssigneeIds());
        }
        if (dto != null && dto.getNextAssignee() != null) {
            List<Long> one = new ArrayList<>(1);
            one.add(dto.getNextAssignee());
            return one;
        }
        return new ArrayList<>(WfFreeFlowManager.parseIds(next.getOperatorIds()));
    }

    /**
     * 非引擎多实例模式下，为首人以外的办理人补并列待办。
     *
     * <p><b>【去 wf_ 表 · 边界说明】</b>并列待办是 {@code status=0} 且 {@code engine_task_id}
     * 非空的<b>可办理引擎任务本体</b>（A 类）：{@code approve}/{@code requireTodoTask} 依赖
     * {@code wf_task.id} 定位，且 {@code WfTaskActWriter} 需把业务列投影到 {@code ACT_*}。
     * 故本方法<b>继续写 wf_task</b>，不迁 wf_ext_task；迁移的只是「步骤显示名」这一
     * blade 扩展显示列（见 {@link #stampTaskExtJson}）。</p>
     */
    private void appendExtraAssignees(WfInstance inst, WfFreeNode next, List<Long> assignees) {
        if (assignees.size() <= 1) {
            return;
        }
        // direct 模式：wf_task 为空 → sample 恒 null → 并列待办补齐整体跳过（只有首人收得到待办）。
        // 改按 ACT_RU_TASK 取该节点首人活跃待办，复用其 engineTaskId。
        WfTask sample;
        if (ledgerMode.isDirect()) {
            List<WfTask> act = taskActReader.activeTasksFromAct(inst.getId(), next.getNodeKey(), null, false);
            sample = act.isEmpty() ? null : act.get(0);
        } else {
            sample = taskMapper.selectOne(Wrappers.<WfTask>lambdaQuery()
                .eq(WfTask::getInstId, inst.getId())
                .eq(WfTask::getNodeKey, next.getNodeKey())
                .eq(WfTask::getStatus, WfTask.STATUS_TODO)
                .last("LIMIT 1"));
        }
        if (sample == null) {
            log.warn("[free-flow] 未找到首人待办，跳过并列待办补齐. instId={}, nodeKey={}",
                inst.getId(), next.getNodeKey());
            return;
        }
        for (int i = 1; i < assignees.size(); i++) {
            Long uid = assignees.get(i);
            // direct 模式：判重也必须走 ACT，否则恒 0 → MI 已为 uid 建好独立待办时仍重复补写。
            boolean already;
            if (ledgerMode.isDirect()) {
                already = !taskActReader.activeTasksFromAct(inst.getId(), next.getNodeKey(), uid, false).isEmpty();
            } else {
                Long exists = taskMapper.selectCount(Wrappers.<WfTask>lambdaQuery()
                    .eq(WfTask::getInstId, inst.getId())
                    .eq(WfTask::getNodeKey, next.getNodeKey())
                    .eq(WfTask::getAssignee, uid)
                    .eq(WfTask::getStatus, WfTask.STATUS_TODO));
                already = exists != null && exists > 0;
            }
            if (already) {
                continue;
            }
            WfTask t = new WfTask();
            t.setInstId(inst.getId());
            t.setEngineTaskId(sample.getEngineTaskId());
            t.setNodeKey(next.getNodeKey());
            t.setAssignee(uid);
            t.setSignOrder(next.getSignType());
            t.setStatus(WfTask.STATUS_TODO);
            t.setReceiveTime(new Date());
            t.setIsTest(inst.getIsTest());
            // 批次 1：不再 insert wf_task；预生成 id 并直写 ACT 业务列
            t.setId(seqIdGenerator.nextId());
            taskActWriter.sync(t);
        }
    }

    /**
     * 给该步骤下的所有待办统一写展示上下文（含首人，避免名单不一致）。
     *
     * <p><b>【去 wf_ 表 · 2026-11-09】</b>步骤显示名不再写 {@code wf_task.ext_json}，
     * 改以 {@code wf_ext_task} 的 {@code type=7} 装饰行承载：{@code biz_task_id} 关联宿主
     * {@code wf_task.id}（即列表 VO 的 id / {@code ACT_RU_TASK.BIZ_TASK_ID_}），
     * {@code decorateFreeFlowNames} 按这批 id 批量回读 {@code ext_json}。</p>
     *
     * <p>装饰行不是列表条目（{@code WfExtTask.isTodoType/isDoneType} 已排除 type=7），
     * 不参与角标/列表计数；宿主待办本身仍是 A 类 wf_task，办理链不变。</p>
     */
    private void stampTaskExtJson(WfInstance inst, WfFreeNode next) {
        Map<String, Object> ext = new LinkedHashMap<>(2);
        ext.put("nodeName", next.getNodeName());
        ext.put("flowOrder", next.getFlowOrder());
        String json = JsonUtil.toJson(ext);
        // direct 模式：wf_task 为空 → 不写装饰行 → 待办列表显示引擎默认节点名而非编排步骤名。
        List<WfTask> rows = ledgerMode.isDirect()
            ? taskActReader.activeTasksFromAct(inst.getId(), next.getNodeKey(), null, false)
            : taskMapper.selectList(Wrappers.<WfTask>lambdaQuery()
                .eq(WfTask::getInstId, inst.getId())
                .eq(WfTask::getNodeKey, next.getNodeKey())
                .eq(WfTask::getStatus, WfTask.STATUS_TODO));
        for (WfTask r : rows) {
            // 幂等：同一宿主待办只保留一条装饰行，重复推进时覆盖显示名
            WfExtTask row = extTaskMapper.selectOne(Wrappers.<WfExtTask>lambdaQuery()
                .eq(WfExtTask::getBizTaskId, r.getId())
                .eq(WfExtTask::getType, WfExtTask.TYPE_FREE_FLOW)
                .last("LIMIT 1"));
            if (row == null) {
                row = new WfExtTask();
                row.setBizTaskId(r.getId());
                row.setInstId(inst.getId());
                row.setEngineTaskId(r.getEngineTaskId());
                row.setNodeKey(next.getNodeKey());
                row.setAssignee(r.getAssignee());
                row.setType(WfExtTask.TYPE_FREE_FLOW);
                row.setStatus(WfExtTask.STATUS_DONE);
                row.setIsTest(inst.getIsTest() == null ? 0 : inst.getIsTest());
                row.setExtJson(json);
                extTaskMapper.insert(row);
            } else if (!json.equals(row.getExtJson())) {
                row.setExtJson(json);
                extTaskMapper.updateById(row);
            }
        }
    }
}

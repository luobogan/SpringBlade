package org.springblade.workflow.engine.behavior;

import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.ParallelGateway;
import org.flowable.common.engine.api.FlowableException;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.impl.bpmn.behavior.ParallelGatewayActivityBehavior;
import org.flowable.engine.impl.persistence.entity.ExecutionEntity;
import org.flowable.engine.impl.persistence.entity.ExecutionEntityManager;
import org.flowable.engine.impl.util.CommandContextUtil;
import org.springblade.workflow.entity.WfApprovalLog;
import org.springblade.workflow.util.BpmnExtensionUtil;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * E9 风格并行汇聚 behavior（通过分支数 / 比例）。
 *
 * <p>只在 {@code wf:node@mergeType=3/5} 的 parallelGateway join 上启用；其它网关委托原生行为。
 * 分支身份取入向 sequenceFlow id（由 {@link WfMergeFlowTakeListener} 写入局部变量，按 generation 命名空间）；
 * 缺失时退化为 executionId，避免未注入监听器时统计丢失。</p>
 */
public class WfMergeParallelGatewayActivityBehavior extends ParallelGatewayActivityBehavior {

    private static final long serialVersionUID = 1L;
    private static final String MERGE_TYPE_BY_COUNT = "3";
    private static final String MERGE_TYPE_BY_RATIO = "5";

    @Override
    public void execute(DelegateExecution execution) {
        FlowElement current = execution.getCurrentFlowElement();
        if (!(current instanceof ParallelGateway gateway)) {
            super.execute(execution);
            return;
        }
        BpmnExtensionUtil.WfNodeExt ext = BpmnExtensionUtil.readNode((org.flowable.bpmn.model.BaseElement) current);
        String mergeType = ext == null ? null : ext.mergeType;
        if (!MERGE_TYPE_BY_COUNT.equals(mergeType) && !MERGE_TYPE_BY_RATIO.equals(mergeType)) {
            super.execute(execution);
            return;
        }
        int passNum = parseInt(ext.passNum, 0);
        if (passNum < 1) {
            super.execute(execution);
            return;
        }

        execution.inactivate();
        lockFirstParentScope(execution);

        DelegateExecution multiInstanceExecution = null;
        if (hasMultiInstanceParent(gateway)) {
            multiInstanceExecution = findMultiInstanceParentExecution(execution);
        }
        ExecutionEntityManager executionEntityManager = CommandContextUtil.getExecutionEntityManager();
        Collection<ExecutionEntity> joinedExecutions =
            executionEntityManager.findInactiveExecutionsByActivityIdAndProcessInstanceId(
                execution.getCurrentActivityId(), execution.getProcessInstanceId());
        if (multiInstanceExecution != null) {
            joinedExecutions = cleanJoinedExecutions(joinedExecutions, multiInstanceExecution);
        }
        CommandContextUtil.getActivityInstanceEntityManager().recordActivityEnd((ExecutionEntity) execution, null);

        Object generation = execution.getVariable(WfMergeForkListener.GENERATION_VARIABLE);
        String variableName = WfMergeFlowTakeListener.variableName(execution.getCurrentActivityId(), generation);
        Set<String> arrivedBranches = new HashSet<>();
        for (ExecutionEntity joined : joinedExecutions) {
            Object flowId = joined.getVariableLocal(variableName);
            arrivedBranches.add(flowId == null ? joined.getId() : String.valueOf(flowId));
        }

        boolean reached = MERGE_TYPE_BY_COUNT.equals(mergeType)
            ? arrivedBranches.size() >= passNum
            : reachedByRatio(execution, generation, arrivedBranches.size(), passNum,
                gateway.getIncomingFlows().size());

        if (reached) {
            Set<String> joinedIds = new HashSet<>();
            for (ExecutionEntity joined : joinedExecutions) {
                joinedIds.add(joined.getId());
            }
            for (ExecutionEntity joined : joinedExecutions) {
                if (!joined.getId().equals(execution.getId())) {
                    executionEntityManager.deleteRelatedDataForExecution(joined, null, false);
                    executionEntityManager.delete(joined);
                }
            }
            List<ExecutionEntity> skippedBranches = new ArrayList<>(
                executionEntityManager.findChildExecutionsByProcessInstanceId(execution.getProcessInstanceId()));
            List<ExecutionEntity> skippedLeaves = new ArrayList<>();
            List<ExecutionEntity> skippedParents = new ArrayList<>();
            for (ExecutionEntity skipped : skippedBranches) {
                if (skipped.getId().equals(execution.getId())
                    || skipped.getId().equals(execution.getProcessInstanceId())
                    || joinedIds.contains(skipped.getId())) {
                    continue;
                }
                // 先删活跃叶子，再删 inactive MI 父执行。
                // 反序删除时，父执行清理变量会更新子执行 revision，后续再删子执行会触发
                // “updated by another transaction concurrently”；父执行不删则 PROCESS_COMPLETED 不触发。
                (skipped.isActive() ? skippedLeaves : skippedParents).add(skipped);
            }
            for (ExecutionEntity skipped : skippedLeaves) {
                executionEntityManager.deleteRelatedDataForExecution(skipped, "E9 merge skipped", false);
                executionEntityManager.delete(skipped);
            }
            for (ExecutionEntity skipped : skippedParents) {
                executionEntityManager.deleteRelatedDataForExecution(skipped, "E9 merge skipped", false);
                executionEntityManager.delete(skipped);
            }
            writeMergeComment(execution, mergeType, passNum, arrivedBranches.size());
            CommandContextUtil.getAgenda().planTakeOutgoingSequenceFlowsOperation((ExecutionEntity) execution, false);
        }
    }

    private boolean reachedByRatio(DelegateExecution execution, Object generation,
                                   int arrived, int passNum, int incomingCount) {
        Object raw = execution.getVariable(WfMergeForkBranchListener.variableName(generation));
        int denominator = incomingCount;
        if (raw instanceof Collection<?> branches && !branches.isEmpty()) {
            Set<String> distinct = new HashSet<>();
            for (Object branch : branches) {
                distinct.add(String.valueOf(branch));
            }
            denominator = Math.max(1, distinct.size());
        }
        return arrived * 100 >= passNum * denominator;
    }

    /** 通过 ACT_HI_COMMENT 留痕；不写 wf_approval_log，MESSAGE_ 沿用平台 JSON 契约。 */
    private void writeMergeComment(DelegateExecution execution, String mergeType, int passNum, int arrived) {
        try {
            var comment = CommandContextUtil.getCommentEntityManager().create();
            comment.setUserId("system");
            comment.setType(WfApprovalLog.LOG_SUPERVISE);
            comment.setTime(new Date());
            comment.setTaskId(null);
            comment.setProcessInstanceId(execution.getProcessInstanceId());
            comment.setAction("addComment");
            String message = "{\"nodeKey\":\"" + execution.getCurrentActivityId()
                + "\",\"operator\":0,\"wfTaskId\":0,\"opinion\":\"被汇聚跳过："
                + arrived + " 条到达，规则=" + mergeType + "/" + passNum
                + "\",\"ts\":" + System.currentTimeMillis() + "}";
            comment.setMessage(message.length() > 163 ? message.substring(0, 160) + "..." : message);
            comment.setFullMessage(message);
            CommandContextUtil.getCommentEntityManager().insert(comment);
        } catch (Exception e) {
            // 留痕失败不阻断流程主链路
        }
    }

    private int parseInt(String value, int defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}

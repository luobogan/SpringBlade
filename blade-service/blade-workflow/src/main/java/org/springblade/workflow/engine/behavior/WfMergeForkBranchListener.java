package org.springblade.workflow.engine.behavior;

import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.ExecutionListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 并行分叉出口监听器：记录本轮 generation 实际产生的分支 flowId。
 * 比例合并以该集合大小作为分母，避免条件跳过时静态 incoming 数永远不达标。
 */
@Component("wfMergeForkBranchListener")
public class WfMergeForkBranchListener implements ExecutionListener {

    public static String variableName(Object generation) {
        return "wfMergeForkBranches_" + generation;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void notify(DelegateExecution execution) {
        if (execution == null || !(execution.getCurrentFlowElement() instanceof SequenceFlow flow)) {
            return;
        }
        Object generation = execution.getVariable(WfMergeForkListener.GENERATION_VARIABLE);
        if (generation == null || flow.getId() == null) {
            return;
        }
        String name = variableName(generation);
        Object raw = execution.getVariable(name);
        List<String> branches = raw instanceof List<?> list
            ? new ArrayList<>((List<String>) list)
            : new ArrayList<>();
        if (!branches.contains(flow.getId())) {
            branches.add(flow.getId());
            execution.setVariable(name, branches);
        }
    }
}

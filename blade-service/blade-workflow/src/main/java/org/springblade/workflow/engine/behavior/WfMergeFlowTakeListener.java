package org.springblade.workflow.engine.behavior;

import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.ExecutionListener;
import org.springframework.stereotype.Component;

/**
 * 并行汇聚分支标记监听器。
 *
 * <p>网关 execute 时 DelegateExecution 已指向网关本身，拿不到“从哪条 incoming 进入”，
 * 因此部署期给汇聚网关的入向 sequenceFlow 注入本监听器，把 flowId 记为执行局部变量，
 * 供自定义 join behavior 按入口分支去重。变量按 generation 命名空间，回退重走不串值。</p>
 */
@Component("wfMergeFlowTakeListener")
public class WfMergeFlowTakeListener implements ExecutionListener {

    public static String variableName(String targetActivityId, Object generation) {
        return "wfMergeFlow_" + targetActivityId + "_" + generation;
    }

    @Override
    public void notify(DelegateExecution execution) {
        if (execution == null || !(execution.getCurrentFlowElement() instanceof SequenceFlow flow)) {
            return;
        }
        String target = flow.getTargetRef();
        if (target == null || target.isBlank() || flow.getId() == null) {
            return;
        }
        Object generation = execution.getVariable(WfMergeForkListener.GENERATION_VARIABLE);
        execution.setVariableLocal(variableName(target, generation), flow.getId());
    }
}

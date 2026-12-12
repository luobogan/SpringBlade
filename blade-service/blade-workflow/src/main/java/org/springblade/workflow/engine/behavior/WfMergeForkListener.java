package org.springblade.workflow.engine.behavior;

import org.flowable.bpmn.model.ParallelGateway;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.ExecutionListener;
import org.springframework.stereotype.Component;

/**
 * 并行分叉进入时递增汇聚代数（generation）。
 *
 * <p>回退重走视为新一轮：旧 generation 下写入的到达标记不参与新汇聚判定。</p>
 */
@Component("wfMergeForkListener")
public class WfMergeForkListener implements ExecutionListener {

    public static final String GENERATION_VARIABLE = "wfMergeGeneration";

    @Override
    public void notify(DelegateExecution execution) {
        if (execution == null || !(execution.getCurrentFlowElement() instanceof ParallelGateway gateway)) {
            return;
        }
        if (gateway.getOutgoingFlows().size() <= 1) {
            return;
        }
        Object current = execution.getVariable(GENERATION_VARIABLE);
        int generation = current instanceof Number number ? number.intValue() : 0;
        execution.setVariable(GENERATION_VARIABLE, generation + 1);
    }
}

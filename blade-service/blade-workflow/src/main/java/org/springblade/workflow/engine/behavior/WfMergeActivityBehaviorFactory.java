package org.springblade.workflow.engine.behavior;

import org.flowable.bpmn.model.ParallelGateway;
import org.flowable.engine.impl.bpmn.behavior.ParallelGatewayActivityBehavior;
import org.flowable.engine.impl.bpmn.parser.factory.DefaultActivityBehaviorFactory;

/**
 * 自定义 ActivityBehaviorFactory：只替换 parallelGateway 的 behavior，
 * 由 behavior 自己判断 wf:node@mergeType，未配置时委托原生逻辑。
 */
public class WfMergeActivityBehaviorFactory extends DefaultActivityBehaviorFactory {

    @Override
    public ParallelGatewayActivityBehavior createParallelGatewayActivityBehavior(ParallelGateway parallelGateway) {
        return new WfMergeParallelGatewayActivityBehavior();
    }
}

package org.springblade.workflow.odoc.number;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.ExecutionListener;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.odoc.entity.WfOdocProcessSet;
import org.springblade.workflow.odoc.mapper.WfOdocProcessSetMapper;
import org.springframework.stereotype.Component;

/**
 * 流程出口 take 监听器：流程真正走过勾选了「生成编号」的连线时取号并回写。
 *
 * <p>发布期只给带 {@code wf:link@numberRule} 的 sequenceFlow 注入本监听器；
 * 测试实例跳过，取号与幂等复用 {@link WfOdocNumberAssignListener#assignAndWrite}。</p>
 */
@Slf4j
@Component("wfNumberTakeListener")
@RequiredArgsConstructor
public class WfNumberLinkTakeListener implements ExecutionListener {

	private final WfInstanceMapper instanceMapper;
	private final WfOdocProcessSetMapper processSetMapper;
	private final WfOdocNumberAssignListener numberAssignListener;

	@Override
	public void notify(DelegateExecution execution) {
		try {
			WfInstance inst = instanceMapper.selectOne(Wrappers.<WfInstance>lambdaQuery()
				.eq(WfInstance::getEngineInstId, execution.getProcessInstanceId()));
			if (inst == null || (inst.getIsTest() != null && inst.getIsTest() == 1)) {
				return;
			}
			WfOdocProcessSet set = processSetMapper.selectOne(Wrappers.<WfOdocProcessSet>lambdaQuery()
				.eq(WfOdocProcessSet::getDefId, inst.getDefId()));
			if (set == null || set.getNumberFieldKey() == null || set.getNumberFieldKey().isBlank()) {
				return;
			}
			numberAssignListener.assignAndWrite(inst, set.getNumberFieldKey());
		} catch (Exception e) {
			log.warn("[wf-number] 出口取号失败 flow={} procDef={} err={}",
				execution.getCurrentFlowElement() == null ? null : execution.getCurrentFlowElement().getId(),
				execution.getProcessDefinitionId(), e.getMessage());
		}
	}
}

package org.springblade.workflow.odoc.number;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.tool.api.R;
import org.springblade.formmode.dto.FormDataSaveDTO;
import org.springblade.formmode.feign.IFormmodeClient;
import org.springblade.formmode.vo.FormDataVO;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.odoc.entity.WfOdocProcessSet;
import org.springblade.workflow.odoc.mapper.WfOdocProcessSetMapper;
import org.springblade.workflow.odoc.service.IWfOdocNumberService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 文号「出口监听器」：节点提交后（token 离开节点）在定稿节点取号并回写表单。
 *
 * <p>对应方案「文号并发取号 + Flowable 出口监听器」：本工作流的引擎推进由
 * {@code WfTaskServiceImpl#doApprove} 驱动（用户 BPMN 不挂自定义 listener 类），
 * 故在此提交后置点调用，与 {@code NodeActionExecutor(PHASE_POST)} 同范式。</p>
 *
 * <p>取号点 = 流程设置的「定稿节点」(finalizeNodeKey)；取到的文号回写到业务表
 * {@code numberFieldKey} 字段。幂等：目标字段已有值则跳过，避免重复提交重复取号。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WfOdocNumberAssignListener {

	private final IWfOdocNumberService numberService;
	private final WfOdocProcessSetMapper processSetMapper;
	private final IFormmodeClient formmodeClient;

	/**
	 * 节点提交后置处理：若为定稿节点则取号并回写。
	 */
	public void onNodeSubmit(WfInstance inst, WfProcessNode node) {
		onNodeSubmit(inst, node, org.springblade.workflow.freeflow.WfFreeNodeContext.empty());
	}

	/**
	 * 自由流程重载：定稿点改由实例级 {@code wf_free_node.is_finalize} 判定。
	 *
	 * <p>静态节点池方案下 nodeKey 恒为 {@code Free_k}，永不等于设计期
	 * {@code finalizeNodeKey}；若不做此适配会「不取号、不报错、无日志」静默失效。</p>
	 */
	public void onNodeSubmit(WfInstance inst, WfProcessNode node,
							 org.springblade.workflow.freeflow.WfFreeNodeContext freeCtx) {
		if (inst == null || node == null) {
			return;
		}
		WfOdocProcessSet set = processSetMapper.selectOne(
			Wrappers.<WfOdocProcessSet>lambdaQuery().eq(WfOdocProcessSet::getDefId, inst.getDefId()));
		if (set == null) {
			return;
		}
		String finalizeNodeKey = set.getFinalizeNodeKey();
		String numberFieldKey = set.getNumberFieldKey();
		if (numberFieldKey == null || numberFieldKey.isBlank()) {
			return;
		}
		boolean freeFinalize = false;
		if (freeCtx != null && !freeCtx.isEmpty()) {
			var step = freeCtx.byNodeKey(node.getNodeKey());
			freeFinalize = step != null && Integer.valueOf(1).equals(step.getIsFinalize());
		}
		// 节点级覆盖（E9 公文节点设置）：本节点显式配 isFinalize 即命中，否则回落流程级 finalizeNodeKey
		boolean nodeFinalize = org.springblade.workflow.utils.WfNodeSettingsUtil.odocFinalize(node);
		if (!freeFinalize && !nodeFinalize
			&& (finalizeNodeKey == null || !finalizeNodeKey.equals(node.getNodeKey()))) {
			return;
		}
		assignAndWrite(inst, numberFieldKey);
	}

	/**
	 * 取号并回写业务表。节点触发与出口 take 监听器共用，保持同一套幂等口径。
	 */
	public void assignAndWrite(WfInstance inst, String numberFieldKey) {
		if (inst == null || numberFieldKey == null || numberFieldKey.isBlank()) {
			return;
		}
		if (inst.getFormId() == null || inst.getDataId() == null) {
			log.warn("编号跳过：实例未关联表单/业务数据 instId={}", inst.getId());
			return;
		}

		// 幂等：业务表编号字段已有值则不再取号
		R<FormDataVO> cur = formmodeClient.getBusinessData(inst.getFormId(), inst.getDataId());
		Map<String, Object> currentValues = new HashMap<>();
		if (cur != null && cur.isSuccess() && cur.getData() != null && cur.getData().getFieldValues() != null) {
			currentValues = cur.getData().getFieldValues();
			Object exist = currentValues.get(numberFieldKey);
			if (exist != null && !String.valueOf(exist).isBlank()) {
				log.info("编号已存在，跳过取号 instId={} value={}", inst.getId(), exist);
				return;
			}
		}

		// 取号要用业务表单的运行值（选择框选项值 / 机构ID），否则编号里会出现字段名
		String number = numberService.assign(inst.getDefId(), currentValues);
		FormDataSaveDTO dto = new FormDataSaveDTO();
		dto.setFormId(inst.getFormId());
		dto.setDataId(inst.getDataId());
		// 编号回写沿用实例的表单结构版本，避免覆盖业务行原有 form_version
		dto.setFormVersion(inst.getFormVersion());
		Map<String, Object> fieldValues = new HashMap<>();
		fieldValues.put(numberFieldKey, number);
		dto.setFieldValues(fieldValues);
		R<Long> r = formmodeClient.saveBusinessData(dto);
		if (r == null || !r.isSuccess()) {
			throw new RuntimeException("编号回写表单失败: " + (r == null ? "null" : r.getMsg()));
		}
		log.info("取号并回写完成 instId={} numberFieldKey={} number={}", inst.getId(), numberFieldKey, number);
	}
}

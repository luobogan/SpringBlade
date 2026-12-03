package org.springblade.workflow.odoc.service;

import org.springblade.workflow.odoc.entity.WfOdocNumber;

import java.util.List;
import java.util.Map;

/**
 * 公文文号服务。
 *
 * <p>文号规则（{@link WfOdocNumber}）持有「当前流水号 serial」。取号用<b>行锁原子自增</b>
 * （UPDATE serial=serial+1 后同事务内读回），保证并发下不重号；不采用内存自增。</p>
 */
public interface IWfOdocNumberService {

	/**
	 * 取号（占用）：按流程定义解析文号规则，行锁自增 serial，返回格式化文号。
	 *
	 * @param defId 流程定义ID
	 */
	String assign(Long defId);

	/**
	 * 取号（占用）+ 运行期字段值。
	 *
	 * <p>「选择框字段」「部门/分部」这类组成项要按**业务表单的运行值**取数
	 * （如选择框当前选项值、机构ID），否则编号里会出现字段名而不是实际内容。</p>
	 *
	 * @param defId       流程定义ID
	 * @param fieldValues 业务表单当前字段值（key=字段名），可为 null
	 */
	String assign(Long defId, Map<String, Object> fieldValues);

	/** 预览下一号（不自增，用于展示「下一文号」） */
	String preview(Long defId);

	/** 预览预留流水对应的完整编号串（如 flowCodes=5,6-10,23） */
	List<String> previewReserved(Long numberId, String flowCodes);

	/** 规则列表（defId 命中或全局） */
	List<WfOdocNumber> listRules(Long defId);

	/** 按流程解析当前生效的规则ID（无规则返回 null） */
	Long resolveRuleId(Long defId);

	WfOdocNumber createRule(WfOdocNumber rule);

	WfOdocNumber updateRule(WfOdocNumber rule);

	void removeRule(Long id);
}

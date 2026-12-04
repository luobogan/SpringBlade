package org.springblade.workflow.supervise.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.springblade.workflow.supervise.entity.WfSuperviseConfig;
import org.springblade.workflow.supervise.vo.SuperviseConfigVO;
import org.springblade.workflow.supervise.vo.SuperviseVO;

import java.util.List;

/**
 * 流程督办服务（对应 E9 督办中心 {@code RequestSuperviseAction} + 路径设置 {@code SuperviseSettingAction}）。
 *
 * <p>与 E9 的对应关系：</p>
 * <ul>
 *   <li><b>配置态</b>：{@link #listConfig} / {@link #saveConfig} / {@link #deleteConfig}
 *       ↔ E9 {@code /workflow/superviseSet/getSuperviseList|doSaveSuperviseInfo}（表 workflow_urgerdetail）</li>
 *   <li><b>运行态</b>：{@link #refreshSupervisors} 在流程每次推进后重算督办人
 *       ↔ E9 {@code SuperviseManagerBiz#setSupervise}（表 WORKFLOW_SUPERVISEOPERATOR）</li>
 *   <li><b>督办动作</b>：{@link #doSupervise} 以督办人身份代替当前处理人推进流程
 *       ↔ E9 {@code DoSuperviseCmd}（走 flowNextNode）</li>
 * </ul>
 */
public interface IWfSuperviseService {

	/**
	 * 取某流程的督办者设置列表（按 sort_no 排序）。
	 */
	List<WfSuperviseConfig> listConfig(Long defId);

	/**
	 * 取某流程的督办者设置列表（含对象名称回显，供设计器展示）。
	 */
	List<SuperviseConfigVO> listConfigVO(Long defId);

	/**
	 * 保存督办者设置（整表覆盖：先删该 defId 的旧行，再写入新行）。
	 *
	 * @return 保存后的完整列表
	 */
	List<SuperviseConfigVO> saveConfig(Long defId, List<WfSuperviseConfig> configs);

	/**
	 * 删除单条督办者设置。
	 */
	boolean deleteConfig(Long defId, Long id);

	/**
	 * 流程推进后重算督办人：按流程级督办者设置算出督办人集合，
	 * 写入运行表（{@code wf_supervise_operator}），并清理已失效的旧督办记录。
	 *
	 * <p><b>降级策略</b>：解析或写库失败一律只告警，绝不抛异常阻塞流程流转主链路。</p>
	 *
	 * @param instId      流程实例ID
	 * @param currentNode 当前所在节点（可为 null，如发起瞬间）
	 */
	void refreshSupervisors(Long instId, String currentNode);

	/**
	 * 督办列表（对应 E9 督办中心列表）。
	 *
	 * @param superviseType 页签：0全部 1未督办 2已督办 3我的关注（E9 tabid=3，在「我作为督办人」内按关注表再筛）
	 * @param title         流程标题模糊过滤
	 */
	IPage<SuperviseVO> page(Integer superviseType, String title, int current, int size);

	/**
	 * 关注/取消关注某条督办实例（E9 workflow_attention 增删语义，切换式）。
	 *
	 * @param instId 流程实例ID
	 * @return true=已关注，false=已取消关注
	 */
	boolean toggleAttention(Long instId);

	/**
	 * 查询我关注了哪些实例（供列表批量打星标）。
	 */
	java.util.Set<Long> listMyAttentionIds();

	/**
	 * 我作为督办人的未办结数量（角标）。
	 */
	Long countMine();

	/**
	 * 督办动作：以督办人身份代替当前处理人推进流程（E9 DoSuperviseCmd 语义）。
	 *
	 * @param superviseId 督办记录ID
	 * @param opinion     督办意见
	 */
	boolean doSupervise(Long superviseId, String opinion);

	/**
	 * 催办提醒：推送消息中心给被督办人（流程发起人）。
	 */
	boolean remind(Long superviseId, String opinion);

}

package org.springblade.workflow.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import org.springblade.workflow.dto.AddSignDTO;
import org.springblade.workflow.dto.ApproveDTO;
import org.springblade.workflow.dto.CirculateDTO;
import org.springblade.workflow.dto.CirculateRetractDTO;
import org.springblade.workflow.dto.ForwardDTO;
import org.springblade.workflow.dto.RejectDTO;
import org.springblade.workflow.dto.TimeoutSetDTO;
import org.springblade.workflow.dto.UrgeDTO;
import org.springblade.workflow.dto.WfTaskListFilter;
import org.springblade.workflow.vo.CirculateRetractableVO;
import org.springblade.workflow.vo.RejectCandidatesVO;
import org.springblade.workflow.vo.WfTaskVO;

import java.util.List;
import java.util.Map;

/**
 * 流程任务语义服务
 *
 * <p>承载国产 OA 特有语义：会签 / 或签 / 依次（按sign_order）、
 * 退回、撤回、转发、加签、抄送、催办。这些语义在自建语义层实现，
 * BPMN 仅承载主干流转。</p>
 */
public interface IWfTaskService {

    /**
     * 我的待办
     *
     * @param assignee 办理人（非管理员一律收敛为当前登录人）
     * @param filter   列表筛选条件（标题 / 流程定义 / 表单 / 时间范围，可 null）
     */
    List<WfTaskVO> todo(Long assignee, WfTaskListFilter filter);

    /**
     * 我的已办
     *
     * @param assignee 办理人（非管理员一律收敛为当前登录人）
     * @param filter   列表筛选条件（标题 / 流程定义 / 表单 / 时间范围，可 null）
     */
    List<WfTaskVO> done(Long assignee, WfTaskListFilter filter);

    /**
     * 我的待办（服务端真分页）。
     *
     * @param assignee 办理人（非管理员一律收敛为当前登录人）
     * @param filter   列表筛选条件
     * @param current  页码，从 1 开始
     * @param size     每页条数（服务端收敛上限 200）
     */
    IPage<WfTaskVO> todoPage(Long assignee, WfTaskListFilter filter, long current, long size);

    /** 我的已办（服务端真分页），参数语义同 {@link #todoPage}。 */
    IPage<WfTaskVO> donePage(Long assignee, WfTaskListFilter filter, long current, long size);

    /**
     * 同意：按节点 sign_order 判定是否真正推进引擎
     * <p>会签(1)：需全部处理人办完才推进；或签(0)：任一人处理即推进，
     * 同节点其余待办置为办结；依次(2)：按批次逐个激活，最后一人处理完才推进。</p>
     */
    boolean approve(Long taskId, ApproveDTO dto);

    /** 批量同意：返回 total/succeeded/failed/failures，逐条复用 approve 语义。 */
    java.util.Map<String, Object> batchApprove(java.util.List<Long> taskIds, ApproveDTO dto);

    /**
     * 系统自动通过（无用户上下文，供「超时自动通过」定时任务调用）。
     * <p>跳过「操作菜单」校验（否则未开放 submit 的节点无法自动通过），其余逻辑与 {@link #approve} 一致。</p>
     *
     * @param taskId  待办任务ID
     * @param opinion 自动通过意见（为空时用默认「超时自动通过」）
     */
    boolean autoApprove(Long taskId, String opinion);

    /**
     * 系统自动通过（可携带流程变量）。
     *
     * <p>供「流程测试-手动/自动测试」调用：除传意见外，还把当前表单值作为<b>流程变量</b>下发引擎，
     * 使后续排他网关按用户填写的真实条件选分支。跳过「操作菜单」校验，其余与 {@link #approve} 一致。</p>
     *
     * @param taskId    待办任务ID
     * @param opinion   意见（为空时用默认「超时自动通过」）
     * @param variables 附加流程变量（可为 null）
     */
    boolean autoApprove(Long taskId, String opinion, java.util.Map<String, Object> variables);

    /**
     * 以指定办理人身份自动通过（用于流程测试：以节点「接收人」身份审批，而非系统）。
     *
     * <p>与 {@link #autoApprove(Long, String)} 的区别仅在于流转意见记录的办理人：
     * 传 {@code operator} 时记为该办理人（流程测试的接收人），否则记为系统（{@code 0}）。</p>
     *
     * @param taskId   待办任务ID
     * @param opinion  自动通过意见
     * @param operator 实际办理人（节点接收人）；为空时回退系统
     */
    boolean autoApprove(Long taskId, String opinion, Long operator);

    /**
     * 以指定办理人身份自动通过（可携带流程变量）。
     *
     * @param taskId    待办任务ID
     * @param opinion   自动通过意见
     * @param variables 附加流程变量（可为 null）
     * @param operator  实际办理人（节点接收人）；为空时回退系统
     */
    boolean autoApprove(Long taskId, String opinion, java.util.Map<String, Object> variables, Long operator);

    /**
     * 退回：将流程回退到目标节点（保持实例运行，不终止）。
     * <p>targetNodeKey 为空时按节点「退回设置」退回默认/上一节点；
     * 目标节点必须是 {@link #rejectNodes} 计算出的可退回集合之一，否则拒绝。</p>
     */
    boolean reject(Long taskId, RejectDTO dto);

    /**
     * 退回前查询：当前节点可退回的目标节点集合与退回方式。
     * <p>对应 既有规范 {@code 外部系统同类退回设置界面} 的数据来源；前端据此决定是直接退回还是弹窗选节点。</p>
     *
     * @param taskId 待办任务ID
     * @return 可退回节点集合（含退回方式 type、默认节点、候选列表）
     */
    RejectCandidatesVO rejectNodes(Long taskId);

    /**
     * 转发 / 转办
     */
    boolean forward(Long taskId, ForwardDTO dto);

    /**
     * 加签（前 / 后）
     */
    boolean addSign(Long taskId, AddSignDTO dto);

    /**
     * 抄送 / 传阅
     */
    boolean circulate(Long taskId, CirculateDTO dto);

    /**
     * 查询当前登录用户在该实例下可收回的抄送批次（对齐 E9 getForwardDatas）。
     *
     * <p>按 instanceId 查询，不要求当前有待办；仅返回本人在已开启「抄送收回」的节点
     * （{@code circulateRetract}/{@code forwardRetract}）发出且未被收回的批次。</p>
     */
    CirculateRetractableVO retractableCirculate(Long instanceId);

    /**
     * 收回选中的抄送批次（对齐 E9 doBack）：扩展任务置 {@code status=2}，追加「抄送收回」日志。
     */
    Map<String, Object> retractCirculate(CirculateRetractDTO dto);

    /**
     * 催办 / 督办
     */
    boolean urge(Long taskId, UrgeDTO dto);

    /**
     * 办理期超时设置（E9 timeoutSet）：对当前任务设/清到期时间。
     *
     * <p>实例级设置覆盖设计期 BPMN wf:timeout 规则，但不写回设计期配置。</p>
     */
    boolean setTaskTimeout(Long taskId, TimeoutSetDTO dto);

    /**
     * 待办 / 已办计数（供 /monitor/count 使用）
     */
    Map<String, Long> count(Long assignee);

    /**
     * 标记待办已查看（流程轨迹「已查看」判定）。
     *
     * <p>办理人打开待办/办理页时调用，只记<b>首次</b>查看时间（已存在则不覆盖）。
     * 配合流程图悬浮「操作者」面板：待办(0) + 已查看 = 「已查看」，待办(0) + 未查看 = 「未操作」。</p>
     *
     * @param taskId 待办任务ID
     * @return 是否处理成功（任务不存在返回 false）
     */
    boolean markViewed(Long taskId);

    /**
     * 任务详情（供消息中心 / 浮窗点击「待办任务」跳转办理页时，由 taskId 解析出 instanceId）。
     *
     * <p>流程消息只携带 taskId，而办理页（ApprovalPage）需要 instanceId 才能加载定义上下文；
     * 本方法按记录级鉴权（仅任务办理人本人或流程管理员可见）返回任务视图，其中包含
     * {@code instId}（实例ID）、{@code defId}、{@code nodeKey}，前端据此跳转。</p>
     *
     * @param taskId 待办任务ID
     * @return 任务视图（含所属实例ID）
     */
    WfTaskVO detail(Long taskId);

    /**
     * E9 第二套菜单：其他流程参与人（抄送/传阅/征询接收人）提交批注/回复/批示。
     * 服务端按节点第二套配置守门（allowParticipantOperate），意见写入流转意见（ACT_HI_COMMENT）。
     *
     * @return 是否写入成功
     */
    boolean recordParticipantOpinion(Long instId, String nodeKey, int operatorType,
                                     String menu, String opinion, Integer feedbackChoice);

}

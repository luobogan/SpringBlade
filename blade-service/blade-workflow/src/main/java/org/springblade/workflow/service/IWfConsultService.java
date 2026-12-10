package org.springblade.workflow.service;

import org.springblade.workflow.dto.ConsultDTO;
import org.springblade.workflow.dto.ConsultReplyDTO;
import org.springblade.workflow.vo.ConsultStatusVO;

/**
 * 意见征询服务（E9 consult* 六个码）。
 *
 * <p>设计要点（见 doc/md/E9工作流操作菜单对照分析 §8）：
 * 被征询人的回复待办存 {@code wf_ext_task.TYPE_CONSULT}，<b>不建引擎任务、宿主 token 不动</b>；
 * "征询中"用引擎变量 {@code wfConsulting_<bizTaskId>} 记录待回复人数作放行门禁，
 * 归零后清变量，宿主任务恢复可提交。</p>
 */
public interface IWfConsultService {

    /** 引擎变量前缀：{@code wfConsulting_<bizTaskId>} = 待回复人数（>0 表示征询中） */
    String CONSULT_GATE_VAR_PREFIX = "wfConsulting_";

    /** 生成某宿主任务对应的征询门禁变量名 */
    static String gateVarName(Long bizTaskId) {
        return CONSULT_GATE_VAR_PREFIX + bizTaskId;
    }

    /** 发出征询（consult / consultFb / consultNoFb） */
    boolean consult(Long taskId, ConsultDTO dto);

    /** 征询回复（consultReply），当前登录人回复自己那条 */
    boolean reply(Long taskId, ConsultReplyDTO dto);

    /** 征询收回（consultRetract），删除未回复的征询行并清门禁 */
    boolean retract(Long taskId);

    /** 征询转办（consultTransfer），把某条未回复征询行换人 */
    boolean transfer(Long taskId, ConsultReplyDTO dto);

    /** 查询征询状态 */
    ConsultStatusVO status(Long taskId);
}

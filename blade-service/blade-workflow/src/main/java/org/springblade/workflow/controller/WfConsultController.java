package org.springblade.workflow.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.workflow.dto.ConsultDTO;
import org.springblade.workflow.dto.ConsultReplyDTO;
import org.springblade.workflow.service.IWfConsultService;
import org.springblade.workflow.vo.ConsultStatusVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 意见征询（E9 consult* 六个码）。
 *
 * <p>与办理类端点同口径使用 HAS_AUTH（员工日常办理动作），不是管理面端点。</p>
 */
@Tag(name = "意见征询")
@RestController
@RequestMapping("/consult")
@RequiredArgsConstructor
@PreAuth(WorkflowConstant.HAS_AUTH)
public class WfConsultController {

    private final IWfConsultService consultService;

    @PostMapping("/{taskId}")
    @Operation(summary = "发出意见征询", description = "needFeedback=true 对应 consultFb，false 对应 consultNoFb")
    public R<Boolean> consult(@PathVariable("taskId") Long taskId, @RequestBody ConsultDTO dto) {
        return R.data(consultService.consult(taskId, dto), "已发出意见征询");
    }

    @PostMapping("/{taskId}/reply")
    @Operation(summary = "征询回复", description = "被征询人回复自己的征询待办")
    public R<Boolean> reply(@PathVariable("taskId") Long taskId, @RequestBody(required = false) ConsultReplyDTO dto) {
        return R.data(consultService.reply(taskId, dto), "已回复");
    }

    @PostMapping("/{taskId}/retract")
    @Operation(summary = "征询收回", description = "宿主任务办理人收回未回复的征询")
    public R<Boolean> retract(@PathVariable("taskId") Long taskId) {
        return R.data(consultService.retract(taskId), "已收回征询");
    }

    @PostMapping("/{taskId}/transfer")
    @Operation(summary = "征询转办", description = "把一条未回复的征询换给其他人")
    public R<Boolean> transfer(@PathVariable("taskId") Long taskId, @RequestBody ConsultReplyDTO dto) {
        return R.data(consultService.transfer(taskId, dto), "已转办征询");
    }

    @GetMapping("/{taskId}")
    @Operation(summary = "查询征询状态")
    public R<ConsultStatusVO> status(@PathVariable("taskId") Long taskId) {
        return R.data(consultService.status(taskId));
    }
}

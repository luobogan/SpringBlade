package org.springblade.workflow.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.workflow.dto.CirculateRetractDTO;
import org.springblade.workflow.service.IWfTaskService;
import org.springblade.workflow.vo.CirculateRetractableVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 抄送收回（对齐 E9「转发收回」：节点设置 forwardback=1 + 弹窗多选批次收回）。
 *
 * <p>与办理类端点同口径使用 HAS_AUTH（员工日常动作），记录级归属校验在服务层。</p>
 */
@Tag(name = "抄送收回")
@RestController
@RequestMapping("/circulate")
@RequiredArgsConstructor
@PreAuth(WorkflowConstant.HAS_AUTH)
public class WfCirculateController {

    private final IWfTaskService taskService;

    @GetMapping("/retractable")
    @Operation(summary = "可收回的抄送批次",
        description = "按实例查询当前登录用户可收回的抄送批次（不要求当前有待办）；无批次时 canRetract=false")
    public R<CirculateRetractableVO> retractable(
        @Parameter(description = "流程实例ID") @RequestParam("instanceId") Long instanceId) {
        return R.data(taskService.retractableCirculate(instanceId));
    }

    @PostMapping("/retract")
    @Operation(summary = "收回抄送", description = "批量收回选中的抄送批次（仅发起人本人；幂等：已收回/不存在报错）")
    public R<Map<String, Object>> retract(@RequestBody CirculateRetractDTO dto) {
        return R.data(taskService.retractCirculate(dto), "已收回抄送");
    }
}

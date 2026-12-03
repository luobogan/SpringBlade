package org.springblade.workflow.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.workflow.config.WfDynamicActionProperties;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.workflow.entity.WfCustomAction;
import org.springblade.workflow.entity.WfCustomActionAudit;
import org.springblade.workflow.service.IWfCustomActionService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自定义接口动作控制器（按「注册自定义接口」）。
 *
 * <p>节点前后附加操作的「外部接口 → 自定义接口动作」即选用这里注册的动作：
 * 接口动作名称 / 接口动作标识 / 接口动作类文件（类全名）+ 参数设置。</p>
 */
@RestController
@RequestMapping("/custom-action")
// 高危管理面：仅流程管理员角色，不放行 administrator 兜底（在线源码 = 服务端执行任意 Java）
@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW_ONLY)
@RequiredArgsConstructor
@Tag(name = "自定义接口动作", description = "注册供节点前后附加操作调用的 Java 动作类")
public class WfCustomActionController {

    private final IWfCustomActionService customActionService;
    private final WfDynamicActionProperties dynamicProperties;

    @GetMapping("/list")
    @Operation(summary = "已注册的自定义接口动作列表", description = "供节点附加操作的「自定义接口动作」下拉选择")
    public R<List<WfCustomAction>> list() {
        return R.data(customActionService.listAll());
    }

    @GetMapping("/{id}")
    @Operation(summary = "自定义接口动作详情")
    public R<WfCustomAction> detail(@PathVariable("id") Long id) {
        return R.data(customActionService.getDetail(id));
    }

    @GetMapping("/source")
    @Operation(summary = "读取工程内 Java 源码", description = "编辑自定义接口动作时，source_code 为空则按类全名回显工程源码")
    public R<String> source(@RequestParam("className") String className) {
        return R.data(customActionService.getSourceCode(className));
    }

    @GetMapping("/capabilities")
    @Operation(summary = "在线源码能力开关", description = "前端据此展示源码编辑/审核入口")
    public R<Map<String, Object>> capabilities() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dynamicSourceEnabled", dynamicProperties.isEnabled());
        result.put("approvalRequired", dynamicProperties.isApprovalRequired());
        return R.data(result);
    }

    @PostMapping("/save")
    @Operation(summary = "注册 / 更新自定义接口动作", description = "接口动作标识唯一；类文件须为类全名且实现 IWfCustomAction")
    public R<Boolean> save(@RequestBody WfCustomAction action) {
        return R.status(customActionService.saveAction(action));
    }

    @PostMapping("/audit/{id}")
    @Operation(summary = "审核待生效的在线源码", description = "approve=true 通过并热加载；false 驳回且保持原生效版本")
    public R<Boolean> audit(@PathVariable("id") Long id, @RequestBody Map<String, Object> payload) {
        boolean approve = Boolean.TRUE.equals(payload.get("approve"));
        String remark = payload.get("remark") == null ? null : String.valueOf(payload.get("remark"));
        return R.status(customActionService.approveAction(id, approve, remark));
    }

    @GetMapping("/audit/list/{id}")
    @Operation(summary = "动作审计日志", description = "源码提交、审核、驳回、清空、删除的操作留痕")
    public R<List<WfCustomActionAudit>> auditList(@PathVariable("id") Long id) {
        return R.data(customActionService.listAudit(id));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除自定义接口动作")
    public R<Boolean> remove(@PathVariable("id") Long id) {
        return R.status(customActionService.removeAction(id));
    }
}

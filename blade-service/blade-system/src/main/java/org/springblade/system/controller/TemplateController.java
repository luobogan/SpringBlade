package org.springblade.system.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.log.annotation.ApiLog;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.constant.RoleConstant;
import org.springblade.system.entity.TemplatePackage;
import org.springblade.system.entity.TemplateSubscription;
import org.springblade.system.service.ITemplateService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 模板包发布/订阅（T2-3）。
 */
@RestController
@RequestMapping("blade-template")
@AllArgsConstructor
@Tag(name = "模板包发布订阅", description = "主租户发布模板包，子租户订阅并在本租户内生成新ID")
public class TemplateController extends BladeController {

    private final ITemplateService templateService;

    @PostMapping("/publish")
    @Operation(summary = "发布模板包新版本")
    @ApiLog("发布模板包")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<TemplatePackage> publish(@RequestBody TemplatePackage pkg) {
        return R.data(templateService.publish(pkg));
    }

    @GetMapping("/available")
    @Operation(summary = "可订阅模板列表（其它租户已发布）")
    public R<List<TemplatePackage>> available(@RequestParam(required = false) String targetTenant) {
        return R.data(templateService.available(targetTenant));
    }

    @PostMapping("/subscribe")
    @Operation(summary = "订阅模板包")
    @ApiLog("订阅模板包")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<TemplateSubscription> subscribe(
        @Parameter(description = "模板包ID") @RequestParam Long templateId,
        @Parameter(description = "目标租户（不传则当前租户）") @RequestParam(required = false) String targetTenant,
        @RequestParam(required = false, defaultValue = "false") Boolean overrideFlag) {
        return R.data(templateService.subscribe(templateId, targetTenant,
            Boolean.TRUE.equals(overrideFlag)));
    }

    @GetMapping("/subscriptions")
    @Operation(summary = "订阅列表")
    public R<List<TemplateSubscription>> subscriptions(@RequestParam(required = false) String targetTenant) {
        return R.data(templateService.subscriptions(targetTenant));
    }

    @PostMapping("/deliver/{subscriptionId}")
    @Operation(summary = "执行下发（生成目标租户新ID映射）")
    @ApiLog("下发模板包")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<Boolean> deliver(@PathVariable Long subscriptionId) {
        return R.data(templateService.deliver(subscriptionId));
    }
}

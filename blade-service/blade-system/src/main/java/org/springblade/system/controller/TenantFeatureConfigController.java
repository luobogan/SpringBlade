package org.springblade.system.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.constant.RoleConstant;
import org.springblade.system.entity.TenantFeatureConfig;
import org.springblade.system.service.ITenantFeatureConfigService;
import org.springframework.web.bind.annotation.*;

/**
 * 租户级功能配置（T3-4）。
 */
@RestController
@RequestMapping("blade-tenant-feature")
@AllArgsConstructor
@Tag(name = "租户级功能配置", description = "版本化/灰度/回滚/审计的租户配置层")
public class TenantFeatureConfigController extends BladeController {

    private final ITenantFeatureConfigService featureService;

    @GetMapping("/value")
    @Operation(summary = "读取配置值（含灰度）")
    public R<String> getValue(
        @RequestParam String key,
        @RequestParam(required = false) String tenantId,
        @RequestParam(required = false) Long userId,
        @RequestParam(required = false) String defaultValue) {
        return R.data(featureService.getValue(key, tenantId, userId, defaultValue));
    }

    @PostMapping("/value")
    @Operation(summary = "设置配置（版本+1 + 审计）")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<TenantFeatureConfig> setValue(
        @RequestParam String key,
        @RequestParam(required = false) String tenantId,
        @RequestParam String value,
        @RequestParam(required = false) Integer grayRatio,
        @RequestParam(required = false) String remark) {
        return R.data(featureService.setValue(key, tenantId, value, grayRatio, remark));
    }

    @PostMapping("/rollback")
    @Operation(summary = "回滚到指定版本")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<Boolean> rollback(
        @RequestParam String key,
        @RequestParam(required = false) String tenantId,
        @RequestParam int version) {
        return R.data(featureService.rollback(key, tenantId, version));
    }
}

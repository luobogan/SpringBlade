package org.springblade.common.tenant;

import lombok.extern.slf4j.Slf4j;
import org.springblade.core.tool.utils.Func;

/**
 * 租户归属校验工具（P1-T1-3）。
 *
 * <p>用于「按 ID 查询/操作」场景：仅凭裸 id 定位资源会跨租户越权；
 * 必须用 tenantId + id 校验。平台管理员（{@link PlatformAdminUtil#isPlatformAdmin()}）可绕过。</p>
 */
@Slf4j
public final class TenantOwnershipUtil {

    private TenantOwnershipUtil() {
    }

    /**
     * 校验资源租户归属。
     *
     * @param resourceTenantId 资源所属租户（从 DB 实体读取）
     * @param action           操作描述（审计用）
     * @throws TenantAccessDeniedException 归属不匹配且非平台管理员
     */
    public static void verify(String resourceTenantId, String action) {
        if (Func.isBlank(resourceTenantId)) {
            // 资源无租户 = 全局资源，允许访问
            return;
        }
        if (PlatformAdminUtil.isPlatformAdmin()) {
            PlatformAdminUtil.auditBypass(action, "tenant=" + resourceTenantId);
            return;
        }
        String current = TenantContext.requireTenantId();
        if (!resourceTenantId.equals(current)) {
            log.warn("[TenantOwnership][DENY] userId={} tenant={} resourceTenant={} action={}",
                org.springblade.core.secure.utils.SecureUtil.getUserId(), current, resourceTenantId, action);
            throw new TenantAccessDeniedException("无权访问其它租户的资源");
        }
    }

    /** 租户越权异常（业务层可统一捕获返回 403）。 */
    public static class TenantAccessDeniedException extends RuntimeException {
        public TenantAccessDeniedException(String message) {
            super(message);
        }
    }
}

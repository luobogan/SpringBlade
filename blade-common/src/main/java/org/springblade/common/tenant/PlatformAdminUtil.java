package org.springblade.common.tenant;

import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.utils.StringUtil;

import java.util.Arrays;

/**
 * 平台管理员判定（P1-T1-3）。
 *
 * <p>替代「roleName.contains("admin")」字符串匹配：使用框架的 {@link SecureUtil#isAdministrator()}
 * （基于权限码/角色标识）+ 显式系统租户校验，所有绕过写审计。</p>
 *
 * <p>注意：starter 的 {@code AdminTenantUtil.isSuperAdmin()} 仍是旧语义（roleName 字符串包含），
 * 本类不修改上游框架源码，业务侧统一改用本工具；后续上游升级可再对齐。</p>
 */
@Slf4j
public final class PlatformAdminUtil {

    /** 平台超级管理员角色 ID（与 blade_role 中数据对齐；逗号分隔多值时精确匹配） */
    public static final String SUPER_ADMIN_ROLE_ID = "1";

    private PlatformAdminUtil() {
    }

    /**
     * 是否为平台超级管理员。
     * 条件：系统租户 + 框架 isAdministrator() 权限判定。
     */
    public static boolean isPlatformAdmin() {
        String tenantId = SecureUtil.getTenantId();
        if (!TenantContext.SYSTEM_TENANT_ID.equals(tenantId)) {
            return false;
        }
        boolean admin = SecureUtil.isAdministrator();
        if (admin) {
            log.debug("[PlatformAdmin] platform admin access: tenant={}, userId={}",
                tenantId, SecureUtil.getUserId());
        }
        return admin;
    }

    /**
     * 是否为平台管理员角色（按 roleId 精确匹配，非 roleName 字符串包含）。
     */
    public static boolean hasPlatformRole(String roleId) {
        if (StringUtil.isBlank(roleId)) {
            return false;
        }
        String userRole = SecureUtil.getUserRole();
        if (StringUtil.isBlank(userRole)) {
            return false;
        }
        boolean matched = Arrays.stream(userRole.split(","))
            .map(String::trim)
            .anyMatch(roleId::equals);
        return matched;
    }

    /**
     * 审计：记录一次管理员绕过（供业务侧在 ignore() 前调用）。
     */
    public static void auditBypass(String reason, String resource) {
        log.info("[PlatformAdmin][BYPASS] userId={} tenant={} reason={} resource={}",
            SecureUtil.getUserId(), SecureUtil.getTenantId(), reason, resource);
    }
}

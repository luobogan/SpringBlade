package org.springblade.common.tenant;

import lombok.extern.slf4j.Slf4j;
import org.springblade.core.tenant.TenantUtil;

import java.util.function.Supplier;

/**
 * 统一租户上下文入口（P1-T1-1）。
 *
 * <p>问题背景：{@code BladeTenantHandler.ignoreTable()} 在租户上下文空白时跳过全部过滤，
 * 等同于越过隔离；各业务又散落着 {@code Func.toStr(SecureUtil.getTenantId(),"000000")} 的隐式默认租户。
 * 本类提供统一入口：显式 SYSTEM、fail-closed 的 requireTenantId、带审计的 runAs。</p>
 *
 * <p>底层复用 {@link TenantUtil} 的 ThreadLocal（{@code use()} 已 try/finally remove），
 * 不重复实现上下文存储。异步/跨服务透传由 T1-2 负责。</p>
 */
@Slf4j
public final class TenantContext {

    /** 平台/系统租户。仅用于系统任务、启动、health、平台级配置等明确场景。 */
    public static final String SYSTEM_TENANT_ID = "000000";

    private TenantContext() {
    }

    /** 当前租户 ID；可能为空（调用方需判断，或用 requireTenantId）。 */
    public static String getTenantId() {
        return TenantUtil.getTenantId();
    }

    /**
     * 要求必须有明确租户上下文，空白直接抛异常（fail-closed）。
     * 用于所有「不应在 SYSTEM/无上下文下执行」的业务查询。
     */
    public static String requireTenantId() {
        String tenantId = getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalStateException(
                "租户上下文缺失：调用方必须显式指定租户（TenantContext.runAs）或由请求头注入");
        }
        return tenantId;
    }

    /** 是否平台租户（SYSTEM）。 */
    public static boolean isSystem() {
        String tenantId = getTenantId();
        return SYSTEM_TENANT_ID.equals(tenantId);
    }

    /**
     * 以指定租户执行，并记录审计日志。
     *
     * @param tenantId 目标租户（不允许空白）
     * @param reason   切换原因（审计用，如 "scheduled:wfTimeoutJob"）
     * @param supplier 业务逻辑
     */
    public static <R> R runAs(String tenantId, String reason, Supplier<R> supplier) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("runAs 租户ID不能为空，reason=" + reason);
        }
        String previous = getTenantId();
        log.info("[TenantContext][runAs] from={} to={} reason={}", previous, tenantId, reason);
        try {
            return TenantUtil.use(tenantId, supplier);
        } finally {
            log.info("[TenantContext][runAs-end] tenant={} reason={}", tenantId, reason);
        }
    }

    /** runAs 的 Runnable 版本。 */
    public static void runAs(String tenantId, String reason, Runnable action) {
        runAs(tenantId, reason, () -> {
            action.run();
            return null;
        });
    }

    /** 以 SYSTEM 租户执行（仅用于明确的系统级任务）。 */
    public static <R> R runAsSystem(String reason, Supplier<R> supplier) {
        return runAs(SYSTEM_TENANT_ID, reason, supplier);
    }
}

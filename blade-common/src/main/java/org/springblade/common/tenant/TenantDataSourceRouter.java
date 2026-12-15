package org.springblade.common.tenant;

import lombok.extern.slf4j.Slf4j;
import org.springblade.core.tenant.TenantUtil;

/**
 * 租户数据源路由（T4-1）。
 *
 * <p>按 {@code blade_tenant_datasource} 注册表的口径解析 datasource_key：
 * <ul>
 *   <li>PLATFORM（如 000000）→ platform_ds（规划独立实例，本次不实际切流，回退 default）</li>
 *   <li>DEDICATED → tenant_{tenantId}（独立实例，需注册表配置启用）</li>
 *   <li>SHARED / 未配置 → default</li>
 * </ul>
 * 无租户上下文时不猜库：返回 default 并告警（与 fail-closed 的 TenantContext 配合，业务侧应显式声明）。</p>
 *
 * <p>本类只做「键解析」，不直接切换 DataSource；调用方用 dynamic-datasource 的
 * {@code DynamicDataSourceContextHolder.push(key)} 或 MyBatis {@code @DS} 按此键路由。</p>
 */
@Slf4j
public final class TenantDataSourceRouter {

    public static final String DEFAULT_DATASOURCE = "default";
    public static final String PLATFORM_DATASOURCE = "platform_ds";

    /** 平台租户 ID（与 TenantContext.SYSTEM_TENANT_ID 一致） */
    public static final String PLATFORM_TENANT_ID = "000000";

    /**
     * 强制走 default（shared）库的显式声明（如租户注册表 blade_tenant 这类全局数据的查询）。
     * 只在明确声明的作用域内生效，避免"查全部租户"被当前租户上下文误路由到 platform_ds。
     */
    private static final ThreadLocal<Boolean> FORCE_DEFAULT = new ThreadLocal<>();

    private TenantDataSourceRouter() {
    }

    /** 按当前上下文租户解析数据源键（显式强制 default 优先） */
    public static String currentDataSourceKey() {
        if (Boolean.TRUE.equals(FORCE_DEFAULT.get())) {
            return DEFAULT_DATASOURCE;
        }
        return resolve(TenantUtil.getTenantId());
    }

    /** 是否处于强制 default 作用域 */
    public static boolean isForceDefault() {
        return Boolean.TRUE.equals(FORCE_DEFAULT.get());
    }

    /**
     * 在强制 default（shared）数据源作用域内执行。
     * 用于全局数据的查询（租户注册表等）：这类数据存于 shared 库，不能跟随当前租户路由到 platform_ds。
     * 嵌套安全：进入时保存旧值，退出后恢复，异常也不泄漏。
     */
    public static <R> R useDefault(String reason, java.util.function.Supplier<R> supplier) {
        Boolean previous = FORCE_DEFAULT.get();
        FORCE_DEFAULT.set(Boolean.TRUE);
        log.info("[TenantDataSourceRouter][useDefault] reason={}", reason);
        try {
            return supplier.get();
        } finally {
            if (previous == null) {
                FORCE_DEFAULT.remove();
            } else {
                FORCE_DEFAULT.set(previous);
            }
        }
    }

    /**
     * 解析租户对应的数据源键。
     *
     * @param tenantId 租户ID（可空）
     * @return datasource_key
     */
    public static String resolve(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            log.warn("[TenantDataSourceRouter] 无租户上下文，回退 default（请确认调用方已显式声明租户）");
            return DEFAULT_DATASOURCE;
        }
        // 平台租户：规划独立实例；本次未切流，注册表 status 决定，统一返回 key 由配置层兜底
        if (PLATFORM_TENANT_ID.equals(tenantId)) {
            return PLATFORM_DATASOURCE;
        }
        // DEDICATED 租户：键格式 tenant_{tenantId}，需注册表存在且启用才生效；
        // 未启用时回退 default（本次全部 SHARED，均走此分支）
        return DEFAULT_DATASOURCE;
    }

    /** 是否为独立实例数据源（用于日志/审计） */
    public static boolean isDedicated(String datasourceKey) {
        return datasourceKey != null && !DEFAULT_DATASOURCE.equals(datasourceKey);
    }
}

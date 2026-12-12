package org.springblade.common.tenant;

import lombok.extern.slf4j.Slf4j;

/**
 * 数据源路由决策上下文（T4-2 准备钩子）。
 *
 * <p>动态业务表（formtable_main_*）的原生 SQL 不走 MyBatis-Plus 表名替换插件，
 * 分库后必须显式按租户切换数据源。本类提供 ThreadLocal 决策记录：
 * <ul>
 *   <li>进入动态表操作时调用 {@code enter(tenantId)}，记录 TenantDataSourceRouter 解析出的 key；</li>
 *   <li>真正分库启用时，在执行原生 SQL 前用 DynamicDataSourceContextHolder.push(key)；</li>
 *   <li>{@code exit()} 清理并恢复。</li>
 * </ul>
 * 当前所有租户 SHARED，enter/exit 只记录日志（no-op），不改变现有行为。</p>
 */
@Slf4j
public final class TenantDataSourceDecision {

    private static final ThreadLocal<String> DECISION_HOLDER = new ThreadLocal<>();

    private TenantDataSourceDecision() {
    }

    /** 进入租户数据源作用域，返回解析出的 key（调用方保存，用于 exit 恢复） */
    public static String enter(String tenantId) {
        String key = TenantDataSourceRouter.resolve(tenantId);
        DECISION_HOLDER.set(key);
        if (TenantDataSourceRouter.isDedicated(key)) {
            log.info("[TenantDataSource] dedicated route: tenant={} ds={}", tenantId, key);
        }
        return key;
    }

    /** 当前决策的数据源键 */
    public static String current() {
        return DECISION_HOLDER.get();
    }

    /** 退出作用域并清理 */
    public static void exit() {
        DECISION_HOLDER.remove();
    }

    /** 嵌套场景：直接恢复已记录的数据源键（不走租户重新解析） */
    public static void restore(String datasourceKey) {
        DECISION_HOLDER.set(datasourceKey);
    }

    /** 在指定租户数据源作用域内执行（no-op 包装，分库启用时在此 push/poll） */
    public static <T> T execute(String tenantId, java.util.concurrent.Callable<T> callable) throws Exception {
        String previous = current();
        enter(tenantId);
        try {
            return callable.call();
        } finally {
            if (previous == null) {
                exit();
            } else {
                DECISION_HOLDER.set(previous);
            }
        }
    }
}

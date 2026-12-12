package org.springblade.formmode.utils;

/**
 * 动态表名上下文持有者（ThreadLocal）
 *
 * 用于在运行时动态替换 MyBatis Plus 的表名
 * 例如：表单数据操作时，根据 billid 将占位表名替换为 formtable_main_{billid}
 */
public class TableNameContextHolder {

    private static final ThreadLocal<String> TABLE_NAME_HOLDER = new ThreadLocal<>();

    /**
     * 设置当前线程的替换表名
     */
    public static void set(String tableName) {
        TABLE_NAME_HOLDER.set(tableName);
    }

    /**
     * 获取当前线程的替换表名
     */
    public static String get() {
        return TABLE_NAME_HOLDER.get();
    }

    /**
     * 清除当前线程的替换表名
     */
    public static void remove() {
        TABLE_NAME_HOLDER.remove();
    }

    /**
     * 在指定范围内执行动态表名操作
     *
     * <p><b>异常语义不可被吞掉</b>：原先统一包成 {@code RuntimeException("动态表名操作异常")}，
     * 导致块内抛出的业务异常（如 {@code ServiceException("字段不存在于主表: hrmid")}）
     * 在前端只剩一个 500 + 无意义文案，看不到真正原因。
     * 故这里对 {@link RuntimeException}（含业务异常）原样透传，
     * 只把受检异常包装为 RuntimeException，保证全局异常处理器能给出可读提示。</p>
     */
    public static <T> T executeWithTableName(String tableName, java.util.concurrent.Callable<T> callable) {
        // T4-2: 动态表原生 SQL 绕过 MyBatis 插件，记录按租户解析的数据源决策。
        // 当前全部 SHARED（enter/exit 为 no-op）；分库启用时在此 push/poll DynamicDataSourceContextHolder。
        String previousDs = org.springblade.common.tenant.TenantDataSourceDecision.current();
        org.springblade.common.tenant.TenantDataSourceDecision.enter(
            org.springblade.core.tenant.TenantUtil.getTenantId());
        try {
            set(tableName);
            return callable.call();
        } catch (RuntimeException e) {
            // 业务异常原样抛出，保留可读原因（ServiceException 等）
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("动态表名操作异常", e);
        } finally {
            remove();
            if (previousDs == null) {
                org.springblade.common.tenant.TenantDataSourceDecision.exit();
            } else {
                // 嵌套场景恢复外层决策
                org.springblade.common.tenant.TenantDataSourceDecision.restore(previousDs);
            }
        }
    }

}

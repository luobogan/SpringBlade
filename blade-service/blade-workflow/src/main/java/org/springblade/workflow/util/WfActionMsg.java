package org.springblade.workflow.util;

import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;

/**
 * 自定义接口动作的「业务校验失败」快捷方法。
 *
 * <p>动作类里一行即可返回错误到办理界面（错误代码只记日志，界面只显示字段名+错误信息）：</p>
 * <pre>{@code
 * WfActionMsg.check(amount != null, "AMOUNT_EMPTY", "预计费用", "金额不能为空，流程已阻断");
 * }</pre>
 *
 * <p>抛出的 {@link ServiceException} 会被执行器原样返回界面，不再包装「节点附加操作」等内部文案；
 * 要真正阻断流转，节点的「流程异常处理 → 附加操作失败时」必须设为「中断」。</p>
 */
@Slf4j
public final class WfActionMsg {

    private WfActionMsg() {
    }

    /**
     * 断言：条件不成立即抛 {@link ServiceException}。
     *
     * @param condition 断言条件
     * @param code      错误代码（仅记日志，可为空，为空时用 ACTION_ERROR）
     * @param message   错误信息
     */
    public static void check(boolean condition, String code, String message) {
        check(condition, code, null, message);
    }

    /**
     * 断言：条件不成立即抛 {@link ServiceException}，错误信息前带字段名。
     *
     * @param condition 断言条件
     * @param code      错误代码（仅记日志）
     * @param fieldName 字段名称（显示在错误信息开头）
     * @param message   错误信息
     */
    public static void check(boolean condition, String code, String fieldName, String message) {
        if (!condition) {
            throw fail(code, fieldName, message);
        }
    }

    /** 字符串非空断言（null / 空串 / 纯空白均视为空） */
    public static void notBlank(String value, String code, String message) {
        check(value != null && !value.isBlank(), code, message);
    }

    /** 字符串非空断言，错误信息前带字段名 */
    public static void notBlank(String value, String code, String fieldName, String message) {
        check(value != null && !value.isBlank(), code, fieldName, message);
    }

    /** 构造 {@link ServiceException}（需要自行 {@code throw}），并记 warn 日志。 */
    public static ServiceException fail(String code, String message) {
        return fail(code, null, message);
    }

    /**
     * 构造带字段名的 {@link ServiceException}（需要自行 {@code throw}），并记 warn 日志。
     * 界面消息为「{@code fieldName message}」，错误代码只写日志。
     */
    public static ServiceException fail(String code, String fieldName, String message) {
        String safeCode = code == null || code.isBlank() ? "ACTION_ERROR" : code;
        log.warn("[wf-action] 业务校验失败. code={}, field={}, message={}", safeCode, fieldName, message);
        String text = fieldName == null || fieldName.isBlank() ? message : fieldName + " " + message;
        return new ServiceException(text);
    }
}

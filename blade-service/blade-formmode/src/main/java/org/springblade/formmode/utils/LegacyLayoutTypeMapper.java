package org.springblade.formmode.utils;

/**
 * 布局类型：本项目自有 {@code form_layout.layout_type} ↔ 既有规范 {@code layouttype} 双向映射
 *
 * <p>两套编码不一致，**严禁按数字直接等同**：</p>
 * <pre>
 *   本项目（form_layout.layout_type）：0=编辑(默认) 1=显示 3=监控 4=打印
 *   既有规范   （modehtmllayout.type）    ：0=显示     1=新建 2=编辑 3=监控 4=打印
 * </pre>
 * <p>即：同一个数字 0，在本项目是「编辑」，在 既有规范 是「显示」，语义相反。</p>
 *
 * <p>处置原则（按 S0 字段类型映射的「映射而非改存量」范式）：
 * <b>不修改既有数据与列语义</b>，一切互转走本类；是否做存量迁移由独立迁移脚本决定。
 * 已知差异：本项目暂无独立的「新建(1)」布局，既有规范 的新建态复用编辑布局（映射时标注 lossy）。</p>
 */
public final class LegacyLayoutTypeMapper {

	private LegacyLayoutTypeMapper() {
	}

	// ==================== 本项目自有布局类型 ====================

	public static final int SELF_EDIT = 0;    // 编辑（默认，亦用于新建态）
	public static final int SELF_VIEW = 1;    // 显示
	public static final int SELF_MONITOR = 3; // 监控
	public static final int SELF_PRINT = 4;   // 打印

	// ==================== 既有规范 布局类型 ====================

	public static final int LEGACY_VIEW = 0;    // 显示
	public static final int LEGACY_CREATE = 1;  // 新建
	public static final int LEGACY_EDIT = 2;    // 编辑
	public static final int LEGACY_MONITOR = 3; // 监控
	public static final int LEGACY_PRINT = 4;   // 打印

	/**
	 * 自有布局类型 → 既有规范 layouttype。
	 *
	 * @param self 自有 layout_type；为 null 时按默认「编辑」处理
	 */
	public static int toLegacy(Integer self) {
		int v = self == null ? SELF_EDIT : self;
		switch (v) {
			case SELF_VIEW:
				return LEGACY_VIEW;
			case SELF_MONITOR:
				return LEGACY_MONITOR;
			case SELF_PRINT:
				return LEGACY_PRINT;
			case SELF_EDIT:
			default:
				return LEGACY_EDIT;
		}
	}

	/**
	 * 既有规范 layouttype → 自有布局类型。
	 *
	 * @param legacyNative 既有规范 layouttype；为 null 时按「显示」处理
	 * @return 自有 layout_type
	 */
	public static int fromLegacy(Integer legacyNative) {
		int v = legacyNative == null ? LEGACY_VIEW : legacyNative;
		switch (v) {
			case LEGACY_EDIT:
			case LEGACY_CREATE:
				// 本项目无独立「新建」布局，复用编辑布局
				return SELF_EDIT;
			case LEGACY_MONITOR:
				return SELF_MONITOR;
			case LEGACY_PRINT:
				return SELF_PRINT;
			case LEGACY_VIEW:
			default:
				return SELF_VIEW;
		}
	}

	/**
	 * 既有规范 layouttype → 自有布局类型时是否存在语义降级。
	 *
	 * <p>仅 既有规范「新建(1)」会降级：本项目复用编辑布局承载新建态。</p>
	 */
	public static boolean isLossyFromLegacy(Integer legacyNative) {
		return legacyNative != null && legacyNative == LEGACY_CREATE;
	}

	/** 自有布局类型中文名（用于日志与前端展示） */
	public static String selfName(Integer self) {
		int v = self == null ? SELF_EDIT : self;
		switch (v) {
			case SELF_VIEW:
				return "显示";
			case SELF_MONITOR:
				return "监控";
			case SELF_PRINT:
				return "打印";
			case SELF_EDIT:
			default:
				return "编辑";
		}
	}

	/** 既有规范 layouttype 中文名 */
	public static String legacyName(Integer legacyNative) {
		int v = legacyNative == null ? LEGACY_VIEW : legacyNative;
		switch (v) {
			case LEGACY_CREATE:
				return "新建";
			case LEGACY_EDIT:
				return "编辑";
			case LEGACY_MONITOR:
				return "监控";
			case LEGACY_PRINT:
				return "打印";
			case LEGACY_VIEW:
			default:
				return "显示";
		}
	}
}

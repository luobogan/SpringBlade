package org.springblade.formmode.utils;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 原生字段类型与自有字段类型的双向映射（单一来源）。
 *
 * <p>自有权威编码为 1文本 2多行 3浏览按钮 4选择框 5附件 6复选框 7特殊 8布局 9正文；
 * 原生侧编码与自有编码语义并不相同，禁止直接按数字等同，一切互转都走本类。</p>
 */
public final class LegacyFieldTypeMapper {

	private LegacyFieldTypeMapper() {
	}

	// ==================== 自有编码 ====================

	public static final int HTML_TEXT = 1;      // 文本字段
	public static final int HTML_MULTILINE = 2; // 多行文本
	public static final int HTML_BROWSER = 3;   // 浏览按钮
	public static final int HTML_SELECT = 4;    // 选择框（1下拉 2单选 3复选）
	public static final int HTML_AFFIX = 5;     // 附件上传
	public static final int HTML_CHECKBOX = 6;  // 复选框
	public static final int HTML_SPECIAL = 7;   // 特殊字段（1链接 2描述 3日期 4时间）
	public static final int HTML_LAYOUT = 8;    // 布局组件
	public static final int HTML_ODOC = 9;      // 正文

	// ==================== 原生字段类型编码 ====================

	public static final int LEGACY_TEXT = 1;           // 单行文本
	public static final int LEGACY_TEXTAREA = 2;       // 多行文本
	public static final int LEGACY_BROWSER = 3;        // 浏览框
	public static final int LEGACY_CHECKBOX = 4;       // 复选框
	public static final int LEGACY_SELECT = 5;         // 选择框
	public static final int LEGACY_AFFIX = 6;          // 附件
	public static final int LEGACY_ESPECIAL = 7;       // 特殊字段
	public static final int LEGACY_PUBLIC_SELECT = 8;  // 公共选择框
	public static final int LEGACY_POSITION = 9;       // 位置

	// ==================== 浏览按钮常用子类型 ====================

	public static final int BROWSER_HRM = 1;
	public static final int BROWSER_MULTI_HRM = 161;
	public static final int BROWSER_DEPT = 2;
	public static final int BROWSER_POST = 4;
	public static final int BROWSER_SUBCOMPANY = 18;
	public static final int BROWSER_DOC = 24;
	public static final int BROWSER_FLOW = 30;
	public static final int BROWSER_DATE = 98;
	public static final int BROWSER_TIME = 99;

	/** 原生浏览按钮类型 -> 自有浏览按钮类型 */
	private static final Map<Integer, Integer> LEGACY_BROWSER_MAP = new HashMap<>();

	/** 自有浏览按钮类型 -> 原生浏览按钮类型（多对一时选择常用来源值，保证往返闭合） */
	private static final Map<Integer, Integer> BROWSER_REVERSE_MAP = new HashMap<>();

	static {
		LEGACY_BROWSER_MAP.put(1, BROWSER_HRM);
		LEGACY_BROWSER_MAP.put(2, BROWSER_DEPT);
		LEGACY_BROWSER_MAP.put(3, 3);
		LEGACY_BROWSER_MAP.put(4, BROWSER_DEPT);
		LEGACY_BROWSER_MAP.put(7, 8);
		LEGACY_BROWSER_MAP.put(8, 7);
		LEGACY_BROWSER_MAP.put(9, BROWSER_DOC);
		LEGACY_BROWSER_MAP.put(12, BROWSER_HRM);
		LEGACY_BROWSER_MAP.put(16, BROWSER_FLOW);
		LEGACY_BROWSER_MAP.put(17, BROWSER_MULTI_HRM);
		LEGACY_BROWSER_MAP.put(18, BROWSER_SUBCOMPANY);
		LEGACY_BROWSER_MAP.put(19, 19);
		LEGACY_BROWSER_MAP.put(20, 20);
		LEGACY_BROWSER_MAP.put(21, 21);
		LEGACY_BROWSER_MAP.put(22, 22);
		LEGACY_BROWSER_MAP.put(23, 23);
		LEGACY_BROWSER_MAP.put(24, BROWSER_POST);
		LEGACY_BROWSER_MAP.put(25, BROWSER_HRM);
		LEGACY_BROWSER_MAP.put(30, BROWSER_FLOW);
		LEGACY_BROWSER_MAP.put(31, BROWSER_FLOW);
		LEGACY_BROWSER_MAP.put(37, BROWSER_DOC);
		LEGACY_BROWSER_MAP.put(57, 57);
		LEGACY_BROWSER_MAP.put(98, BROWSER_DATE);
		LEGACY_BROWSER_MAP.put(99, BROWSER_TIME);
		LEGACY_BROWSER_MAP.put(161, BROWSER_MULTI_HRM);
		LEGACY_BROWSER_MAP.put(162, 257);
		LEGACY_BROWSER_MAP.put(164, BROWSER_SUBCOMPANY);
		LEGACY_BROWSER_MAP.put(256, 256);
		LEGACY_BROWSER_MAP.put(257, 257);

		BROWSER_REVERSE_MAP.put(BROWSER_HRM, 1);
		BROWSER_REVERSE_MAP.put(BROWSER_DEPT, 2);
		BROWSER_REVERSE_MAP.put(3, 3);
		BROWSER_REVERSE_MAP.put(BROWSER_POST, 24);
		BROWSER_REVERSE_MAP.put(8, 7);
		BROWSER_REVERSE_MAP.put(7, 8);
		BROWSER_REVERSE_MAP.put(BROWSER_DOC, 9);
		BROWSER_REVERSE_MAP.put(BROWSER_FLOW, 16);
		BROWSER_REVERSE_MAP.put(BROWSER_MULTI_HRM, 17);
		BROWSER_REVERSE_MAP.put(BROWSER_SUBCOMPANY, 18);
		BROWSER_REVERSE_MAP.put(19, 19);
		BROWSER_REVERSE_MAP.put(20, 20);
		BROWSER_REVERSE_MAP.put(21, 21);
		BROWSER_REVERSE_MAP.put(22, 22);
		BROWSER_REVERSE_MAP.put(23, 23);
		BROWSER_REVERSE_MAP.put(57, 57);
		BROWSER_REVERSE_MAP.put(BROWSER_DATE, 98);
		BROWSER_REVERSE_MAP.put(BROWSER_TIME, 99);
		BROWSER_REVERSE_MAP.put(256, 256);
		BROWSER_REVERSE_MAP.put(257, 257);
	}

	// ==================== 自有侧映射结果 ====================

	public static class SelfType {
		/** 自有 fieldHtmlType */
		public final int htmlType;
		/** 自有 fieldType（子类型） */
		public final Integer type;
		/** 浏览按钮类型（htmlType=3 时有效） */
		public final Integer browserType;
		/** 存在语义降级时为 true */
		public final boolean lossy;
		/** 降级或歧义说明 */
		public final String note;

		SelfType(int htmlType, Integer type, Integer browserType, boolean lossy, String note) {
			this.htmlType = htmlType;
			this.type = type;
			this.browserType = browserType;
			this.lossy = lossy;
			this.note = note;
		}
	}

	// ==================== 原生侧映射结果 ====================

	public static class LegacyType {
		/** 原生字段类型编码 */
		public final int legacyHtmlType;
		/** 原生子类型 / 浏览按钮类型 */
		public final Integer legacyFieldType;
		public final boolean lossy;
		public final String note;

		LegacyType(int legacyHtmlType, Integer legacyFieldType, boolean lossy, String note) {
			this.legacyHtmlType = legacyHtmlType;
			this.legacyFieldType = legacyFieldType;
			this.lossy = lossy;
			this.note = note;
		}
	}

	// ==================== 原生 -> 自有 ====================

	/**
	 * 原生编码 -> 自有编码。
	 *
	 * @param legacyHtmlType  原生字段类型编码
	 * @param legacyFieldType 原生子类型，可为 null
	 * @param dbType      原生侧数据库类型串，用于消歧与单行文本子类兜底
	 * @return 自有侧映射；无法映射返回 null
	 */
	public static SelfType fromLegacy(Integer legacyHtmlType, Integer legacyFieldType, String dbType) {
		int legacyNative = legacyHtmlType == null ? 0 : legacyHtmlType;
		int ft = legacyFieldType == null ? 0 : legacyFieldType;

		switch (legacyNative) {
			case LEGACY_TEXT:
				return fromText(ft, dbType);
			case LEGACY_TEXTAREA:
				return new SelfType(HTML_MULTILINE, 1, null, false, null);
			case LEGACY_BROWSER:
				return fromLegacyBrowser(ft, dbType);
			case LEGACY_CHECKBOX:
				return new SelfType(HTML_CHECKBOX, 1, null, false, null);
			case LEGACY_SELECT:
				return new SelfType(HTML_SELECT, ft == 2 ? 2 : ft == 3 ? 3 : 1, null, false, null);
			case LEGACY_AFFIX:
				return new SelfType(HTML_AFFIX, 1, null, false, null);
			case LEGACY_ESPECIAL:
				return new SelfType(HTML_SPECIAL, ft == 1 ? 1 : 2, null, false, null);
			case LEGACY_PUBLIC_SELECT:
				return new SelfType(HTML_SELECT, 2, null, false, null);
			case LEGACY_POSITION:
				return new SelfType(HTML_SPECIAL, 2, null, true, "位置字段在自有编码中映射为描述性文字");
			default:
				return null;
		}
	}

	private static SelfType fromText(int ft, String dbType) {
		// 单行文本子类优先按 TYPE 判定，只有未识别 TYPE 时才用数据库类型兜底
		if (ft == 2) {
			return new SelfType(HTML_TEXT, 4, null, false, null);
		}
		if (ft == 3) {
			return new SelfType(HTML_TEXT, 5, null, false, null);
		}
		if (ft == 4) {
			return new SelfType(HTML_TEXT, 6, null, false, null);
		}
		if (ft == 5) {
			return new SelfType(HTML_TEXT, 7, null, false, null);
		}
		if (ft > 1) {
			return new SelfType(HTML_TEXT, 1, null, true, "未知单行文本子类型 " + ft + "，按单行文本处理");
		}
		String raw = dbType == null ? "" : dbType.toLowerCase(Locale.ROOT);
		if (raw.contains("decimal") || raw.contains("numeric") || raw.contains("float") || raw.contains("double")) {
			return new SelfType(HTML_TEXT, 5, null, false, null);
		}
		return new SelfType(HTML_TEXT, 1, null, false, null);
	}

	private static SelfType fromLegacyBrowser(int ft, String dbType) {
		if (isDateLike(dbType)) {
			if (ft == 2) {
				return new SelfType(HTML_BROWSER, BROWSER_DATE, BROWSER_DATE, false, null);
			}
			if (ft == 3 || ft == 19) {
				return new SelfType(HTML_BROWSER, BROWSER_TIME, BROWSER_TIME, false, null);
			}
		}
		if (ft == 2 && dbType == null) {
			return new SelfType(HTML_BROWSER, BROWSER_DATE, BROWSER_DATE, true,
				"未传数据库类型，TYPE=2 按日期处理");
		}
		if (ft == 19 && dbType == null) {
			return new SelfType(HTML_BROWSER, BROWSER_TIME, BROWSER_TIME, true,
				"未传数据库类型，TYPE=19 按时间处理");
		}
		Integer mapped = LEGACY_BROWSER_MAP.get(ft);
		int browserType = mapped != null ? mapped : (ft > 0 ? ft : BROWSER_HRM);
		return new SelfType(HTML_BROWSER, browserType, browserType, mapped == null && ft > 0,
			mapped == null && ft > 0 ? "未知浏览按钮类型 " + ft + "，按原值兜底" : null);
	}

	// ==================== 自有 -> 原生 ====================

	/**
	 * 自有编码 -> 原生编码（用于导出与对接）。
	 *
	 * @param htmlType    自有 fieldHtmlType（1–9）
	 * @param type        自有 fieldType，可为 null
	 * @param browserType 浏览按钮类型（htmlType=3 时优先），可为 null
	 */
	public static LegacyType toLegacy(Integer htmlType, Integer type, Integer browserType) {
		int ht = htmlType == null ? 0 : htmlType;
		int t = type == null ? 0 : type;
		int bt = browserType == null ? 0 : browserType;

		switch (ht) {
			case HTML_TEXT:
				if (t == 2) {
					return new LegacyType(LEGACY_TEXTAREA, 1, false, null);
				}
				if (t == 3) {
					return new LegacyType(LEGACY_TEXT, 1, true, "保密子类型降级为单行文本");
				}
				return new LegacyType(LEGACY_TEXT, t == 4 ? 2 : t == 5 ? 3 : t == 6 ? 4 : t == 7 ? 5 : 1, false, null);
			case HTML_MULTILINE:
				return new LegacyType(LEGACY_TEXTAREA, 1, false, null);
			case HTML_BROWSER: {
				int browser = bt > 0 ? bt : t;
				if (browser == BROWSER_DATE) {
					return new LegacyType(LEGACY_BROWSER, 2, false, null);
				}
				if (browser == BROWSER_TIME) {
					return new LegacyType(LEGACY_BROWSER, 19, false, null);
				}
				Integer reverse = BROWSER_REVERSE_MAP.get(browser);
				if (reverse != null) {
					return new LegacyType(LEGACY_BROWSER, reverse, false, null);
				}
				return new LegacyType(LEGACY_BROWSER, browser > 0 ? browser : 1, true,
					"未知浏览按钮类型 " + browser + "，按原值兜底");
			}
			case HTML_SELECT:
				if (t == 2) {
					return new LegacyType(LEGACY_PUBLIC_SELECT, 1, false, null);
				}
				if (t == 3) {
					return new LegacyType(LEGACY_CHECKBOX, null, true, "多选下拉降级为复选框");
				}
				return new LegacyType(LEGACY_SELECT, 1, false, null);
			case HTML_AFFIX:
				return new LegacyType(LEGACY_AFFIX, t == 2 ? 2 : 1, false, null);
			case HTML_CHECKBOX:
				return new LegacyType(LEGACY_CHECKBOX, null, false, null);
			case HTML_SPECIAL:
				if (t == 3) {
					return new LegacyType(LEGACY_BROWSER, 2, false, null);
				}
				if (t == 4) {
					return new LegacyType(LEGACY_BROWSER, 19, false, null);
				}
				return new LegacyType(LEGACY_ESPECIAL, t == 1 ? 1 : 2, false, null);
			default:
				return new LegacyType(LEGACY_TEXT, 1, true, "布局/正文在当前编码体系中无直接对应，降级为单行文本");
		}
	}

	// ==================== 工具 ====================

	/** 判断数据库类型是否像日期/时间，用于消歧同号不同义的子类型。 */
	public static boolean isDateLike(String dbType) {
		if (dbType == null || dbType.trim().isEmpty()) {
			return false;
		}
		String r = dbType.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
		if (r.contains("date") || r.contains("datetime") || r.contains("smalldatetime")) {
			return true;
		}
		Matcher m = Pattern.compile("char\\((\\d+)\\)").matcher(r);
		if (m.find()) {
			int len = Integer.parseInt(m.group(1));
			return len >= 8 && len <= 11;
		}
		return false;
	}

	/** 将数字或数字串解析为整数；非数字返回 null。 */
	public static Integer toInteger(Object value) {
		if (value instanceof Integer) {
			return (Integer) value;
		}
		if (value instanceof Number) {
			return ((Number) value).intValue();
		}
		if (value == null) {
			return null;
		}
		String text = value.toString().trim();
		if (text.isEmpty()) {
			return null;
		}
		try {
			return Integer.valueOf(text);
		} catch (NumberFormatException e) {
			return null;
		}
	}
}

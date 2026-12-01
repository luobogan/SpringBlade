package org.springblade.formmode.constant;

import org.springblade.formmode.utils.LegacyFieldTypeMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 字段类型元数据（单一来源）
 *
 * <p>权威编码：1文本字段 2多行文本 3浏览按钮 4选择框 5附件上传 6复选框 7特殊字段 8布局组件 9正文。
 * 供字段清单接口与后端建表/同步共用，避免各处各解析一套。</p>
 */
public final class FieldTypeMeta {

	private FieldTypeMeta() {
	}

	/** 浏览按钮类型（fieldHtmlType=3 时的 fieldType）-> 中文名，LinkedHashMap 保序即下拉顺序 */
	private static final Map<Integer, String> BROWSER_TYPE_NAMES = new LinkedHashMap<>();

	/** 数据库类型白名单：输入别名会先归一化到这里的标准名 */
	private static final Map<String, String> DB_TYPE_ALIASES = new HashMap<>();

	static {
		BROWSER_TYPE_NAMES.put(1, "人力资源");
		BROWSER_TYPE_NAMES.put(161, "多人力资源");
		BROWSER_TYPE_NAMES.put(162, "应聘人");
		BROWSER_TYPE_NAMES.put(163, "多角色");
		BROWSER_TYPE_NAMES.put(165, "人力资源条件");
		BROWSER_TYPE_NAMES.put(166, "角色人员");
		BROWSER_TYPE_NAMES.put(167, "分权单人力资源");
		BROWSER_TYPE_NAMES.put(168, "分权多人力资源");
		BROWSER_TYPE_NAMES.put(2, "部门");
		BROWSER_TYPE_NAMES.put(17, "多部门");
		BROWSER_TYPE_NAMES.put(18, "分部");
		BROWSER_TYPE_NAMES.put(19, "分权单部门");
		BROWSER_TYPE_NAMES.put(20, "分权多部门");
		BROWSER_TYPE_NAMES.put(21, "分权单分部");
		BROWSER_TYPE_NAMES.put(22, "分权多分部");
		BROWSER_TYPE_NAMES.put(23, "多分部");
		BROWSER_TYPE_NAMES.put(25, "办公地点");
		BROWSER_TYPE_NAMES.put(3, "角色");
		BROWSER_TYPE_NAMES.put(4, "岗位");
		BROWSER_TYPE_NAMES.put(8, "项目");
		BROWSER_TYPE_NAMES.put(16, "相关客户");
		BROWSER_TYPE_NAMES.put(24, "文档");
		BROWSER_TYPE_NAMES.put(26, "多文档");
		BROWSER_TYPE_NAMES.put(30, "流程");
		BROWSER_TYPE_NAMES.put(31, "多流程");
		BROWSER_TYPE_NAMES.put(32, "归档流程");
		BROWSER_TYPE_NAMES.put(57, "附件");
		BROWSER_TYPE_NAMES.put(7, "资产");
		BROWSER_TYPE_NAMES.put(98, "日期");
		BROWSER_TYPE_NAMES.put(99, "时间");
		BROWSER_TYPE_NAMES.put(100, "省份");
		BROWSER_TYPE_NAMES.put(101, "币种");
		BROWSER_TYPE_NAMES.put(102, "城市");
		BROWSER_TYPE_NAMES.put(103, "区县");
		BROWSER_TYPE_NAMES.put(104, "年份");
		BROWSER_TYPE_NAMES.put(105, "语言");
		BROWSER_TYPE_NAMES.put(164, "自定义浏览按钮");
		BROWSER_TYPE_NAMES.put(256, "自定义树形单选");
		BROWSER_TYPE_NAMES.put(257, "自定义树形多选");
		BROWSER_TYPE_NAMES.put(258, "收发文单位");
		BROWSER_TYPE_NAMES.put(259, "多收发文单位");
		BROWSER_TYPE_NAMES.put(260, "秘密等级");
		BROWSER_TYPE_NAMES.put(261, "紧急程度");
		BROWSER_TYPE_NAMES.put(262, "公文种类");
		BROWSER_TYPE_NAMES.put(263, "主题分类");
		BROWSER_TYPE_NAMES.put(264, "发文字号");

		DB_TYPE_ALIASES.put("1", "varchar");
		DB_TYPE_ALIASES.put("2", "int");
		DB_TYPE_ALIASES.put("3", "decimal");
		DB_TYPE_ALIASES.put("4", "date");
		DB_TYPE_ALIASES.put("5", "datetime");
		DB_TYPE_ALIASES.put("6", "text");
		DB_TYPE_ALIASES.put("varchar", "varchar");
		DB_TYPE_ALIASES.put("int", "int");
		DB_TYPE_ALIASES.put("integer", "int");
		DB_TYPE_ALIASES.put("bigint", "bigint");
		DB_TYPE_ALIASES.put("decimal", "decimal");
		DB_TYPE_ALIASES.put("numeric", "decimal");
		DB_TYPE_ALIASES.put("date", "date");
		DB_TYPE_ALIASES.put("datetime", "datetime");
		DB_TYPE_ALIASES.put("timestamp", "timestamp");
		DB_TYPE_ALIASES.put("text", "text");
		DB_TYPE_ALIASES.put("longtext", "longtext");
		DB_TYPE_ALIASES.put("float", "float");
		DB_TYPE_ALIASES.put("double", "double");
	}

	/** 非浏览按钮 htmlType -> (type -> 名称) */
	private static final Map<Integer, Map<Integer, String>> FIELD_TYPE_NAMES = new LinkedHashMap<>();

	static {
		FIELD_TYPE_NAMES.put(1, mapOf(1, "单行文本", 2, "多行文本", 3, "保密字段", 4, "整数", 5, "浮点数", 6, "金额转换", 7, "金额千分位"));
		FIELD_TYPE_NAMES.put(2, mapOf(1, "多行文本"));
		FIELD_TYPE_NAMES.put(4, mapOf(1, "下拉框", 2, "单选框", 3, "复选框"));
		FIELD_TYPE_NAMES.put(5, mapOf(1, "附件上传", 2, "图片上传"));
		FIELD_TYPE_NAMES.put(6, mapOf(1, "复选框"));
		FIELD_TYPE_NAMES.put(7, mapOf(1, "自定义链接", 2, "描述性文字", 3, "日期", 4, "时间"));
		FIELD_TYPE_NAMES.put(8, mapOf(14, "布局组件"));
	}

	private static Map<Integer, String> mapOf(Object... kv) {
		Map<Integer, String> m = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			m.put((Integer) kv[i], (String) kv[i + 1]);
		}
		return m;
	}

	/** 字段类型清单（htmlType + type + name + dbType），htmlType=3 展开全部浏览按钮子类型。 */
	public static List<Map<String, Object>> fieldTypes() {
		List<Map<String, Object>> list = new ArrayList<>();
		FIELD_TYPE_NAMES.forEach((htmlType, types) ->
			types.forEach((type, name) -> list.add(item(htmlType, type, name))));
		BROWSER_TYPE_NAMES.forEach((type, name) -> list.add(item(3, type, name)));
		return list;
	}

	/** 浏览按钮类型清单（type + name）。 */
	public static List<Map<String, Object>> browserTypes() {
		List<Map<String, Object>> list = new ArrayList<>();
		BROWSER_TYPE_NAMES.forEach((type, name) -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("type", type);
			m.put("name", name);
			list.add(m);
		});
		return list;
	}

	private static Map<String, Object> item(int htmlType, int type, String name) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("htmlType", htmlType);
		m.put("type", type);
		m.put("name", name);
		m.put("dbType", getDbType(htmlType, type, null));
		LegacyFieldTypeMapper.LegacyType nativeType = LegacyFieldTypeMapper.toLegacy(
			htmlType, type, htmlType == LegacyFieldTypeMapper.HTML_BROWSER ? type : null);
		m.put("legacyHtmlType", nativeType.legacyHtmlType);
		m.put("legacyFieldType", nativeType.legacyFieldType);
		return m;
	}

	/** 根据字段类型与子类型推导数据库类型名称。 */
	public static String getDbType(Integer htmlType, Integer type, Integer browType) {
		int ht = htmlType == null ? LegacyFieldTypeMapper.HTML_TEXT : htmlType;
		int t = type == null ? 1 : type;
		if (ht == LegacyFieldTypeMapper.HTML_BROWSER && browType != null && browType > 0) {
			t = browType;
		}
		return dbType(ht, t);
	}

	/** 根据字段类型与子类型推导数据库类型名称。 */
	public static String getDbType(Integer htmlType, Integer type) {
		return getDbType(htmlType, type, null);
	}

	/** 字段类型 -> 数据库类型名称（与字段清单接口口径一致）。 */
	private static String dbType(int htmlType, int type) {
		switch (htmlType) {
			case 1:
				if (type == 2 || type == 3) {
					return "text";
				}
				if (type == 4) {
					return "int";
				}
				if (type == 5 || type == 6) {
					return "decimal";
				}
				return "varchar";
			case 2:
				return "text";
			case 3:
				if (type == 98) {
					return "date";
				}
				if (type == 99) {
					return "datetime";
				}
				return "varchar";
			case 4:
			case 5:
				return "varchar";
			case 6:
				return "int";
			case 7:
				if (type == 3) {
					return "date";
				}
				if (type == 4) {
					return "datetime";
				}
				return "varchar";
			default:
				return "varchar";
		}
	}

	/** 将数字串/别名/带长度类型串归一化为白名单内的数据库类型名称；不在白名单返回 null。 */
	public static String normalizeDbType(String dbType) {
		if (dbType == null) {
			return null;
		}
		String value = dbType.trim().toLowerCase(Locale.ROOT);
		if (value.isEmpty()) {
			return null;
		}
		int paren = value.indexOf('(');
		if (paren > 0) {
			value = value.substring(0, paren).trim();
		}
		return DB_TYPE_ALIASES.get(value);
	}

	/** 数据库类型名称是否在白名单内。 */
	public static boolean isAllowedDbType(String dbType) {
		return normalizeDbType(dbType) != null;
	}

	/** 统一的 DDL 列类型生成入口：所有建表、同步、导入、模块创建都调用此方法。 */
	public static String getSqlType(String dbType, Integer length, Integer decimalDigit) {
		String normalized = normalizeDbType(dbType);
		if (normalized == null) {
			return "VARCHAR(255)";
		}
		switch (normalized) {
			case "varchar":
				return "VARCHAR(" + normalizeLength(length) + ")";
			case "int":
				return "INT";
			case "bigint":
				return "BIGINT";
			// 统一精度口径，避免不同链路生成不同的 DECIMAL 定义
			case "decimal":
				return "DECIMAL(18,2)";
			case "date":
				return "DATE";
			case "datetime":
				return "DATETIME";
			case "timestamp":
				return "TIMESTAMP";
			case "text":
				return "TEXT";
			case "longtext":
				return "LONGTEXT";
			case "float":
				return "FLOAT";
			case "double":
				return "DOUBLE";
			default:
				return "VARCHAR(255)";
		}
	}

	private static int normalizeLength(Integer length) {
		if (length == null || length <= 0) {
			return 255;
		}
		return Math.min(length, 2000);
	}

	/** 将数字或数字串解析为整数；非数字返回 null。 */
	public static Integer toInteger(Object value) {
		if (value == null) {
			return null;
		}
		if (value instanceof Integer) {
			return (Integer) value;
		}
		if (value instanceof Number) {
			return ((Number) value).intValue();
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

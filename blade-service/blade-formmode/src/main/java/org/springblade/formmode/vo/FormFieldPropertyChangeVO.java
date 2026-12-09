package org.springblade.formmode.vo;

import lombok.Data;

/**
 * 字段属性的单点变化。
 */
@Data
public class FormFieldPropertyChangeVO {

	/** 数据库属性名，如 fieldLabel / fieldHtmlType */
	private String property;

	/** 属性中文名，如 字段名称 / 字段类型 */
	private String propertyLabel;

	private String oldValue;

	private String newValue;
}

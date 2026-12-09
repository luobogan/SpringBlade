package org.springblade.formmode.vo;

import lombok.Data;

import java.util.List;

/**
 * 单个字段的变化结果。
 *
 * <p>changeType: added / removed / changed；changes 仅列出该字段发生变化的属性。</p>
 */
@Data
public class FormFieldChangeVO {

	/** 字段编码（fieldname） */
	private String fieldName;

	/** 字段名称（fieldlabel） */
	private String fieldLabel;

	/** added / removed / changed */
	private String changeType;

	/** 明细表序号：0 主表，>0 明细表 */
	private Integer detailTable;

	/** 该字段内发生变化的属性列表 */
	private List<FormFieldPropertyChangeVO> changes;
}

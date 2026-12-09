package org.springblade.formmode.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.util.List;

/**
 * 两个表单结构版本之间的差异结果。
 */
@Data
public class FormStructureDiffVO {

	@JsonSerialize(using = ToStringSerializer.class)
	private Long fromVersionId;

	private Integer fromVersionNo;

	@JsonSerialize(using = ToStringSerializer.class)
	private Long toVersionId;

	private Integer toVersionNo;

	private Integer addedCount;

	private Integer removedCount;

	private Integer changedCount;

	private List<FormStructureDiffEntryVO> entries;
}

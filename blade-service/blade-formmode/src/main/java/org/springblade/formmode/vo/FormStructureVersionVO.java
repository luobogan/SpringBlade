package org.springblade.formmode.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 表单结构版本列表项。
 */
@Data
public class FormStructureVersionVO {

	@JsonSerialize(using = ToStringSerializer.class)
	private Long id;

	@JsonSerialize(using = ToStringSerializer.class)
	private Long formId;

	private Integer versionNo;

	private String versionLabel;

	private String changeType;

	private String changeSummary;

	@JsonSerialize(using = ToStringSerializer.class)
	private Long operatorId;

	private String operatorName;

	private LocalDateTime createTime;
}

package org.springblade.formmode.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 表单结构版本变更日志项。
 */
@Data
public class FormStructureLogVO {

	@JsonSerialize(using = ToStringSerializer.class)
	private Long id;

	@JsonSerialize(using = ToStringSerializer.class)
	private Long formId;

	@JsonSerialize(using = ToStringSerializer.class)
	private Long versionId;

	private Integer versionNo;

	private String action;

	private String changeSummary;

	private String detailJson;

	@JsonSerialize(using = ToStringSerializer.class)
	private Long operatorId;

	private String operatorName;

	private LocalDateTime createTime;
}

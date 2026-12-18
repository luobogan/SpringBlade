package org.springblade.formmode.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.util.List;

/**
 * 表单结构版本确认结果。
 *
 * <p>conflict=true 表示预览后结构/版本已变化，服务端拒绝创建版本，调用方需重新预览。</p>
 */
@Data
public class FormVersionConfirmVO {

	@JsonSerialize(using = ToStringSerializer.class)
	private Long formId;

	@JsonSerialize(using = ToStringSerializer.class)
	private Long versionId;

	/** 本次确认对应的版本号（created=false 时为当前最新快照版本号） */
	private Integer versionNo;

	/** true=新建版本；false=无实质变化（仅对齐 current_version） */
	private Boolean created;

	/** 服务端重算后的当前结构指纹 */
	private String fingerprint;

	/** 服务端重算后的变更摘要 */
	private String summary;

	/** 服务端重算后的字段级变更方案 */
	private List<FormFieldChangeVO> fieldChanges;

	/** 是否冲突被拒绝 */
	private Boolean conflict;

	/** 冲突说明 */
	private String conflictMessage;
}

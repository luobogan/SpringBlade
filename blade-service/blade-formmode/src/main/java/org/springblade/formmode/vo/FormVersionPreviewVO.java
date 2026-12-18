package org.springblade.formmode.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

import java.util.List;

/**
 * 表单结构版本捕获预览结果（摘要锁）。
 *
 * <p>预览只读、不落库；确认接口必须回传 {@code fingerprint}、{@code nextVersionNo}、
 * {@code planHash}，服务端加锁重算后不一致即拒绝，要求重新预览。</p>
 */
@Data
public class FormVersionPreviewVO {

	@JsonSerialize(using = ToStringSerializer.class)
	private Long formId;

	/** 最新快照版本号（无任何快照时为 null） */
	private Integer baseVersionNo;

	/** workflow_bill.current_version 当前值 */
	private Integer currentVersion;

	/** 下一次捕获将生成的版本号 */
	private Integer nextVersionNo;

	/** 当前实时结构指纹（规范化快照的 SHA-256） */
	private String fingerprint;

	/** 最新快照结构指纹（无快照时为 null） */
	private String baseFingerprint;

	/** 当前结构相对最新快照是否有实质变化 */
	private Boolean hasChanges;

	/** 变更方案摘要（summary + fieldChanges 的 SHA-256） */
	private String planHash;

	/** 本次捕获将写入版本的变更摘要 */
	private String summary;

	/** 字段级变更方案 */
	private List<FormFieldChangeVO> fieldChanges;
}

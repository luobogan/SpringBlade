package org.springblade.formmode.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 表单结构版本变更日志。
 *
 * <p>记录版本创建、回滚、查看、对比等操作，供界面查询与追溯。</p>
 */
@Data
@TableName("form_structure_version_log")
public class FormStructureVersionLog {

	@TableId(value = "id", type = IdType.ASSIGN_ID)
	private Long id;

	@TableField("form_id")
	private Long formId;

	@TableField("version_id")
	private Long versionId;

	@TableField("version_no")
	private Integer versionNo;

	@TableField("action")
	private String action;

	@TableField("change_summary")
	private String changeSummary;

	@TableField("detail_json")
	private String detailJson;

	@TableField("operator_id")
	private Long operatorId;

	@TableField("operator_name")
	private String operatorName;

	@TableField("tenant_id")
	private String tenantId;

	@TableField("create_time")
	private LocalDateTime createTime;
}

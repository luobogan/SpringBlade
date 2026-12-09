package org.springblade.formmode.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 表单结构版本快照。
 *
 * <p>一条记录对应一次表单结构变更后的完整快照，用于历史查看、差异对比与回滚。</p>
 */
@Data
@TableName("form_structure_version")
public class FormStructureVersion {

	@TableId(value = "id", type = IdType.AUTO)
	private Long id;

	@TableField("form_id")
	private Long formId;

	@TableField("version_no")
	private Integer versionNo;

	@TableField("version_label")
	private String versionLabel;

	@TableField("change_type")
	private String changeType;

	@TableField("change_summary")
	private String changeSummary;

	/** 本次相对上一版本发生变化的字段列表JSON（仅含变化字段） */
	@TableField("changed_fields_json")
	private String changedFieldsJson;

	@TableField("structure_json")
	private String structureJson;

	@TableField("operator_id")
	private Long operatorId;

	@TableField("operator_name")
	private String operatorName;

	@TableField("tenant_id")
	private String tenantId;

	@TableField("create_time")
	private LocalDateTime createTime;

	@TableField("update_time")
	private LocalDateTime updateTime;

	@TableField("status")
	private Integer status;

	@TableLogic
	@TableField("is_deleted")
	private Integer isDeleted;
}

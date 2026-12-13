package org.springblade.workflow.odoc.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 流程编号多维流水计数器（对齐 E9 workflow_codeSeq）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_odoc_number_seq")
@Schema(description = "流程编号流水计数器")
public class WfOdocNumberSeq extends TenantEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "编号规则ID")
    private Long numberId;

    @Schema(description = "流程定义ID（流程单独流水时有效）")
    private Long defId;

    @Schema(description = "表单ID（非流程单独流水时有效）")
    private Long formId;

    @Schema(description = "年，-1=不按年分段")
    private Integer yearId;

    @Schema(description = "月，-1=不按月分段")
    private Integer monthId;

    @Schema(description = "日，-1=不按日分段")
    private Integer dayId;

    @Schema(description = "选择框字段ID，-1=不按字段分段")
    private Long fieldId;

    @Schema(description = "选择框字段值，-1=不按值分段")
    private String fieldValue;

    @Schema(description = "上级分部ID，-1=不分段")
    private Long supSubCompanyId;

    @Schema(description = "分部ID，-1=不分段")
    private Long subCompanyId;

    @Schema(description = "部门ID，-1=不分段")
    private Long departmentId;

    @Schema(description = "当前流水")
    private Integer serial;

}

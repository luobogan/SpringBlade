package org.springblade.workflow.odoc.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 流程编号简称/编码配置：合并 E9 的选择框简称与部门/分部/上级分部缩写表。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_odoc_number_abbr")
@Schema(description = "流程编号简称/编码配置")
public class WfOdocNumberAbbr extends TenantEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "编号规则ID")
    private Long numberId;

    @Schema(description = "类型：select/dept/subCompany/supSubCompany")
    private String abbrType;

    @Schema(description = "选择框值或组织ID")
    private String bizKey;

    @Schema(description = "简称名称")
    private String name;

    @Schema(description = "编码（enableCode=1 时取）")
    private String code;

    @Schema(description = "是否启用")
    private Integer enabled;

}

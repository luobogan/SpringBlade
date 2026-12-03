package org.springblade.workflow.supervise.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 督办者设置展示对象：在配置行基础上补齐「对象名称」，供设计器列表直接展示。
 */
@Data
@Schema(description = "流程级督办者设置（展示）")
public class SuperviseConfigVO {

    @Schema(description = "主键")
    private Long id;

    @Schema(description = "流程定义ID")
    private Long defId;

    @Schema(description = "督办者类型")
    private Integer opType;

    @Schema(description = "督办者类型名称")
    private String opTypeName;

    @Schema(description = "对象ID串")
    private String objId;

    @Schema(description = "对象名称（逗号分隔）")
    private String objName;

    @Schema(description = "范围：0本部 1含下级 2含上级 3逐级向上")
    private Integer bhxj;

    @Schema(description = "范围名称")
    private String bhxjName;

    @Schema(description = "安全级别下界")
    private Integer levelMin;

    @Schema(description = "安全级别上界")
    private Integer levelMax;

    @Schema(description = "生效条件 JSON")
    private String conditionJson;

    @Schema(description = "生效条件中文描述")
    private String conditionCn;

    @Schema(description = "组织矩阵配置 JSON")
    private String matrixJson;

    @Schema(description = "组织矩阵名称")
    private String matrixName;

    @Schema(description = "允许强制收回：1是 0否")
    private Integer isForceRecall;

    @Schema(description = "是否启用：1启用 0停用")
    private Integer enabled;

    @Schema(description = "排序号")
    private Integer sortNo;

    @Schema(description = "备注")
    private String remark;

}

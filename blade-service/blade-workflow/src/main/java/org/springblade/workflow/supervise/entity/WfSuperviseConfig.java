package org.springblade.workflow.supervise.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 流程级「督办者设置」（对应 E9 {@code workflow_urgerdetail}）。
 *
 * <p>E9 的督办设置不是自由文本，而是一组结构化的行：每行描述「谁是这个流程的督办人」，
 * 由 {@code op_type + obj_id + bhxj + condition_json} 决定。运行期每推进一步就按这些行
 * 重算一遍督办人（E9: {@code SuperviseManagerBiz#setSupervise}），写入运行表供督办中心列出。</p>
 *
 * <p>字段与 {@code wf_node_operator} 对齐，使督办者可以直接复用
 * {@code WfOperatorResolver} 的类型解析能力（人员/部门/角色/岗位/所有人/创建人/
 * 创建人上级/本部门/字段类/组织矩阵），无需另造一套解析逻辑。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_supervise_config")
@Schema(description = "流程级督办者设置")
public class WfSuperviseConfig extends TenantEntity {

    private static final long serialVersionUID = 1L;
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;


    @Schema(description = "流程定义ID")
    private Long defId;

    @Schema(description = "督办者类型：3人员 1部门 2角色 58岗位 4所有人 17创建人本人 18创建人上级 19本部门 5字段-人员 42字段-部门 43字段-角色 99组织矩阵")
    private Integer opType;

    @Schema(description = "对象ID串（逗号分隔）；字段类为字段名；矩阵为 matrixId")
    private String objId;

    @Schema(description = "范围：0本部 1含下级 2含上级 3逐级向上")
    private Integer bhxj;

    @Schema(description = "安全级别下界")
    private Integer levelMin;

    @Schema(description = "安全级别上界")
    private Integer levelMax;

    @Schema(description = "生效条件（可视化规则 JSON）")
    private String conditionJson;

    @Schema(description = "组织矩阵配置（op_type=99 时使用）")
    private String matrixJson;

    @Schema(description = "允许强制收回：1是 0否")
    private Integer isForceRecall;

    @Schema(description = "是否启用：1启用 0停用")
    private Integer enabled;

    @Schema(description = "排序号")
    private Integer sortNo;

    @Schema(description = "备注")
    private String remark;

}

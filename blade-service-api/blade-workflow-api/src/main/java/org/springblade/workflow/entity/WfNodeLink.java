package org.springblade.workflow.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 流程出口（连线）实体
 *
 * <p>按{@code workflow_nodelink}；
 * is_reject=1 表示退回线，is_must_pass=1 表示分叉必经分支。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_node_link")
@Schema(description = "流程出口（连线）")
public class WfNodeLink extends TenantEntity {

    private static final long serialVersionUID = 1L;
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;


    @Schema(description = "流程定义ID")
    private Long defId;

    @Schema(description = "源节点")
    private String fromNodeKey;

    @Schema(description = "目标节点")
    private String toNodeKey;

    @Schema(description = "是否退回线")
    private Integer isReject;

    @Schema(description = "分叉必经分支")
    private Integer isMustPass;

    @Schema(description = "是否默认出口 1=是（事实源为 BPMN gateway.default）")
    private Integer isDefault;

    @Schema(description = "条件表达式")
    private String conditionExpr;

    @Schema(description = "条件中文描述")
    private String conditionCn;

    @Schema(description = "排序")
    private Integer sortOrder;

    @Schema(description = "是否经由网关折叠而来的逻辑连线 1=是（A→网关→B 折叠为 A→B，条件取自网关出口分支）")
    private Integer viaGateway;

    @Schema(description = "经由的网关节点 key（A→网关→B 折叠为 A→B 时记录该网关；网关本身不入 wf_process_node，凭此字段让网关节点呈现/配置其下游分支）")
    private String viaGatewayKey;

    @Schema(description = "出口级附加操作脚本（多行，前缀分派；离开本出口时执行，按连线上的附加操作）")
    private String extraOperations;

    @Schema(description = "出口名称（既有规范 MoreMenu）")
    private String linkName;

    @Schema(description = "出口生成编号规则（既有规范 MoreMenu）")
    private String numberRule;

    @Schema(description = "出口提示信息（既有规范 MoreMenu）")
    private String tip;

    @Schema(description = "导出条件设置（既有规范 MoreMenu）")
    private String exportCondition;

}

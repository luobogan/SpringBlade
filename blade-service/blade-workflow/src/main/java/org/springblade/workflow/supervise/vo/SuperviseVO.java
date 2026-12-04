package org.springblade.workflow.supervise.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Date;

/**
 * 流程督办记录展示对象（对应 E9 督办中心列表行）。
 *
 * <p>E9 的流程督办列表来自运行表 {@code WORKFLOW_SUPERVISEOPERATOR}，
 * 因此本 VO 表达的是「某个实例在某节点上的督办人」这一关系，而不是人工填写的督办单。</p>
 */
@Data
@Schema(description = "流程督办记录（展示）")
public class SuperviseVO {

    @Schema(description = "督办记录ID")
    private Long id;

    @Schema(description = "流程实例ID")
    private Long instanceId;

    @Schema(description = "流程定义ID")
    private Long defId;

    @Schema(description = "流程标题")
    private String title;

    @Schema(description = "所属路径（流程名称，对应 E9「所属路径」列）")
    private String defName;

    @Schema(description = "流程当前节点")
    private String currentNode;

    @Schema(description = "流程当前节点名称")
    private String currentNodeName;

    @Schema(description = "督办人ID")
    private Long supervisorId;

    @Schema(description = "督办人姓名")
    private String supervisorName;

    /** E9 督办中心「未操作者」列：当前节点尚未办理的人员姓名（逗号分隔） */
    @Schema(description = "未操作者（当前节点尚未办理的人，对应 E9 第6列）")
    private String unoperatorNames;

    /** 我是否关注了本实例（对应 E9 workflow_attention，用于第4页签与星标） */
    @Schema(description = "是否已关注")
    private Boolean attended;

    @Schema(description = "被督办人（流程发起人）ID")
    private Long starterId;

    @Schema(description = "被督办人姓名")
    private String starterName;

    @Schema(description = "创建时间（对应 E9「创建时间」列）")
    private Date createTime;

    @Schema(description = "最近催办提醒时间")
    private LocalDateTime lastRemindTime;

    @Schema(description = "是否已督办：s=已督办（对应 E9 LOGTYPE）")
    private String logType;

    @Schema(description = "是否已督办（布尔视图）：true=已督办")
    private Boolean supervised;

    @Schema(description = "备注")
    private String remark;

}

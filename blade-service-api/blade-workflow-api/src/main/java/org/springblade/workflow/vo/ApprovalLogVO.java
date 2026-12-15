package org.springblade.workflow.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springblade.core.tool.utils.DateUtil;

import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 审批流转记录视图对象
 */
@Data
@Schema(description = "审批流转记录")
public class ApprovalLogVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "记录ID")
    private Long id;

    @Schema(description = "节点Key")
    private String nodeKey;

    @Schema(description = "节点名称")
    private String nodeName;

    @JsonIgnore
    @Schema(description = "操作人（仅用于后端解析姓名，不下发ID）")
    private Long operator;

    @Schema(description = "操作人姓名")
    private String operatorName;

    @Schema(description = "操作人部门/角色（展示用）")
    private String operatorDesc;

    @Schema(description = "流转动作（按 RequestLogType）")
    private String logType;

    @Schema(description = "流转动作名称")
    private String logTypeName;

    @Schema(description = "审批意见")
    private String opinion;

    @Schema(description = "网关路由决策说明（命中条件/默认出口）")
    private String routeDecision;

    @JsonIgnore
    @Schema(description = "下一节点办理人用户ID（仅用于后端解析姓名，不下发ID）")
    private String nextHandlerIds;

    @Schema(description = "下一节点接收人姓名（逗号分隔）。当下一节点为归档/结束节点时，为其节点名（如「归档」）；"
        + "前端优先展示该字段，缺失时再按 nextHandlerIds 配人员字典兜底")
    private String nextHandlerNames;

    @JsonFormat(pattern = DateUtil.PATTERN_DATETIME)
    @Schema(description = "操作时间")
    private Date operateTime;

    @Schema(description = "头像地址（无数据时为空）")
    private String avatar;

    @Schema(description = "代理人姓名（代签场景）")
    private String agentName;

    @Schema(description = "被代理人姓名（代签场景）")
    private String originalUserName;

    @Schema(description = "意见附件ID列表（无数据时为空）")
    private List<String> attachmentIds;

    @Schema(description = "相关文档ID列表（无数据时为空）")
    private List<String> docIds;

    @Schema(description = "相关流程实例ID列表（无数据时为空）")
    private List<String> relatedInstIds;

    @Schema(description = "意见中@到的用户ID列表（无数据时为空）")
    private List<String> mentionUserIds;

    @Schema(description = "流程分类：main/sub/parallel")
    private String flowType;

    @Schema(description = "主流程实例ID（子流程场景）")
    private String parentInstId;

    @Schema(description = "平行流程分组标识")
    private String parallelGroup;

    @Schema(description = "历史接收人快照（优先于运行时推算的 nextHandlerNames）")
    private String receiverSnapshot;

    @Schema(description = "是否存在电子签章/手写签名")
    private Boolean hasSignature;

}

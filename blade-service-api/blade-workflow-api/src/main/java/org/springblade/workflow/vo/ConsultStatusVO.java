package org.springblade.workflow.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 征询状态视图：宿主任务当前是否处于"征询中"，以及各被征询人的回复状态。
 */
@Data
@Schema(description = "意见征询状态")
public class ConsultStatusVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "是否征询中（存在未回复的被征询人）")
    private boolean consulting;

    @Schema(description = "待回复人数")
    private int pendingCount;

    @Schema(description = "是否需要反馈")
    private Boolean needFeedback;

    @Schema(description = "被征询人明细（用户ID + 回复状态）")
    private List<ConsultantVO> consultants;

    /** 宿主任务ID（可被 requireHost 反查，前端回复/收回仍用消息里的 bizRefId） */
    private Long taskId;
    /** 流程实例ID：消息中心据此打开流程表单 */
    private Long instanceId;
    /** 流程定义ID */
    private Long defId;
    /** 发起征询的节点Key */
    private String nodeKey;
    /** 流程标题 */
    private String title;

    @Data
    @Schema(description = "被征询人回复状态")
    public static class ConsultantVO implements Serializable {
        private static final long serialVersionUID = 1L;
        private Long userId;
        private Integer status; // 0待回复 1已回复 2已收回
        private String opinion;
    }
}

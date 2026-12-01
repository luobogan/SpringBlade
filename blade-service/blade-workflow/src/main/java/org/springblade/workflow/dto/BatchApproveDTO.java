package org.springblade.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量审批请求（既有规范 functionSet.multiSubmit）。
 */
@Data
@Schema(description = "批量审批请求")
public class BatchApproveDTO {

    @Schema(description = "待办任务ID集合")
    private List<Long> taskIds = new ArrayList<>();

    @Schema(description = "每条审批复用的意见/变量")
    private ApproveDTO approve;
}

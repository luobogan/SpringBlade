package org.springblade.workflow.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 超时历史重算报告（dry-run 预览与实际写入共用）。
 */
@Data
@Schema(description = "超时历史重算报告")
public class TimeoutRecalcReportVO {

    @Schema(description = "批次ID")
    private String batchId;

    @Schema(description = "是否 dry-run（只预览未落库）")
    private boolean dryRun;

    @Schema(description = "扫描到的任务总数")
    private int total;

    @Schema(description = "实际尝试重算的任务数")
    private int attempted;

    @Schema(description = "成功数")
    private int success;

    @Schema(description = "失败数")
    private int failed;

    @Schema(description = "跳过数（无规则/规则未变等）")
    private int skipped;

    @Schema(description = "失败明细")
    private List<String> failures = new ArrayList<>();

    /** 预览明细：每条 (engineTaskId, instId, nodeKey, oldDue, newDue) */
    private List<TimeoutRecalcItemVO> items = new ArrayList<>();

    @Schema(description = "说明信息")
    private String message;
}

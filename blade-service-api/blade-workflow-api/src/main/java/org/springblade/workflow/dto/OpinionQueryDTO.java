package org.springblade.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;

/**
 * 流转意见高级查询条件
 */
@Data
@Schema(description = "流转意见高级查询条件")
public class OpinionQueryDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "页签：all/atMe/main/sub/parallel")
    private String tab = "all";

    @Schema(description = "关键词：匹配意见正文、节点、操作人")
    private String keyword;

    @Schema(description = "操作人ID")
    private String operator;

    @Schema(description = "操作人姓名")
    private String operatorName;

    @Schema(description = "部门")
    private String dept;

    @Schema(description = "节点Key")
    private String nodeKey;

    @Schema(description = "开始时间 yyyy-MM-dd HH:mm:ss")
    private String startTime;

    @Schema(description = "结束时间 yyyy-MM-dd HH:mm:ss")
    private String endTime;

    @Schema(description = "页码，从1开始")
    private Integer current = 1;

    @Schema(description = "每页条数，最大100")
    private Integer size = 20;
}

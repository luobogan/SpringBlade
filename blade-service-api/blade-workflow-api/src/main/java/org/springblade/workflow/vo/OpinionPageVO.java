package org.springblade.workflow.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 流转意见分页结果
 */
@Data
@Schema(description = "流转意见分页结果")
public class OpinionPageVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "总条数")
    private Long total = 0L;

    @Schema(description = "当前页码")
    private Long current = 1L;

    @Schema(description = "每页条数")
    private Long size = 20L;

    @Schema(description = "当前页记录")
    private List<ApprovalLogVO> records = new ArrayList<>();
}

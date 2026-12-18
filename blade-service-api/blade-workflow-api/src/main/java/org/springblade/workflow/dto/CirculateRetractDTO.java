package org.springblade.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 抄送收回请求（对齐 E9 {@code POST /api/workflow/reqform/doBack}）。
 *
 * <p>一次可勾选多个抄送批次（batchId）批量收回；{@code opinion} 可选，缺省记「收回抄送」。</p>
 */
@Data
@Schema(description = "抄送收回请求")
public class CirculateRetractDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "流程实例ID")
    private Long instanceId;

    @Schema(description = "要收回的抄送批次ID集合")
    private List<String> batchIds;

    @Schema(description = "收回说明（可选）")
    private String opinion;
}

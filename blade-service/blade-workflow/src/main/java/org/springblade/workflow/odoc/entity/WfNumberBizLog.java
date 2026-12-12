package org.springblade.workflow.odoc.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 流程编号操作业务日志。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_number_biz_log")
@Schema(description = "流程编号操作日志")
public class WfNumberBizLog extends TenantEntity {

    private static final long serialVersionUID = 1L;

    @Schema(description = "操作类型：SEQ_SAVE/RESERVE_ADD/RESERVE_RELEASE/FORM_CHANGE")
    private String opType;

    @Schema(description = "业务类型：NUMBER_SEQ/NUMBER_RESERVED/NUMBER_FORM")
    private String bizType;

    @Schema(description = "业务ID")
    private String bizId;

    @Schema(description = "操作明细")
    private String detail;

    @Schema(description = "操作人ID")
    private Long operatorId;

    @Schema(description = "操作人姓名")
    private String operatorName;
}

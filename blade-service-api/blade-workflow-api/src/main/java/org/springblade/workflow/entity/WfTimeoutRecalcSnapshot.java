package org.springblade.workflow.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

import java.util.Date;

/**
 * 超时历史重算 before-image 快照（回滚依据）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_timeout_recalc_snapshot")
@Schema(description = "超时历史重算快照")
public class WfTimeoutRecalcSnapshot extends TenantEntity {

    private static final long serialVersionUID = 1L;
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;


    @Schema(description = "重算批次ID")
    private String batchId;

    @Schema(description = "流程定义ID")
    private Long defId;

    @Schema(description = "实例所钉流程定义ID")
    private String procDefId;

    @Schema(description = "流程实例ID")
    private Long instId;

    @Schema(description = "节点Key")
    private String nodeKey;

    @Schema(description = "引擎任务ID")
    private String engineTaskId;

    @Schema(description = "重算前 DUE_DATE_")
    private Date oldDueDate;

    @Schema(description = "重算后 DUE_DATE_")
    private Date newDueDate;

    @Schema(description = "重算前 TIMEOUT_HANDLED_")
    private Integer oldHandled;

    @Schema(description = "是否已回滚:0否 1是")
    private Integer restored;
}

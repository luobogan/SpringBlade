package org.springblade.workflow.supervise.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

import java.time.LocalDateTime;

/**
 * 流程督办「我的关注」（对应 E9 {@code workflow_attention}）。
 *
 * <p>E9 督办中心第 4 页签在「我作为督办人」的记录集内按本表再过滤
 * （{@code GetTreeCmd} tabid=3），即督办人把重点单标记为关注后快速筛出。
 * 与公文督办的关注语义互不干扰。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_workflow_attention")
@Schema(description = "流程督办我的关注")
public class WfWorkflowAttention extends TenantEntity {

	private static final long serialVersionUID = 1L;
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;


	@Schema(description = "流程实例ID（对应 E9 requestid）")
	private Long instId;

	@Schema(description = "关注人ID（对应 E9 userid）")
	private Long userId;

	@Schema(description = "用户类型：0内部 1外部（对应 E9 usertype）")
	private Integer userType;

	@Schema(description = "关注日期")
	private LocalDateTime operateDate;

	@Schema(description = "关注时间")
	private LocalDateTime operateTime;
}

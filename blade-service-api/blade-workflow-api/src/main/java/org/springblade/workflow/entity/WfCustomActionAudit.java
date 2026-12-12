package org.springblade.workflow.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 自定义接口动作审计日志。
 *
 * <p>每次在线源码提交 / 审核 / 驳回 / 清空 / 删除都留痕，记录操作人、时间与源码哈希。
 * 不保存源码全文，避免审计表膨胀；源码全文仍由 wf_custom_action 保存。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_custom_action_audit")
@Schema(description = "自定义接口动作审计日志")
public class WfCustomActionAudit extends TenantEntity {

    private static final long serialVersionUID = 1L;
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;


    @Schema(description = "动作ID")
    private Long actionId;

    @Schema(description = "接口动作标识")
    private String actionKey;

    @Schema(description = "接口动作名称")
    private String actionName;

    @Schema(description = "类全名")
    private String className;

    @Schema(description = "源码版本")
    private Long sourceVersion;

    @Schema(description = "源码 SHA-256 哈希（不存全文）")
    private String sourceHash;

    @Schema(description = "变更类型：SOURCE_SUBMIT / SOURCE_APPROVE / SOURCE_REJECT / SOURCE_CLEAR / DELETE")
    private String changeType;

    @Schema(description = "操作人ID")
    private Long operatorId;

    @Schema(description = "操作人账号")
    private String operatorName;

    @Schema(description = "说明（驳回原因等）")
    private String detail;
}

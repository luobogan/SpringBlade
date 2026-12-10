package org.springblade.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;

/**
 * 征询回复 / 征询转办请求（E9 consultReply / consultTransfer）。
 *
 * <p>对应 {@code POST /consult/{taskId}/reply} 与 {@code POST /consult/{taskId}/transfer}。
 * reply 时 assignee 忽略（回复人=当前登录人）；transfer 时 assignee 必填（新的被征询人）。</p>
 */
@Data
@Schema(description = "征询回复/征询转办请求")
public class ConsultReplyDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "回复意见（征询回复时必填，由 WfNodeSettingsUtil.signOpinionMustInputOperations 守门）")
    private String opinion;

    @Schema(description = "征询转办目标人（仅 /transfer 使用）")
    private Long assignee;

}

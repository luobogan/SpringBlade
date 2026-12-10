package org.springblade.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 意见征询发出请求（E9 consult / consultFb / consultNoFb）。
 *
 * <p>对应 {@code POST /consult/{taskId}}。needFeedback 对应 E9 成对菜单按钮
 * consultFb / consultNoFb 置隐藏域 needwfback=1/0 的语义。</p>
 */
@Data
@Schema(description = "意见征询发出请求")
public class ConsultDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "被征询人用户ID集合（前端选人弹窗多选，雪花ID按字符串传由 Jackson 解析为 Long）")
    private List<Long> assignees;

    @Schema(description = "征询意见")
    private String opinion;

    @Schema(description = "是否需要反馈（E9 needwfback）：true=consultFb，false=consultNoFb")
    private Boolean needFeedback;

}

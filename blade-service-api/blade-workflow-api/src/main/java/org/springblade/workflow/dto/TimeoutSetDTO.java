package org.springblade.workflow.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 办理期超时设置请求（E9 timeoutSet）。
 *
 * <p>对应 {@code POST /task/{id}/timeout}。实例级设置覆盖设计期 BPMN wf:timeout 规则，
 * 但<b>不写回设计期配置</b>——只改当前引擎任务的 {@code ACT_RU_TASK.DUE_DATE_}。</p>
 */
@Data
@Schema(description = "办理期超时设置请求")
public class TimeoutSetDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    @Schema(description = "新的到期时间（格式 yyyy-MM-dd HH:mm:ss）；为空表示清除超时")
    private Date dueTime;

    @Schema(description = "设置说明/审批意见")
    private String opinion;

}

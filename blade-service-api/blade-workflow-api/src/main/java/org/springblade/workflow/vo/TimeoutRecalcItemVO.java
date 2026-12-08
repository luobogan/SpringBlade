package org.springblade.workflow.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 超时历史重算预览明细条目。
 */
@Data
@Schema(description = "超时重算明细")
public class TimeoutRecalcItemVO {

    private String engineTaskId;
    private Long instId;
    private String nodeKey;
    private Date oldDueDate;
    private Date newDueDate;
    /** 规则来源：BPMN procDefId 或 旧单条配置 */
    private String ruleSource;
}

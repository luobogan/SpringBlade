package org.springblade.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springblade.core.mp.base.BaseEntity;

/** 跨租户交换审计日志（T5-1） */
@Data
@TableName("blade_tenant_exchange_log")
@Schema(description = "跨租户交换日志")
public class ExchangeLog extends BaseEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long recordId;
    private String step;
    private Integer fromStatus;
    private Integer toStatus;
    private Long operatorId;
    private String operatorType;
    private String source;
    private String traceId;
    private String detail;
    private String tenantId;
}

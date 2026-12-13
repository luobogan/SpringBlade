package org.springblade.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springblade.core.tenant.mp.TenantEntity;

/** 跨租户交换记录（T5-1） */
@Data
@TableName("blade_tenant_exchange_record")
@Schema(description = "跨租户交换记录")
public class ExchangeRecord extends TenantEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long agreementId;
    private String sourceTenant;
    private String targetTenant;
    private String resourceType;
    private String resourceRef;
    private String action;
    private Integer status;
    /** 投递后源ID→目标新ID映射（P5） */
    private String idMapping;
    private String payload;
    private String errorMsg;
    private Integer retryCount;
    private String traceId;
    private Long operatorId;
    private String operatorType;
    private String source;
}

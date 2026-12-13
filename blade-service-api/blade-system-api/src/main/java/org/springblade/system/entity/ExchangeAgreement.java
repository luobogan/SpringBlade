package org.springblade.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springblade.core.tenant.mp.TenantEntity;

/** 跨租户交换协议（T5-1） */
@Data
@TableName("blade_tenant_exchange_agreement")
@Schema(description = "跨租户交换协议")
public class ExchangeAgreement extends TenantEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String agreementNo;
    private String sourceTenant;
    private String targetTenant;
    private String resourceType;
    private String resourceRef;
    private String direction;
    private Integer status;
    private String idempotentKey;
    /** 审批流程实例ID（Flowable tenantExchangeApproval，P5） */
    private String approvalInstId;
    private String remark;
}

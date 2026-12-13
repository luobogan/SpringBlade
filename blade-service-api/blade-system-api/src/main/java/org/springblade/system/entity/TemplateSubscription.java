package org.springblade.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serial;
import org.springblade.core.tenant.mp.TenantEntity;
import java.time.LocalDateTime;

/**
 * 模板包订阅关系（T2-3）。
 */
@Data
@TableName("blade_template_subscription")
@Schema(description = "模板包订阅")
public class TemplateSubscription extends TenantEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long templateId;
    private String targetTenant;
    private String idMapping;
    private Integer status;
    private Integer overrideFlag;
    private String lastError;
}

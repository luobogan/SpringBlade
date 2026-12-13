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
 * 模板包版本（T2-3，主租户发布）。
 * ID 使用 Redis 按表发号（跨租户资源），以 String 传输避免精度丢失。
 */
@Data
@TableName("blade_template_package")
@Schema(description = "模板包版本")
public class TemplatePackage extends TenantEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;

    private String packageCode;
    private Integer version;
    private String packageName;
    private String description;
    private String content;
    private String sourceTenant;
    private Integer status;
    private LocalDateTime publishedAt;
}

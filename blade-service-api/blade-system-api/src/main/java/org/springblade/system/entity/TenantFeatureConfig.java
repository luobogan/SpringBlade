package org.springblade.system.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 租户级功能配置（T3-4）。
 */
@Data
@TableName("blade_tenant_feature_config")
@Schema(description = "租户级功能配置")
public class TenantFeatureConfig extends TenantEntity {

    private String configKey;
    private String configValue;
    private Integer version;
    private Integer grayRatio;
    private String remark;
}

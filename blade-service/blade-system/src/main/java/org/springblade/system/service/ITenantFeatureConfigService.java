package org.springblade.system.service;

import org.springblade.core.mp.base.BaseService;
import org.springblade.system.entity.TenantFeatureConfig;

/**
 * 租户级功能配置（T3-4）。
 */
public interface ITenantFeatureConfigService extends BaseService<TenantFeatureConfig> {

    /**
     * 读取配置值：优先租户专属 → 全局默认（tenant_id='*'）→ 兜底默认值。
     * 灰度：gray_ratio<100 时按 userId 取模决定返回新值还是上一版本值。
     */
    String getValue(String key, String tenantId, Long userId, String defaultValue);

    /** 设置配置（版本+1，写变更历史） */
    TenantFeatureConfig setValue(String key, String tenantId, String value, Integer grayRatio, String remark);

    /** 回滚到指定版本 */
    boolean rollback(String key, String tenantId, int targetVersion);
}

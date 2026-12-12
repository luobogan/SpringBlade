package org.springblade.common.cache;

import org.springblade.core.tool.utils.StringUtil;

/**
 * 统一租户 Redis key 构造（T3-1）。
 *
 * <p>所有业务缓存/锁/频道统一走这里，避免各模块手写前缀导致遗漏或重复拼接。
 * 格式：{@code {tenantId}:{category}:{key}}，与 {@link CacheNames#tenantKey} 兼容语义。</p>
 */
public final class TenantRedisKeys {

    private TenantRedisKeys() {
    }

    /** 业务缓存 key：{tenantId}:cache:{category}:{key} */
    public static String cache(String tenantId, String category, String key) {
        requireTenant(tenantId);
        return tenantId + ":cache:" + category + ":" + key;
    }

    /** 分布式锁 key：{tenantId}:lock:{name} */
    public static String lock(String tenantId, String name) {
        requireTenant(tenantId);
        return tenantId + ":lock:" + name;
    }

    /** 消息频道：message:{tenantId}:{name} */
    public static String channel(String tenantId, String name) {
        requireTenant(tenantId);
        return "message:" + tenantId + ":" + name;
    }

    private static void requireTenant(String tenantId) {
        if (StringUtil.isBlank(tenantId)) {
            throw new IllegalArgumentException("租户ID不能为空（Redis key 必须带租户前缀）");
        }
    }
}

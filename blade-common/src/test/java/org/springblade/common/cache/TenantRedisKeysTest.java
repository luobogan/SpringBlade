package org.springblade.common.cache;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** T3-1 租户 Redis key 单测 */
class TenantRedisKeysTest {

    @Test
    void cacheKey_format() {
        assertEquals("T1:cache:user:123", TenantRedisKeys.cache("T1", "user", "123"));
    }

    @Test
    void lockKey_format() {
        assertEquals("T1:lock:wfTimeout", TenantRedisKeys.lock("T1", "wfTimeout"));
    }

    @Test
    void channel_format() {
        assertEquals("message:T1:unread:123", TenantRedisKeys.channel("T1", "unread:123"));
    }

    @Test
    void blankTenant_rejected() {
        assertThrows(IllegalArgumentException.class, () -> TenantRedisKeys.cache("", "user", "1"));
        assertThrows(IllegalArgumentException.class, () -> TenantRedisKeys.lock(null, "x"));
        assertThrows(IllegalArgumentException.class, () -> TenantRedisKeys.channel(" ", "x"));
    }
}

package org.springblade.common.cache;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springblade.core.tenant.TenantUtil;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** T3-1 Spring Cache 租户 key serializer 单测 */
class TenantCacheKeySerializerTest {

    private final TenantRedisCacheConfig.TenantCacheKeySerializer serializer =
        new TenantRedisCacheConfig.TenantCacheKeySerializer();

    @AfterEach
    void clear() {
        TenantUtil.clearTenantId();
    }

    @Test
    void withTenant_prependsTenant() {
        TenantUtil.setTenantId("000000");
        String key = str(serializer.serialize("blade:sys::dept:names:34"));
        assertEquals("000000:blade:sys::dept:names:34", key);
    }

    @Test
    void withoutTenant_noPrefix() {
        TenantUtil.clearTenantId();
        String key = str(serializer.serialize("blade:auth::blade:captcha:abc"));
        assertEquals("blade:auth::blade:captcha:abc", key);
    }

    @Test
    void deserialize_stripsTenantPrefix() {
        assertEquals("blade:sys::dept:names:34",
            serializer.deserialize("000000:blade:sys::dept:names:34".getBytes(StandardCharsets.UTF_8)));
        assertEquals("blade:auth::blade:captcha:abc",
            serializer.deserialize("blade:auth::blade:captcha:abc".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void nullKey() {
        assertNull(serializer.serialize(null));
    }

    private static String str(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}

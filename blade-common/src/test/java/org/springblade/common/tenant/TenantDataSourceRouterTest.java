package org.springblade.common.tenant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** T4-1 数据源路由单测 */
class TenantDataSourceRouterTest {

    @Test
    void blankTenant_fallsBackToDefault() {
        assertEquals("default", TenantDataSourceRouter.resolve(null));
        assertEquals("default", TenantDataSourceRouter.resolve(""));
    }

    @Test
    void platformTenant_usesPlatformDs() {
        assertEquals("platform_ds", TenantDataSourceRouter.resolve("000000"));
        assertTrue(TenantDataSourceRouter.isDedicated("platform_ds"));
    }

    @Test
    void sharedTenant_usesDefault() {
        assertEquals("default", TenantDataSourceRouter.resolve("504270"));
        assertFalse(TenantDataSourceRouter.isDedicated("default"));
    }
}

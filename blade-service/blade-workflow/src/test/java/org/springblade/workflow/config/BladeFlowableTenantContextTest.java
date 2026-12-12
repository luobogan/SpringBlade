package org.springblade.workflow.config;

import org.junit.jupiter.api.Test;
import org.springblade.core.tenant.TenantUtil;

import static org.junit.jupiter.api.Assertions.*;

/** BLADE-PATCH §15.3-A: Flowable 租户桥接单测 */
class BladeFlowableTenantContextTest {

    @Test
    void setGetClearRoundTrip() {
        Thread t = new Thread(() -> {
            BladeFlowableTenantContext ctx = new BladeFlowableTenantContext();
            assertFalse(ctx.isTenantIdSet());
            ctx.setTenantId("T-ASYNC");
            assertEquals("T-ASYNC", ctx.getTenantId());
            assertTrue(ctx.isTenantIdSet());
            assertEquals("T-ASYNC", TenantUtil.getTenantId());
            ctx.clearTenantId();
            assertNull(ctx.getTenantId());
            assertFalse(ctx.isTenantIdSet());
        });
        t.start();
        try { t.join(); } catch (InterruptedException e) { fail(e.getMessage()); }
    }
}

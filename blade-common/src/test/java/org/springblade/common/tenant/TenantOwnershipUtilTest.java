package org.springblade.common.tenant;

import org.junit.jupiter.api.Test;
import org.springblade.core.tenant.TenantUtil;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T1-3 归属校验单元测试（仅验证不依赖登录会话的分支）。
 */
class TenantOwnershipUtilTest {

    @Test
    void blankResourceTenant_allowed() {
        // 全局资源（无 tenantId）允许访问，即便无登录上下文
        assertDoesNotThrow(() -> TenantOwnershipUtil.verify(null, "test:global"));
        assertDoesNotThrow(() -> TenantOwnershipUtil.verify("  ", "test:global"));
    }

    @Test
    void mismatchTenant_denied() {
        Thread t = new Thread(() -> TenantUtil.use("T1", () -> {
            assertThrows(TenantOwnershipUtil.TenantAccessDeniedException.class,
                () -> TenantOwnershipUtil.verify("T2", "test:read"));
            return null;
        }));
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(e.getMessage());
        }
    }

    @Test
    void sameTenant_allowed() {
        Thread t = new Thread(() -> TenantUtil.use("T1", () -> {
            assertDoesNotThrow(() -> TenantOwnershipUtil.verify("T1", "test:read"));
            return null;
        }));
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(e.getMessage());
        }
    }
}

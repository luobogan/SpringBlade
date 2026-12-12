package org.springblade.common.tenant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** T3-3 文件归属校验单测（不依赖登录会话的分支） */
class FileTenantGuardTest {

    @Test
    void globalFile_allowed() {
        assertDoesNotThrow(() -> FileTenantGuard.verify(null, "f1", "download"));
        assertDoesNotThrow(() -> FileTenantGuard.verify("", "f1", "preview"));
    }
}

package org.springblade.common.tenant;

import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.utils.SecureUtil;

/**
 * 文件归属租户校验（T3-3）。
 *
 * <p>用于所有按 fileId 下载/预览的端点：不能只凭 fileId 定位文件，
 * 必须校验文件所属 tenantId 与当前上下文一致（平台管理员可绕过并审计）。
 * 各业务模块（doc/mall/portal）的文件表不同，调用方读取自身实体的 tenantId 后传入本工具。</p>
 */
@Slf4j
public final class FileTenantGuard {

    private FileTenantGuard() {
    }

    /**
     * 校验文件归属；不匹配抛安全异常。
     *
     * @param fileTenantId 文件所属租户（从文件实体读取）
     * @param fileId       文件ID（审计用）
     * @param action       操作 download/preview
     */
    public static void verify(String fileTenantId, String fileId, String action) {
        if (fileTenantId == null || fileTenantId.isBlank()) {
            log.warn("[FileTenantGuard] 文件无归属租户，按全局文件放行. fileId={} action={}", fileId, action);
            return;
        }
        if (PlatformAdminUtil.isPlatformAdmin()) {
            PlatformAdminUtil.auditBypass("file:" + action, "fileId=" + fileId + " tenant=" + fileTenantId);
            return;
        }
        String current = SecureUtil.getTenantId();
        if (current == null || current.isBlank()) {
            log.warn("[FileTenantGuard][DENY] 无租户上下文访问文件. fileId={} action={}", fileId, action);
            throw new TenantOwnershipUtil.TenantAccessDeniedException("无权访问该文件");
        }
        if (!fileTenantId.equals(current)) {
            log.warn("[FileTenantGuard][DENY] 跨租户访问文件. fileId={} owner={} current={} action={}",
                fileId, fileTenantId, current, action);
            throw new TenantOwnershipUtil.TenantAccessDeniedException("无权访问其它租户的文件");
        }
    }
}

package org.springblade.workflow.config;

import org.flowable.common.engine.api.tenant.TenantContext;
import org.springblade.core.tenant.TenantUtil;

/**
 * BLADE-PATCH BEGIN — Flowable 租户上下文桥接（fork patch §15.3-A）
 *
 * <p>实现 Flowable 原生 SPI {@link TenantContext}，把引擎的 CurrentTenant 桥接到 Blade 的
 * {@link TenantUtil}。通过 {@code CurrentTenant.setTenantContext(this)} 在 FlowableConfig 注入。
 * 这样异步 job 里引擎的 tenant 与业务侧 Tenant-Id 同源，多 schema 路由/审计 TENANT_ID_ 一致。</p>
 *
 * <p>依赖 blade-starter-tenant 的 BLADE-PATCH（TenantUtil.setTenantId/clearTenantId）。</p>
 * BLADE-PATCH END
 */
public class BladeFlowableTenantContext implements TenantContext {

    @Override
    public String getTenantId() {
        return TenantUtil.getTenantId();
    }

    @Override
    public void setTenantId(String tenantId) {
        TenantUtil.setTenantId(tenantId);
    }

    @Override
    public void clearTenantId() {
        TenantUtil.clearTenantId();
    }

    @Override
    public boolean isTenantIdSet() {
        String id = TenantUtil.getTenantId();
        return id != null && !id.isBlank();
    }
}

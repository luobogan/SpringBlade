package org.springblade.workflow.config;

import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.ProcessEngine;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * 流程引擎路由提供者（T4-3）。
 *
 * <p>混合拓扑（对齐 E10 / 文档 §13）：
 * <ul>
 *   <li>SHARED 租户：共享单引擎 + ACT_* TENANT_ID_ 过滤（当前全部租户走此分支）；</li>
 *   <li>DEDICATED 租户：独立引擎 + 独立数据源（设计预留；本次未启用，
 *       若被请求则告警并回退共享引擎，避免误切库）。</li>
 * </ul>
 * 业务代码通过本 provider 获取引擎，未来分库无需改调用方。</p>
 */
@Slf4j
@Component
public class ProcessEngineProvider {

    private final ProcessEngine sharedEngine;

    // FlowableConfig 里 processEngineFactory(FactoryBean) 与 processEngine(产出 bean) 都会被
    // 当作 ProcessEngine 候选，必须用 @Qualifier 精确指定真正的引擎 bean。
    public ProcessEngineProvider(@Qualifier("processEngine") ProcessEngine sharedEngine) {
        this.sharedEngine = sharedEngine;
    }

    /** 按租户获取引擎（当前统一返回共享引擎） */
    public ProcessEngine engineFor(String tenantId) {
        String key = org.springblade.common.tenant.TenantDataSourceRouter.resolve(tenantId);
        if (org.springblade.common.tenant.TenantDataSourceRouter.isDedicated(key)) {
            log.warn("[ProcessEngineProvider] DEDICATED 租户独立引擎尚未启用（tenant={} ds={}），回退共享引擎", tenantId, key);
        }
        return sharedEngine;
    }

    /** 当前上下文租户的引擎 */
    public ProcessEngine currentEngine() {
        return engineFor(org.springblade.core.secure.utils.SecureUtil.getTenantId());
    }

    /** 共享引擎（供未改造成 provider 的旧代码使用） */
    public ProcessEngine shared() {
        return sharedEngine;
    }
}

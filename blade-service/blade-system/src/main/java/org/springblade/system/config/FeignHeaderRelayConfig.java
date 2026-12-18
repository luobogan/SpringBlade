package org.springblade.system.config;

import feign.RequestInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.cloud.header.BladeHttpHeadersContextHolder;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.core.tool.utils.WebUtil;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;

/**
 * blade-system 的 Feign 鉴权头透传（P1 遗漏补齐 / P5 跨租户投递必需）。
 *
 * <p>system 发出的 Feign 调用（如到 blade-workflow 启动审批、到 blade-formmode 投递数据）
 * 必须透传 Blade-Auth / Tenant-Id，否则下游 @PreAuth 会以「请求未授权」拒绝。</p>
 */
@Slf4j
@Configuration
public class FeignHeaderRelayConfig {

    private static final String[] RELAY_HEADERS = {
        "Blade-Auth", "Authorization", "X-Real-IP", "x-forwarded-for", "Tenant-Id"
    };

    @Bean
    public RequestInterceptor systemHeaderRelayInterceptor() {
        return template -> {
            HttpHeaders cached = BladeHttpHeadersContextHolder.get();
            if (cached != null && !cached.isEmpty()) {
                cached.forEach((key, values) -> values.forEach(v -> template.header(key, v)));
            }
            HttpServletRequest request = WebUtil.getRequest();
            if (request != null) {
                for (String name : RELAY_HEADERS) {
                    String value = request.getHeader(name);
                    if (StringUtil.isNotBlank(value)) {
                        template.header(name, value);
                    }
                }
            }
            // 显式租户上下文优先并替换已有 Tenant-Id（跨租户投递必须覆盖源请求头）
            String ctxTenant = org.springblade.common.tenant.TenantContext.getTenantId();
            if (StringUtil.isNotBlank(ctxTenant)) {
                template.removeHeader("Tenant-Id");
                template.removeHeader("tenant-id");
                template.header("Tenant-Id", ctxTenant);
            }
        };
    }
}

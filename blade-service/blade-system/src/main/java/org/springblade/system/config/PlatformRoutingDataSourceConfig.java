package org.springblade.system.config;

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;

/**
 * P4 物理分库 — 平台租户 000000 数据源路由（切流开关）。
 *
 * <p>默认关闭（{@code blade.tenant.platform-ds.enabled=false}），保持单库行为不变。
 * 显式开启后：用 {@link AbstractRoutingDataSource} 根据当前租户上下文路由——
 * <ul>
 *   <li>000000（平台租户）→ platform_ds（blade_platform 独立库）；</li>
 *   <li>其它租户 / 无上下文 → default（原 blade 库）。</li>
 * </ul>
 *
 * <p>切流前置：blade_platform 已完成全量迁移 + 双读校验一致（见
 * tenant-p4-cutover-drill-report.md）；回滚：把 enabled 改回 false 并重启服务。</p>
 */
@Slf4j
@Configuration
@ConditionalOnProperty(name = "blade.tenant.platform-ds.enabled", havingValue = "true")
public class PlatformRoutingDataSourceConfig {

	@Value("${blade.datasource.dev.url}")
	private String masterUrl;
	@Value("${blade.datasource.dev.username}")
	private String masterUsername;
	@Value("${blade.datasource.dev.password}")
	private String masterPassword;

	@Value("${blade.datasource.platform.url}")
	private String platformUrl;
	@Value("${blade.datasource.platform.username}")
	private String platformUsername;
	@Value("${blade.datasource.platform.password}")
	private String platformPassword;

	/** 平台租户数据源（Hikari，独立连接池） */
	@Bean("platformDataSource")
	public DataSource platformDataSource() {
		HikariDataSource ds = new HikariDataSource();
		ds.setPoolName("blade-platform-pool");
		ds.setJdbcUrl(platformUrl);
		ds.setUsername(platformUsername);
		ds.setPassword(platformPassword);
		ds.setDriverClassName("com.mysql.cj.jdbc.Driver");
		ds.setMaximumPoolSize(20);
		log.info("[PlatformDS] platform datasource configured: url={}", platformUrl);
		return ds;
	}

	/**
	 * 主路由数据源：覆盖 Spring Boot 自动配置的 DataSource（@Primary）。
	 * master 用原 spring.datasource 参数构造，platform_ds 用上面的 bean。
	 */
	@Bean("routingDataSource")
	@Primary
	public DataSource routingDataSource(@Qualifier("platformDataSource") DataSource platformDataSource) {
		HikariDataSource master = new HikariDataSource();
		master.setPoolName("blade-master-pool");
		master.setJdbcUrl(masterUrl);
		master.setUsername(masterUsername);
		master.setPassword(masterPassword);
		master.setDriverClassName("com.mysql.cj.jdbc.Driver");
		master.setMaximumPoolSize(50);

		AbstractRoutingDataSource routing = new AbstractRoutingDataSource() {
			@Override
			protected Object determineCurrentLookupKey() {
				String tenant = org.springblade.common.tenant.TenantContext.getTenantId();
				String key = org.springblade.common.tenant.TenantDataSourceRouter.currentDataSourceKey();
				String resolved = key == null ? "default" : key;
				// 切流验证/审计：记录租户→数据源决策（仅非 default 或 000000 时打印，避免刷屏）
				if (!"default".equals(resolved)) {
					log.info("[PlatformDS][route] tenant={} -> ds={}", tenant, resolved);
				}
				return resolved;
			}
		};
		Map<Object, Object> targets = new HashMap<>();
		targets.put("default", master);
		targets.put(org.springblade.common.tenant.TenantDataSourceRouter.PLATFORM_DATASOURCE, platformDataSource);
		routing.setTargetDataSources(targets);
		routing.setDefaultTargetDataSource(master);
		log.info("[PlatformDS] routing datasource active: default=blade, platform_ds=blade_platform");
		return routing;
	}
}

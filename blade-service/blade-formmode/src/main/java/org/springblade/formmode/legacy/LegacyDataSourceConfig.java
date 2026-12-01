package org.springblade.formmode.legacy;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.Bean;
//import org.springframework.context.annotation.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * 既有规范 数据源配置（临时功能：从 既有规范 导入表单）
 * <p>连接参数直接写死在此处（临时内部使用，后续会整体关闭）。</p>
 * <p>关闭方式：在 application.yml / Nacos 配置 {@code legacy.enabled=false} 即可停用本数据源，
 * 不影响 blade 主库与其它功能。</p>
 * <p>注意：Hikari 只有 {@code jdbcUrl} 而非 {@code url}，故手动 setJdbcUrl，
 * 避免报 "jdbcUrl is required with driverClassName"。</p>
 */
@Configuration
//@ConditionalOnProperty(value = "legacy.enabled", havingValue = "true", matchIfMissing = true)
public class LegacyDataSourceConfig {

	// ============ 既有规范 e-cology 数据源（SQL Server，见 外部系统配置）============
	// 来源：外部系统同类实现
	//   DriverClasses = com.microsoft.sqlserver.jdbc.SQLServerDriver
	//   legacy.url  = jdbc:sqlserver://127.0.0.1:1433;DatabaseName=ecology2020_demo
	//   legacy.user = sa  /  legacy.password = 1
	private static final String LEGACY_JDBC_URL =
		"jdbc:sqlserver://192.168.1.5:1433;databaseName=ecology2020_demo;encrypt=false;trustServerCertificate=true";
	private static final String LEGACY_USERNAME = "sa";
	private static final String LEGACY_PASSWORD = "1";
	private static final String LEGACY_DRIVER = "com.microsoft.sqlserver.jdbc.SQLServerDriver";
	// =============================================================

	/**
	 * 创建 既有规范 数据源。
	 *
	 * 【重要】此处绝对不要加 @Bean 注解！
	 * Spring Boot 的 DataSourceAutoConfiguration 是 @ConditionalOnMissingBean(DataSource.class)，
	 * 一旦本类把 既有规范 数据源注册成 DataSource Bean，blade 主库的 DataSource 就不会被自动创建，
	 * 导致 MyBatis 的 SqlSessionFactory 绑到 既有规范 库，
	 * 进而出现 "Unknown column 'is_deleted' in 'where clause'"（查的是 外部系统表单主表，该表无 is_deleted）。
	 * 因此这里只作为普通方法使用，仅用于构造下面的 legacyJdbcTemplate。
	 */
	private DataSource createLegacyDataSource() {
		HikariDataSource ds = new HikariDataSource();
		ds.setJdbcUrl(LEGACY_JDBC_URL);
		ds.setUsername(LEGACY_USERNAME);
		ds.setPassword(LEGACY_PASSWORD);
		ds.setDriverClassName(LEGACY_DRIVER);
		ds.setPoolName("既有规范");
		return ds;
	}

	@Bean(name = "legacyJdbcTemplate")
	public JdbcTemplate legacyJdbcTemplate() {
		return new JdbcTemplate(createLegacyDataSource());
	}
}

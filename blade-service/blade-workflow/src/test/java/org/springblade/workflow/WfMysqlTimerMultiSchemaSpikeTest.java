package org.springblade.workflow;

import org.flowable.common.engine.impl.cfg.multitenant.TenantInfoHolder;
import org.flowable.common.engine.impl.interceptor.CommandInterceptor;
import org.flowable.common.spring.SpringTransactionContextFactory;
import org.flowable.common.spring.SpringTransactionInterceptor;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.impl.cfg.multitenant.MultiSchemaMultiTenantProcessEngineConfiguration;
import org.flowable.job.service.impl.asyncexecutor.multitenant.ExecutorPerTenantAsyncExecutor;
import org.flowable.job.service.impl.asyncexecutor.multitenant.SharedExecutorServiceAsyncExecutor;
import org.flowable.job.service.impl.asyncexecutor.multitenant.TenantAwareAsyncExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import javax.sql.DataSource;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MySQL 多 schema + SpringTM 下 timer job 验证。
 *
 * <p>覆盖两种 TenantAwareAsyncExecutor：
 * ExecutorPerTenantAsyncExecutor 与 SharedExecutorServiceAsyncExecutor。</p>
 */
class WfMysqlTimerMultiSchemaSpikeTest {

	private static final String T1 = "T1";
	private static final String T2 = "T2";
	private static final String PROC_KEY = "mysqlTimerSpike";

	private static final String BPMN = """
		<?xml version="1.0" encoding="UTF-8"?>
		<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
		             xmlns:flowable="http://flowable.org/bpmn"
		             targetNamespace="http://springblade.workflow"
		             id="definitions_mysqlTimerSpike">
		  <process id="%s" name="MySQL Timer 验证" isExecutable="true">
		    <startEvent id="start" />
		    <sequenceFlow id="f1" sourceRef="start" targetRef="timer" />
		    <intermediateCatchEvent id="timer">
		      <timerEventDefinition><timeDuration>PT2S</timeDuration></timerEventDefinition>
		    </intermediateCatchEvent>
		    <sequenceFlow id="f2" sourceRef="timer" targetRef="task" />
		    <userTask id="task" name="定时后任务" flowable:assignee="1001" />
		    <sequenceFlow id="f3" sourceRef="task" targetRef="end" />
		    <endEvent id="end" />
		  </process>
		</definitions>
		""".formatted(PROC_KEY);

	@Test
	void timerJobsAcrossTwoMysqlSchemas() throws Exception {
		runMode("pertenant", false);
		runMode("shared", true);
	}

	private void runMode(String mode, boolean sharedExecutor) throws Exception {
		String dbT1 = "blade_wf_timer_t1_" + mode;
		String dbT2 = "blade_wf_timer_t2_" + mode;
		WfMySqlSchemaTestSupport.prepareDatabase(dbT1);
		WfMySqlSchemaTestSupport.prepareDatabase(dbT2);
		DataSource rawT1 = ds(dbT1);
		DataSource rawT2 = ds(dbT2);
		JdbcTemplate jdbcT1 = new JdbcTemplate(rawT1);
		JdbcTemplate jdbcT2 = new JdbcTemplate(rawT2);
		TestTenantInfoHolder holder = new TestTenantInfoHolder();
		holder.addTenant(T1);
		holder.addTenant(T2);
		RoutingTransactionManager txManager = new RoutingTransactionManager(holder);
		txManager.register(T1, new DataSourceTransactionManager(rawT1));
		txManager.register(T2, new DataSourceTransactionManager(rawT2));

		SpringMultiSchemaConfig config = new SpringMultiSchemaConfig(holder, txManager);
		config.setDatabaseType(MultiSchemaMultiTenantProcessEngineConfiguration.DATABASE_TYPE_MYSQL);
		config.setDatabaseSchemaUpdate(MultiSchemaMultiTenantProcessEngineConfiguration.DB_SCHEMA_UPDATE_FALSE);
		config.setAsyncExecutorActivate(false);
		config.setDisableIdmEngine(true);
		config.setDisableEventRegistry(true);
		TenantAwareAsyncExecutor executor = sharedExecutor
			? new SharedExecutorServiceAsyncExecutor(holder)
			: new ExecutorPerTenantAsyncExecutor(holder);
		config.setAsyncExecutor(executor);
		config.registerCatalog(T1, dbT1);
		config.registerCatalog(T2, dbT2);
		config.registerTenant(T1, new TransactionAwareDataSourceProxy(rawT1));
		config.registerTenant(T2, new TransactionAwareDataSourceProxy(rawT2));

		ProcessEngine engine = config.buildProcessEngine();
		try {
			holder.setCurrentTenantId(T1);
			deployAndStart(engine);
			holder.clearCurrentTenantId();
			holder.setCurrentTenantId(T2);
			deployAndStart(engine);
			holder.clearCurrentTenantId();

			assertThat(count(jdbcT1, "ACT_RU_TIMER_JOB")).isEqualTo(1);
			assertThat(count(jdbcT2, "ACT_RU_TIMER_JOB")).isEqualTo(1);

			config.getAsyncExecutor().start();

			await(mode + " T1 timer", () ->
				count(jdbcT1, "ACT_RU_TIMER_JOB") == 0 && count(jdbcT1, "ACT_RU_TASK") == 1);
			await(mode + " T2 timer", () ->
				count(jdbcT2, "ACT_RU_TIMER_JOB") == 0 && count(jdbcT2, "ACT_RU_TASK") == 1);
		} finally {
			holder.clearCurrentTenantId();
			engine.close();
		}
	}

	private void deployAndStart(ProcessEngine engine) {
		engine.getRepositoryService().createDeployment()
			.addString(PROC_KEY + ".bpmn20.xml", BPMN)
			.deploy();
		engine.getRuntimeService().startProcessInstanceByKey(PROC_KEY);
	}

	private DataSource ds(String database) {
		SimpleDriverDataSource ds = new SimpleDriverDataSource();
		ds.setDriverClass(com.mysql.cj.jdbc.Driver.class);
		ds.setUrl("jdbc:mysql://127.0.0.1:3306/" + database
			+ "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai");
		ds.setUsername("root");
		ds.setPassword("123456");
		return ds;
	}

	private int count(JdbcTemplate jdbc, String table) {
		Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
		return n == null ? 0 : n;
	}

	private void await(String label, BooleanSupplier condition) {
		long deadline = System.currentTimeMillis() + 40_000;
		while (System.currentTimeMillis() < deadline) {
			if (condition.getAsBoolean()) {
				return;
			}
			try {
				Thread.sleep(300);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError(label + " interrupted", e);
			}
		}
		throw new AssertionError(label + " timeout");
	}

	public static class SpringMultiSchemaConfig extends MultiSchemaMultiTenantProcessEngineConfiguration {
		private final PlatformTransactionManager transactionManager;
		private final java.util.Map<String, String> catalogByTenant = new java.util.HashMap<>();

		public SpringMultiSchemaConfig(TenantInfoHolder holder, PlatformTransactionManager transactionManager) {
			super(holder);
			this.transactionManager = transactionManager;
			setTransactionsExternallyManaged(true);
		}

		void registerCatalog(String tenantId, String catalog) {
			catalogByTenant.put(tenantId, catalog);
		}

		@Override
		protected void createTenantSchema(String tenantId) {
			String catalog = catalogByTenant.get(tenantId);
			if (catalog != null) {
				setDatabaseCatalog(catalog);
			}
			super.createTenantSchema(tenantId);
		}

		@Override
		public CommandInterceptor createTransactionInterceptor() {
			return new SpringTransactionInterceptor(transactionManager);
		}

		@Override
		public void initTransactionContextFactory() {
			if (transactionContextFactory == null) {
				transactionContextFactory = new SpringTransactionContextFactory(transactionManager);
			}
		}
	}

	private static class RoutingTransactionManager implements PlatformTransactionManager {
		private final TenantInfoHolder holder;
		private final java.util.Map<String, PlatformTransactionManager> managers = new java.util.HashMap<>();

		RoutingTransactionManager(TenantInfoHolder holder) {
			this.holder = holder;
		}

		void register(String tenantId, PlatformTransactionManager manager) {
			managers.put(tenantId, manager);
		}

		private PlatformTransactionManager current() {
			String tenantId = holder.getCurrentTenantId();
			PlatformTransactionManager manager = managers.get(tenantId);
			if (manager == null) {
				throw new IllegalStateException("No transaction manager for tenant " + tenantId);
			}
			return manager;
		}

		@Override
		public TransactionStatus getTransaction(TransactionDefinition definition) {
			return current().getTransaction(definition);
		}

		@Override
		public void commit(TransactionStatus status) {
			current().commit(status);
		}

		@Override
		public void rollback(TransactionStatus status) {
			current().rollback(status);
		}
	}

	private static class TestTenantInfoHolder implements TenantInfoHolder {
		private final Set<String> tenants = new HashSet<>();
		private final ThreadLocal<String> current = new ThreadLocal<>();

		void addTenant(String tenantId) {
			tenants.add(tenantId);
		}

		@Override
		public Collection<String> getAllTenants() {
			return tenants;
		}

		@Override
		public void setCurrentTenantId(String tenantId) {
			current.set(tenantId);
		}

		@Override
		public String getCurrentTenantId() {
			return current.get();
		}

		@Override
		public void clearCurrentTenantId() {
			current.remove();
		}
	}
}

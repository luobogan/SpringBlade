package org.springblade.workflow;

import org.flowable.common.engine.impl.cfg.multitenant.TenantInfoHolder;
import org.flowable.common.engine.impl.interceptor.CommandInterceptor;
import org.flowable.common.spring.SpringTransactionContextFactory;
import org.flowable.common.spring.SpringTransactionInterceptor;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.impl.cfg.multitenant.MultiSchemaMultiTenantProcessEngineConfiguration;
import org.flowable.job.service.impl.asyncexecutor.multitenant.ExecutorPerTenantAsyncExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MySQL + Spring 事务管理器下的多 schema Spike。
 *
 * <p>验证：一个 ProcessEngine、两个 MySQL schema、SpringTransactionInterceptor + TenantAwareDataSource。
 * 事务回滚时 ACT_* 与业务动作一起回滚；async job 在两个租户库中都能执行。</p>
 */
class WfMysqlMultiSchemaSpringTxSpikeTest {

	private static final String T1 = "T1";
	private static final String T2 = "T2";
	private static final String URL_T1 = "jdbc:mysql://127.0.0.1:3306/blade_wf_ms_t1_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai";
	private static final String URL_T2 = "jdbc:mysql://127.0.0.1:3306/blade_wf_ms_t2_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai";
	private static final String PROC_KEY = "mysqlTxSpike";

	private static final String BPMN = """
		<?xml version="1.0" encoding="UTF-8"?>
		<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
		             xmlns:flowable="http://flowable.org/bpmn"
		             targetNamespace="http://springblade.workflow"
		             id="definitions_mysqlTxSpike">
		  <process id="%s" name="MySQL事务验证" isExecutable="true">
		    <startEvent id="start" />
		    <userTask id="asyncTask" name="异步节点" flowable:async="true" flowable:assignee="1001" />
		    <endEvent id="end" />
		    <sequenceFlow id="f1" sourceRef="start" targetRef="asyncTask" />
		    <sequenceFlow id="f2" sourceRef="asyncTask" targetRef="end" />
		  </process>
		</definitions>
		""".formatted(PROC_KEY);

	@Test
	void mysqlMultiSchemaWithSpringTransactionManager() throws Exception {
		WfMySqlSchemaTestSupport.prepareDatabase("blade_wf_ms_t1_test");
		WfMySqlSchemaTestSupport.prepareDatabase("blade_wf_ms_t2_test");

		TestTenantInfoHolder holder = new TestTenantInfoHolder();
		holder.addTenant(T1);
		holder.addTenant(T2);

		DataSource rawT1 = ds(URL_T1);
		DataSource rawT2 = ds(URL_T2);
		RoutingTransactionManager txManager = new RoutingTransactionManager(holder);
		txManager.register(T1, new DataSourceTransactionManager(rawT1));
		txManager.register(T2, new DataSourceTransactionManager(rawT2));

		SpringMultiSchemaConfig config = new SpringMultiSchemaConfig(holder, txManager);
		config.setDatabaseType(MultiSchemaMultiTenantProcessEngineConfiguration.DATABASE_TYPE_MYSQL);
		config.setDatabaseSchemaUpdate(MultiSchemaMultiTenantProcessEngineConfiguration.DB_SCHEMA_UPDATE_FALSE);
		config.setAsyncExecutorActivate(false);
		config.setDisableIdmEngine(true);
		config.setDisableEventRegistry(true);
		config.setAsyncExecutor(new ExecutorPerTenantAsyncExecutor(holder));
		config.registerCatalog(T1, "blade_wf_ms_t1_test");
		config.registerCatalog(T2, "blade_wf_ms_t2_test");

		config.registerTenant(T1, new TransactionAwareDataSourceProxy(rawT1));
		config.registerTenant(T2, new TransactionAwareDataSourceProxy(rawT2));

		ProcessEngine engine = config.buildProcessEngine();
		TransactionTemplate tx = new TransactionTemplate(txManager);
		JdbcTemplate jdbcT1 = new JdbcTemplate(rawT1);
		JdbcTemplate jdbcT2 = new JdbcTemplate(rawT2);

		try {
			// 1) 事务回滚：T1 中部署 + 发起后立即抛异常，ACT_* 必须回滚
			holder.setCurrentTenantId(T1);
			try {
				tx.executeWithoutResult(status -> {
					deploy(engine, "mysqlTxSpikeRollback");
					start(engine, "mysqlTxSpikeRollback");
					throw new IllegalStateException("rollback test");
				});
			} catch (IllegalStateException ignored) {
				// expected
			} finally {
				holder.clearCurrentTenantId();
			}
			assertThat(count(jdbcT1, "ACT_HI_PROCINST")).isZero();
			assertThat(count(jdbcT1, "ACT_RU_JOB")).isZero();

			// 2) 正常提交：两个租户各部署并发起
			holder.setCurrentTenantId(T1);
			deploy(engine, "mysqlTxSpikeT1");
			start(engine, "mysqlTxSpikeT1");
			holder.clearCurrentTenantId();

			holder.setCurrentTenantId(T2);
			deploy(engine, "mysqlTxSpikeT2");
			start(engine, "mysqlTxSpikeT2");
			holder.clearCurrentTenantId();

			assertThat(count(jdbcT1, "ACT_RU_JOB")).isEqualTo(1);
			assertThat(count(jdbcT2, "ACT_RU_JOB")).isEqualTo(1);

			// 3) async executor 跨两个 MySQL schema 执行
			config.getAsyncExecutor().start();
			await("T1 async", () -> count(jdbcT1, "ACT_RU_JOB") == 0 && count(jdbcT1, "ACT_RU_TASK") == 1);
			await("T2 async", () -> count(jdbcT2, "ACT_RU_JOB") == 0 && count(jdbcT2, "ACT_RU_TASK") == 1);

			assertThat(count(jdbcT1, "ACT_RU_TASK")).isEqualTo(1);
			assertThat(count(jdbcT2, "ACT_RU_TASK")).isEqualTo(1);
		} finally {
			holder.clearCurrentTenantId();
			engine.close();
		}
	}

	private void deploy(ProcessEngine engine, String key) {
		engine.getRepositoryService().createDeployment()
			.addString(key + ".bpmn20.xml", BPMN.replace("mysqlTxSpike", key))
			.deploy();
	}

	private void start(ProcessEngine engine, String key) {
		engine.getRuntimeService().startProcessInstanceByKey(key);
	}

	private DataSource ds(String url) {
		SimpleDriverDataSource ds = new SimpleDriverDataSource();
		ds.setDriverClass(com.mysql.cj.jdbc.Driver.class);
		ds.setUrl(url);
		ds.setUsername("root");
		ds.setPassword("123456");
		return ds;
	}

	private int count(JdbcTemplate jdbc, String table) {
		Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
		return n == null ? 0 : n;
	}

	private void await(String label, BooleanSupplier condition) {
		long deadline = System.currentTimeMillis() + 20_000;
		while (System.currentTimeMillis() < deadline) {
			if (condition.getAsBoolean()) {
				return;
			}
			try {
				Thread.sleep(200);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError(label + " interrupted", e);
			}
		}
		throw new AssertionError(label + " timeout");
	}

	/** 给 MultiSchema 配置接上 Spring 事务语义；不要用裸 StandaloneMybatisTransactionContext。 */
	public static class SpringMultiSchemaConfig extends MultiSchemaMultiTenantProcessEngineConfiguration {
		private final PlatformTransactionManager transactionManager;
		private final java.util.Map<String, String> catalogByTenant = new java.util.HashMap<>();

		public SpringMultiSchemaConfig(TenantInfoHolder tenantInfoHolder, PlatformTransactionManager transactionManager) {
			super(tenantInfoHolder);
			this.transactionManager = transactionManager;
			setTransactionsExternallyManaged(true);
		}

		void registerCatalog(String tenantId, String catalog) {
			catalogByTenant.put(tenantId, catalog);
		}

		PlatformTransactionManager transactionManager() {
			return transactionManager;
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

	/** 按当前租户委派到对应库的 DataSourceTransactionManager。 */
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

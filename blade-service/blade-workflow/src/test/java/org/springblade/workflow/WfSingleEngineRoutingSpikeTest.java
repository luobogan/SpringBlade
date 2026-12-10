package org.springblade.workflow;

import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 单引擎 + 动态数据源路由的负面验证。
 *
 * <p>结论验证：Flowable async executor 的线程不会自动携带业务侧的 TenantContext。
 * 默认路由到 T1 时，只会执行 T1 库中的 job；T2 库中的 job 会滞留，不会自动执行。
 * 因此 Dedicated 租户不应采用“单 ProcessEngine + 动态数据源路由”。</p>
 */
class WfSingleEngineRoutingSpikeTest {

	private static final String PROC_KEY = "routingSpike";
	private static final String T1 = "T1";
	private static final String T2 = "T2";
	private static final String DB_T1 = "jdbc:h2:mem:wf_route_t1;DB_CLOSE_DELAY=-1";
	private static final String DB_T2 = "jdbc:h2:mem:wf_route_t2;DB_CLOSE_DELAY=-1";

	private static final ThreadLocal<String> ROUTE = new ThreadLocal<>();

	private static final String BPMN = """
		<?xml version="1.0" encoding="UTF-8"?>
		<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
		             xmlns:flowable="http://flowable.org/bpmn"
		             targetNamespace="http://springblade.workflow"
		             id="definitions_routingSpike">
		  <process id="%s" name="单引擎路由验证" isExecutable="true">
		    <startEvent id="start" />
		    <userTask id="asyncTask" name="异步节点" flowable:async="true" flowable:assignee="1001" />
		    <endEvent id="end" />
		    <sequenceFlow id="f1" sourceRef="start" targetRef="asyncTask" />
		    <sequenceFlow id="f2" sourceRef="asyncTask" targetRef="end" />
		  </process>
		</definitions>
		""".formatted(PROC_KEY);

	@Test
	void singleEngineRoutingCannotRunBothTenantJobs() {
		// 先分别建好两个独立库的 ACT_* schema
		buildSchemaEngine("schemaInitT1", DB_T1).close();
		buildSchemaEngine("schemaInitT2", DB_T2).close();

		DataSource t1 = ds(DB_T1);
		DataSource t2 = ds(DB_T2);
		RoutingDataSource routing = new RoutingDataSource(t1, t2);

		StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
		cfg.setEngineName("routingEngine");
		cfg.setDataSource(routing);
		cfg.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_FALSE);
		cfg.setAsyncExecutorActivate(false);
		ProcessEngine engine = cfg.buildProcessEngine();
		JdbcTemplate jdbc1 = new JdbcTemplate(t1);
		JdbcTemplate jdbc2 = new JdbcTemplate(t2);

		try {
			RepositoryService repositoryService = engine.getRepositoryService();
			RuntimeService runtimeService = engine.getRuntimeService();

			ROUTE.set(T1);
			deploy(repositoryService, T1);
			start(runtimeService, T1);

			ROUTE.set(T2);
			deploy(repositoryService, T2);
			start(runtimeService, T2);

			ROUTE.remove();

			assertThat(count(jdbc1, "ACT_RU_JOB", T1)).isEqualTo(1);
			assertThat(count(jdbc2, "ACT_RU_JOB", T2)).isEqualTo(1);

			// async executor 线程没有 TenantContext，默认路由到 T1
			cfg.getAsyncExecutor().start();

			long deadline = System.currentTimeMillis() + 10_000;
			while (System.currentTimeMillis() < deadline
				&& count(jdbc1, "ACT_RU_JOB", T1) > 0) {
				sleep(100);
			}

			// 负面验证断言：默认库 T1 的 job 被执行，T2 的 job 滞留
			assertThat(count(jdbc1, "ACT_RU_JOB", T1)).isZero();
			assertThat(count(jdbc1, "ACT_RU_TASK", T1)).isEqualTo(1);
			assertThat(count(jdbc2, "ACT_RU_JOB", T2)).isEqualTo(1);
			assertThat(count(jdbc2, "ACT_RU_TASK", T2)).isZero();
		} finally {
			ROUTE.remove();
			engine.close();
		}
	}

	private ProcessEngine buildSchemaEngine(String name, String jdbcUrl) {
		StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
		cfg.setEngineName(name);
		cfg.setJdbcDriver("org.h2.Driver");
		cfg.setJdbcUrl(jdbcUrl);
		cfg.setJdbcUsername("sa");
		cfg.setJdbcPassword("");
		cfg.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
		cfg.setAsyncExecutorActivate(false);
		return cfg.buildProcessEngine();
	}

	private void deploy(RepositoryService repositoryService, String tenantId) {
		repositoryService.createDeployment()
			.addString(PROC_KEY + "-" + tenantId + ".bpmn20.xml", BPMN)
			.tenantId(tenantId)
			.deploy();
	}

	private void start(RuntimeService runtimeService, String tenantId) {
		runtimeService.startProcessInstanceByKeyAndTenantId(PROC_KEY, new HashMap<>(), tenantId);
	}

	private DataSource ds(String jdbcUrl) {
		SimpleDriverDataSource ds = new SimpleDriverDataSource();
		ds.setDriverClass(org.h2.Driver.class);
		ds.setUrl(jdbcUrl);
		ds.setUsername("sa");
		ds.setPassword("");
		return ds;
	}

	private int count(JdbcTemplate jdbc, String table, String tenantId) {
		Integer n = jdbc.queryForObject(
			"SELECT COUNT(*) FROM " + table + " WHERE TENANT_ID_=?", Integer.class, tenantId);
		return n == null ? 0 : n;
	}

	private void sleep(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError("sleep interrupted", e);
		}
	}

	private static class RoutingDataSource extends AbstractRoutingDataSource {
		private final DataSource t1;
		private final DataSource t2;

		RoutingDataSource(DataSource t1, DataSource t2) {
			this.t1 = t1;
			this.t2 = t2;
			Map<Object, Object> targets = new HashMap<>();
			targets.put(T1, t1);
			targets.put(T2, t2);
			setTargetDataSources(targets);
			setDefaultTargetDataSource(t1);
			afterPropertiesSet();
		}

		@Override
		protected Object determineCurrentLookupKey() {
			String key = ROUTE.get();
			return key == null ? T1 : key;
		}
	}
}

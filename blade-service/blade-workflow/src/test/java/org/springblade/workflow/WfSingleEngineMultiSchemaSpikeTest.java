package org.springblade.workflow;

import org.flowable.common.engine.impl.cfg.multitenant.TenantInfoHolder;
import org.flowable.job.service.impl.asyncexecutor.multitenant.TenantAwareAsyncExecutor;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.impl.cfg.multitenant.MultiSchemaMultiTenantProcessEngineConfiguration;
import org.flowable.job.service.impl.asyncexecutor.multitenant.ExecutorPerTenantAsyncExecutor;
import org.flowable.job.service.impl.asyncexecutor.multitenant.SharedExecutorServiceAsyncExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import javax.sql.DataSource;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 单 ProcessEngine + 多 schema 的正面验证。
 *
 * <p>使用 Flowable 原生 MultiSchemaMultiTenantProcessEngineConfiguration，
 * 分别以 ExecutorPerTenantAsyncExecutor 和 SharedExecutorServiceAsyncExecutor 运行同一个流程，
 * 验证 async job 在两个租户库都能被 acquire 并执行。</p>
 */
class WfSingleEngineMultiSchemaSpikeTest {

	private static final String PROC_KEY = "multiSchemaSpike";
	private static final String T1 = "T1";
	private static final String T2 = "T2";

	private static final String BPMN = """
		<?xml version="1.0" encoding="UTF-8"?>
		<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
		             xmlns:flowable="http://flowable.org/bpmn"
		             targetNamespace="http://springblade.workflow"
		             id="definitions_multiSchemaSpike">
		  <process id="%s" name="单引擎多 schema 验证" isExecutable="true">
		    <startEvent id="start" />
		    <userTask id="asyncTask" name="异步节点" flowable:async="true" flowable:assignee="1001" />
		    <endEvent id="end" />
		    <sequenceFlow id="f1" sourceRef="start" targetRef="asyncTask" />
		    <sequenceFlow id="f2" sourceRef="asyncTask" targetRef="end" />
		  </process>
		</definitions>
		""".formatted(PROC_KEY);

	@Test
	void singleEngineMultiSchemaAcquiresBothTenantJobs() {
		runMode("executorPerTenant", false);
		runMode("sharedExecutor", true);
	}

	private void runMode(String mode, boolean sharedExecutor) {
		String dbT1 = "jdbc:h2:mem:wf_ms_t1_" + mode + ";DB_CLOSE_DELAY=-1";
		String dbT2 = "jdbc:h2:mem:wf_ms_t2_" + mode + ";DB_CLOSE_DELAY=-1";
		DataSource dsT1 = ds(dbT1);
		DataSource dsT2 = ds(dbT2);
		JdbcTemplate jdbcT1 = new JdbcTemplate(dsT1);
		JdbcTemplate jdbcT2 = new JdbcTemplate(dsT2);
		TestTenantInfoHolder holder = new TestTenantInfoHolder();

		MultiSchemaMultiTenantProcessEngineConfiguration config =
			new MultiSchemaMultiTenantProcessEngineConfiguration(holder);
		config.setDatabaseType(MultiSchemaMultiTenantProcessEngineConfiguration.DATABASE_TYPE_H2);
		config.setDatabaseSchemaUpdate(MultiSchemaMultiTenantProcessEngineConfiguration.DB_SCHEMA_UPDATE_DROP_CREATE);
		config.setAsyncExecutorActivate(false);
		config.setDisableIdmEngine(true);
		config.setDisableEventRegistry(true);
		TenantAwareAsyncExecutor asyncExecutor = sharedExecutor
			? new SharedExecutorServiceAsyncExecutor(holder)
			: new ExecutorPerTenantAsyncExecutor(holder);
		config.setAsyncExecutor(asyncExecutor);

		holder.addTenant(T1);
		holder.addTenant(T2);
		config.registerTenant(T1, dsT1);
		config.registerTenant(T2, dsT2);

		ProcessEngine engine = config.buildProcessEngine();
		try {
			holder.setCurrentTenantId(T1);
			deploy(engine);
			engine.getRuntimeService().startProcessInstanceByKey(PROC_KEY);
			holder.clearCurrentTenantId();

			holder.setCurrentTenantId(T2);
			deploy(engine);
			engine.getRuntimeService().startProcessInstanceByKey(PROC_KEY);
			holder.clearCurrentTenantId();

			assertThat(count(jdbcT1, "ACT_RU_JOB")).isEqualTo(1);
			assertThat(count(jdbcT2, "ACT_RU_JOB")).isEqualTo(1);

			config.getAsyncExecutor().start();

			await(mode + " T1 job", () -> count(jdbcT1, "ACT_RU_JOB") == 0 && count(jdbcT1, "ACT_RU_TASK") == 1);
			await(mode + " T2 job", () -> count(jdbcT2, "ACT_RU_JOB") == 0 && count(jdbcT2, "ACT_RU_TASK") == 1);

			assertThat(count(jdbcT1, "ACT_RU_TASK")).isEqualTo(1);
			assertThat(count(jdbcT2, "ACT_RU_TASK")).isEqualTo(1);
		} finally {
			holder.clearCurrentTenantId();
			engine.close();
		}
	}

	private void deploy(ProcessEngine engine) {
		engine.getRepositoryService().createDeployment()
			.addString(PROC_KEY + ".bpmn20.xml", BPMN)
			.deploy();
	}

	private DataSource ds(String jdbcUrl) {
		SimpleDriverDataSource ds = new SimpleDriverDataSource();
		ds.setDriverClass(org.h2.Driver.class);
		ds.setUrl(jdbcUrl);
		ds.setUsername("sa");
		ds.setPassword("");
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

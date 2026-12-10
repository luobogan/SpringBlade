package org.springblade.workflow;

import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

import java.util.HashMap;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 双引擎双库租户隔离 Spike。
 *
 * <p>验证 DEDICATED 租户推荐方案：不同租户使用独立 ProcessEngine + 独立 H2 库。
 * 两个引擎部署相同 procKey/version，但 tenantId 不同；断言流程定义、实例、异步 job、任务
 * 均落在各自库的 TENANT_ID_ 下，且跨租户查询为 0。</p>
 */
class WfMultiEngineTenantSpikeTest {

	private static final String PROC_KEY = "tenantSpike";
	private static final String T1 = "T1";
	private static final String T2 = "T2";
	private static final String DB_T1 = "jdbc:h2:mem:wf_spike_t1;DB_CLOSE_DELAY=-1";
	private static final String DB_T2 = "jdbc:h2:mem:wf_spike_t2;DB_CLOSE_DELAY=-1";

	private static final String BPMN = """
		<?xml version="1.0" encoding="UTF-8"?>
		<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
		             xmlns:flowable="http://flowable.org/bpmn"
		             targetNamespace="http://springblade.workflow"
		             id="definitions_tenantSpike">
		  <process id="%s" name="双引擎租户隔离" isExecutable="true">
		    <startEvent id="start" />
		    <userTask id="asyncTask" name="异步节点" flowable:async="true" flowable:assignee="1001" />
		    <endEvent id="end" />
		    <sequenceFlow id="f1" sourceRef="start" targetRef="asyncTask" />
		    <sequenceFlow id="f2" sourceRef="asyncTask" targetRef="end" />
		  </process>
		</definitions>
		""".formatted(PROC_KEY);

	@Test
	void dualEngineDualDbTenantIsolation() {
		StandaloneInMemProcessEngineConfiguration cfg1 = buildConfig("spikeEngineT1", DB_T1);
		StandaloneInMemProcessEngineConfiguration cfg2 = buildConfig("spikeEngineT2", DB_T2);
		ProcessEngine e1 = cfg1.buildProcessEngine();
		ProcessEngine e2 = cfg2.buildProcessEngine();
		JdbcTemplate jdbc1 = jdbc(DB_T1);
		JdbcTemplate jdbc2 = jdbc(DB_T2);

		try {
			deploy(e1.getRepositoryService(), T1);
			deploy(e2.getRepositoryService(), T2);

			// 相同 procKey/version 在两个引擎中各自独立，且 tenantId 正确
			assertThat(e1.getRepositoryService().createProcessDefinitionQuery()
				.processDefinitionTenantId(T1).count()).isEqualTo(1);
			assertThat(e1.getRepositoryService().createProcessDefinitionQuery()
				.processDefinitionTenantId(T2).count()).isZero();
			assertThat(e2.getRepositoryService().createProcessDefinitionQuery()
				.processDefinitionTenantId(T2).count()).isEqualTo(1);
			assertThat(e2.getRepositoryService().createProcessDefinitionQuery()
				.processDefinitionTenantId(T1).count()).isZero();

			start(e1.getRuntimeService(), T1);
			start(e2.getRuntimeService(), T2);

			assertThat(e1.getRuntimeService().createProcessInstanceQuery()
				.processInstanceTenantId(T1).count()).isEqualTo(1);
			assertThat(e2.getRuntimeService().createProcessInstanceQuery()
				.processInstanceTenantId(T2).count()).isEqualTo(1);
			assertThat(count(jdbc1, "ACT_HI_PROCINST", T1)).isEqualTo(1);
			assertThat(count(jdbc2, "ACT_HI_PROCINST", T2)).isEqualTo(1);

			// 异步 userTask 应各自产生一条 job，且 TENANT_ID_ 正确
			List<Job> jobs1 = e1.getManagementService().createJobQuery().list();
			List<Job> jobs2 = e2.getManagementService().createJobQuery().list();
			assertThat(jobs1).hasSize(1);
			assertThat(jobs2).hasSize(1);
			assertThat(count(jdbc1, "ACT_RU_JOB", T1)).isEqualTo(1);
			assertThat(count(jdbc2, "ACT_RU_JOB", T2)).isEqualTo(1);

			// 启动真实 async executor，由引擎线程执行 job（不再手工 executeJob）
			cfg1.getAsyncExecutor().start();
			cfg2.getAsyncExecutor().start();

			await("T1 async job executed", () ->
				count(jdbc1, "ACT_RU_JOB", T1) == 0 && count(jdbc1, "ACT_RU_TASK", T1) == 1);
			await("T2 async job executed", () ->
				count(jdbc2, "ACT_RU_JOB", T2) == 0 && count(jdbc2, "ACT_RU_TASK", T2) == 1);

			assertThat(count(jdbc1, "ACT_RU_TASK", T1)).isEqualTo(1);
			assertThat(count(jdbc2, "ACT_RU_TASK", T2)).isEqualTo(1);
			assertThat(count(jdbc1, "ACT_RU_TASK", T2)).isZero();
			assertThat(count(jdbc2, "ACT_RU_TASK", T1)).isZero();
		} finally {
			e1.close();
			e2.close();
		}
	}

	private StandaloneInMemProcessEngineConfiguration buildConfig(String name, String jdbcUrl) {
		StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
		cfg.setEngineName(name);
		cfg.setJdbcDriver("org.h2.Driver");
		cfg.setJdbcUrl(jdbcUrl);
		cfg.setJdbcUsername("sa");
		cfg.setJdbcPassword("");
		cfg.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
		cfg.setAsyncExecutorActivate(false);
		return cfg;
	}

	private void await(String label, BooleanSupplier condition) {
		long deadline = System.currentTimeMillis() + 15_000;
		while (System.currentTimeMillis() < deadline) {
			if (condition.getAsBoolean()) {
				return;
			}
			try {
				Thread.sleep(100);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new AssertionError(label + " interrupted", e);
			}
		}
		throw new AssertionError(label + " timeout");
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

	private JdbcTemplate jdbc(String jdbcUrl) {
		SimpleDriverDataSource ds = new SimpleDriverDataSource();
		ds.setDriverClass(org.h2.Driver.class);
		ds.setUrl(jdbcUrl);
		ds.setUsername("sa");
		ds.setPassword("");
		return new JdbcTemplate(ds);
	}

	private int count(JdbcTemplate jdbc, String table, String tenantId) {
		Integer n = jdbc.queryForObject(
			"SELECT COUNT(*) FROM " + table + " WHERE TENANT_ID_=?", Integer.class, tenantId);
		return n == null ? 0 : n;
	}
}

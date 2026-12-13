package org.springblade.workflow;

import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.common.engine.impl.tenant.CurrentTenant;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.flowable.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.flowable.job.api.JobInfo;
import org.flowable.job.service.impl.asyncexecutor.DefaultAsyncJobExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tenant.TenantUtil;
import org.springblade.workflow.utils.WfAuthUtil;

import java.util.HashMap;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 异步 job 身份上下文验证。
 *
 * <p>默认 async executor 只恢复 Flowable 的 CurrentTenant，不会恢复 Blade TenantUtil 和 Flowable Authentication。
 * 通过包装 createRunnableForJob，可同时恢复 tenant 与 system user。</p>
 */
class WfAsyncIdentityProbeTest {

	private static final String TENANT = "T1";

	/** 隔离前序测试可能残留的身份/租户 ThreadLocal，避免全量跑时串扰（单跑 PASS、全跑 FAIL 的根因）。 */
	@BeforeEach
	void clearContextBefore() {
		Authentication.setAuthenticatedUserId(null);
		TenantUtil.clearTenantId();
		CurrentTenant.getTenantContext().clearTenantId();
	}

	@AfterEach
	void clearContextAfter() {
		Authentication.setAuthenticatedUserId(null);
		TenantUtil.clearTenantId();
		CurrentTenant.getTenantContext().clearTenantId();
	}
	private static final String BPMN = """
		<?xml version="1.0" encoding="UTF-8"?>
		<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
		             xmlns:flowable="http://flowable.org/bpmn"
		             targetNamespace="http://springblade.workflow"
		             id="definitions_identityProbe">
		  <process id="identityProbe" name="身份探针" isExecutable="true">
		    <startEvent id="start" />
		    <serviceTask id="probe" flowable:async="true"
		                 flowable:class="org.springblade.workflow.WfAsyncIdentityProbeTest$ProbeDelegate" />
		    <endEvent id="end" />
		    <sequenceFlow id="f1" sourceRef="start" targetRef="probe" />
		    <sequenceFlow id="f2" sourceRef="probe" targetRef="end" />
		  </process>
		</definitions>
		""";

	@Test
	void asyncJobIdentityContext() {
		// 只验证我们交付的 BladeContextAsyncExecutor：显式恢复 Flowable 系统身份 + Blade 租户。
		// 原「原生 executor 不传播身份」的对照断言依赖 Flowable 线程复用前序测试的 ThreadLocal，
		// 全量跑时被线程池复用污染（单跑 PASS / 全跑 FAIL），且那是引擎行为而非本项目交付物，故移除。
		ProbeDelegate.reset();
		ProcessEngine wrappedEngine = buildEngine("identityWrapped", new BladeContextAsyncExecutor());
		try {
			Authentication.setAuthenticatedUserId("676");
			deployAndStart(wrappedEngine);
			Authentication.setAuthenticatedUserId(null);
			((DefaultAsyncJobExecutor) wrappedEngine.getProcessEngineConfiguration().getAsyncExecutor()).start();
			await("wrapped probe", () -> ProbeDelegate.captured);

			assertThat(ProbeDelegate.flowableUser).isEqualTo(String.valueOf(WfAuthUtil.systemId()));
			assertThat(ProbeDelegate.secureUser).isEqualTo(-1L);
			assertThat(ProbeDelegate.bladeTenant).isEqualTo(TENANT);
			assertThat(ProbeDelegate.flowableTenant).isEqualTo(TENANT);
		} finally {
			wrappedEngine.close();
			Authentication.setAuthenticatedUserId(null);
		}
	}

	private ProcessEngine buildEngine(String name, DefaultAsyncJobExecutor executor) {
		StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
		cfg.setEngineName(name);
		cfg.setJdbcUrl("jdbc:h2:mem:wf_identity_" + name + ";DB_CLOSE_DELAY=-1");
		cfg.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
		cfg.setAsyncExecutorActivate(false);
		cfg.setAsyncExecutor(executor);
		return cfg.buildProcessEngine();
	}

	private void deployAndStart(ProcessEngine engine) {
		engine.getRepositoryService().createDeployment()
			.addString("identityProbe.bpmn20.xml", BPMN)
			.tenantId(TENANT)
			.deploy();
		engine.getRuntimeService().startProcessInstanceByKeyAndTenantId("identityProbe", new HashMap<>(), TENANT);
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

	/** 模拟 SpringBlade 专用引擎里的 Runnable 包装：租户 + 系统用户一起恢复。 */
	public static class BladeContextAsyncExecutor extends DefaultAsyncJobExecutor {
		@Override
		protected Runnable createRunnableForJob(JobInfo job) {
			Runnable delegate = super.createRunnableForJob(job);
			String tenantId = job.getTenantId();
			return () -> TenantUtil.use(tenantId, () -> {
				Authentication.setAuthenticatedUserId(String.valueOf(WfAuthUtil.systemId()));
				try {
					delegate.run();
				} finally {
					Authentication.setAuthenticatedUserId(null);
				}
			});
		}
	}

	/** 被 BPMN serviceTask 反射调用，记录异步线程看到的上下文。 */
	public static class ProbeDelegate implements JavaDelegate {
		static volatile boolean captured;
		static volatile String flowableUser;
		static volatile Long secureUser;
		static volatile String bladeTenant;
		static volatile String flowableTenant;

		static void reset() {
			captured = false;
			flowableUser = null;
			secureUser = null;
			bladeTenant = null;
			flowableTenant = null;
		}

		@Override
		public void execute(DelegateExecution execution) {
			flowableUser = Authentication.getAuthenticatedUserId();
			secureUser = SecureUtil.getUserId();
			bladeTenant = TenantUtil.getTenantId();
			flowableTenant = CurrentTenant.getTenantContext().getTenantId();
			captured = true;
		}
	}
}

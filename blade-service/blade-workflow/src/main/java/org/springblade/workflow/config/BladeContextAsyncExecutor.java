package org.springblade.workflow.config;

import lombok.extern.slf4j.Slf4j;
import org.flowable.common.engine.impl.identity.Authentication;
import org.flowable.job.api.JobInfo;
import org.flowable.job.service.impl.asyncexecutor.DefaultAsyncJobExecutor;
import org.springblade.core.tenant.TenantUtil;

/**
 * BLADE-PATCH BEGIN §15.4 / 决策 B — 异步用户身份恢复
 *
 * <p>Flowable 异步 job 执行时没有登录会话：SecureUtil.getUserId()=-1。
 * 本 executor 在每个 job 执行前恢复 Blade 租户上下文 + Flowable 审计用户：</p>
 * <ul>
 *   <li>租户：job.getTenantId()（缺失则 fail-closed 拒绝执行并告警，不落到默认租户）；</li>
 *   <li>操作人：默认系统身份 0（与 WfAuthUtil.SYSTEM 一致）；
 *       {@link #resolveOperatorId(JobInfo)} 为 B2「用户异步继承真实操作人」的扩展点，
 *       当前返回系统身份，符合文档「缺失 operator 上下文降级为 0 + 审计标记」口径。</li>
 * </ul>
 *
 * <p>装配：FlowableConfig 在 asyncExecutorEnabled=true 时 setAsyncExecutor(new ...)。
 * 当前项目默认 AsyncExecutor=false（S3 timer 轮询模式），本类为启用异步时的必备设施。</p>
 * BLADE-PATCH END
 */
@Slf4j
public class BladeContextAsyncExecutor extends DefaultAsyncJobExecutor {

    /** 系统身份（与 WfAuthUtil.SYSTEM 一致） */
    public static final String SYSTEM_OPERATOR_ID = "0";

    @Override
    protected Runnable createRunnableForJob(JobInfo job) {
        Runnable delegate = super.createRunnableForJob(job);
        final String tenantId = job.getTenantId();
        final String operatorId = resolveOperatorId(job);
        // fail-closed：异步 job 缺租户上下文必须暴露，禁止静默落到 000000 掩盖问题。
        // Flowable 会将抛异常的 job 按失败策略处理（重试/死信），由运维按日志定位 tenantId 缺失根因。
        if (tenantId == null || tenantId.isBlank()) {
            log.error("[BladeAsync] job={} 缺少 tenantId，拒绝在默认租户执行（fail-closed）", job.getId());
            return () -> { throw new IllegalStateException(
                "异步 job 缺少 tenantId，拒绝执行: jobId=" + job.getId()); };
        }
        return () -> TenantUtil.use(tenantId, () -> {
            String previous = Authentication.getAuthenticatedUserId();
            Authentication.setAuthenticatedUserId(operatorId);
            try {
                delegate.run();
            } finally {
                Authentication.setAuthenticatedUserId(previous);
                log.debug("[BladeAsync] job={} tenant={} operator={} done", job.getId(), tenantId, operatorId);
            }
        });
    }

    /**
     * B2 扩展点：用户触发的异步返回真实 operatorId；系统异步返回 0。
     * 当前统一返回 0（文档 §21.2 决策 B：系统异步 operator=0，是既定身份规则非兜底）；
     * 接入 async_operator_id 流程变量后在此覆写。
     */
    protected String resolveOperatorId(JobInfo job) {
        return SYSTEM_OPERATOR_ID;
    }
}

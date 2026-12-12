# P1 租户上下文统一 — 实施记录

> 日期：2026-12-10
> 依据：改造方案 P1（T1-1 ~ T1-4）
> 状态：核心链路已改，编译/单测/多租户测试通过；未覆盖点见 §5

## T1-1 TenantContext / SYSTEM 语义

**新增**（blade-common）：
- `org.springblade.common.tenant.TenantContext`：`getTenantId/requireTenantId(fail-closed)/isSystem/runAs/runAsSystem`，SYSTEM=`000000`
- `blade-common/pom.xml` 增 `blade-starter-tenant` 依赖
- 单测 `TenantContextTest` 5/5 PASS

**网关**（`blade-gateway/.../AuthFilter.java:88+`）：
- JWT 解析后从 claim `tenant_id` 注入 `Tenant-Id` 请求头，**覆盖客户端可伪造值**
- JWT 缺 tenant_id → 401 拒绝

## T1-2 全链路透传

- 两个 `FeignHeaderRelayConfig`（workflow / formmode）：RELAY_HEADERS 增 `Tenant-Id`；异步/同步两分支均用 `TenantContext.getTenantId()` 兜底覆盖
- `WfDeadLetterJobScanner.pushNotice`：从 job 的 `TENANT_ID_` 分组，逐组 `TenantContext.runAs(tenantId, ...)` 发送告警；清除硬编码 `000000`
- `DeadLetterJobVO` 增 `tenantId` 字段，`ProcessServiceImpl.listDeadLetterJobs()` 从 `Job.getTenantId()` 填充

## T1-3 管理员绕过权限化 + 归属校验

**新增**（blade-common）：
- `PlatformAdminUtil`：`isPlatformAdmin()` = 系统租户 + `SecureUtil.isAdministrator()`（role 码 `administrator`，非 roleName 字符串包含）；`hasPlatformRole(roleId)` 精确匹配；`auditBypass()` 审计
- `TenantOwnershipUtil.verify(resourceTenantId, action)`：不匹配抛 `TenantAccessDeniedException`；平台管理员绕过写审计

**改动**：
- `TenantController.isSuperAdmin()` 改用 `PlatformAdminUtil.isPlatformAdmin()`
- `WfDefinitionController.detail()` 加归属校验（403 返回）
- 单测 `TenantOwnershipUtilTest` 3/3 PASS

**未改上游**：`blade-tool/.../AdminTenantUtil` 仍是旧语义（roleName 字符串包含）。项目自身只有 starter 内部使用它，业务侧已改用 `PlatformAdminUtil`；后续上游升级对齐。

## T1-4 Flowable 租户过滤加固

- `WfTaskActReader.appendActTenant/appendWfTenant`：无租户从 warn+跳过改为 `requireTenantId()` **fail-closed**
- `WfTaskActReader.findEngineTaskIdByBizId`：两条 ACT 按 ID 查询补 `TENANT_ID_ = ?`
- `WfWriteHelper.syncCommentToEngine`：调用处用实例 `tenantId` 显式 `runAs` 包裹
- `IProcessService.startInstance` 增带 tenantId 重载 → `runtimeService.startProcessInstanceByKeyAndTenantId(procKey, bizKey, vars, tenantId)`；调用方 `WfInstanceServiceImpl` 传 `def.getTenantId()`

**验证**：`WfMultiTenantIsolationTest` 4/4 + `WfAsyncIdentityProbeTest` 1/1 PASS

## 5. 未覆盖点（后续任务）

- 其余按 ID 查询 Controller（约 15 处）尚未逐一加 `TenantOwnershipUtil.verify`，本次只落地 `WfDefinitionController.detail` 作为范式；可通过批量改造 P1 后续迭代完成。
- `WfTimerJobScanner/WfTimeoutJob/WfDriftReconciler/EsignCompensateJob` 仍是全局 ACT 扫描，无租户来源；需在 P4 物理分库时结合数据源路由统一处理。
- Redis pub/sub `message:unread:{userId}` 缺租户前缀 → T3-1
- 异步线程 TTL 透传：项目当前无 `@Async`/线程池，Flowable job executor 的租户恢复由 fork patch + T4-3 承担。
- 全局异常映射：本次用 Controller 内 `catch → R.fail(403)` 而非全局Advice，后续可统一。

## 6. 回归结果

- blade-common / blade-workflow / blade-formmode / blade-system / blade-gateway 编译 BUILD SUCCESS
- blade-common 8 项单测 PASS
- workflow 多租户测试 5/5 PASS
- 前端 vitest 71/71 PASS

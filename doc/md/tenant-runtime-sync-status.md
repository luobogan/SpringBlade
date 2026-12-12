# T0-3 运行时同步核查结果

> 日期：2026-12-10
> 依据：`SpringBlade三层多租户体系-改造方案.md` §23.2
> 口径：Flowable patch 假设已在别处存在，本任务只做定位/验证/同步

## 1. Nacos 运行配置（已修复）

**核查前**：运行配置 `blade.yaml` 的 tenant 段只有：

```yaml
tenant:
  column: tenant_id
  tables:
    - blade_notice
```

缺少 `auto: true`、仓库模板新增的 10 张手动表、以及 `exclude-tables` 8 张全局共享表。
即文档 §22 的全局表配置**未发布到运行时**，`TopMenuSetting`/`TenantPackage`（继承 `TenantEntity`）会被租户插件过滤，全局配置只对单租户可见。

**处理**：
- 备份原配置：`backup_defid_reset/nacos_blade_yaml_before.json`
- 用仓库模板 `doc/nacos/blade.yaml` 的 tenant 段替换运行配置对应段，其余运行配置（IP/密钥等）保持不动
- 通过 Nacos v3 admin API 发布：`POST /nacos/v3/admin/cs/config`

**验证**：运行配置 `hasExclude=true / hasAuto=true / hasDict=true`，长度 8184。

## 2. Flowable fork jar（已定位，patch 不在本工作区）

**核查结果**：
- `D:\project\mavenLib\org\flowable\flowable-engine-common\8.1.0-SNAPSHOT\flowable-engine-common-8.1.0-SNAPSHOT.jar`（2026-12-10 18:21）为原生 Flowable 8.1.0.3
- `~/.m2/.../flowable-engine-common-8.1.0-SNAPSHOT.jar` 同为原生
- `flowable-engine` 源码工作树无 `BLADE-PATCH` 标记，仅 `main` 分支
- `DbSqlSessionFactory.createDbSqlSession()` 仍是原生实现
- `TenantAwareDataSource` / `ExecuteAsyncRunnable` 在 jar 中存在但无 patch 标记

结论：符合用户口径「patch 在别处」——本工作区只有原生 jar，patch jar 位于其它机器/仓库，尚未同步到本运行环境。

**处理**：
- 修正 `doc/md/install-flowable.ps1`：过期路径 `D:\workproject\...` → `D:\project\...`，`$localRepo` 改为参数（默认 `D:\project\mavenLib`）
- 新增 `-VerifyPatch` 开关：检查 `DbSqlSessionFactory` / `TenantAwareDataSource` / `ExecuteAsyncRunnable` 三个 class 是否含 `BLADE-PATCH` 标记
- 执行 `-VerifyPatch` 输出 `STOCK`，确认当前本地仓库未同步 patch

**后续依赖**：拿到 patch jar 后，执行
`.\install-flowable.ps1 -Force -Repo <patch源码路径> -LocalRepo D:\project\mavenLib`
并用 `-VerifyPatch` 确认三处均为 `PATCHED`，再重建 blade-workflow。

## 3. 运行服务状态

- workflow 8111 健康（UP），使用原生引擎 8.1.0.3，schema 已自动升级到 8.1.0.3
- auth 8100 健康，网关 200
- `WfTestLog.@TableId(AUTO)` 等代码改动已随重建生效（[历史验证记录]）

## 4. 待办（不在本次核查范围）

- [ ] 其它环境（test/prod）的 Nacos 配置与 `exclude-tables` 发布
- [ ] 其它环境 `tenant_id` 补齐与 ID 重编号迁移
- [ ] Flowable fork 分支/tag/CI 治理（upstream/blade 双分支）
- [ ] patch jar 从「别处」同步到本工作区并验证
- [ ] 生产级迁移/回滚演练

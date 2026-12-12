# P4 物理分库 — 灰度切流 Checklist

> 日期：2026-12-10
> 依据：改造方案 §12-18 / P4（T4-0 ~ T4-4）
> 状态：基础设施就绪；**本次不实际切流**（全部业务租户 SHARED）

## T4-0 决策（已确认）

| 决策项 | 结论 |
|---|---|
| DEDICATED 名单 | 先全部 SHARED，名单后续通过 `blade_tenant.data_mode` 配置 |
| 物理形态 | 按 E10 对齐：**独立数据库实例**（`datasource_key` 抽象，可指向独立实例） |
| 平台租户 | 000000 规划为 PLATFORM → `platform_ds`（独立），本次不实际切 |
| 服务部署 | 共享部署，代码层路由（TenantDataSourceRouter / ProcessEngineProvider） |

## T4-1 ~ T4-3 已落地（基础设施）

- `blade_tenant_datasource` 注册表（default / platform_ds 预注册，密码只存引用键）
- `TenantDataSourceRouter`：SHARED→default、PLATFORM→platform_ds、DEDICATED→tenant_{id}（未启用回退 default）
- `TenantDataSourceDecision`：动态表原生 SQL 的数据源决策钩子（当前 no-op）
- `ProcessEngineProvider`：SHARED 返回共享引擎，DEDICATED 预留（未启用告警+回退）
- 全部有单测覆盖（blade-common 16 项、workflow provider 1 项）

## T4-4 切流前置 Checklist（未来执行时逐项勾选）

### 阶段 0：准备
- [ ] 目标独立实例创建库 + 用户 + 权限（密码通过 Nacos 密文/环境变量注入）
- [ ] `blade_tenant_datasource` 注册 DEDICATED 数据源（status=1）
- [ ] `blade_tenant.data_mode='DEDICATED'` + `datasource_key` 配置到目标租户
- [ ] Nacos 配置发布（platform_ds 等）并验证服务读取到

### 阶段 1：全量迁移
- [ ] 源库停写入窗口 or 开启 CDC 增量同步
- [ ] 全量导出租户数据（按 tenant_id 过滤），导入目标库
- [ ] 迁移前后执行 `v_tenant_migration_rowcount` / `v_tenant_migration_act_rowcount` 对比行数与 max_id
- [ ] checksum 校验（关键表按主键排序的聚合 hash）
- [ ] schema 版本记录（`act_ge_property` 与业务表版本）

### 阶段 2：双读验证（不切流）
- [ ] 应用配置双读模式：读源库 + 目标库，比对结果
- [ ] 抽样：流程待办/历史/表单数据/附件 10 组对比一致
- [ ] 异步 job：目标库执行 timer/async，TENANT_ID_ 正确

### 阶段 3：灰度切流
- [ ] 1% 用户 → 观察 24h（错误率/延迟/数据一致性）
- [ ] 单租户 → 观察 72h
- [ ] 批量租户分批切换，每批验证校验视图
- [ ] 全程保留源库只读不删

### 阶段 4：回滚（任意阶段可执行）
- [ ] 开关：把 `blade_tenant.data_mode` 改回 SHARED 或 `datasource_key` 指回 default
- [ ] Nacos 配置回滚 + 服务重启（或配置刷新）
- [ ] 验证请求回到源库、无数据丢失
- [ ] 目标库保留（不删），待问题定位

## 风险与红线

- **禁止**在切流期间执行跨库事务（源库 + 目标库同时写）——代码层已通过 router 保证单请求单库。
- **禁止**用裸 id 做跨租户定位——P1 已加归属校验/全局 ID（A2+A3）。
- 切流失败优先回滚开关，不要在目标库反向补数据。
- 平台租户 000000 的 platform_ds 切流须单独窗口，影响所有租户登录/菜单（全局表）。

## 校验脚本

- `doc/sql/migration/V2026.12.10_008__tenant_migration_verify_helper.sql`（已执行，建好两个视图）
- 用法：`SELECT * FROM v_tenant_migration_rowcount WHERE tenant_id='xxx' ORDER BY tbl;`（源/目标库各执行一次对比）

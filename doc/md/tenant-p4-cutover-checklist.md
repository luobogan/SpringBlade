# P4 物理分库 — 灰度切流 Checklist

> 日期：2026-12-10（初稿）/ 2026-12-13（实际切流）
> 依据：改造方案 §12-18 / P4（T4-0 ~ T4-4）
> 状态：**2026-12-13 已将平台租户 000000 切至 platform_ds（blade_platform 独立库）**；其余业务租户仍 SHARED（blade）。见文末「实际切流记录」。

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

## 实际切流记录（2026-12-13）

### 前置（已完成）
- 停写入窗口：切流期间全部后端服务停止，源库无新写入。
- 平台库 `blade_platform` 按 `blade` 全量重建（清空 345 表后按 `migrate_platform_data.sql` 重导）。
  - 修复：演练库原缺 5 列（`approval_inst_id`/`status`/`is_deleted`/`id_mapping`/`create_user`，均为本次会话新增的交换中心字段），已补。
  - 备份：`backup_defid_reset/blade_platform_before_cutover_*.sql`（11M）。
- 双读校验：`V2026.12.11_001__platform_cutover_verify.sql` 在两库输出**逐行一致**
  （blade_user 527/max710、blade_dept 63、blade_role 19、blade_post 65、wf_process_definition 6、
  act_hi_procinst 39、blade_menu 428、blade_dict 41、blade_role_menu 707）。
  - 口径说明：租户表按 `tenant_id='000000'` 过滤，其它租户数据仍留源库；全局表全量一致。

### 切流实现
- 新增 `PlatformRoutingDataSourceConfig`（blade-system）：`@ConditionalOnProperty(name=blade.tenant.platform-ds.enabled, havingValue=true)`。
  - `AbstractRoutingDataSource`：000000 → `platform_ds`（Hikari→blade_platform），其它/无上下文 → `default`（blade）。
  - `@Primary` 覆盖 Spring Boot 自动配置 DataSource，MyBatis/JdbcTemplate 透明路由。
- Nacos `blade-dev.yaml` 新增 `blade.datasource.platform.{url,username,password}` + `blade.tenant.platform-ds.enabled=true`。
- 附带修复：`ExchangeServiceImpl` 的 ObjectMapper 改为静态单例（原构造注入在无 ObjectMapper bean 时导致启动失败）。

### 生效验证（铁证）
- 启动日志：`[PlatformDS] routing datasource active: default=blade, platform_ds=blade_platform`。
- 运行日志：`[PlatformDS][route] tenant=000000 -> ds=platform_ds`（调用 feature API 触发）。
- 其它租户（如 504270）无 dedicated 路由日志 → 走 default（blade），符合预期。

### 回滚（任意时刻可执行）
1. Nacos 控制台把 `blade-dev.yaml` 的 `blade.tenant.platform-ds.enabled` 改为 `false`（或删除该键）。
2. 重启 blade-system（条件 bean 不装配 → 回到 Spring Boot 默认数据源 = blade）。
3. 验证：`GET /actuator/health` 200；调用任一业务接口无 `PlatformDS` 路由日志即为回到单库。
4. 数据无需回滚——切流期间 platform 库未写入（如需回补切流后新写入，用源库为准）。

### 登录链路闭环验证（2026-12-13，切流后复核）
- 之前担心的「登录报用户名或密码错误」经排查**与切流无关**：
  - 后端 `/token` 端点（注意不是 `/oauth/token`）用前端 SM2 公钥 `04ac02fe...` / 私钥 `00ac7fde...` 配对正确，
    前端 `Crypto.encryptPassword` 输出经后端 `SM2Util.decrypt` 可正常还原 `ant.design`。
  - 之前 Playwright 登录失败是前端 dev server 未运行 / 登录页未加载完所致，非后端问题。
- 实测：`POST /token`（grantType=captcha, tenantId=000000）→ 200 + accessToken（user_id=676/admin）。
- 带该 token 调 `/user/list`（Tenant-Id=000000）→ 200 返回正常用户数据，system 日志 `[PlatformDS][route] tenant=000000 -> ds=platform_ds`。
- **标记法铁证**：仅在 `blade_platform.blade_user` 把 yty 的 name 改为「袁婷煜[PLATFORM-MARK]」（源库 blade 不变），
  经 API 读回得到带标记值 → 证明 000000 请求确实读 platform 库；验证后已恢复。
- 结论：切流后登录 + 业务读取全链路正常，租户改造闭环完成。

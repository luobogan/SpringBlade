# SpringBlade 三层多租户体系改造方案

> 日期：2026-12-09  
> 状态：方案稿 + dev 验证记录；Flowable fork patch、Spike 测试、tenant_id 补齐、dev ID 重编号已落地；**生产策略、运行服务部署、Nacos 发布、CI/分支治理仍待处理**  
> 参照：`springBlade/doc/md/多租户.md`（泛微 E10 多租户机制）  
> 目标：把当前「共享库 + `tenant_id` 行级隔离」升级为「物理层 / 逻辑层 / 中间件层」三层多租户体系。

---

## 1. 结论

咱们系统当前已经具备 E10 文档中的**行级逻辑隔离**能力，但不具备完整的三层体系。

当前形态：

```text
JWT / Tenant-Id 头
  → SecureUtil.getTenantId()
  → MyBatis-Plus 租户插件自动追加 tenant_id
  → Flowable 按 tenantId 部署 / 显式 TENANT_ID_ 过滤
  → 少量缓存 / 消息频道租户前缀
```

目标形态：

```text
请求
  → 网关 / 鉴权解析租户
  → TenantContext（ThreadLocal + 异步 / Feign / MQ 透传）
  → DataSourceRouter（共享库 / 专属库）
  → MyBatis 租户插件（共享库内 tenant_id 过滤）
  → Flowable 租户路由（ACT_* TENANT_ID_）
  → Redis / MQ / OSS 租户隔离
  → 应用层菜单 / 按钮 / 数据范围 / 跨租户访问策略校验
```

一句话：**先补齐上下文与隔离基线，再做租户树和中间件，最后做物理分库。**

---

## 2. 现状核对

### 2.1 已具备

| 能力 | 证据 |
|---|---|
| JWT 携带租户 | `blade-auth/.../TokenUtil.java:67` 写入 `tenant_id` |
| 后端读取租户 | `WfAuthUtil.java:58` 使用 `SecureUtil.getTenantId()` |
| MyBatis 租户插件 | Nacos `blade.yaml`：`tenant.column=tenant_id`、`auto=true` |
| 租户字段覆盖 | dev 库 337 张表中 251 张有 `tenant_id` |
| Flowable 租户部署 | `ProcessServiceImpl.deployProcess(procKey, tenantId, xml)` |
| Flowable 隔离测试 | `WfMultiTenantIsolationTest` V19/V20 |
| Redis key 前缀 | `CacheNames.tenantKey(tenantId, ...)` |
| 消息频道前缀 | `RedisMessageRealtimePublisher` 使用 `tenantId + sessionId` |

### 2.2 缺失

| 文档能力 | 当前状态 |
|---|---|
| 物理分库 / 大客户独立库 | 没有，当前单库 |
| 表级 / schema 级隔离 | 没有，主要是共享表 + `tenant_id` |
| 主租户-子租户树 | `blade_tenant` 没有 `parent_id/path/level` |
| 模板下发 / 资源共享 | 没有统一发布包机制 |
| 跨租户数据交换中心 | 没有 |
| 文件独立目录 / 桶 | OSS 配置 `tenant-mode: false` |
| 统一缓存 / MQ 租户隔离框架 | 目前散落在业务代码里 |

### 2.3 当前数据形态

- `blade_tenant`：10 个租户
- `blade_user`：526 个用户在 `000000`，其余 9 个租户各 1~3 人
- `wf_process_definition`：当前都在 `000000`

结论：系统**支持多租户**，但实际业务数据仍集中在默认租户。

---

## 3. 目标架构

### 3.1 三层定义

| 层 | 目标 | 实现方式 |
|---|---|---|
| 物理层 | 大客户数据彻底隔离 | 共享库 + 专属库 / schema，动态数据源路由 |
| 逻辑层 | 共享库内租户互不串数据 | `tenant_id` 行级过滤，Flowable `TENANT_ID_` |
| 中间件层 | 缓存 / 消息 / 文件不串租户 | Redis key 前缀、MQ header、OSS 路径 / bucket |

### 3.2 请求 funnel

1. **租户识别**：从 JWT / `Tenant-Id` / 域名解析租户
2. **上下文注入**：写入 `TenantContext`，贯穿线程、异步、Feign、MQ
3. **数据路由**：按租户模式选择共享库或专属库
4. **SQL / 引擎过滤**：共享库内追加 `tenant_id`，Flowable 追加 `TENANT_ID_`
5. **权限校验**：校验用户是否属于该租户，以及菜单、按钮、数据范围权限
6. **跨租户校验**：默认禁止，只有交换中心 / 平台管理员白名单可跨

---

## 4. 分层改造设计

### 4.1 租户上下文统一

当前直接用 `SecureUtil.getTenantId()`，改造为统一入口：

```text
TenantContext
  - getTenantId()
  - requireTenantId()
  - runAs(tenantId, runnable)
  - clear()
```

要求：

- HTTP 请求进入时自动设置
- Feign 调用透传 `Tenant-Id`
- 异步线程池使用 `TransmittableThreadLocal`
- MQ 消费从消息头恢复租户
- 定时任务必须显式指定租户
- 无上下文默认拒绝，不允许悄悄落到 `000000`
- `runAs` 必须写审计日志

### 4.2 数据源路由

租户分两种模式：

```text
SHARED    中小租户：共享库 + tenant_id
DEDICATED 大客户：独立库 / schema
PLATFORM  平台租户：交换中心、全局配置
```

新增路由组件：

```text
TenantDataSourceRouter
  - determineDataSourceKey(tenantId)
  - 读取 blade_tenant_datasource
  - SHARED -> default
  - DEDICATED -> tenant_xxx
  - PLATFORM -> platform_ds
```

注意：

- `ACT_*` 表也要走同一路由
- `formtable_main_*` 动态业务表按 `workflow_bill.table_name` 解析后也要走租户数据源
- 数据源密码加密存放，不直接写明文 YAML
- 切流前做双读校验

### 4.3 逻辑隔离加固

把表分为三类：

| 类型 | 规则 |
|---|---|
| 租户表 | 必须有 `tenant_id`，自动过滤 |
| 全局表 | 明确 `@TenantIgnore` / 配置 ignore，如字典、菜单模板、产品包 |
| 引擎表 | 如 `ACT_*`，不走 MyBatis 插件，必须手工显式过滤 |

必须补的测试：

- 两租户同流程 key、同用户、同待办，互不越权可见
- 所有 `ACT_RU_TASK / ACT_HI_PROCINST` 列表接口带 `TENANT_ID_`
- 后台任务无租户上下文时不能查业务数据
- 全局表不被错误过滤
- 租户管理员不能查兄弟租户数据

### 4.4 Redis / MQ / OSS

Redis：

- RedisTemplate key serializer 统一加 `{tenantId}:`
- 大客户可选独立 Redis DB / cluster
- 防止业务代码重复拼租户前缀

MQ：

- 消息头强制携带 `tenantId`
- consumer 启动时校验 header 租户与消费上下文
- 跨租户消息必须经交换中心

OSS：

- `tenant-mode: true`
- 路径：`tenant/{tenantId}/yyyy/MM/dd/...`
- 大客户独立 bucket
- 下载 URL 必须带租户校验，不能只靠文件 ID

### 4.5 租户树与资源共享

`blade_tenant` 扩展：

| 字段 | 说明 |
|---|---|
| `parent_id` | 父租户 |
| `tenant_path` | `/root/child/grandchild/` |
| `tenant_level` | 层级 |
| `tenant_type` | ROOT / SUB / PLATFORM |
| `data_mode` | SHARED / DEDICATED |
| `datasource_key` | 专属库路由键 |
| `status` | 启用 / 停用 / 归档 |

资源共享采用“发布包”：

```text
主租户配置模板
  → 生成版本包
  → 子租户订阅
  → 落到子租户自己的库
  → 子租户允许局部覆盖
```

不直接让子租户跨库查主租户表。

### 4.6 跨租户交换中心

新增能力：

- 租户间交换协议：谁可以向谁发什么资源
- 发起 / 接收 / 确认 / 撤回
- 幂等、重试、失败告警
- 全链路审计
- 集团发文、供应链协同走交换中心，不走直连数据库

新增表：

- `blade_tenant_exchange_agreement`
- `blade_tenant_exchange_record`
- `blade_tenant_exchange_log`

---

## 5. 分阶段实施计划

### P0：基线审计（必须先做）

- 输出全库表分类清单：租户表 / 全局表 / 引擎表
- 审计所有原生 SQL 和无上下文后台任务
- 补齐 Flowable `ACT_*` 租户过滤测试
- 明确全局 ID 策略，解决分库后自增 ID 冲突

### P1：租户上下文统一

- 实现 `TenantContext`
- HTTP / Feign / 异步 / MQ / 定时任务全链路透传
- 实现 `TenantRunAs` 审计入口
- 默认禁止跨租户访问

### P2：租户树与模板下发

- `blade_tenant` 加 `parent_id/path/level/type`
- 租户管理页改树形
- 流程 / 表单 / 菜单模板包发布与订阅

### P3：中间件隔离

- Redis key 全局租户前缀
- MQ header 强制租户
- OSS `tenant-mode=true`，路径 / bucket 隔离

### P4：物理分库

- 数据源注册表 + 动态数据源路由
- 共享库到专属库迁移工具
- 双读校验 → 灰度切流 → 正式切流
- Flowable 同路由

### P5：跨租户交换中心

- 协议、审批、交换记录、审计、失败重试
- 集团公文 / 供应链协同场景接入

---

## 6. 主要风险

1. **自增 ID 与分库冲突**  
   当前部门、岗位、用户已改为自增 ID；分库后不同租户都会出现 `id=1`。必须改全局 ID（雪花 / 号段）或使用 `(tenant_id,id)` 联合业务键。

2. **Flowable 租户过滤遗漏**  
   `ACT_*` 表不归 MyBatis 插件管理，所有查询必须显式带 `TENANT_ID_`。

3. **动态业务表**  
   `formtable_main_*` 表名来自 `workflow_bill.table_name`，分库后必须按租户数据源访问。

4. **全局表误过滤**  
   字典、菜单模板、产品包等全局表不能盲目加 `tenant_id` 条件。

5. **共享配置风险**  
   Nacos 发布是全服务广播。数据源路由、Redis 前缀等配置必须先本地 / 测试验证。

6. **迁移期间一致性**  
   切专属库时需要双写 / CDC / 双读校验，不能简单停机拷库。

---

## 7. 验收标准

- 两个租户使用同流程 key、同办理人，待办互不越权可见
- 所有列表接口都能证明带租户条件
- 所有后台任务都有明确租户来源
- Redis / MQ / OSS 中随机抽查数据均可定位到租户
- 子租户只能看自己及祖先授权的模板，不能看兄弟租户数据
- 跨租户操作必须有交换协议和审计记录
- 专属库租户切流后，业务表与 Flowable 表都在对应库中

---

## 8. 决策项

落地前需要先拍板：

1. 哪些租户设为 `DEDICATED`，哪些继续 `SHARED`？
2. 全局 ID 是否统一切回雪花 / 号段？
3. 子租户是否允许覆盖主租户下发的模板？
4. 跨租户交换是否需要审批流？
5. 专属库使用独立 schema 还是独立数据库实例？
6. 平台租户是否单独部署 blade-workflow / blade-formmode？

---

## 9. 建议

**先做 P0+P1，不要一上来做分库。**  
当前最大风险是租户上下文散落、原生 SQL 和 `ACT_*` 表依赖人工过滤。上下文和审计没打牢之前做分库，只会把越权问题放大。

---

## 10. 二次复核补充：遗漏点与架构修正

> 本节是 2026-12-09 对本文的二次复核结论。与前文笼统描述冲突时，**以本节为准**。

### 10.1 必须修正的架构问题

#### 1. “无上下文默认拒绝”不能直接落地

前文写「无上下文默认拒绝」过于绝对。系统里存在大量合法无登录上下文：

- 启动初始化
- 定时任务
- Flowable async executor / timer job
- MQ 消费
- 级联 Feign 内部调用
- 健康检查 / 运维接口

因此必须显式引入 **SYSTEM 租户**，例如 `000000` 或单独的 `SYSTEM`：

| 场景 | 允许的租户来源 |
|---|---|
| HTTP 用户请求 | JWT / `Tenant-Id` |
| Feign 内部调用 | 透传原租户，显式 `@InnerCall` 可指定 SYSTEM |
| 定时任务 | 任务配置中显式 tenantId |
| Flowable job | job 的 `TENANT_ID_`，执行时恢复上下文 |
| MQ 消费 | message header 中的 tenantId |
| 运维脚本 | 显式 `runAs(tenantId)` + 审计 |

规则：**允许 SYSTEM，但禁止“隐式默认租户”。** 前面代码里大量 `Func.toStr(SecureUtil.getTenantId(), "000000")` 属于隐式默认，必须逐个审计替换。

#### 2. Flowable 分库不能只靠动态数据源路由

`ACT_*` 表虽然有 `TENANT_ID_`，但 Flowable 引擎是长生命周期单例，异步执行器会跨线程取任务。若仅把 Spring `DataSource` 换成 `AbstractRoutingDataSource`，会出现：

- async executor 线程没有 TenantContext，查错库
- 定时器 job 恢复错租户
- 流程定义缓存跨租户复用
- 同一 procKey 在不同库版本冲突

建议分两种模式：

| 租户模式 | Flowable 方案 |
|---|---|
| SHARED | 单引擎 + `tenantId` 部署 + `TENANT_ID_` 显式过滤 |
| DEDICATED | **独立 Flowable 引擎 + 独立数据源**，不共用单例引擎 |

也就是说：**专属库租户不要强行塞进同一个 Flowable ProcessEngine。** 如果坚持单引擎路由，必须把 TenantContext 注入 Flowable job executor，并给 process definition cache 加 tenant 维度，复杂度高且风险大；不推荐作为首选。

#### 3. 唯一键必须按租户维度重建

共享库模式下，唯一键不包含 `tenant_id` 会造成跨租户冲突。已核实：

- `blade_user`：`uk_blade_user_tenant_workcode(tenant_id, work_code)` 正确
- `blade_dept`：`uk_blade_dept_tenant_code(tenant_id, dept_code)` 正确
- `wf_process_definition`：`uk_proc_key_version(proc_key, version, is_deleted)` **缺 tenant_id**

必须新增类似：

```sql
uk_tenant_proc_key_version(tenant_id, proc_key, version, is_deleted)
```

并全库审计所有 `uk_*` / `PRIMARY` 中可能跨租户冲突的键。特别注意 `is_deleted` 参与唯一键会制造逻辑删冲突，这是项目已踩过的老坑，租户化改造时应一并修正。

#### 4. 自增 ID 冲突是分库前置阻塞项

当前部门、岗位、用户刚重置为本地自增，这在单库没问题，但分库后多个租户都会产生 `id=1`。

必须在 P4 前完成决策：

- 方案 A：核心表切回全局 ID（雪花 / 号段），业务主键全局唯一
- 方案 B：保留本地自增，但所有业务关联统一使用 `(tenant_id,id)`，禁止裸 ID 关联

推荐方案 A，因为当前系统大量按裸 ID 查询和传参，改联合键成本更高。

#### 5. 租户树 ≠ 组织架构树

`blade_dept` 是租户内部的组织树；`blade_tenant` 是法人 / 业务域边界。

必须明确：

- 一个用户默认属于一个租户
- 同一自然人在多个租户中通过身份映射关联，而不是把用户复制成多份裸账号
- 部门主管 / 角色 / 数据范围只在租户内生效
- 主租户不能直接看子租户业务数据，除非通过授权或交换中心

否则「集团看子公司」会绕过隔离边界。

### 10.2 原文遗漏的能力

#### 1. 租户生命周期

需要补齐：

- 开通：创建租户、初始化库/schema、初始化管理员、初始化产品包
- 停用：禁止登录但保留数据
- 归档：数据只读，停止作业
- 删除：软删 + 延迟物理清理
- 到期：`blade_tenant.expire_time` 已有字段，但缺自动处理

新增 `blade_tenant_provision_task` 记录开通 / 迁移 / 切流 / 回滚过程。

#### 2. 配置与特性开关

不同租户可能启用不同功能。需要：

- 租户级配置中心：配置版本化、灰度、回滚
- 租户级 feature flag
- 流程 / 表单模板版本与租户订阅版本绑定
- 配置变更审计

不能只用 Nacos 全局配置；Nacos 发布是全服务广播，应该增加租户维度覆盖层。

#### 3. 可观测性与资源治理

必须增加 tenant 维度：

- access log / application log / trace 全链路带 `tenant_id`
- metrics 标签带 tenant
- 慢 SQL 按 tenant 统计
- 连接池配额、线程池配额、API 限流按 tenant
- 作业堆积、文件容量、流程实例数按 tenant 告警

否则专属库和共享库在同一套服务里会互相影响。

#### 4. 数据迁移与回滚

P4 不能只写「双读切流」，还需要：

- schema 版本管理按租户记录
- 迁移前一致性校验（行数 / checksum / 关键业务汇总）
- CDC 增量同步
- 灰度切流：1% 租户 → 单租户 → 批量
- 回滚开关：切回共享库后能继续写
- 切流期间禁止跨库事务，改用最终一致 + 对账

#### 5. 安全与合规补充

- 所有按 ID 查询的接口都要校验 `tenantId`，不能只看 ID
- 文件下载、流程实例 ID、表单数据 ID 都要做租户归属校验
- 跨租户访问必须审计：谁、何时、哪个租户、什么资源、用途
- 敏感字段可考虑租户级加密密钥
- 数据导出 / 导入要有租户边界和审批

#### 6. 缓存 / MQ / OSS 细节补充

| 模块 | 补充要求 |
|---|---|
| Redis | 分布式锁 key 也要带 tenant；存量缓存迁移策略；防止前缀重复拼接 |
| MQ | 幂等 key 含 tenant；顺序消息按 tenant 分区；DLQ 按 tenant 隔离 |
| OSS | 已有文件迁移到租户路径；CDN cache key 含 tenant；下载 URL 校验租户 |

### 10.3 对实施计划的修正

P0 增加：

- 唯一键租户维度审计
- 全局 ID 策略决策
- SYSTEM 租户与内部调用身份定义
- 动态业务表 / 原生 SQL 清单

P1 增加：

- TenantContext 与 Flowable job 线程透传
- `runAs` 审计
- 所有隐式 `"000000"` 兜底审计

P4 拆成两个子方案：

- P4a：共享库租户继续单引擎
- P4b：专属租户独立引擎 + 独立库，先选 1 个非核心租户试点

### 10.4 验收标准补充

- 共享库中两个租户使用相同 `procKey` / `version` 不冲突
- Flowable async / timer job 在专属库中不串租户
- 所有后台任务都能说明租户来源
- 所有按 ID 查询接口都有租户归属校验
- Redis / MQ / OSS 中可随机抽样定位到唯一租户
- 切流失败可一键回滚到共享库

---

## 11. 租户插件审计结果（2026-12-09）

> 本节基于 `.m2` 中 `blade-starter-tenant-5.0.2-sources.jar` 的真实源码和 dev 库结构审计。

### 11.1 `BladeTenantHandler` 真实行为

关键源码：`org/springblade/core/tenant/BladeTenantHandler.java`

1. **租户上下文为空时，`ignoreTable()` 返回 `true`**  
   即：不追加任何 `tenant_id` 条件。也就是说，无租户上下文不是“拒绝”，而是**忽略租户过滤，可能看见全表数据**。  
   这与 `getTenantId()` 里的默认 `000000` 不一致：默认值只在生成过滤值时用，但空白上下文根本不会进入过滤。

2. **超级管理员全局绕过租户过滤**  
   `AdminTenantUtil.isSuperAdmin()` 条件是：
   ```text
   tenantId == "000000" 且 roleName 包含 "admin"
   ```
   命中后 `ignoreTable()` 直接返回 `true`，所有表都不加租户条件。  
   这个能力必须保留为“平台管理员”能力，但要：
   - 改成基于明确角色 ID / 权限码判断，不能靠 `roleName.contains("admin")` 字符串
   - 所有绕过必须写审计日志
   - 普通租户管理员不能命中

3. **自动租户表来自 `TenantEntity` 子类扫描**  
   `BladeTenantHandler` 从 `TableInfoHelper` 扫描继承 `TenantEntity` 的实体，表名进 `AUTO_TABLES`。  
   所以不是“所有有 `tenant_id` 列的表都会自动过滤”，而是：
   ```text
   TenantEntity 子类 + 手动 blade.tenant.tables + 内置 bladeTables
   ```

4. **内置租户表**  
   `BladeTenantProperties.bladeTables` 默认包含：
   ```text
   blade_notice, blade_post, blade_log_api, blade_log_error, blade_log_usual
   ```

5. **`exclude-tables` 历史状态为空**  
   2026-12-09 审计时 Nacos `blade.yaml` 里 `exclude-tables:` 是注释状态；源码里 `excludeTables` 默认是空集合。  
   当前已在仓库配置模板 `doc/nacos/blade.yaml` 中显式配置全局共享表清单，见第 22 节；**运行中的 Nacos 是否已发布需单独确认**。

6. **扫描是懒加载 + 缓存**  
   首次 `ignoreTable()` 时扫描 `TableInfoHelper`，之后缓存。若某些实体在扫描后才初始化，可能不会被识别。需要启动时 `BladeTenantTableScanner.preloadAll()` 完整预热。

### 11.2 数据库审计

- dev 库共 337 张表
- 其中 251 张有 `tenant_id`
- **64 个非主键唯一键不含 `tenant_id`**

高风险示例：

| 表 | 唯一键 | 问题 |
|---|---|---|
| `wf_process_definition` | `uk_proc_key_version(proc_key,version,is_deleted)` | 两租户不能用同一 procKey + version |
| `wf_instance` | `uk_biz_key(biz_key)`、`uk_engine_inst(engine_inst_id)` | 租户间业务键/引擎键可能冲突 |
| `wf_node_field_perm` | `uk_node_scope_field(def_id,node_key,scope,field_name)` | 依赖 def_id 全局唯一，分库后风险大 |
| `wf_free_node` | `uk_inst_node`、`uk_inst_order` | 依赖实例 ID 全局唯一 |
| `wf_migration_map` | `uk_ec_wf(ec_wf_id,ec_node_id)` | 跨租户映射可能冲突 |
| `form_structure_version` | `uk_form_version(form_id,version_no)` | 表单 ID 不全局唯一时会冲突 |
| `doc_*` / `mall_*` | 多个唯一键 | 需要按业务确认是否租户内唯一 |

结论：**唯一键租户化不是可选项，是共享库模式的前置条件。**

### 11.3 对方案的硬性修订

- P0 必须增加“空白租户上下文拦截”：网关、Feign、定时任务、MQ 消费任一环节都不能放行空白 tenantId 到业务层
- `getTenantId()` 默认 `000000` 不能作为安全兜底，因为 Handler 在空白时根本不过滤
- 平台管理员绕过租户过滤必须改成权限码 + 审计日志
- 显式配置 `exclude-tables`，把字典、菜单模板、产品包等全局表列进去
- 启动时预热 `BladeTenantTableScanner`，避免懒加载漏表
- 64 个唯一键逐条确认：租户内唯一 / 全局唯一，并形成迁移 SQL

---

## 12. Flowable 双引擎双库 Spike 设计

### 12.1 目标

验证“DEDICATED 租户独立 Flowable 引擎 + 独立库”是否可行，重点不是部署，而是：

- async / timer job 是否落在正确库
- job 执行时是否串租户
- 同 procKey / version 在两个引擎中是否独立
- 业务表与 `ACT_*` 表是否在同一租户库

### 12.2 环境

- 两个 H2/MySQL schema：`wf_spike_t1`、`wf_spike_t2`
- 两个 `ProcessEngine`：
  - `engineT1` → datasourceT1 → tenantId `T1`
  - `engineT2` → datasourceT2 → tenantId `T2`
- 同 BPMN 内容，process id 都用 `tenantSpike`

### 12.3 步骤

1. 分别在两个引擎部署：
   ```java
   repositoryService.createDeployment()
     .addString("tenantSpike.bpmn20.xml", bpmn)
     .tenantId("T1"/"T2")
     .deploy();
   ```
2. 分别发起：
   ```java
   runtimeService.startProcessInstanceByKeyAndTenantId("tenantSpike", vars, "T1"/"T2")
   ```
3. 断言：
   - `wf_spike_t1.ACT_HI_PROCINST.TENANT_ID_ = T1`
   - `wf_spike_t2.ACT_HI_PROCINST.TENANT_ID_ = T2`
4. 部署含 timer / async 的 BPMN，断言：
   - `ACT_RU_TIMER_JOB` / `ACT_RU_JOB` 在正确库
   - job 触发后只推进对应库中的实例
5. 反向用例：
   - 在 `engineT1` 中用 `processDefinitionTenantId("T2")` 查询应为空
   - 在 `engineT1` 中查 T2 的 task 应为空

### 12.4 通过标准

- 两个引擎的 process definition、instance、task、job 完全隔离
- 同 procKey / version 不冲突
- timer / async job 不串库
- 无租户上下文时 job executor 仍能按 job 自身 `TENANT_ID_` 执行正确租户流程（或显式失败，而不是猜租户）

### 12.5 不通过时的备选

若不通过，DEDICATED 租户改为：

```text
独立部署 blade-workflow 实例 + 独立库 + 独立 Flowable 引擎
```

即按租户物理拆分服务实例，而不是单服务内多引擎路由。这是更高成本但更安全的隔离方式。

### 12.6 实测结果（2026-12-09）

已新增测试：

```text
blade-service/blade-workflow/src/test/java/org/springblade/workflow/WfMultiEngineTenantSpikeTest.java
```

执行命令：

```bash
MAVEN_OPTS="-Xms512m -Xmx2048m -XX:+UseSerialGC -XX:TieredStopAtLevel=1" \
mvn -o -pl blade-service/blade-workflow -am test \
  -Dtest=WfMultiEngineTenantSpikeTest \
  -DfailIfNoTests=false -Dsurefire.failIfNoSpecifiedTests=false
```

结果：

```text
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

测试断言已覆盖：

- 两个独立 H2 库、两个独立 ProcessEngine
- 相同 `procKey` 分别以 `T1/T2` 部署，两库互不污染
- 两租户各自发起实例，`ACT_HI_PROCINST.TENANT_ID_` 正确
- 异步 userTask 产生 job，`ACT_RU_JOB.TENANT_ID_` 正确
- 先断言 job 的 `ACT_RU_JOB.TENANT_ID_` 正确，再启动真实 async executor
- 由引擎异步线程执行 job，任务落在各自库且 `ACT_RU_TASK.TENANT_ID_` 正确
- 跨租户查询为 0

注意：本 Spike 验证的是**双引擎双库**方案下异步线程不串租户。它仍**没有证明单引擎动态数据源路由**下 async executor 能正确传递租户上下文；该路径依旧不推荐。

### 12.7 单引擎 + 动态数据源路由负面验证（2026-12-09）

已新增反向 Spike：

```text
blade-service/blade-workflow/src/test/java/org/springblade/workflow/WfSingleEngineRoutingSpikeTest.java
```

场景：

- 一个 `ProcessEngine`
- 一个 `AbstractRoutingDataSource`，按测试用 `TenantContext` 路由 T1/T2 两个 H2 库
- 主线程分别设置 T1/T2 完成部署和发起
- 清空线程上下文后启动 async executor（默认路由到 T1）

执行命令：

```bash
MAVEN_OPTS="-Xms512m -Xmx2048m -XX:+UseSerialGC -XX:TieredStopAtLevel=1" \
mvn -o -pl blade-service/blade-workflow -am test \
  -Dtest=WfSingleEngineRoutingSpikeTest \
  -DfailIfNoTests=false -Dsurefire.failIfNoSpecifiedTests=false
```

结果：

```text
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

实测现象：

- T1 库中的 `ACT_RU_JOB.T1` 被 async executor 执行，`ACT_RU_TASK.T1` 生成
- T2 库中的 `ACT_RU_JOB.T2` **仍然存在**
- T2 库中没有生成 `ACT_RU_TASK`

结论：

> 单 ProcessEngine + 动态数据源路由下，async executor 线程不会自动携带业务侧租户上下文。  
> 默认路由到哪个库，就只执行哪个库的 job；其他租户库的 job 会滞留。  
> 因此 DEDICATED 租户不应采用单引擎动态路由方案。

该测试是“负面验证”：测试通过代表成功复现并锁定了这个风险，不是代表方案安全。

---

## 13. 部署拓扑与引擎数量策略

> 本节澄清一个容易误解的点：**独立引擎 ≠ 每个租户一套服务**。

### 13.1 默认拓扑

绝大多数情况下，只需要：

```text
1 个 blade-workflow 服务进程
1 个共享 ProcessEngine
1 个共享数据库
```

共享库内的多个租户继续用：

- `tenant_id` 行级隔离
- Flowable `TENANT_ID_`
- 显式租户过滤

这是当前 dev / 普通 SaaS 场景的推荐形态。

### 13.2 混合拓扑

只有 `DEDICATED` 租户才需要专属引擎，但多个引擎仍然可以运行在同一个服务进程里：

```text
blade-workflow（一个服务进程）
  ├─ sharedEngine  → sharedDb（所有 SHARED 租户）
  ├─ engineT_A     → dbA（Dedicated 租户 A）
  └─ engineT_B     → dbB（Dedicated 租户 B）
```

公式：

```text
服务数量 = 1
引擎数量 = 1 + Dedicated 租户数
```

不是：

```text
引擎数量 = 全部租户数
```

更不是：

```text
服务数量 = 全部租户数
```

### 13.3 为什么同进程多引擎可行

单引擎动态数据源失败的根因是：

```text
async executor 线程没有业务侧 TenantContext
不知道当前 SQL 应该路由到哪个库
```

同进程多引擎没有这个问题：

```text
engineT_A 自带 datasourceA + asyncExecutorA
engineT_B 自带 datasourceB + asyncExecutorB
```

每个引擎只访问自己的库，不需要在 SQL 执行时动态猜租户。

### 13.4 引擎选择抽象

业务代码不应该直接拿全局单例引擎，统一走：

```text
ProcessEngineProvider
  getEngine(tenantId):
    SHARED    -> sharedEngine
    DEDICATED -> dedicatedEngineMap[tenantId]
```

调用形态：

```java
ProcessEngine engine = processEngineProvider.getEngine(tenantId);
engine.getRuntimeService()
      .startProcessInstanceByKeyAndTenantId(key, vars, tenantId);
```

改造点主要是：

- 一个 `ProcessEngineProvider`
- 一张租户-引擎模式配置（可放在 `blade_tenant.data_mode`）
- Dedicated 引擎懒加载 / 缓存
- 业务调用点统一通过 provider 取引擎

### 13.5 什么时候才真的拆服务

只有以下情况才需要独立部署 `blade-workflow` 服务实例：

- 客户要求独立部署
- 独立升级窗口
- 独立资源隔离 / 限流
- 独立 SLA
- Dedicated 引擎数量过多，单进程内存和线程管理复杂

除此之外，不需要“一租户一服务”。

### 13.6 当前建议

当前 dev 只有一个主要租户，业务数据几乎都在 `000000`，因此：

```text
1 个服务 + 1 个共享引擎
```

即可。只有在出现明确的大客户 / 物理隔离需求时，再按：

```text
1 个服务 + 1 个共享引擎 + N 个专属引擎
```

演进；最后才考虑独立服务实例。

---

## 14. 关于“单引擎动态数据源”的修正：Flowable 源码其实提供了钩子

> 本节修正第 12.7 节的表述。12.7 的结论适用于“没有桥接 Blade 租户上下文”的默认实现；如果补上桥接，单引擎动态路由并非绝对不可行。

### 14.1 Flowable 已经在异步线程里恢复了租户

源码位置：

```text
flowable-engine/modules/flowable-job-service/src/main/java/org/flowable/job/service/impl/asyncexecutor/ExecuteAsyncRunnable.java
```

关键代码（约 89-100 行）：

```java
public void run() {
    TenantContext tenantContext = CurrentTenant.getTenantContext();
    try {
        tenantContext.setTenantId(job.getTenantId());
        runInternally(observation);
    } finally {
        tenantContext.clearTenantId();
    }
}
```

结论：

- Flowable async executor **会从 job 的 `TENANT_ID_` 恢复租户**
- 恢复的是 Flowable 自己的 `CurrentTenant.TenantContext`
- 它在 `finally` 中清理，机制本身是安全的

12.7 的 `WfSingleEngineRoutingSpikeTest` 之所以失败，是因为测试的 `RoutingDataSource` 读取的是自定义 `ROUTE` ThreadLocal，而没有读取 Flowable 的 `CurrentTenant`。所以准确结论应是：

```text
不是 Flowable 不知道租户，
而是 Blade / 动态数据源没有消费 Flowable 已经恢复出来的租户。
```

### 14.2 三种改法

#### 方案 A：桥接 `CurrentTenant`（零 fork，最小改动）

`CurrentTenant.setTenantContext(...)` 是全局扩展点：

```text
flowable-engine/modules/flowable-engine-common/src/main/java/org/flowable/common/engine/impl/tenant/CurrentTenant.java
```

实现一个 `TenantContext`：

- `setTenantId(tenantId)`：同时写 Flowable ThreadLocal、Blade 租户上下文、动态数据源 lookup key
- `getTenantId()`：返回当前 Blade 租户
- `clearTenantId()`：清空上述所有 ThreadLocal
- 必要时同步设置 authenticated user，否则异步 job 里只有租户、没有业务用户身份

优点：不改 Flowable 源码；利用现有 `ExecuteAsyncRunnable.run()` 的 `try/finally`。  
缺点：`CurrentTenant` 是进程级静态单例；所有引擎共享；必须保证桥接实现无副作用。

#### 方案 B：自定义 `ExecuteAsyncRunnableFactory`（零 fork，更可控）

扩展点：

```text
org.flowable.job.service.impl.asyncexecutor.ExecuteAsyncRunnableFactory
Runnable createExecuteAsyncRunnable(JobInfo job, JobServiceConfiguration cfg)
```

Flowable 自带实现：

```text
.../asyncexecutor/multitenant/TenantAwareExecuteAsyncRunnableFactory.java
```

做法：

```text
createExecuteAsyncRunnable(job, cfg):
  return () -> {
      set Blade tenant / datasource key / user from job.getTenantId();
      try {
          delegate.run();
      } finally {
          clear Blade context;
      }
  }
```

优点：作用域限定在 job 执行线程；可同时恢复租户、用户、数据源 key；不依赖全局 `CurrentTenant` 替换。  
缺点：需要在 `FlowableConfig` 里装配，并妥善构造 delegate。

#### 方案 C：直接改 Flowable 源码（不推荐）

修改点：

```text
ExecuteAsyncRunnable.run()
TenantAwareExecuteAsyncRunnable.run()
TenantAwareAcquire*Runnable.run()
```

不推荐原因：

- 要跟 Flowable 源码升级冲突
- 本地 fork 后维护成本高
- 官方已提供 `ExecuteAsyncRunnableFactory` 和 `CurrentTenant` 扩展点

### 14.3 Flowable 原生多 schema 方案参考

源码里已有：

- `MultiSchemaMultiTenantProcessEngineConfiguration`
- `TenantAwareDataSource`
- `TenantInfoHolder`
- `ExecutorPerTenantAsyncExecutor`
- `SharedExecutorServiceAsyncExecutor`
- `TenantAwareExecuteAsyncRunnable`

它证明 Flowable 官方对“异步线程按租户切库”的标准做法是：

```text
acquire 线程 set tenant → 按 tenant 选 DataSource
execute 线程再次 set tenant → 防止线程池复用丢上下文
```

但它用自己的 `TenantInfoHolder`，不是 Blade 的 `SecureUtil`。若采用，仍需桥接 Blade 上下文。

注意：原生 `TenantAwareExecuteAsyncRunnable.run()` 等类是 `set → super.run() → clear`，部分实现没有 `try/finally`；异常时可能泄漏租户。若采用原生多 schema 方案，建议修掉这些问题或走方案 B 自定义 Factory。

### 14.4 修正后的结论

| 方案 | 是否可行 | 推荐度 |
|---|---|---|
| 单引擎 + 动态数据源，什么都不做 | 不可行，job 会滞留 | 不推荐 |
| 单引擎 + 动态数据源 + `CurrentTenant` 桥接 | 可行，但全局静态替换要谨慎 | 中等 |
| 单引擎 + 动态数据源 + 自定义 `ExecuteAsyncRunnableFactory` | 可行，作用域更清晰 | 推荐（如果要走单引擎路由） |
| 独立引擎 + 独立库 | 最稳，运维简单 | Dedicated 租户推荐 |
| 直接 fork Flowable 改源码 | 能解决，但升级成本高 | 历史结论：当时不推荐 |

最终建议（历史结论）：

- SHARED 租户：共享引擎 + `TENANT_ID_`
- DEDICATED 租户：优先独立引擎 + 独立库
- 如果确实要做单引擎动态路由：采用方案 B（自定义 `ExecuteAsyncRunnableFactory`）

注意：第 15 节记录用户后续决策为“把 Flowable 改造成 SpringBlade 专用引擎”；第 16.8 节已完成最小 fork patch。本节保留为历史推导，不代表最终决策。

---

## 15. 决策变更：Flowable 改造为 SpringBlade 专用引擎

> 本节记录用户决策：**把 Flowable 改造成 SpringBlade 专用引擎**。  
> 本节覆盖第 14.4 节中“不推荐 fork”的建议；技术风险仍然保留，但架构路线调整为 fork-first。

### 15.1 目标

把 Flowable 从“通用流程引擎”改造成“SpringBlade 多租户专用流程引擎”，使其原生理解：

- SpringBlade 的租户上下文
- SpringBlade 的用户身份上下文
- SpringBlade 的数据源注册表
- SpringBlade 的 `blade_tenant.data_mode`
- SpringBlade 的三层多租户体系

### 15.2 基本原则

虽然定位为专用引擎，但仍禁止零散硬编码：

```text
不要在 Flowable 各个类里到处写 SecureUtil / WfAuthUtil
```

统一通过以下集中适配点桥接：

| 适配点 | 职责 |
|---|---|
| `BladeTenantRuntime` | 统一进入/退出租户上下文，设置租户、用户、数据源 key |
| `BladeTenantInfoHolder` | 实现 Flowable `TenantInfoHolder`，对接 Blade 租户 |
| `BladeTenantAwareDataSource` | 根据 Blade 租户选择数据源 |
| `BladeAsyncExecutorFactory` | 装配租户感知的 acquire / execute runnable |

### 15.3 源码 patch 清单

#### A. flowable-engine-common / common-api

- 增加或替换默认 `TenantContext` 实现
- 提供 Blade 可注入的租户桥接 SPI
- 保证 `getTenantId/setTenantId/clearTenantId/isTenantIdSet` 与 Blade 上下文语义一致

#### B. flowable-job-service

必须 patch：

```text
ExecuteAsyncRunnable
  - job.getTenantId() → BladeTenantRuntime.enter()
  - finally → BladeTenantRuntime.clear()

AcquireAsyncJobsDueRunnable
AcquireTimerJobsRunnable
ResetExpiredJobsRunnable
  - acquire 线程进入租户上下文
  - 若单引擎多库，必须按租户循环 acquire
  - finally 清理

TenantAwareExecuteAsyncRunnable
TenantAwareAcquireAsyncJobsDueRunnable
TenantAwareAcquireTimerJobsRunnable
TenantAwareResetExpiredJobsRunnable
  - 把 set → super.run() → clear 改为 try/finally
  - 防止异常时 ThreadLocal 泄漏
```

#### C. flowable-engine

接入 Flowable 原生多 schema 基础设施：

```text
MultiSchemaMultiTenantProcessEngineConfiguration
TenantAwareDataSource
ExecutorPerTenantAsyncExecutor
SharedExecutorServiceAsyncExecutor
```

改造为：

```text
租户来源：blade_tenant
数据源来源：blade_tenant_datasource
data_mode：SHARED / DEDICATED / PLATFORM
```

#### D. blade-workflow

- `FlowableConfig` 注入 Blade 租户桥接
- `ProcessEngineProvider` 管理共享引擎 / 专属引擎
- 启动、切流、回滚均通过统一 provider

### 15.4 必须处理的上下文

异步 job 中只恢复 tenantId 不够，还需要按场景恢复：

| 上下文 | 是否必须 | 说明 |
|---|---|---|
| tenantId | 必须 | 数据隔离和数据源路由 |
| userId / operator | 强烈建议 | 审批日志、节点操作人、自动流转留痕 |
| datasource lookup key | DEDICATED 必须 | 决定访问哪个库 |
| locale / theme | 可选 | 消息模板和通知 |
| 审计上下文 | 必须 | 异步操作也要能追溯来源 |

建议把 job 的上下文封装为：

```json
{
  "tenantId": "T1",
  "systemUserId": 676,
  "reason": "async-job",
  "source": "flowable"
}
```

### 15.5 fork 治理规则

1. 维护两个分支：
   ```text
   upstream/flowable-8.1.x
   blade/flowable-8.1.x-springblade
   ```

2. 所有 patch 加标记：
   ```java
   // BLADE-PATCH BEGIN
   ...
   // BLADE-PATCH END
   ```

3. 每次升级必须：
   ```text
   rebase upstream
   解决 BLADE-PATCH 冲突
   跑 Flowable 原生多租户测试
   跑 Blade Spike 测试
   install-flowable.ps1
   generate-flowable-parent.ps1
   重新构建 blade-workflow
   ```

4. 禁止在非 patch 区写 Blade 业务逻辑。

### 15.6 必跑测试

```text
WfMultiEngineTenantSpikeTest
WfSingleEngineRoutingSpikeTest
Flowable MultiTenantProcessEngineTest
ChangeTenantIdProcessTest
异常 job 后 TenantContext 清理测试
async job 中 userId / tenantId 可读取测试
timer job 跨租户不滞留测试
```

### 15.7 当前最大不确定点

1. **Flowable 原生多 schema 机制在 SpringBlade 数据源体系下的真实表现**  
   源码已确认存在，但尚未在本项目跑通完整集成。

2. **Blade `SecureUtil` 的写入 API 能力（已确认）**  
   `SecureUtil` 本身没有公开 set 租户的 API，它依赖 request 或 `BladeUser`。  
   但 `blade-starter-tenant` 提供 `TenantUtil.use(tenantId, runnable/supplier)`，内部使用 `NamedThreadLocal` 并在 `finally` 中 `remove()`，是异步线程恢复租户上下文的推荐入口。  
   因此租户恢复可行；但用户身份 `SecureUtil.getUserId()` 仍依赖 request / BladeUser，未确认是否需要单独伪造或引入系统用户上下文。

3. **用户身份恢复**  
   只恢复 tenantId 不足以保证审批日志和操作人正确；需要设计 system user 规则。

4. **单引擎多库 acquire**  
   即使 patch 了 execute runnable，acquire 线程仍需按租户遍历；这部分复杂度最高。

5. **上游升级维护成本**  
   专用化后每次 Flowable 升级都要 rebase patch set，需要长期成本预期。

---

## 16. 三项不确定点的验证结果（2026-12-10）

> 本节结果更新第 15.7 节。优先以本节为准。

### 16.1 单引擎多库 acquire：已正面验证通过

新增测试：

```text
blade-service/blade-workflow/src/test/java/org/springblade/workflow/WfSingleEngineMultiSchemaSpikeTest.java
```

场景：

- 一个 `MultiSchemaMultiTenantProcessEngineConfiguration`
- 两个 H2 schema：`T1`、`T2`
- `TenantInfoHolder` 桥接当前租户
- 分别验证：
  - `ExecutorPerTenantAsyncExecutor`
  - `SharedExecutorServiceAsyncExecutor`

结果：

```text
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

结论：

- 单 ProcessEngine + 多 schema 下，Flowable 原生 executor 能把两个租户库的 async job 都 acquire 并执行
- 之前失败的是“单引擎 + 普通 `AbstractRoutingDataSource` + 没有 tenant-aware acquire”的裸方案
- Flowable 原生多 schema 的 acquire 机制是可用的

### 16.2 异步用户身份：已验证默认不足，包装后可行

新增测试：

```text
blade-service/blade-workflow/src/test/java/org/springblade/workflow/WfAsyncIdentityProbeTest.java
```

结果：

```text
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

实测：

| 场景 | Flowable CurrentTenant | Blade TenantUtil | Flowable Authentication user |
|---|---|---|---|
| 默认 async executor | 有，来自 job.TENANT_ID_ | 空 | 空 |
| 包装 `TenantUtil.use + Authentication.setAuthenticatedUserId` | 有 | 有 | 有（system） |

结论：

- 只靠 Flowable 默认机制，job 里拿不到 Blade 租户和用户
- 用 `TenantUtil.use(tenantId, ...)` + `Authentication.setAuthenticatedUserId(...)` 包一层 Runnable 可以解决
- 用户身份规则仍需业务定义：system user 固定，还是从流程发起人继承

### 16.3 Flowable 原生多租户基线：已跑通

环境注意：

- Maven 3.6.3 + surefire 3.6.1 不兼容，报 `SurefireReportParameters` 缺失
- 使用 Maven 3.9.12 后正常

执行命令使用：

```text
apache-maven-3.9.12
```

结果：

```text
Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

测试：

```text
org.flowable.engine.test.cfg.multitenant.MultiTenantProcessEngineTest
```

结论：

- Flowable 原生多 schema + async executor（per-tenant / shared executor）基线稳定
- 专用 fork 可基于这套原生机制做，而不是从零造

### 16.4 fork patch 面

当前识别出的核心 patch 文件约 12 个：

```text
ExecuteAsyncRunnable
AcquireAsyncJobsDueRunnable
AcquireTimerJobsRunnable
ResetExpiredJobsRunnable
TenantAwareExecuteAsyncRunnable
TenantAwareAcquireAsyncJobsDueRunnable
TenantAwareAcquireTimerJobsRunnable
TenantAwareResetExpiredJobsRunnable
MultiSchemaMultiTenantProcessEngineConfiguration
TenantAwareDataSource
TenantInfoHolder
FlowableConfig（SpringBlade 侧）
```

外加 SpringBlade 适配类：

```text
BladeTenantRuntime
BladeTenantInfoHolder
BladeContextAsyncExecutorFactory / Runnable wrapper
ProcessEngineProvider
```

### 16.5 更新后的不确定点排序

1. **SpringBlade 数据源体系与 Flowable 多 schema 的生产集成**  
   Spike 用 H2 跑通了，但还没在 MySQL + 动态数据源 + 事务管理器组合下跑过。

2. **异步用户身份规则**  
   技术上已验证可行；业务上还需决定 system user 固定值、是否继承发起人、跨租户身份映射。

3. **fork 长期升级维护成本**  
   核心 patch 面约 12 个文件，规模可控；但每次 Flowable 升级仍需 rebase + 全量测试。

4. **全局 ID 策略**  
   Flowable 原生多 schema 强制 UUID；SpringBlade 业务表刚改自增。分库后业务 ID 冲突仍需单独治理。

5. **生产切流与回滚**  
   双读校验、CDC、灰度切流、一键回滚尚未做真实演练。

### 16.6 MySQL + SpringTM 验证结果：发现阻塞问题

新增复现测试：

```text
blade-service/blade-workflow/src/test/java/org/springblade/workflow/WfMysqlMultiSchemaSpringTxSpikeTest.java
```

历史状态：当时曾标记为 `@Disabled`，仅作为复现用例。  
当前状态：第 16.8 节已完成 fork patch，该测试已恢复启用并通过全量回归。

已验证事实：

- 两个独立 MySQL schema 可正常预建 Flowable 8 `ACT_*` 表
- 路由 DataSource 本身正确：
  ```text
  T1 上下文 -> blade_wf_ms_t1_test
  T2 上下文 -> blade_wf_ms_t2_test
  ```
- 在 TransactionTemplate 内执行 `SELECT DATABASE()` 也能正确返回 T1/T2
- 但通过 Flowable `repositoryService/runtimeService` 发起流程时，T1/T2 的数据全部写入 T1 库
- 不同 process key 也不能规避该问题，排除 process definition cache 因素

结论：

```text
当前这套 SpringTransactionInterceptor + SpringTransactionContextFactory
+ TransactionAwareDataSourceProxy(包 TenantAwareDataSource)
+ MultiSchemaMultiTenantProcessEngineConfiguration
组合在 MySQL 下没有按租户切换引擎命令使用的物理连接。
```

这不是 async executor 问题，而是**引擎命令的事务连接绑定问题**。

因此第 16.5 节的第 1 点仍然是当前最大风险，并且已经从“未验证”升级为“已复现的阻塞问题”。

后续必须解决以下之一：

1. 找到 Flowable 多 schema + Spring 事务的正确装配方式
2. 直接 fork Flowable，在命令执行前按 `TenantInfoHolder` 强制取得正确连接
3. 放弃单引擎多库，回到“每个 Dedicated 租户独立引擎 + 独立事务管理器”方案

### 16.7 全局 ID 冲突已得到间接验证

Flowable 原生多 schema 配置在构造函数中强制：

```text
idGenerator = new StrongUuidGenerator()
```

源码注释明确说明：多 schema 下不能依赖数据库表-backed 的全局 ID 池。

因此：

- Flowable `ACT_*` 表在多库下不会因自增主键冲突
- SpringBlade 业务表若保持当前本地自增，在多库下仍会冲突
- 业务表必须在 P4 前完成全局 ID 策略改造

### 16.8 MySQL + SpringTM 阻塞问题已修复（fork patch）

修复方式：修改 Flowable 源码，不依赖普通动态数据源路由。

Patch 点：

```text
flowable-engine-common/src/main/java/org/flowable/common/engine/impl/db/DbSqlSessionFactory.java
  - createDbSqlSession()
  - 当 Environment DataSource 是 TenantAwareDataSource 时：
    1. 取当前租户物理 DataSource
    2. getConnection()
    3. 用 new DbSqlSession(this, entityCache, connection, catalog, schema) 打开显式连接 session

flowable-engine-common/src/main/java/org/flowable/common/engine/impl/cfg/multitenant/TenantAwareDataSource.java
  - getCurrentDataSource() 从 protected 改为 public，供 DbSqlSessionFactory 调用
```

关键结论：

- 租户路由必须发生在 `DbSqlSession` 创建时
- 只改 `TenantAwareDataSource.getConnection()` 不够，因为连接会被 MyBatis / Spring 缓存
- 运行时不要设置全局 `databaseCatalog`，否则会把已按租户选好的连接强行改回同一个库
- `databaseCatalog` 只在按租户执行 schema 初始化时使用

验证结果：

```text
WfSingleEngineMultiSchemaSpikeTest  -> 1/1 PASS
WfMysqlMultiSchemaSpringTxSpikeTest -> 1/1 PASS
Flowable MultiTenantProcessEngineTest -> 2/2 PASS
```

验证内容：

- H2 双 schema，单引擎多库 async job 正常执行
- MySQL 双 schema + SpringTM：
  - 事务回滚正常
  - T1/T2 各自写入正确库
  - async job 在各自库执行并生成任务
- Flowable 原生多租户测试无回归

构建注意：

- SpringBlade 的 Maven 本地仓库实际是：
  ```text
  E:\project\mavenLib
  ```
- 修改 Flowable 源码后必须重新 package，并覆盖该仓库中的：
  ```text
  org/flowable/flowable-engine-common/8.1.0-SNAPSHOT/flowable-engine-common-8.1.0-SNAPSHOT.jar
  ```
- 否则 SpringBlade 测试仍会加载旧 jar

当前状态：

```text
单引擎 + 多 schema + Spring 事务 + async job 的技术可行性已验证通过。
```

该结论覆盖第 16.6 节的“阻塞问题”记录。

### 16.9 Timer job 与全量回归验证

新增测试：

```text
blade-service/blade-workflow/src/test/java/org/springblade/workflow/WfMysqlTimerMultiSchemaSpikeTest.java
blade-service/blade-workflow/src/test/java/org/springblade/workflow/WfMySqlSchemaTestSupport.java
blade-service/blade-workflow/src/test/resources/wf_ms_clean_schema.sql
```

覆盖内容：

- MySQL 双 schema + SpringTM
- `ExecutorPerTenantAsyncExecutor`
- `SharedExecutorServiceAsyncExecutor`
- 中间 timer 事件（`ACT_RU_TIMER_JOB`）
- T1/T2 两个租户库的 timer 均被 acquire 并执行
- 执行后各自生成 `ACT_RU_TASK`

结果：

```text
WfMysqlTimerMultiSchemaSpikeTest -> 1/1 PASS
WfMysqlMultiSchemaSpringTxSpikeTest -> 1/1 PASS
```

测试自包含：

- 测试启动时自动 DROP/CREATE 临时 MySQL 库并导入 Flowable 8 schema
- 不再依赖外部手工建库
- `wf_ms_clean_schema.sql` 已加入明文 `SET FOREIGN_KEY_CHECKS=0/1`，避免 Spring `ScriptUtils` 跳过 MySQL 版本注释导致外键建表顺序失败

全量回归：

```text
mvn -o -pl blade-service/blade-workflow -am test
```

结果：

- 493 个用例
- 仅剩 1 个已知基线失败：
  ```text
  WfAddSignOrchestrationTest.addSignGeneratesIndependentTask
  seqIdGenerator is null
  ```
- 该失败是测试手工 new service 未注入 `seqIdGenerator` 导致，与 Flowable fork patch 无关
- MySQL / 多 schema / async / timer 相关测试全部通过

当前状态：

```text
Flowable fork patch 已通过 async + timer + 两种执行器 + MySQL + 全量回归验证。

---

## 17. 业务表 ID 策略梳理与验证

> 状态：**技术验证已完成，最终方案未拍板**。  
> 本节是决策材料，不代表已经决定把全部业务表改成分布式 ID。

### 17.1 现状证据

dev 库统计：

```text
自增主键表：203 张
其中有 tenant_id：172 张
其中无 tenant_id：31 张
```

典型核心表都是自增：

```text
blade_user
blade_dept
blade_role
blade_post
wf_process_definition
wf_instance
workflow_bill
form_layout
modeinfo
```

配置层：

```text
doc/nacos/blade.yaml:136  mybatis-plus.global-config.db-config.id-type: ASSIGN_ID
```

但核心实体显式覆盖：

```java
@TableId(value = "id", type = IdType.AUTO)
```

例如：

```text
User.java
Dept.java
Role.java
Post.java
WfProcessDefinition.java
WfInstance.java
WorkflowBill.java
```

结论：全局 `ASSIGN_ID` 对核心表**没有生效**，实体注解优先。

### 17.2 冲突实证

用两个 MySQL 物理库分别建同一张自增表并插入：

```text
blade_idcollision_t1 -> last_insert_id = 1
blade_idcollision_t2 -> last_insert_id = 1
```

结论：

```text
不同物理库的本地自增主键必然可能重复。
```

### 17.3 准确的风险边界

“自增”本身不是错误。错误是**把租户内自增 ID 当全局唯一 ID 使用**。

分库后出现问题的条件是：

- 跨租户引用只用裸 `id`
- Redis / ES / 文件缓存 key 只用裸 `id`
- 跨租户交换 / 模板下发直接复制原 ID
- 数据仓库按裸 `id` 合并多租户数据
- 对外 API 只暴露裸 `id` 且不带 tenantId

### 17.4 推荐 ID 策略

不要一刀切把 203 张表全改雪花。建议分三类：

| 类别 | 策略 | 原因 |
|---|---|---|
| 31 张无 `tenant_id` 的全局表 | 留在平台库；如要复制，改全局 ID | 这些表本来就是全局/平台数据 |
| 172 张有 `tenant_id` 的租户业务表 | Dedicated 库内可保留自增 | 只要跨租户边界不裸用 id，就不会串 |
| 跨租户交换 / 模板发布 / 平台审计表 | 用全局 ID | 需要跨租户唯一标识 |

### 17.5 P4 分库前必须完成的检查

- 所有跨租户 API 使用 `tenantId + id` 或全局 ID
- 所有缓存 key 带 tenantId
- 模板下发不能复制源租户主键，必须生成目标租户新 ID
- 跨租户交换记录使用全局 ID
- 前端不得把雪花 ID 转 `Number()`，必须按字符串传递
- 数据仓库若合并多租户，必须加 `tenant_id` 作为联合主键的一部分

---

## 18. 异步用户身份规则梳理与验证

> 状态：**技术可行性已验证，业务规则未拍板**。  
> 当前只是默认按系统用户 `0` 处理，“用户提交触发的异步后续是否继承原操作人”仍需决策。

### 18.1 现有系统约定

SpringBlade 工作流已有明确系统用户：

```java
WfAuthUtil.SYSTEM = 0L
WfAuthUtil.systemId() = 0L
```

用途：

- 超时自动通过
- 异常兜底自动流转
- 子流程自动推进
- 督办系统日志

### 18.2 实测结果

测试文件：

```text
blade-service/blade-workflow/src/test/java/org/springblade/workflow/WfAsyncIdentityProbeTest.java
```

结果：

```text
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

实测三种上下文：

| 场景 | Flowable CurrentTenant | Blade TenantUtil | Flowable Authentication user | Blade SecureUtil user |
|---|---|---|---|---|
| 默认 async executor | 有，T1 | 空 | 空 | `-1` |
| 包装后（system） | 有，T1 | 有，T1 | `0` | 仍为 `-1` |
| 用户请求线程 | 有 | 有 | 当前用户 | 当前用户 |

关键事实：

- `SecureUtil.getUserId()` 在无请求上下文时返回 `-1`，不是 `null`
- 设置 Flowable `Authentication` 不会让 `SecureUtil.getUserId()` 变成系统用户
- 所以异步线程里业务代码不能依赖 `SecureUtil.getUserId()` 判断操作人

### 18.3 推荐身份规则

#### 租户

所有异步 job 执行前必须：

```java
TenantUtil.use(job.getTenantId(), runnable)
```

#### 引擎审计用户

系统触发的异步 job：

```java
Authentication.setAuthenticatedUserId(String.valueOf(WfAuthUtil.systemId()));
```

即 `"0"`。

#### 业务操作人

异步线程内禁止直接用：

```java
SecureUtil.getUserId()
```

作为业务 operator。

按来源显式决定：

| 异步来源 | operator |
|---|---|
| timer / 超时 / 自动流转 / 补偿 / 重试 | `WfAuthUtil.systemId()` = 0 |
| 用户提交触发的异步后续 | 必须显式携带原始操作人 ID；缺失时降级为 0 + 审计标记 |
| 跨租户交换 | 使用交换协议中登记的系统账号，不能借用当前登录人 |

### 18.4 审计要求

异步产生的关键记录必须包含：

```text
tenantId
operatorId
operatorType = USER / SYSTEM / ASYNC_SYSTEM
source = TIMER / ASYNC_JOB / RETRY / EXCHANGE
traceId
```

否则异步留痕无法解释“谁改的”。

### 18.5 后续增强

如果要支持“用户提交触发的异步后续继承原操作人”，需要把 operatorId 显式写入 job 上下文。Flowable job 本身只有 tenantId，没有业务 operator 字段。

可选做法：

1. 在流程变量里写 `async_operator_id`
2. 自定义 JobProcessor 在 job 创建时写入变量
3. 自定义 Runnable 在执行前读变量并恢复 Authentication / 业务 operator

当前尚未实现，默认按系统用户 `0` 处理。

---

## 19. Redis + SpringBlade 全局 ID 策略

### 19.0 决策摘要

> 状态：方案已记录，最终实施范围待拍板。

```text
按表 Redis 序列：blade:id:seq:{table_name}
切流前按历史最大 ID 初始化水位
禁止直接从当前 blade:workflow:seq=4406 开始；dev 历史最大自增 ID 曾达到 2130709150481592321，现已重编号至 10000000693
推荐 Redis 分段发号 + MySQL 高水位兜底
通过 MyBatis-Plus IdentifierGenerator 接管
核心实体需把 @TableId(type = IdType.AUTO) 改成 ASSIGN_ID
大 ID 前端必须按字符串处理，禁止 Number(id)
```

补充结论：

- 不建议一次性把全部 203 张自增表改成 Redis 发号
- 租户内部业务表可继续本地自增，前提是跨租户引用使用 `tenantId + id` 或全局 ID
- Redis 按表发号优先用于跨租户交换、模板发布、平台审计表
- Redis 序列水位必须大于所有分片历史最大 ID，且不能回退

### 19.0.1 dev 已执行超大 ID 重编号（2026-12-10）

为满足“避免 JS Number 精度问题”，dev 库已将超过 `2^53` 的旧 BIGINT ID 全量重编号。

执行结果：

```text
旧大 ID 数量：694
新号段：10000000000 ~ 10000000693
同步更新字段：38 个
重编号后全库最大自增 ID：10000000693
remaining auto ids > 2^53：0
old big ids remaining in any column：0
```

重编号脚本：

```text
springBlade/log/renumber_big_ids_dev.py
```

映射文件：

```text
springBlade/log/bigid_renumber_mapping_20261210_164748.json
```

执行前备份：

```text
springBlade/log/blade_before_bigid_renumber_20261210_164610.sql
```

校验结论：

- `wf_test_log`、`wf_form_snapshot`、`wf_node_config_audit` 等表的超大 ID 已降到安全范围
- 所有出现旧 ID 的普通字段、JSON、BPMN 字节均已按映射替换
- 相关表 `AUTO_INCREMENT` 已重置到新最大值 + 1
- `mall_cart.sku_id` 1 个孤儿、`mall_product.brand_id` 110 个孤儿在重编号前备份中已存在，不是本次引入

注意：

- 这是 dev 数据治理，不代表生产可以直接照搬
- 生产环境如存在同类超大 ID，需要先做业务停机窗口、双写校验和完整备份
- Redis 发号水位后续应按新的最大 ID（`10000000693`）初始化，而不是旧的 `2130709150481592321`

### 19.0.2 dev 指定 mall 表已改为从 1 连续编号（2026-12-10）

用户确认下列 mall 表可以直接从 1 开始编号，已执行。

范围：

```text
mall_category
mall_product_spec_value
mall_product_spec_attribute
mall_product_album_image
mall_category_attribute_value
mall_product
mall_category_attribute
mall_cart
mall_product_sku
mall_product_attribute_value
mall_product_image
mall_address
mall_brand
mall_product_param
mall_category_param_template
```

执行结果：

```text
目标表：15 张
目标行：693 行
每表新 ID：1 ~ 该表行数
bad target tables: []
reference stat diffs: []
temp ids left in refs: []
```

重编号后：

| 表 | 行数 | 新 ID 范围 |
|---|---:|---|
| `mall_category` | 38 | `1 ~ 38` |
| `mall_product_spec_value` | 91 | `1 ~ 91` |
| `mall_product_spec_attribute` | 41 | `1 ~ 41` |
| `mall_product_album_image` | 80 | `1 ~ 80` |
| `mall_category_attribute_value` | 38 | `1 ~ 38` |
| `mall_product` | 203 | `1 ~ 203` |
| `mall_category_attribute` | 19 | `1 ~ 19` |
| `mall_cart` | 15 | `1 ~ 15` |
| `mall_product_sku` | 98 | `1 ~ 98` |
| `mall_product_attribute_value` | 23 | `1 ~ 23` |
| `mall_product_image` | 21 | `1 ~ 21` |
| `mall_address` | 12 | `1 ~ 12` |
| `mall_brand` | 9 | `1 ~ 9` |
| `mall_product_param` | 2 | `1 ~ 2` |
| `mall_category_param_template` | 3 | `1 ~ 3` |

引用处理：

- 33 组引用关系按字段语义更新
- 匹配引用随新 ID 同步更新
- 重编号后会误变成有效引用的孤儿值，迁移到哨兵号段 `90000000000+`
- 重编号前后每个引用字段的：
  ```text
  总引用数 / 匹配数 / 孤儿数
  ```
  完全一致

脚本：

```text
springBlade/log/renumber_mall_tables_from1.py
```

映射文件：

```text
springBlade/log/mall_id_from1_mapping_20261210_165926.json
```

执行前备份：

```text
springBlade/log/blade_before_mall_id_from1_20261210_165804.sql
```

当前 dev 全库最大自增 ID 仍为：

```text
10000000693
```

仍小于 JS 安全整数 `2^53`。

### 19.0.3 dev 指定 wf 表已改为从 1 连续编号（2026-12-10）

用户指定下列 wf 表仍保留 `10000000xxx`，要求改为从 1 连续编号。

范围：

```text
wf_test_log
wf_node_config_audit
wf_form_snapshot
wf_travel_finance_item
wf_node_operator
wf_custom_operation_right
wf_custom_operation_action
```

引用扫描结论：

- 这 7 张表的旧 ID 只出现在自己的主键列中
- 没有发现外部字段、JSON、BPMN 字节引用这些 ID
- 因此本次不需要引用映射，只做按表两阶段主键重编号

执行结果：

```text
目标表：7 张
目标行：329 行
新 ID：每表 1 ~ 该表行数
bad target tables: []
temp ids left: []
```

实际表状态：

| 表 | 行数 | 新 ID 范围 |
|---|---:|---|
| `wf_test_log` | 6 | `1 ~ 6` |
| `wf_node_config_audit` | 188 | `1 ~ 188` |
| `wf_form_snapshot` | 87 | `1 ~ 87` |
| `wf_travel_finance_item` | 16 | `1 ~ 16` |
| `wf_node_operator` | 24 | `1 ~ 24` |
| `wf_custom_operation_right` | 4 | `1 ~ 4` |
| `wf_custom_operation_action` | 4 | `1 ~ 4` |

说明：

- 执行时发现 `wf_form_snapshot` 比前一次检查多 1 行，实际按 87 行映射
- 所有表 `AUTO_INCREMENT` 已重置为 `MAX(id)+1`
- 全库临时号残留为 0

脚本：

```text
springBlade/log/renumber_wf_tables_from1.py
```

映射文件：

```text
springBlade/log/wf_id_from1_mapping_20261210_170242.json
```

执行前备份：

```text
springBlade/log/blade_before_wf_id_from1_20261210_170218.sql
```

重编号后全库最大自增 ID：

```text
4000000035（blade_role.id）
```

仍小于 JS 安全整数 `2^53`。

#### 19.0.3.1 代码层修复：WfTestLog 不再生成雪花 ID

已确认：

```text
WfTestLog extends TenantEntity
```

但未声明自己的 `@TableId`，会继承 Blade `BaseEntity` 的：

```java
@TableId(value = "id", type = IdType.ASSIGN_ID)
```

同时 `WfInstanceIdGeneratorConfig` 对非 `WfInstance` 实体委托 `DefaultIdentifierGenerator`，因此 `wf_test_log` 新增记录会继续生成雪花 ID。

已修复：

```text
blade-service-api/blade-workflow-api/src/main/java/org/springblade/workflow/entity/WfTestLog.java
```

新增：

```java
@TableId(value = "id", type = IdType.AUTO)
private Long id;
```

并修正过时注释：

```text
blade-service/blade-workflow/src/main/java/org/springblade/workflow/service/impl/WfDefinitionServiceImpl.java
```

```java
// 由雪花 ID 生成器填充
```

改为：

```java
// 由数据库自增填充
```

编译验证：

```text
mvn -o -pl blade-service/blade-workflow -am compile -DskipTests
BUILD SUCCESS
```

### 19.1 现有基础

项目已有 Redis 发号器：

```text
blade-service/blade-workflow/.../service/helper/WfSeqIdGenerator.java
```

实现：

```java
Long id = bladeRedis.incr("blade:workflow:seq");
```

历史 dev 状态（重编号前）：

```text
Redis blade:workflow:seq = 4406
dev blade 库最大自增 ID = 2130709150481592321
```

当前 dev 状态（见 19.0.1 ~ 19.0.3）：

```text
全库最大自增 ID = 4000000035（blade_role.id）
指定大 ID 表已降到 1..N 或安全号段
```

因此**不能**直接把 `blade:workflow:seq` 推广给所有业务表，否则会撞历史 ID。

### 19.2 推荐发号模型

采用：

```text
按表 Redis 序列 + 启动时初始化水位 + MyBatis-Plus IdentifierGenerator
```

Redis key：

```text
blade:id:seq:{table_name}
```

例如：

```text
blade:id:seq:blade_user
blade:id:seq:blade_dept
blade:id:seq:wf_process_definition
blade:id:seq:workflow_bill
```

优点：

- 不同表互不抢号
- 分库后同表跨租户不撞号
- ID 不必因为其他表发号而暴涨
- 便于按表初始化历史最大值

### 19.3 水位初始化

切流前，对每张目标表取所有租户库的最大 ID：

```text
max_id = MAX(all shard max(id))
SET blade:id:seq:{table} = max_id
```

要求：

- 不能从 1 开始
- 必须用 Lua / compare-and-set，避免把水位调低
- Redis 必须开启 AOF，主从切换后检查序列水位

### 19.4 分段发号

不建议每个 ID 都 Redis `INCR`。

推荐 Redis 分段：

```text
INCRBY blade:id:seq:{table} 1000/10000
```

应用本地 AtomicLong 消费号段，消费完再取下一段。

更稳妥的组合：

```text
Redis 分段分配 + MySQL blade_id_sequence 高水位表兜底
```

### 19.5 MyBatis-Plus 接入

当前配置：

```yaml
mybatis-plus.global-config.db-config.id-type: ASSIGN_ID
```

但核心表实体显式声明：

```java
@TableId(value = "id", type = IdType.AUTO)
```

导致全局配置被覆盖。

改造方式：

- 提供 SpringBlade 全局 `@Primary IdentifierGenerator`
- 根据实体的 `TableInfo` 解析表名
- 调用 `blade:id:seq:{table}` 取号
- 把目标实体注解从 `IdType.AUTO` 改为 `IdType.ASSIGN_ID`
- DDL 的 `AUTO_INCREMENT` 可暂时保留，显式 id 插入时不会生效

### 19.6 前端约束

历史最大 ID 曾超过 JS 安全整数：

```text
2130709150481592321 > 2^53
```

当前 dev 最大自增 ID 已降至：

```text
4000000035
```

但生产/其它环境仍需按本节规则检查。

因此：

- 大 ID 必须按字符串传输
- 前端禁止 `Number(id)`
- URL path、query、表单字段统一用 string

### 19.7 分阶段范围

| 优先级 | 表范围 |
|---|---|
| P0 | 跨租户交换、模板发布、平台审计表 |
| P1 | `wf_*`、`workflow_bill`、`form_*`、`modeinfo` 等工作流/表单核心表 |
| P2 | 商城、门户等普通租户业务表 |

不建议一次性切换全部 203 张自增表。

---

## 20. tenant_id 字段补齐结果

### 20.1 补齐范围

dev 库原始统计：

```text
总表数：337
已有 tenant_id：251
缺 tenant_id：86
```

分类：

| 类别 | 数量 | 处理 |
|---|---:|---|
| Flowable / Flw 引擎表 | 43 | 不补小写 `tenant_id`；它们使用 `TENANT_ID_` |
| `v_backup_tables_info` 视图 | 1 | 视图不能 ALTER，不补 |
| 其他物理业务表 | 42 | 统一补 `tenant_id` + 普通索引 |

### 20.2 迁移脚本

新增幂等迁移：

```text
doc/sql/migration/V2026.12.10_001__add_tenant_id_to_remaining_tables.sql
```

字段定义：

```sql
tenant_id VARCHAR(36) NOT NULL DEFAULT '000000' COMMENT '租户ID'
```

索引：

```sql
idx_{table_name}_tenant_id
```

脚本特性：

- 使用 `information_schema` 判断列/索引是否已存在
- 已存在则跳过，可重复执行
- 排除 `act_` / `flw_` 引擎表
- 排除 VIEW

### 20.3 执行结果

执行前备份：

```text
springBlade/log/blade_before_tenant_id_backfill_20261210_161045.sql
```

验证结果：

```text
remaining non-engine tables without tenant_id: 0
tenant_id indexes: 80
IDEMPOTENT_OK
```

补齐后：

```text
带 tenant_id 的表：293
```

### 20.4 注意事项

- 添加 `tenant_id` 字段不等于自动开启租户过滤  
  只有实体继承 `TenantEntity` 或配置进 `blade.tenant.tables` 才会被 MyBatis-Plus 租户插件过滤
- `blade_dict`、`blade_role_menu`、`blade_package_menu` 等已确认作为全局共享表，见第 22 节；仓库配置模板已加入 `exclude-tables`，但运行中的 Nacos 发布状态需单独确认
- 新增字段默认 `000000`，存量数据归到默认租户
- 引擎表不要重复加小写 `tenant_id`，继续用 `TENANT_ID_`

---

## 22. 全局共享表口径（已确认）

用户已确认：

```text
blade_dict、blade_role_menu、blade_package_menu 等仍作为全局共享表。
```

因此这些表即使物理上存在 `tenant_id` 字段，也**不参与 MyBatis-Plus 租户插件的自动隔离**。

> **口径澄清（2026-12-13 实测修正）**：`exclude-tables` 只保证「不被租户插件自动加 `tenant_id` 条件」，
> 不等于「业务代码不能按租户过滤」。菜单类表（见 22.6）属于**结构共享 + 租户副本**模式：
> 插件不过滤，但业务层（`MenuServiceImpl`）显式按 `tenant_id` 过滤副本，这是 E10「应用共享、数据隔离」的正确落地。

### 22.1 已确认全局表清单

| 表 | 说明 | 实体风险 |
|---|---|---|
| `blade_menu` | 菜单表：**功能结构由平台统一维护，按租户存副本**（`source_menu_id` 关联原始菜单），业务层显式按 `tenant_id` 过滤（详见 22.6） | 当前实体未继承 `TenantEntity`；已加入 exclude-tables，避免插件自动过滤干扰业务层副本过滤 |
| `blade_role_menu` | 角色-菜单关联表 | 当前实体未继承 `TenantEntity` |
| `blade_role_scope` | 角色-数据权限 / 接口权限关联表 | 当前实体未继承 `TenantEntity` |
| `blade_top_menu_setting` | 顶部菜单设置表 | **继承 `TenantEntity`，必须排除** |
| `blade_tenant_package` | 产品包定义表 | **继承 `TenantEntity`，必须排除** |
| `blade_package_menu` | 产品包-菜单关联表 | 当前实体未继承 `TenantEntity` |
| `blade_dict` | 字典表 | 当前实体未继承 `TenantEntity` |
| `blade_dict_option` | 字典选项表 | 作为字典子表一并排除 |

### 22.2 配置调整

文件：

```text
doc/nacos/blade.yaml
```

已将原来的注释说明改为实际配置：

```yaml
blade:
  tenant:
    exclude-tables:
      - blade_menu
      - blade_role_menu
      - blade_role_scope
      - blade_top_menu_setting
      - blade_tenant_package
      - blade_package_menu
      - blade_dict
      - blade_dict_option
```

说明：

- `BladeTenantHandler.ignoreTable()` 中 `excludeTables` 是最高优先级
- 命中后不会自动追加 `tenant_id` 条件
- 这是保证全局共享语义的关键配置

### 22.3 实体层结论

已核实：

```text
TopMenuSetting extends TenantEntity
TenantPackage extends TenantEntity
```

这两类如果不排除，会被 MyBatis-Plus 租户插件自动加 `tenant_id` 条件，导致全局配置只对一个租户可见。

其他实体当前未继承 `TenantEntity`，但仍加入 `exclude-tables`，防止后续实体改造时意外被租户过滤。

### 22.4 查询约定

全局共享表允许：

```text
不加 tenant_id 条件查询全量配置
```

全局共享表禁止：

```text
依赖租户插件自动追加 tenant_id（这些表已在 exclude-tables）
用 tenant_id 隔离字典/产品包定义等纯全局配置数据
把某个租户的修改写死到这些全局表的 tenant_id
```

**例外（菜单类表，详见 22.6）**：`blade_menu` 虽在 exclude-tables，但属于「结构共享 + 租户副本」，
业务层**必须**按 `tenant_id` 显式过滤副本，否则会出现多个租户的同名重复菜单。这与"禁止按租户过滤全局配置"不矛盾——
这里过滤的是**租户自己的菜单副本**，不是把全局配置切成多份。

如果未来需要“主租户统一下发、子租户可覆盖”，应另建租户覆盖表，而不是把这些全局表改成租户表。

### 22.5 与字段补齐的关系

本次 tenant_id 补齐仍然给部分全局表加了字段，例如：

```text
blade_dict
blade_role_menu
blade_package_menu
```

但字段含义只是：

```text
默认 000000，兼容表结构统一
```

不代表这些表开始租户隔离。

实际隔离行为由：

```text
实体是否继承 TenantEntity
+ blade.tenant.exclude-tables
+ 业务 SQL 是否手写 tenant_id
```

共同决定。

### 22.6 菜单的租户可见性口径（2026-12-13 实测确认）

**E10 对齐**：E10 的核心理念是「应用共享、数据隔离」——菜单作为**资源权限**按租户校验，
应用配置和流程模板由主租户统一下发。E10 并未主张「菜单数据行全局共享」。

**本系统实际模型**（与 E10 一致）：

```text
平台 000000 维护原始菜单（一套功能结构）
  → 产品包 blade_tenant_package 授权菜单集合（blade_package_menu.menu_id）
  → 租户分配产品包（blade_tenant.package_id）
  → 子租户落 blade_menu 副本（source_menu_id = 原始菜单ID）
  → 业务层 MenuServiceImpl 按 tenant_id 过滤副本 + 产品包二次过滤
```

- `blade_menu` 在 exclude-tables，**租户插件不自动过滤**；但 `MenuServiceImpl` 显式按 `tenant_id`
  过滤副本（routes/buttons/grantTree 等），这是必须的业务过滤，不是配置错误。
- 实测数据：000000 259 条、083914 61 条、916793 45 条菜单副本（按 tenant_id 分存）。

**平台管理员特权（B 方案收紧，2026-12-13）**：

```text
「看全部菜单」= 000000 租户 且 administrator 角色（PlatformAdminUtil.isPlatformAdmin）
普通 000000 用户：不再看全部，只看自己角色授权/产品包下发的菜单
每次放行全部写审计：PlatformAdminUtil.auditBypass("menu:full-view"/"menu:grant-tree", ...)
```

- 判定不可用 roleId=1（库中 id=1 是「手机端角色」），用框架的 `SecureUtil.isAdministrator()`
  （即 role_name 含 `administrator`，实测 admin 的 JWT role_name=`workflow,administrator`）。
- 验证：admin（有 administrator）grant-tree 返回 16 节点（全部）；yty（000000 普通用户）返回 3 节点（角色授权），
  且 admin 的每次放行均有 BYPASS 审计日志。

**结论**：文档此前「blade_menu 所有租户共享同一套菜单结构」的表述容易误读为「菜单数据行全局共享」，
准确口径应为「**功能结构共享、数据按租户存副本、权限按租户校验、000000 平台管理员特权看全且审计**」。

---

## 21. 业务表 ID 与异步用户身份决策

本章集中记录两个决策。前面第 17/18/19 章是证据和验证，本章是选择项与最终口径。

> 2026-12-10 更新：决策 A 的目标范围已明确；决策 B 已参考 E10 公开资料重新梳理。

### 21.1 决策 A：业务表主键策略

> 已定范围（2026-12-10）：**跨租户交换 / 模板发布 / 平台审计表统一使用 Redis 按表发号**。  
> 租户内部业务表仍保留本地自增，跨租户引用使用 `tenantId + id` 或全局 ID，不做全量雪花化。

#### 目标

解决 Dedicated 租户分库后，本地自增主键跨库重复的问题，同时控制改造成本。

#### 选项 A1：全部业务表改雪花 / ASSIGN_ID

做法：

```text
@TableId(AUTO) -> @TableId(ASSIGN_ID)
```

优点：

- 主键天然全局唯一
- 改造规则统一

缺点：

- 203 张表、100+ 实体都要改
- 存量数据不改，新旧 ID 号段混用
- 雪花 ID 超过 JS 安全整数，前端必须全链路 String
- 现有大量测试、脚本、数据映射依赖小整数

结论：**不建议作为第一步**。

#### 选项 A2：保留租户业务表本地自增，只治理跨租户引用

做法：

- Dedicated 库内业务表继续自增
- 跨租户 API / 缓存 / 交换记录统一用：
  ```text
  tenantId + id
  ```
  或额外 `global_id`
- 模板下发生成目标租户新 ID，不复制源 ID

优点：

- 改造面最小
- 保留当前小整数 ID 和已有数据习惯
- 前端不用全量改字符串 ID

缺点：

- 必须严查所有裸 ID 场景
- 数据仓库合并时必须带 tenant_id
- 平台级交换表仍需要全局 ID

结论：**推荐作为基础策略**。

#### 选项 A3：SpringBlade + Redis 按表发号

做法：

```text
blade:id:seq:{table_name}
```

- 启动时按所有分片 `MAX(id)` 初始化水位
- MyBatis-Plus `IdentifierGenerator` 按实体表名取号
- 目标实体改为 `ASSIGN_ID`
- 推荐 Redis 分段 `INCRBY`，MySQL 高水位表兜底

优点：

- 同表跨租户 ID 不冲突
- 表间序列独立，不会无意义暴涨
- 项目已有 `WfSeqIdGenerator` 基础

缺点：

- 需要初始化水位，不能从 1 开始
- Redis 持久化/主从切换必须治理
- 当前最大 ID 已超过 JS 安全整数，大 ID 必须 String
- 需要改实体注解和发号接入

结论：**推荐用于跨租户交换、模板发布、平台审计等关键表；不建议一次性覆盖全部 203 张表**。

#### 推荐组合

```text
租户内业务表：A2，保持本地自增
跨租户交换/模板/平台审计：A3，Redis 按表发号
全量改雪花：暂不做
```

#### 验收标准

- 任意 Dedicated 租户库中同表新 ID 不与其他租户同表 ID 冲突
- 所有跨租户 API 不再只凭裸 id 定位资源
- Redis 序列水位大于所有分片历史最大 ID
- Redis 重启/主从切换后不回退
- 前端不对大 ID 做 `Number()`

---

### 21.2 决策 B：异步用户身份规则

#### E10 参考结论（2026-12-10）

E10 公开资料没有一份专门文档系统说明“async/MQ/定时任务的 operator 上下文如何传播”，但从官方开关、帮助文档和二开资料可以确认：

| E10 场景 | 身份处理 | 证据强度 |
|---|---|---|
| 页面提交的异步流程 | 异步只改变执行时机，不换操作人；提交人仍是页面当前用户 | 推断，基于接口/开关语义 |
| openapi 创建/提交流程 | 请求必须显式带 `userid`，该 userid 即流程发起人/操作人 | 公开接口资料 |
| openapi 异步提交 | 需 `wfc_openapi_submit_is_async=1`；userid 在进入异步前确定 | 官方开关说明 |
| 机器人节点 | 默认是机器人身份；`wfc_robot_upload_2_creator=1` 可改为创建人身份 | 官方开关说明 |
| 定时/日期触发动作流 | 配置里显式设置“操作人”，通常是系统管理员、动作流管理员或指定人员 | 官方帮助文档 |
| 普通计划任务 | 无登录会话，`UserContext.getCurrentUser()` 通常取不到；必须显式传操作人 | 二开指南/通用机制 |

关键开关：

```text
wfc_request_async_submit_use_mq
  0 = 本地线程池
  1 = MQ

wfc_openapi_submit_is_async
  0 = openapi 不可异步
  1 = openapi 流程提交可异步

wfc_robot_upload_2_creator
  0 = 机器人身份保存/提交（默认）
  1 = 以创建人身份保存/提交

wfc_task_need_compensate
  0 = 不做补偿
  1 = 超时/机器人/限时征询走定时补偿
```

#### 对 SpringBlade 的启示

E10 不是“所有异步任务都继承当前登录人”，而是按来源区分：

```text
用户提交的异步流程     -> 保留原提交人
机器人 / 自动任务      -> 使用机器人或配置的系统身份
定时任务 / 动作流      -> 显式配置操作人
后台补偿 / MQ 消费     -> 不依赖登录上下文，显式传 operator
```

因此 SpringBlade 不应只做一个统一的“当前用户继承”方案，而应按异步来源区分身份。

参考来源：

```text
E10 流程功能开关说明
https://weapp.eteams.cn/build/techdoc/wdoc/index.html#/public/doc/0862a71b-c679-4573-a0d3-09e2be51b1ae

E10 定时批量触发帮助（操作人配置）
https://eteams.cn/community/help/1970537277505684048

E10 按日期字段触发帮助（操作人可设系统管理员或指定人员）
https://eteams.cn/community/help/1973027828182264444

E10 后端二次开发指南（UserContext 在后台/远程调用中可能取不到当前用户）
https://github.com/YaoLilin/weaver-dev-knowledge/blob/main/E10/E10%20%E5%90%8E%E7%AB%AF%E4%BA%8C%E6%AC%A1%E5%BC%80%E5%8F%91%E6%8C%87%E5%8D%97.md
```

证据边界：

- 官方开关/帮助文档能直接证明：
  - async 提交可走 MQ 或本地线程池
  - openapi 异步需要单独开关
  - 机器人身份可通过开关切换为创建人身份
  - 定时/日期触发动作流显式配置操作人
- “页面提交异步后不换操作人”是基于接口和开关语义的推断，不是官方一句原文
- 普通计划任务/MQ 消费不能依赖 `UserContext` 是后端通用机制，E10 二开资料也提示远程调用可能取不到当前用户

#### 目标

确定 async / timer / 补偿 / 跨租户交换等异步操作时，审批日志、操作人、审计记录应显示谁。

#### 已知事实

- 异步线程没有 request
- `SecureUtil.getUserId()` 返回 `-1`
- `CurrentTenant` 可从 job 的 `TENANT_ID_` 恢复
- Blade `TenantUtil.use()` 可恢复 tenantId
- Flowable `Authentication` 可恢复引擎审计用户
- 当前 `WfAuthUtil.systemId() = 0`

#### 选项 B1：全部按系统用户 `0`

做法：

```java
TenantUtil.use(job.getTenantId(), () -> {
    Authentication.setAuthenticatedUserId("0");
    ...
});
```

优点：

- 最简单
- 与现有“超时/补偿/自动流转”口径一致
- 不需要改 job 创建链路

缺点：

- 用户提交触发的异步后续，日志里看不到真实提交人
- 前端可能把自动流转误认为管理员手工操作

结论：**可作为默认兜底**。

#### 选项 B2：用户触发的异步后续继承原操作人

做法：

- 在 job 创建/流程变量中写入：
  ```text
  async_operator_id
  async_operator_type
  ```
- 自定义 Runnable 执行前读取并恢复：
  - Flowable `Authentication`
  - 业务显式 operator 上下文

优点：

- 审计更准确
- 用户发起的异步动作能显示真实操作人

缺点：

- 需要改 job 创建链路
- Flowable job 本身没有 operator 字段，必须靠流程变量或自定义属性
- 需要处理用户跨租户身份映射

结论：**推荐作为第二阶段增强**。

#### 选项 B3：全部使用平台固定系统账号

做法：

- 所有异步操作固定使用某个真实系统账号，例如 `system`
- 不是 `0`，而是库中存在的用户

优点：

- 用户表中有对应人员信息
- 审批日志可显示姓名

缺点：

- 系统账号属于哪个租户不好定义
- 跨租户场景容易污染用户归属
- 与现有 `SYSTEM=0` 约定冲突

结论：**不推荐**。

#### 推荐规则（按 E10 口径对齐）

```text
用户提交的异步流程：保留原提交人 operatorId
timer / 超时 / 自动流转 / 补偿 / 机器人：operator = 0（或配置的机器人身份）
openapi / MQ 触发：请求或消息中必须显式携带 operatorId
跨租户交换：使用交换协议登记的系统账号
缺失 operator 上下文：降级为 0，并写审计标记
```

这条规则对齐 E10 的核心思路：

```text
用户动作不丢用户身份；
系统动作使用系统/机器人身份；
后台任务不依赖登录上下文，必须显式传 operator。
```

#### 必须记录的审计字段

```text
tenantId
operatorId
operatorType = USER / SYSTEM / ASYNC_SYSTEM
source = TIMER / ASYNC_JOB / RETRY / EXCHANGE
traceId
```

#### 验收标准

- timer / 超时 / 补偿日志 operator = 0
- 用户提交触发的异步节点能恢复真实 operator（若 B2 实施）
- 缺少 operator 上下文时降级为 0，并写审计标记
- 任意异步日志都能说明来源和租户
- 业务代码不再依赖 `SecureUtil.getUserId()` 判断异步操作人

---

### 21.3 当前结论与后续动作

#### A 已定

```text
租户内业务表：保留本地自增
跨租户交换 / 模板发布 / 平台审计表：统一 Redis 按表发号
不做全量雪花化
```

后续动作：

- 先列出需要 Redis 按表发号的表清单
- 增加 `blade_id_sequence` 高水位表或等效机制
- 通过 `@Primary IdentifierGenerator` 按实体/表选择发号器
- 覆盖 `assignId` 与 `nextId`，避免只改全局 `id-type` 误伤普通表

#### B 已定口径

```text
用户提交的异步流程：保留原提交人
系统自动任务：operator = 0
openapi / MQ：显式携带 operatorId
跨租户交换：使用交换协议登记的系统账号
缺失上下文：降级为 0 + 审计标记
```

后续动作：

- 在用户提交触发 async job 时写入 `async_operator_id`
- 在异步 Runnable 中恢复 `TenantUtil` + `Authentication` + 业务 operator
- 禁止异步链路依赖 `SecureUtil.getUserId()` 作为业务操作人
- timer / 补偿 / 机器人节点统一使用 `WfAuthUtil.systemId()`

---

## 23. 当前状态复核与遗漏项（2026-12-10）

### 23.1 当前已经落地的内容

| 项目 | 状态 | 说明 |
|---|---|---|
| Flowable fork patch | 已改源码 + 本地 jar 已更新 | `DbSqlSessionFactory`、`TenantAwareDataSource`；本地 `E:\project\mavenLib` 与 `.m2` 已覆盖 |
| 多 schema async/timer | 已通过 Spike | H2、MySQL、两种 executor 均通过 |
| `tenant_id` 字段补齐 | dev 库已执行 | 非引擎物理表已补齐，共 293 张表有 `tenant_id` |
| 全局共享表配置模板 | 已写入仓库配置 | `doc/nacos/blade.yaml` 已配置 `exclude-tables` |
| dev 大 ID 治理 | 已执行 | 历史最大 ID 已降到 `4000000035` |
| 指定 mall / wf 表从 1 重编号 | 已执行 | 详见 19.0.2、19.0.3 |
| `WfTestLog` 自增修复 | 已改代码 + 编译通过 | 但运行服务尚未部署验证 |

### 23.2 当前最重要的遗漏：运行环境和治理没有落地

这是当前最不能漏掉的一点：

```text
很多改动已经在源码、脚本、dev 数据库和本地 Maven 仓库里完成，
但还没有等价于“生产/共享 dev 运行时已经切换成功”。
```

具体未落地项：

1. **运行中的 blade-workflow 服务未重新构建/部署/重启**
   - `WfTestLog` 的 `@TableId(AUTO)` 修改只编译通过，未部署
   - Flowable patch jar 只更新了本地 Maven 仓库
   - 运行服务如果仍用旧 jar，仍可能走旧行为

2. **运行中的 Nacos 配置未发布**
   - 仓库模板 `doc/nacos/blade.yaml` 已配置 `exclude-tables`
   - 但实际 Nacos 配置中心是否已发布未验证
   - 未发布前，全局共享表仍可能被租户插件过滤

3. **Flowable fork 没有正式分支/版本治理**
   - 当前工作区是修改状态
   - 没有 commit / tag / patch 版本说明
   - CI 或其它开发者机器上不会自动获得这些修改
   - 需要建立：
     ```text
     upstream/flowable-8.1.x
     blade/flowable-8.1.x-springblade
     BLADE-PATCH 标记
     构建脚本
     ```

4. **其他环境未迁移**
   - `tenant_id` 补齐迁移只在 dev 执行
   - ID 重编号脚本只在 dev 执行
   - test / prod 需要分别备份、核对、灰度执行，不能直接照搬 dev

5. **迁移窗口未演练**
   - 双读校验
   - CDC 增量同步
   - 灰度切流
   - 一键回滚
   都还没有生产级演练

### 23.3 文档中需要按“历史 vs 当前”理解的地方

以下章节保留为历史推导/审计过程，不代表当前最终状态：

| 章节 | 当前理解 |
|---|---|
| 第 11 节 | `exclude-tables` 当时为空；当前仓库模板已配置，见第 22 节 |
| 第 14.4 节 | “不推荐 fork”是历史建议；第 15 节已改为 fork-first |
| 第 16.6 节 | 当时是阻塞复现；第 16.8 节已修复 |
| 第 19.1 节 | `2130709150481592321` 是历史最大值；当前 dev 最大为 `4000000035` |
| 第 19.6 节 | “当前最大 ID 超过 2^53”仅对历史数据成立；dev 已治理，生产仍需检查 |
| 第 21 节 | 业务 ID 最终策略、异步身份最终规则仍未正式拍板 |

### 23.4 当前还没拍板的两个业务决策

#### A. 业务表 ID 最终策略

dev 已做临时治理，但生产策略未正式拍板：

```text
租户内业务表：是否长期保留本地自增
跨租户交换 / 模板 / 平台审计：是否统一 Redis 按表发号
是否全量改 ASSIGN_ID：暂不建议
```

#### B. 异步用户身份规则

技术上已验证，业务上仍需明确：

```text
系统触发异步任务：operator = 0
用户触发异步后续：是否继承原操作人
跨租户交换：使用哪个系统账号
```

### 23.5 当前优先级建议

1. **先把运行服务切到新代码/新 jar**
2. **发布 Nacos `exclude-tables` 配置**
3. **建立 Flowable fork 分支和构建脚本**
4. **拍板业务 ID 策略**
5. **拍板异步身份规则**
6. **做一次完整生产级迁移/回滚演练**

### 23.6 当前最没把握的部分

按不确定性排序：

1. **生产切流与回滚**  
   目前只做 dev 和 Spike，没有真实生产数据量、并发量、停机窗口、CDC 延迟验证。

2. **Flowable fork 的长期维护**  
   技术上已跑通，但分支、版本、CI、升级 rebase 策略还没建立。

3. **业务 ID 策略的最终选择**  
   dev 已重编号，但长期是“租户内自增 + 跨租户全局 ID”，还是更大范围 Redis 发号，还没正式拍板。

4. **异步用户继承规则**  
   技术可做，但产品口径未定。

5. **实际 Nacos 与运行服务是否已同步**  
   仓库文档和本地 jar 已更新，但运行时状态需要单独核验。
```


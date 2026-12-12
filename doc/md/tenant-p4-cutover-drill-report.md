# P4 灰度切流演练报告（平台租户 000000 → blade_platform）

> 日期：2026-12-11
> 依据：改造方案 P4 / `tenant-p4-cutover-checklist.md`
> 决策：业务租户全部 SHARED 不切；平台租户 000000 规划 PLATFORM → platform_ds（独立实例形态）；本次为**演练**，未切生产流量。

## 1. 已执行

| 步骤 | 操作 | 结果 |
|---|---|---|
| 1. 建独立库 | `CREATE DATABASE blade_platform` + 全表结构复制（345 表） | ✅ 348 对象（含 3 视图） |
| 2. 数据迁移 | 301 表按 `tenant_id='000000'`、22 表按 `TENANT_ID_='000000'`、22 全局表全量 | ✅ 无错误 |
| 3. 全局表修正 | 发现 `blade_menu` 等全局表被误按租户过滤（427→267），修正为全量 | ✅ menu 428 / dict 41 / role_menu 707 两库一致 |
| 4. 注册表激活 | `blade_tenant_datasource.platform_ds` status=1，指向 `blade.datasource.platform.*` | ✅ |
| 5. 配置补齐 | 仓库模板 + Nacos 运行配置新增 `blade.datasource.platform`（url/user/password） | ✅ API 读取确认含 platform 配置 |
| 6. 双读校验 | `V2026.12.11_001` 对比 7 张租户表 + 3 张全局表的 count/max_id | ✅ 两库完全一致 |
| 7. 配置发布方式 | 直接更新 `nacos.config_info.content`（绕过 refresh 广播） | ✅ 避免上次 auth Druid driver=null |
| 8. 服务验证 | workflow 重启后健康 UP | ✅ |

## 2. 双读校验数据

| 表 | 主库 blade | 平台库 blade_platform |
|---|---|---|
| blade_user | 527 / max 710 | 527 / max 710 |
| blade_dept | 63 / max 77 | 63 / max 77 |
| blade_role | 19 / max 4000000035 | 19 / max 4000000035 |
| blade_post | 65 / max 65 | 65 / max 65 |
| wf_process_definition | 5 / max 113 | 5 / max 113 |
| act_hi_procinst | 34 | 34 |
| act_ru_task | 11 | 11 |
| blade_menu（全局） | 428 | 428 |
| blade_dict（全局） | 41 | 41 |
| blade_role_menu（全局） | 707 | 707 |

## 3. 回滚演练

回滚开关设计：`blade_tenant.data_mode` 从 PLATFORM 改回 SHARED，或 `TenantDataSourceRouter` 配置回退。

```sql
-- 回滚：停用 platform_ds（切流失败时执行）
UPDATE blade_tenant_datasource SET status=0 WHERE datasource_key='platform_ds';
-- 验证：TenantDataSourceRouter.resolve('000000') 应回退 default
```

**本次演练未实际切流**，故回滚开关未触发；脚本已准备，可用 SQL 直接执行。

## 4. 未执行（按决策/范围）

- ❌ 业务租户实际切流（决策：全部 SHARED）
- ❌ `@DS("platform_ds")` 真正切换 DataSource（代码层 router 仅返回 key，未接 dynamic-datasource 的 holder）
- ❌ 1% → 单租户 → 批量的真实灰度切流（无生产流量可切）
- ❌ CDC 增量同步（演练为一次性全量）
- ❌ 平台服务物理分离（决策：共享部署）

## 5. 演练结论

数据层迁移与双读校验通过，配置层缺口已补齐并验证生效，回滚脚本已准备。
**距"可直接切生产"还差**：代码层真正接通 `@DS` 路由（T4-1 的 `TenantDataSourceDecision` 当前是 no-op 决策记录），以及生产环境的 CDC/灰度/回滚实操。

## 6. 产物

- 迁移脚本：`backup_defid_reset/migrate_platform_data.sql`、`global_tables_only.sql`
- 结构：`backup_defid_reset/blade_schema_only.sql`
- 校验：`doc/sql/migration/V2026.12.11_001__platform_cutover_verify.sql`
- 配置：`doc/nacos/blade.yaml`（platform datasource + portal skip + exclude-tables）

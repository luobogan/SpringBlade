# 多租户改造 — 其它环境迁移 Runbook（test / prod）

> 日期：2026-12-11
> 说明：本次改造的 dev 迁移脚本、源码改动已在 D 盘工作区完成；test/prod **未执行**。
> 本 Runbook 给出按顺序执行清单、回滚点与验证方式。

## 1. 迁移脚本执行顺序（test/prod 各执行一次，按顺序）

| # | 脚本 | 作用 | 前置/风险 |
|---|---|---|---|
| 1 | `V2026.12.01_002__node_link_more.sql` | wf_node_link 补 4 列 | 幂等 |
| 2 | `V2026.12.04_001__node_link_is_default.sql` | 补 is_default | 幂等 |
| 3 | `V2026.12.10_001__add_tenant_id_to_remaining_tables.sql` | 补齐 tenant_id（dev 已执行） | **先备份全库** |
| 4 | `V2026.12.10_002__tenant_scope_core_unique_keys.sql` | 12 个唯一键加 tenant_id | 需先查跨租户冲突 |
| 5 | `V2026.12.10_003__create_blade_id_sequence.sql` | 高水位表 | 水位按本环境 MAX(id) 调整，不能照搬 dev |
| 6 | `V2026.12.10_004__tenant_tree_and_lifecycle.sql` | 租户树字段 | 幂等 |
| 7 | `V2026.12.10_005__template_subscription.sql` | 模板包/订阅表 | 新表 |
| 8 | `V2026.12.10_006__tenant_feature_config.sql` | 租户配置/历史表 | 新表 |
| 9 | `V2026.12.10_007__tenant_datasource_registry.sql` | 数据源注册表 | 新表 |
| 10 | `V2026.12.10_008__tenant_migration_verify_helper.sql` | 校验视图 | 只读 |
| 11 | `V2026.12.10_009__tenant_exchange_center.sql` | 交换中心三表 | 新表 |
| 12 | `V2026.12.10_010__fix_new_tables_audit_columns.sql` | 补审计列 | 幂等 |
| 13 | `V2026.12.11_001__platform_cutover_verify.sql` | 双读校验 | 只读 |
| 14 | `V2026.12.11_002__exchange_approval_inst.sql` | 审批实例字段 | 需先有 9 |
| 15 | `V2026.12.11_004__register_exchange_approval_definition.sql` | 注册审批流程定义 | 需 BPMN 已部署 |
| 16 | `V2026.12.11_005__exchange_record_id_mapping.sql` | id_mapping 列 | 幂等 |

**Redis 水位初始化**（不能用 bladeRedis.set() 写序列化对象，必须 SET 字符串）：

```
AUTH <pwd>
SET blade:id:seq:blade_tenant_exchange_agreement <本环境MAX>
SET blade:id:seq:blade_tenant_exchange_record <本环境MAX>
SET blade:id:seq:blade_tenant_exchange_log <本环境MAX>
SET blade:id:seq:blade_template_package <本环境MAX>
SET blade:id:seq:blade_template_subscription <本环境MAX>
```

## 2. Nacos 配置变更（test/prod 各自发布）

- `blade.tenant.exclude-tables`（8 张全局表）—— **必须发布**，否则全局菜单/字典被隔离
- `blade.secure.skip-url` 加 `/login-template/current`、`/pre-login/**`（服务内路径，非 `/blade-portal/...`）
- `blade.datasource.platform`（如启用平台独立库）
- `oss.tenant-mode: true`（声明式）
- 注意：**避免整份 POST 覆盖配置**触发全服务 refresh（dev 曾导致 auth Druid driver=null）；建议用 Nacos 控制台增量修改或直接更新 DB 后重启相关服务。

## 3. 构建/部署

1. `blade-tool`：构建 blade-starter-tenant（含 BLADE-PATCH set/clear），同步到两仓库
2. `flowable-engine`：切 `blade/flowable-8.1.x-springblade` 分支，按 `BLADE-PATCH.md` 构建
3. `SpringBlade`：全量构建（先 api 模块 install，再业务模块）
4. 按 gateway → auth → system → workflow → formmode → 其它 顺序重启
5. 前端：构建发布（无后端依赖变更）

## 4. 验证清单（每环境）

- [ ] 登录成功；`GET /blade-system/tenant/tree` 200
- [ ] 跨租户隔离测试：`WfMultiTenantIsolationTest` 全绿
- [ ] 全局表可见性：`blade_menu` 在两租户下都能查出全量
- [ ] `GET /blade-tenant-feature/value` 返回预期默认
- [ ] `POST /blade-exchange/agreement` 创建成功且 `approvalInstId` 非空
- [ ] `redis GET blade:id:seq:*` 返回数字字符串（非 Java 序列化字节）

## 5. 回滚点

| 场景 | 回滚方式 |
|---|---|
| Nacos 配置导致服务异常 | 控制台回滚配置版本 + 重启服务 |
| 迁移脚本执行后业务异常 | 按备份还原数据库（脚本执行前必须 `mysqldump` 全库） |
| 平台库切流失败 | `UPDATE blade_tenant_datasource SET status=0 WHERE datasource_key='platform_ds'` |
| Flowable fork 不兼容 | 切回原生 8.1.0-SNAPSHOT jar，重建 workflow |
| 代码版本回退 | git revert 对应 commit（Blade 侧 patch 分布在 blade-tool / SpringBlade 两仓库） |

## 6. 生产切流演练（P4 Checklist）

见 `tenant-p4-cutover-checklist.md` 与 `tenant-p4-cutover-drill-report.md`（dev 已完成全量迁移+双读校验，未实际切流）。
生产必须补：CDC 增量同步、1%→单租户→批量灰度、双读一致性监控、一键回滚实操。

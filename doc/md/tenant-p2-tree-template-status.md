# P2 租户树与模板下发 — 实施记录

> 日期：2026-12-10
> 依据：改造方案 P2（T2-1 ~ T2-3）
> 状态：后端主干完成；前端树视图完成；模板下发复杂内容留 P5 交换中心完善

## T2-1 租户树与生命周期字段

**DDL**：`doc/sql/migration/V2026.12.10_004__tenant_tree_and_lifecycle.sql`（已执行，幂等）
- `blade_tenant` 加 `parent_id / tenant_path / tenant_level / tenant_type / data_mode / datasource_key` + 3 索引
- 存量 10 个租户初始化为根租户（level=1, SHARED, path=/{tenantId}）
- 备份：`backup_defid_reset/blade_tenant_before_tree.sql`

**后端**：
- `Tenant` 实体补 9 个字段（含原表已有但未映射的 `accountNumber/expireTime`）
- `TenantServiceImpl.saveTenant`：默认值填充、DEDICATED 必须有 datasourceKey、按 parentId 推导 path/level
- 新增 `GET /tenant/tree` + `ITenantService.selectTree()`：超管全量，非超管通过 `tenant_path IN (祖先路径)` 仅见自身及祖先链

## T2-2 租户树形管理前端

- `Tenant.tsx`：Tenant interface 补树字段；tenants 映射补树字段；新增 Segmented「列表/租户树」切换；树视图用 antd `Tree`（按 parentId 组装，选中后显示路径/数据模式并可编辑）
- `TenantPackage.tsx:161`：修 `Number(k)` 精度问题 → `String(k)`
- `services/system/tenant.ts`：tenantPackageApi 的 id 参数统一 `string | number`，避免前端 Number() 截断雪花 ID
- 验证：biome 检查租户文件无新增 error（既有 6 个 noArrayIndexKey 等为历史问题）；vitest 71/71

## T2-3 模板包发布/订阅

**DDL**：`doc/sql/migration/V2026.12.10_005__template_subscription.sql`（已执行）
- `blade_template_package`（版本包，唯一键 source_tenant+code+version）
- `blade_template_subscription`（订阅关系，唯一键 template_id+target_tenant）
- 两表追加到 `blade_id_sequence` 水位表

**后端**（blade-system）：
- 实体 `TemplatePackage` / `TemplateSubscription`（继承 TenantEntity，id ASSIGN_ID + ToStringSerializer）
- `TemplateServiceImpl`：publish（版本号自动+1，Redis 按表发号）、available、subscribe（幂等）、subscriptions、deliver（生成目标租户新 ID 映射，不复制源主键）
- `TemplateController`：`POST /blade-template/publish`、`GET /available`、`POST /subscribe`、`GET /subscriptions`、`POST /deliver/{id}`

**验证**：blade-system-api / blade-system 编译 BUILD SUCCESS；Redis 序列 `blade:id:seq:blade_template_package` 水位 4000000035→4000000036 正常

## 4. 未覆盖点 / 后续

- `deliver()` 当前仅生成 `id_mapping`（从 content 中 `sourceId` 占位提取），**未真正创建目标租户的流程/表单实例**；需 P5 交换中心结合 Feign 调用 blade-workflow/formmode 完善
- 前端尚未提供模板发布/订阅页面（后端 API 已就绪）；可在后续 P5 交换中心 UI 一并实现
- 租户树目前只支持展示与选中编辑，**拖拽调整父子关系未实现**；移动租户需重算后代 path/level，属高风险操作，建议在 P4 前单独设计
- E2E 受阻：网关服务发现异常（直连 system 200、经网关 404），非本次代码改动；已在 P0 记录同类问题

## 5. 回归结果

- 后端 blade-system-api / blade-system 编译 BUILD SUCCESS
- P0/P1 全部单测保持通过（biome/vitest 71/71）

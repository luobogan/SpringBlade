# 建模表单 ID 自增改造计划

> 文档状态：已决策并执行改造  
> 整理日期：2026-12-09  
> 适用范围：SpringBlade `blade-formmode` 表单建模模块 + `ant-design-pro` 表单建模前端

## 0. 最终决策（2026-12-09）

**不采用发号器小号方案**；采用**清库重建 + 数据库 `bigint AUTO_INCREMENT`**：

- 已备份全部建模相关表与动态业务表：`doc/backup/formmode_before_autoinc_20261209_112838.sql`（51 张表，32MB）。
- 已执行迁移：
  - `V2026.12.09_004__formmode_reset_autoinc.sql`（中途因无主键快照表报错）
  - `V2026.12.09_005__formmode_reset_autoinc_fix.sql`（修正后补跑完成）
- 结果：建模元数据表全部清空并把 `id` 改为 `AUTO_INCREMENT`，计数器重置为 1；动态业务表 `formtable_main_*` / `modetable_main_*` 全部 DROP，旧发号表 `workflow_bill_seq` 已删除。
- 代码已改：所有 formmode 实体主键统一 `IdType.AUTO`；移除 `IdWorker.getId()`、负数 `generateBillId()` 和 `nextBillId()` 发号路径；业务数据 INSERT 改为写 `NULL` 并由 `GENERATED_KEYS` 回读自增 ID。
- 下文第 2 节的“发号器方案”仅为历史备选，**不再执行**。

## 1. 背景与目标

表单建模模块目前同时存在多种 ID 生成方式：

1. `workflow_bill.id`：存量有负数（自建模块）、小整数、19 位雪花；新建模表单已改成 `workflow_bill_seq` 发号（15、16…）。
2. `modeinfo.id`、`modeformgroup.id`、外键/索引表、版本表等：实体声明 `IdType.ASSIGN_ID`，数据库主键为 `bigint` 但**没有自增**。
3. `workflow_billfield.id`、`form_layout.id`、字段扩展/选项等：数据库已是 `AUTO_INCREMENT`，代码也走 `IdType.AUTO`，基本无需改。
4. 业务数据行 `formtable_main_*.id`：DDL 是自增，但 `FormDataServiceImpl` 显式写雪花，绕过了自增。

**目标**：把“建模表单”相关的新建 ID 统一改为 bigint 自增语义，避免新增 19 位雪花 ID；存量数据保持不变，不要求回填或改号。

**非目标**：

- `requestId`：来自流程实例 ID，必须保持雪花 BIGINT，不属于表单 ID。
- 存量雪花/负数 ID：只保留，不迁移、不重编号。

## 2. 关键约束

### 2.1 MySQL `AUTO_INCREMENT` 不能回调

表中已有雪花 ID 时，MySQL 自增计数器会被顶到 `2e18` 量级。即使执行 `ALTER TABLE ... AUTO_INCREMENT=1`，下一条仍是 `max(id)+1`，无法得到小号。

因此有两种口径，需先确认：

- **口径 A（推荐）**：用独立发号器分配小号，实体用 `IdType.INPUT` 显式写入；数据库表不强制加 `AUTO_INCREMENT`。
- **口径 B**：只把实体改成 `IdType.AUTO`，接受新 ID 仍是 `2e18+1` 的大数（不满足“小号”预期）。

本计划按**口径 A**编写。

### 2.2 混合 ID 兼容

改造后同一张表会并存：负数、老雪花、新小号。所有 ID 按 `Long` / `String` 处理，禁止 `intValue()` 强转。

### 2.3 发号器设计

建议统一一张发号表，按 `seq_name` 行锁发号：

```sql
CREATE TABLE form_id_seq (
  seq_name varchar(64) NOT NULL PRIMARY KEY,
  next_id  bigint NOT NULL COMMENT '下一个可分配ID'
);
```

发号伪代码（同一事务内）：

```java
// SELECT next_id FROM form_id_seq WHERE seq_name = ? FOR UPDATE;
// UPDATE form_id_seq SET next_id = next_id + 1 WHERE seq_name = ?;
// 返回原 next_id
```

已有 `workflow_bill_seq` 可保留，Phase 1 再决定是否并入统一发号表。

## 3. 现状清单

### 3.1 已满足或基本满足（不改）

| 表 | 当前策略 | 备注 |
|---|---|---|
| `workflow_bill` | DDL 自增；新建走 `workflow_bill_seq` | `WorkflowBillServiceImpl.java:69-82`；`WorkflowBillController.java:155` |
| `workflow_billfield` | DDL `AUTO_INCREMENT`，实体 `AUTO` | API 版实体仍是 `Integer id`，建议顺手改 `Long` |
| `form_layout` | `AUTO` | `FormLayout.java:26` |
| `form_layout_type_name` / `form_dir_auth` / `form_manage_auth_scope` | DDL 自增 | — |
| `mode_auth_scheme` / `mode_fieldtype` / `mode_form_field_extend` / `mode_form_field_option` / `modetreefield` | DDL 自增 | 部分由 `AuthSchemeServiceImpl` 手工 `MAX(id)+1`，见 3.3 |

### 3.2 核心结构元数据（Phase 1 必改）

| 表 | 实体/策略 | 代码位置 | 现存小 ID 上限 | 改造动作 |
|---|---|---|---|---|
| `modeinfo` | `ModeInfo` `ASSIGN_ID` | `blade-service-api/.../entity/ModeInfo.java:22`；`FormModeServiceImpl.java:69-80` 直接 `save` | 无（19 条全雪花） | 实体改 `INPUT`；保存前 `setId(nextId("modeinfo"))` |
| `modeformgroup` | `ModeFormGroup` `ASSIGN_ID` | `ModeFormGroupServiceImpl.java:37-60` | 空表 | 同上；种子 1 |
| `modeformfield` | `ModeFormField` `ASSIGN_ID` | 见 API 实体 `ModeFormField.java:21` | 空表 | 同上；种子 1 |
| `lowcode_dbform_field_foreignkey` | `FormForeignKey` `INPUT` + 手动雪花 | `FormForeignKeyServiceImpl.java:56` `IdWorker.getId()` | 无（3 条） | 去掉 `IdWorker`，改用发号器；种子 1 |
| `lowcode_dbform_index` | `FormIndex` `INPUT` + 手动雪花 | `FormIndexServiceImpl.java:129` `IdWorker.getId()` | 无（3 条） | 同上；种子 1 |
| `form_structure_version` | `FormStructureVersion` `ASSIGN_ID` | `FormStructureVersion.java:21`；`FormStructureVersionServiceImpl.java:168-181` | 无（223 条） | 实体改 `INPUT`；发号器；种子 1 |
| `form_structure_version_log` | `FormStructureVersionLog` `ASSIGN_ID` | `FormStructureVersionLog.java:20`；`FormStructureVersionServiceImpl.java:875-886` | 无（234 条） | 同上；种子 1 |
| `/mode` 创建路径负数 ID | `generateBillId()` | `FormModeServiceImpl.java:285-295`，调用点 `:44` | 负数 -2/-3… | 切换为 `nextBillId()` 或统一发号器 |

### 3.3 权限/扩展元数据（Phase 2，范围待确认）

| 表 | 实体/策略 | 现状 | 建议种子 |
|---|---|---|---|
| `moderightinfo` | `ModeRightInfo` `ASSIGN_ID` | 实际由 `AuthSchemeServiceImpl.java:282-285` JDBC `MAX(id)+1` 写入 | 71 |
| `modefieldauthorize` | `ModeFieldAuthorize` `ASSIGN_ID` | 同上，`:290,302-303`；116 条 | 443 |
| `modedatasharerule` | `ModeDataShareRule` `ASSIGN_ID` | 双路径：`:327-331` 手工 ++；`ModeDataShareRuleServiceImpl.java:307` `setId(null)` 重新雪花 | 51 |
| `mode_customsearch` / `mode_customtree` | `ASSIGN_ID` | `CustomSearchServiceImpl.java:25`、`CustomTreeServiceImpl.java:28` 有 `modeId.intValue()` | 1 |
| `mode_browser` / `mode_browser_type` / `modecode` / `modecodedetail` / `modeattrlinkage` / `mode_expressionbase` / `mode_pageexpand` / `mode_triggerworkflowset` / `mode_triggerworkflowsetdetail` / `mode_workflowtomodeset` / `modedatashare_single` | 全部 `ASSIGN_ID` | DDL 多数无自增 | 1 |
| `form_dir_auth` 实体 | 未显式 type（默认 `ASSIGN_ID`） | DDL 已自增；`FormDirServiceImpl.java:115` `setId(null)` | 实际可走自增 |

### 3.4 业务数据行 ID（Phase 3，范围待确认）

| 位置 | 现状 |
|---|---|
| `FormDataServiceImpl.java:252-260` | 主表数据行 `generateDataId()` → `IdWorker.getId()` |
| `FormDataServiceImpl.java:945` | 明细表行 `row.put("id", IdWorker.getId())` |
| `FormDataServiceImpl.java:1934` | `create ? IdWorker.getId() : dto.getDataId()` |
| `FormDataServiceImpl.java:2170-2187` | 注释说明因并发撞主键，从 `MAX(id)+1` 改为雪花 |
| `requestId` | 流程实例 ID，**保持雪花**，不改 |

如果改：删除三处显式 `id` 写入，让动态表 `AUTO_INCREMENT` 生效；需重测并发保存。

## 4. 分阶段改造计划

### Phase 0 — 决策与准备

- [ ] 确认口径 A（发号器小号）还是口径 B（DB 自增大数）。
- [ ] 确认是否包含 Phase 2 权限/扩展表、Phase 3 业务数据行 ID。
- [ ] 备份 `workflow_bill`、`modeinfo`、`moderightinfo`、`modefieldauthorize` 等表。
- [ ] 登记迁移脚本到 `doc/md/审批流程-数据库结构与迁移记录.md`。

### Phase 1 — 核心结构元数据（推荐先做）

1. 新增 `form_id_seq` 表与种子数据：
   - `modeinfo` 1、`modeformgroup` 1、`modeformfield` 1
   - `lowcode_dbform_field_foreignkey` 1、`lowcode_dbform_index` 1
   - `form_structure_version` 1、`form_structure_version_log` 1
   - `workflow_bill` 15（或并入现有 `workflow_bill_seq`）
2. 新增 `IFormIdSequenceService.nextId(String seqName)`，用 `SELECT ... FOR UPDATE` 保证并发安全。
3. 修改实体主键策略：`ASSIGN_ID` → `INPUT`。
4. 修改创建路径：
   - `FormModeServiceImpl.createFormMode`：`modeinfo` 保存前发号；`generateBillId()` 改为调用发号器。
   - `ModeFormGroupServiceImpl.saveOrUpdateGroup`：新增分支发号。
   - `FormForeignKeyServiceImpl` / `FormIndexServiceImpl`：去掉 `IdWorker.getId()`。
   - `FormStructureVersionServiceImpl`：`captureInternal` 与 `addLog` 发号。
5. 后端编译 + 手工迁移 + 重启。
6. 端到端验证：新建表单/模块/版本后 ID 为连续小整数。

### Phase 2 — 权限/扩展元数据

1. 为 3.3 每张表确定种子；历史无小号的从 1 开始。
2. 统一 `AuthSchemeServiceImpl` 的 `MAX(id)+1` 与实体 `ASSIGN_ID` 两条路径，全部走发号器。
3. 处理 `ModeDataShareRuleServiceImpl.java:307` 的 `setId(null)` 重生成雪花问题。
4. 顺手修 `modeId.intValue()` 强转（`CustomSearchServiceImpl.java:25`、`CustomTreeServiceImpl.java:28`）。
5. 端到端验证权限方案、字段授权、共享规则保存后 ID 为小号。

### Phase 3 — 动态业务数据行（可选）

1. 删除 `FormDataServiceImpl` 三处显式雪花 ID。
2. 验证动态表 `AUTO_INCREMENT` 生效。
3. 并发保存压测；如仍有撞号风险，回退到专用业务数据发号器（`seq_name = 'formdata_' + formId`）。
4. `requestId` 保持雪花，不做任何改动。

### Phase 4 — 前端与收尾

1. 前端 ID 类型基本保持 `string`（`ToStringSerializer` 对小号同样输出字符串）。
2. 对齐少数 `number` 声明：
   - `ant-design-pro/src/services/formmode/formLayoutApi.ts:86`
   - `ant-design-pro/src/services/formmode/modeFormGroupApi.ts:25`
3. 检查 `index.ts:396` `normalizeNumber(id, 0)` 在混合数据下的精度问题。
4. 更新全量建表脚本 `doc/sql/blade/blade.sql`。
5. 清理临时 jar、临时脚本。

## 5. 验证清单

- [ ] 新建表单：`workflow_bill.id` 为 `15/16/17…`，动态表名 `formtable_main_15`。
- [ ] `/mode` 新建模块：不再产生负数 ID。
- [ ] 新建模块：`modeinfo.id` 为小整数。
- [ ] 保存明细表组属性：`modeformgroup.id` 为小整数。
- [ ] 保存外键/索引：ID 为小整数，不再调用 `IdWorker`。
- [ ] 版本控制：版本表和版本日志 ID 为小整数；版本链路仍正常。
- [ ] 权限方案/字段授权/共享规则：ID 为小整数（Phase 2）。
- [ ] 业务数据新增：主表/明细表 ID 由自增产生（Phase 3）。
- [ ] 存量负数/雪花数据：列表、编辑、删除、版本对比均正常。
- [ ] 前端无精度丢失；TypeScript 构建通过。

## 6. 风险与回滚

| 风险 | 处理 |
|---|---|
| 发号器与实体保存不在同一事务 | `nextId` 与保存放在同一 `@Transactional`；发号消耗可容忍跳号 |
| 混合 ID 下 `intValue()` 溢出 | 统一改 `Long`；禁止强转 int |
| 存量雪花 ID 的 `AUTO_INCREMENT` 计数器过高 | 不依赖 DB 自增，使用发号器显式赋值 |
| DDL 改自增导致现有外键/引用失效 | Phase 1 不改 DDL，只改代码发号；后续再评估 DDL 对齐 |
| 版本表已有 223/234 条雪花数据 | 新记录从小号开始；旧记录保留；查询/排序按 Long 正常 |
| 动态业务表并发保存 | Phase 3 单独压测；必要时用 `seq_name='formdata_'+formId` |

## 7. 待确认事项

1. 是否确认采用**发号器小号**方案（口径 A）？
2. Phase 2 权限/扩展表是否本次一起改？
3. Phase 3 业务数据行 ID 是否本次一起改？
4. `workflow_bill_seq` 是否并入统一 `form_id_seq`，还是保留？

---

## 8. 流程设计 / 矩阵模块同口径改造（2026-12-09 追加）

### 8.1 决策

与 formmode 一致：**清掉旧数据 + 使用数据库 `bigint AUTO_INCREMENT`**，不采用发号器。范围仅流程设计 + 矩阵，保留流程实例/任务/审批日志/公文数据。计数器**不重置**（用户确认），新 ID 为 `max(id)+1`。

### 8.2 执行记录

- 备份：`doc/backup/workflow_matrix_before_autoinc_20261209_120622.sql`（23 张表，627KB）。
- 迁移：
  - `V2026.12.09_006__workflow_matrix_autoinc.sql`（可重复执行的结构改造，供其他环境使用）
  - `V2026.12.09_007__workflow_matrix_reset_data.sql`（本地清数据；脚本中表名清单换行导致 `FIND_IN_SET` 漏两张表，已手工补 `ALTER`）
- 代码：
  - `WfMatrixField` / `WfMatrixData` 增加 `@TableId(type = IdType.AUTO)`。
  - 23 个流程设计实体 + 3 个督办实体 + `FlowDefBridge` 增加显式 `@TableId(type = IdType.AUTO)`。
  - 移除 `WfCustomActionServiceImpl:446`、`WfSuperviseServiceImpl:470` 的 `IdWorker.getId()`。
  - 修正矩阵删除检查：`WfMatrixServiceImpl` 由 `LIKE '%matrixId%'` 改为精确匹配 BPMN `objId` 属性。
- 编译：`blade-workflow` 通过。
- 新 jar：`blade-service/blade-workflow/target/blade-workflow-autoinc.jar`。

### 8.3 其他环境更新顺序

1. 备份目标库。
2. 执行 `V2026.12.09_006__workflow_matrix_autoinc.sql`（只改结构，幂等）。
3. 若环境也需要清数据，执行 `V2026.12.09_007__workflow_matrix_reset_data.sql`（破坏性）。
4. 部署包含 `IdType.AUTO` 的 blade-workflow jar。
5. 端到端验证流程定义/矩阵新建后 ID 由数据库自增产生。

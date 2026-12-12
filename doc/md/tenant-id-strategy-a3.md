# T0-4 ID 策略 A3 落地说明（按表 Redis 发号）

> 日期：2026-12-10
> 依据：改造方案 §19 / §21.1（决策 A2+A3）
> 状态：**基础设施就绪，主链路未接入**（P0-T0-4 只做准备，避免影响当前正常运行的流程创建）

## 1. 最终口径（A2+A3）

| 表类别 | 策略 | 说明 |
|---|---|---|
| 租户内业务表（wf_*/form_*/mall_* 等） | **A2 本地自增** | 保持 `@TableId(AUTO)` 与 MySQL AUTO_INCREMENT，不做全量雪花化 |
| 跨租户交换 / 模板发布 / 平台审计表 | **A3 Redis 按表发号** | key = `blade:id:seq:{table_name}`，全局唯一 |
| 全量改 ASSIGN_ID | 不做 | §21.1 结论 |

## 2. 已落地的基础设施

### 2.1 高水位表

`doc/sql/migration/V2026.12.10_003__create_blade_id_sequence.sql`（已执行）

```
blade_id_sequence(table_name PK, watermark, segment_size, remark, create_time, update_time)
```

初始水位 `4000000035`（大于 dev 历史最大自增 ID），目标表：
- `wf_process_definition`、`wf_instance`
- `blade_tenant_exchange_agreement/_record/_log`（P5 待建表，先占位）

### 2.2 按表发号器

`blade-service/blade-workflow/.../service/helper/TenantTableSeqGenerator.java`

- `nextId(tableName, floor)`：Lua 脚本保证水位只升不降（`cur < floor → SET floor`），再 `INCRBY 1`
- key 格式 `blade:id:seq:{table}`，不设过期
- 依赖 `BladeRedis.getRedisTemplate()`
- 单测：`TenantTableSeqGeneratorTest` 5/5 PASS（key 格式、水位参数、异常分支）

### 2.3 现有发号器（不变）

- `WfSeqIdGenerator`：全局 `blade:workflow:seq`，服务 `bizTaskId` / `dataId` 占位 / `WfInstance` 发号 —— **保持不动**
- `WfInstanceIdGeneratorConfig`：仅 `WfInstance` 用 seq，其它委托 MP 默认雪花 —— **保持不动**

## 3. 未接入的部分（后续任务）

为避免破坏当前运行环境，本任务**没有**做以下改造，需在 P4/P5 时按序接入：

1. `@Primary IdentifierGenerator` 尚未按 `TableInfo` 解析表名并路由到 `TenantTableSeqGenerator`；
   当前 `WfInstanceIdGeneratorConfig` 仍是「WfInstance → seq，其它 → 雪花」。
2. 分段发号（`INCRBY 1000` + 本地 AtomicLong 消费）尚未实现，当前按表单次 `INCR`；
   高并发的 P5 交换中心上线前必须补上。
3. 目标实体注解尚未从 `@TableId(AUTO)` 改为 `ASSIGN_ID`；
   普通租户表**不应改**，只改 §1 中 A3 类别的表。
4. Redis AOF 与主从切换水位校验未配置（运维项）。

## 4. 接入 checklist（P4/P5 执行时用）

- [ ] 为目标表实体改 `@TableId(type = IdType.ASSIGN_ID)`
- [ ] `IdentifierGenerator` 按实体表名选择：`blade_id_sequence` 中存在的表走 A3，否则走原逻辑
- [ ] 覆盖 `assignId()` 与 `nextId()` 两个方法，避免只改全局 `id-type` 误伤普通表
- [ ] 实现分段发号 + 本地号段消费完再取
- [ ] 分库切流前核对所有分片 `MAX(id)`，更新 `blade_id_sequence.watermark`（Lua 只升不降）
- [ ] 配置 Redis AOF；主从切换后校验水位
- [ ] 前端所有大 ID 用 String，禁止 `Number(id)`（重点：`TenantPackage.tsx:160`）

## 5. 验收（本次已完成部分）

- [x] 高水位表已建，5 个目标表水位 4000000035
- [x] 按表发号器已实现且编译通过
- [x] 单元测试 5/5 PASS
- [ ] 分库后同表跨租户不撞号 —— 待 P4 实测
- [ ] Redis 重启/主从后水位不回退 —— 待运维配置后实测

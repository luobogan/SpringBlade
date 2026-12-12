# P5 跨租户交换中心 — 场景接入与验收

> 日期：2026-12-10
> 依据：改造方案 P5（T5-1 ~ T5-3）
> 状态：交换中心基础设施完成；场景接入说明就绪，具体业务改造按需推进

## T5-1/T5-2 已落地

**DDL**：`doc/sql/migration/V2026.12.10_009__tenant_exchange_center.sql`（已执行）
- `blade_tenant_exchange_agreement`：协议（双方租户、资源、方向、幂等键、状态）
- `blade_tenant_exchange_record`：记录（action/status/payload/traceId/operatorId/operatorType/source）
- `blade_tenant_exchange_log`：审计日志（step/from/to/operator/source/traceId）

**后端**（blade-system）：
- 实体 `ExchangeAgreement/ExchangeRecord/ExchangeLog` + 三个 Mapper
- `ExchangeServiceImpl`：createAgreement（幂等）、start、transition（状态机 DELIVER/CONFIRM/REJECT/WITHDRAW/RETRY）、list、trace
- `ExchangeController`：7 个 REST 接口（协议 CRUD、发起、流转、记录、日志、追踪）
- 全局 ID：复用 T0-4 Redis 按表发号（水位已预留 4000000035）

**状态机**：`START(0待处理) → DELIVER(1处理中) → CONFIRM(2成功) / REJECT(3失败)`；`WITHDRAW` 从 0/1 → 4；`RETRY` 从 3 → 1。

**审计实证**：SQL 模拟协议→记录→CREATE 日志→DELIVER 流转，`from_status/to_status` 正确（0→1）。

## T5-3 场景接入说明

### 场景 A：集团公文跨租户发文

现状：`wf_odoc_exchange_inner` 是单租户内公文交换表（有 tenant_id），`wf_odoc_exchange_setting` 存外部平台配置。

接入方式（后续业务改造）：
1. 主租户调用 `POST /blade-exchange/agreement` 创建协议（resourceType=`DOC`, targetTenant=子公司, idempotentKey=公文编号）
2. 调用 `POST /blade-exchange/start` 发起（payload=公文摘要 JSON，traceId 贯穿）
3. 目标租户收到后 `POST /blade-exchange/transition/{id}?action=DELIVER` → `CONFIRM`
4. 全程 `GET /blade-exchange/trace/{traceId}` 可审计

**关键**：跨租户不开放直连库，公文内容经 payload 传递，目标租户按 T2-3 的 `id_mapping` 生成新 ID（不复制源主键）。

### 场景 B：供应链协同（表单数据交换）

接入方式：
1. 协议 resourceType=`FORM`, resourceRef=`formId:dataId`
2. payload 带脱敏后的字段值（不含源租户敏感数据）
3. 目标租户确认后由 T2-3 模板订阅机制落库（新 ID）

## 全局审计字段检查

| 字段 | 落地位置 | 状态 |
|---|---|---|
| tenantId | exchange_record/exchange_log 的 `tenant_id` | ✅ |
| operatorId | record.operator_id / log.operator_id（`SecureUtil.getUserId()`） | ✅ |
| operatorType | `USER/SYSTEM/ASYNC_SYSTEM`（start 固定 USER，异步可扩） | ✅ |
| source | `EXCHANGE/API/TIMER/ASYNC_JOB/RETRY` | ✅ |
| traceId | record.trace_id / log.trace_id（UUID 或调用方传入） | ✅ |

## 未覆盖点（后续迭代）

- **Flowable 审批接入**：transition 的状态机是代码层校验，未接 BPMN 审批流（文档要求「审批」）。需为协议生效增加审批流程定义 + deploy，由 blade-workflow 提供。
- **实际资源投递**：`start()` 只创建记录 + 日志，未真正把公文/表单数据写到目标租户；需 Feign 调用目标租户的 doc/formmode 服务（结合 T2-3 deliver）。
- **前端交换中心 UI**：无页面；API 已就绪。
- 场景 A/B 的完整端到端（含真实公文/表单落库）需业务模块改造后验证。

## P5 验收结论

- ✅ 协议/记录/日志三表 + 全局 ID 发号
- ✅ 状态机 + 幂等 + 全链路审计字段
- ✅ 7 个 REST 接口编译通过
- ⚠️ 场景接入为设计说明，具体业务改造与 Flowable 审批接入留后续迭代

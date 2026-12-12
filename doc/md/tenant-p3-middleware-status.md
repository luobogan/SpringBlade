# P3 中间件隔离 — 实施记录

> 日期：2026-12-10
> 依据：改造方案 P3（T3-1 ~ T3-4）
> 状态：Redis key/消息/配置层主干完成；OSS 实际端点接入待各模块文件模型梳理

## T3-1 Redis 租户前缀统一

**新增**（blade-common）：
- `TenantRedisKeys`：`cache(tenant,category,key)` / `lock(tenant,name)` / `channel(tenant,name)`，blank 租户直接拒绝
- 单测 `TenantRedisKeysTest` 4/4 PASS

**消息频道**：`RedisMessageRealtimePublisher.publishUnread` 从 `message:unread:{userId}` 改为 `message:unread:{tenantId}:{userId}`，事件补 `tenantId`；订阅端 `PatternTopic("message:*")` 仍匹配，无需改

## T3-2 消息 header 租户强制

- `MessageRealtimePublisher.publishUnread` 签名加 `tenantId`；两处调用点（MessageServiceImpl:333/422）传 `user.getTenantId()`
- 发布端 fail-closed：`publishNewMessage/publishRead/publishUnread` 缺 tenantId 一律丢弃 + warn
- 订阅端 `RedisMessageSubscriber.onMessage` fail-closed：事件缺 tenantId 一律丢弃 + warn
- 验证：blade-message 编译 BUILD SUCCESS；所有调用方均已传 tenantId

## T3-3 OSS tenant-mode 与文件归属校验

- 配置模板 `doc/nacos/blade.yaml`：`oss.tenant-mode: false` → `true`（声明式；当前 starter 未消费该字段）
- 新增 `FileTenantGuard.verify(fileTenantId, fileId, action)`：跨租户文件访问 403，平台管理员绕过审计
- 单测 `FileTenantGuardTest` PASS

**未接入**：各模块（doc/mall/portal）下载端点尚未逐一调用 `FileTenantGuard`。WPS 回调端点为 `permitAll()` + HMAC 鉴权，贸然加租户校验会破坏 WPS 集成，需单独设计。

## T3-4 租户级配置 / feature flag

**DDL**：`doc/sql/migration/V2026.12.10_006__tenant_feature_config.sql`（已执行）
- `blade_tenant_feature_config`（key+tenant 唯一，version/gray_ratio/status）
- `blade_tenant_feature_config_history`（变更历史，支持回滚）

**后端**：
- 实体 `TenantFeatureConfig`（继承 TenantEntity）
- `TenantFeatureConfigServiceImpl`：getValue（租户专属 → 全局 `*` 默认；灰度 userId%100 < grayRatio 走新值，否则回上一版本）；setValue（version+1 + 历史审计）；rollback（写回历史值作为新版本 + 审计）
- `TenantFeatureConfigController`：`GET/POST /blade-tenant-feature/value`、`POST /rollback`
- 数据模型实证：版本 1(false)→2(true/gray50)、历史两条记录、回滚 SQL 正常

## 4. 未覆盖点 / 后续

- `captchaSetting.ts` 仍直连 `blade_param`（captcha_mode:tenantId）；T3-4 新配置层已就绪但未切换，可在 P5 统一迁移
- 前端无 feature flag 管理页面
- OSS 实际上传路径 `tenant/{tenantId}/` 与 CDN cache key 未改（需各业务模块接入）
- MQ：项目无 RocketMQ，当前仅 Redis pub/sub 已加固；若未来引入 MQ 需补 header 校验

## 5. 回归结果

- blade-common 13 项单测 PASS（TenantContext 5 + Ownership 3 + RedisKeys 4 + FileGuard 1）
- blade-message / blade-system 编译 BUILD SUCCESS
- 配置表版本/历史模型 SQL 实证 PASS

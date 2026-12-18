-- P-03 / P-04：租户认证版本 + tenant_id 唯一约束（防止逻辑删除后编号复用）
-- 作用于租户注册表所在共享库 blade；若部署了平台库 blade_platform 副本需同步执行。
-- 可重复执行检查：SELECT COUNT(*), COUNT(DISTINCT tenant_id) FROM blade_tenant;

ALTER TABLE blade_tenant
    ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0 COMMENT '租户认证版本：停用/到期/删除/恢复时递增，用于旧token失效';

ALTER TABLE blade_tenant
    ADD UNIQUE KEY uk_blade_tenant_id (tenant_id);

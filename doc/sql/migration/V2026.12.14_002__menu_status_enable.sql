-- 菜单启用状态：1=启用，0=停用
-- 历史数据中 status 为 NULL 的菜单按“启用”处理，避免上线后大面积菜单消失。
UPDATE `blade_menu` SET `status` = 1 WHERE `status` IS NULL;

-- 可选索引（若已存在可忽略）：正常查询走 is_deleted + status + tenant_id
-- ALTER TABLE `blade_menu` ADD INDEX `idx_blade_menu_status` (`tenant_id`, `is_deleted`, `status`);

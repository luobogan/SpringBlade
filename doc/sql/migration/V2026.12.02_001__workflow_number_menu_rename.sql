-- -----------------------------------------------------------------------------
-- 迁移脚本：将编号规则维护菜单从公文专属名称改为流程通用名称
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.02_001
-- 目标库    : blade（真实 dev 库名是 blade）
-- 影响表    : blade_menu（UPDATE）
-- 变更类型  : DML
-- 是否幂等  : 是（按固定 code 更新，重跑结果相同）
-- 回滚      : UPDATE blade.blade_menu SET name='发文字号', alias='发文字号',
--             remark=NULL WHERE code='odoc_number' AND is_deleted=0;
--
-- 背景
--   编号能力运行期不判断 officalType，所有流程均可配置编号。
--   原菜单名「发文字号」容易让人误以为只有公文流程可用；仅改展示名，
--   保留 code='odoc_number'、path='/odoc/number' 与既有授权，不影响路由。
--   生效方式：执行后重新登录/刷新菜单（前端菜单有 localStorage 缓存）。

UPDATE blade.blade_menu
SET name = '编号规则管理',
    alias = '编号规则管理',
    remark = '流程通用编号规则维护（原发文字号入口）'
WHERE code = 'odoc_number'
  AND is_deleted = 0;

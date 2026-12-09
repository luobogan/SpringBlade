-- =============================================================================
-- 迁移脚本：新建建模表单改用 bigint 自增序号
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.09_003
-- 目标库    : blade
-- 影响表    : workflow_bill_seq（新建）
-- 变更类型  : CREATE TABLE IF NOT EXISTS（幂等，可重复执行）
-- 是否丢数据: 否
-- 回滚脚本  : DROP TABLE IF EXISTS `workflow_bill_seq`;
--
-- 说明
--   workflow_bill.id 虽然声明 AUTO_INCREMENT，但历史雪花ID把 MySQL 自增计数器
--   顶到了 2e18 量级，直接 ALTER AUTO_INCREMENT 无法回调到小号。
--   新建表单改由本序列表分配 bigint 自增ID，种子=当前最大正数小ID(14)，
--   后续新建表单依次得到 15、16、17……，不会与存量负数/雪花ID冲突。
-- =============================================================================

USE `blade`;

CREATE TABLE IF NOT EXISTS `workflow_bill_seq` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '下一个表单ID序号',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='表单ID自增序列表';

INSERT INTO `workflow_bill_seq` (`id`)
SELECT 14 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `workflow_bill_seq`);

SELECT AUTO_INCREMENT AS next_form_id
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'workflow_bill_seq';

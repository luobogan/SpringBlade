-- -----------------------------------------------------------------------------
-- 迁移脚本：流程编号完整能力（多维流水计数器 / 简称编码 / 预留号占用状态）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.02_003
-- 目标库    : blade（真实 dev 库名是 blade）
-- 影响表    : wf_odoc_number_seq、wf_odoc_number_abbr（新建）
--             wf_odoc_number_reserved（ADD COLUMN）
-- 变更类型  : DDL
-- 是否幂等  : 是（CREATE TABLE IF NOT EXISTS + information_schema 判列）
-- 是否丢数据: 否
-- 回滚      : DROP TABLE IF EXISTS wf_odoc_number_abbr;
--             DROP TABLE IF EXISTS wf_odoc_number_seq;
--             ALTER TABLE wf_odoc_number_reserved DROP COLUMN has_used, DROP COLUMN has_deleted;
--
-- 背景
--   对齐 E9 workflow_codeSeq / workflow_shortNameSetting / workflow_deptAbbr /
--   workflow_subComAbbr / workflow_supSubComAbbr / workflow_codeSeqReserved.hasUsed/hasDeleted。

CREATE TABLE IF NOT EXISTS `wf_odoc_number_seq` (
    `id`                BIGINT       NOT NULL COMMENT 'ID(雪花)',
    `number_id`         BIGINT       NOT NULL COMMENT '编号规则ID',
    `def_id`            BIGINT       DEFAULT NULL COMMENT '流程定义ID（流程单独流水时有效）',
    `form_id`           BIGINT       DEFAULT NULL COMMENT '表单ID（非流程单独流水时有效）',
    `year_id`           INT          NOT NULL DEFAULT -1 COMMENT '年，-1=不按年分段',
    `month_id`          INT          NOT NULL DEFAULT -1 COMMENT '月，-1=不按月分段',
    `day_id`            INT          NOT NULL DEFAULT -1 COMMENT '日，-1=不按日分段',
    `field_id`          BIGINT       NOT NULL DEFAULT -1 COMMENT '选择框字段ID，-1=不按字段分段',
    `field_value`       VARCHAR(255) NOT NULL DEFAULT '-1' COMMENT '选择框字段值，-1=不按值分段',
    `sup_sub_company_id` BIGINT      NOT NULL DEFAULT -1 COMMENT '上级分部ID，-1=不分段',
    `sub_company_id`    BIGINT       NOT NULL DEFAULT -1 COMMENT '分部ID，-1=不分段',
    `department_id`     BIGINT       NOT NULL DEFAULT -1 COMMENT '部门ID，-1=不分段',
    `serial`            INT          NOT NULL DEFAULT 1 COMMENT '当前流水',
    `tenant_id`         VARCHAR(32)  NOT NULL DEFAULT '000000',
    `create_user`       BIGINT       DEFAULT NULL,
    `create_dept`       BIGINT       DEFAULT NULL,
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_user`       BIGINT       DEFAULT NULL,
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `status`            INT          NOT NULL DEFAULT 1,
    `is_deleted`        INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_number_seq_dim` (
        `number_id`, `def_id`, `form_id`, `year_id`, `month_id`, `day_id`,
        `field_id`, `field_value`, `sup_sub_company_id`, `sub_company_id`,
        `department_id`, `is_deleted`
    ),
    KEY `idx_number_seq_number` (`number_id`, `is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='流程编号多维流水计数器';

CREATE TABLE IF NOT EXISTS `wf_odoc_number_abbr` (
    `id`                BIGINT       NOT NULL COMMENT 'ID(雪花)',
    `number_id`         BIGINT       NOT NULL COMMENT '编号规则ID',
    `abbr_type`         VARCHAR(32)  NOT NULL COMMENT '类型：select/dept/subCompany/supSubCompany',
    `biz_key`           VARCHAR(255) NOT NULL COMMENT '选择框值或组织ID',
    `name`              VARCHAR(128) DEFAULT NULL COMMENT '简称名称',
    `code`              VARCHAR(128) DEFAULT NULL COMMENT '编码（enableCode=1 时取）',
    `enabled`           TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用',
    `tenant_id`         VARCHAR(32)  NOT NULL DEFAULT '000000',
    `create_user`       BIGINT       DEFAULT NULL,
    `create_dept`       BIGINT       DEFAULT NULL,
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_user`       BIGINT       DEFAULT NULL,
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `status`            INT          NOT NULL DEFAULT 1,
    `is_deleted`        INT          NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_number_abbr` (`number_id`, `abbr_type`, `biz_key`, `is_deleted`),
    KEY `idx_number_abbr_number` (`number_id`, `abbr_type`, `is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='流程编号简称/编码配置';

SET @sql = (SELECT IF(
  COUNT(*) > 0,
  'SELECT 1',
  'ALTER TABLE wf_odoc_number_reserved ADD COLUMN has_used TINYINT NOT NULL DEFAULT 0 COMMENT ''是否已占用'' AFTER description'
) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_odoc_number_reserved' AND COLUMN_NAME = 'has_used');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
  COUNT(*) > 0,
  'SELECT 1',
  'ALTER TABLE wf_odoc_number_reserved ADD COLUMN has_deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''是否软删'' AFTER has_used'
) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'blade' AND TABLE_NAME = 'wf_odoc_number_reserved' AND COLUMN_NAME = 'has_deleted');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

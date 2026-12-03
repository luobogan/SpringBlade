-- =============================================================================
-- 迁移脚本：差旅业财联动验收台账（后端重算 / 同源幂等 / 占用锁 / 重复付款拒绝 / 回查投影）
-- -----------------------------------------------------------------------------
-- 版本      : V2026.12.02_009
-- 目标库    : blade
-- 影响表    : wf_travel_finance_*（新建），wf_custom_action（登记一条动作）
-- 变更类型  : 建表（DDL，幂等）+ 注册自定义接口动作
-- 是否幂等  : 是（CREATE TABLE IF NOT EXISTS；动作按 action_key 唯一键去重）
-- 是否丢数据: 否
-- 回滚脚本  : 见文件末尾
--
-- 挂接方式
--   1. 本脚本注册 action_key = travel_finance_ledger，类 = org.springblade.workflow.action.TravelFinanceLedgerAction。
--   2. 在流程节点「后附加操作」里填写：
--        action:travel_finance_ledger|{"op":"init","applyNo":"TRIP-001","reimburseNo":"BX-001","clientTotal":"9999","items":"[{\"itemKey\":\"transport\",\"amount\":\"600\"},{\"itemKey\":\"hotel\",\"amount\":\"400\"}]"}
--        action:travel_finance_ledger|{"op":"recalc"}
--        action:travel_finance_ledger|{"op":"deliver"}
--        action:travel_finance_ledger|{"op":"approve"}
--        action:travel_finance_ledger|{"op":"reserve"}
--        action:travel_finance_ledger|{"op":"confirm"}
--        action:travel_finance_ledger|{"op":"project"}
--   3. 这些节点必须把「流程异常处理」设置为 stop，否则规则失败时不会回滚审批流转。
-- =============================================================================

USE `blade`;

CREATE TABLE IF NOT EXISTS `wf_travel_finance_reimburse` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `instance_id`    BIGINT       NOT NULL COMMENT 'wf_instance.id，同源主键',
    `apply_no`       VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '出差申请单号',
    `reimburse_no`   VARCHAR(64)  NOT NULL DEFAULT '' COMMENT 'OA报销单号',
    `client_total`   DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '客户端传入总额（仅留痕，不作为权威值）',
    `detail_total`   DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '后端按明细重算总额',
    `claim_amount`   DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '报销申请金额（权威值=后端重算值）',
    `approved_amount` DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '财务核准金额',
    `paid_amount`    DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '已确认付款合计',
    `occupied_amount` DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '待付款占用合计',
    `payment_mode`   VARCHAR(20)  NOT NULL DEFAULT 'FINANCE' COMMENT '办理方式：FINANCE/SELF',
    `actor_id`       BIGINT       DEFAULT NULL COMMENT '员工ID，参与同源hash',
    `dept_id`        BIGINT       DEFAULT NULL COMMENT '部门ID，参与同源hash',
    `company_id`     VARCHAR(64)  DEFAULT NULL COMMENT '主体ID，参与同源hash',
    `book_id`        VARCHAR(64)  DEFAULT NULL COMMENT '财务账套ID',
    `source_hash`    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '来源快照hash，用于同源幂等',
    `finance_id`     VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '财务报销单ID',
    `status`         VARCHAR(32)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/SUBMITTED/FINANCE_RECEIVED/APPROVED/PARTIALLY_PAID/PAID/REJECTED',
    `verified_time`  DATETIME     DEFAULT NULL COMMENT '最近一次财务回查时间',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tf_reimburse_instance` (`instance_id`),
    KEY `idx_tf_reimburse_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='差旅业财联动-报销来源台账';

CREATE TABLE IF NOT EXISTS `wf_travel_finance_item` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `reimburse_id` BIGINT      NOT NULL COMMENT 'wf_travel_finance_reimburse.id',
    `item_key`    VARCHAR(64)  NOT NULL COMMENT '明细键（同一报销单内唯一）',
    `item_name`   VARCHAR(100) NOT NULL DEFAULT '' COMMENT '费用名称',
    `amount`      DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '明细金额',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tf_item` (`reimburse_id`, `item_key`),
    KEY `idx_tf_item_reimburse` (`reimburse_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='差旅业财联动-报销费用明细';

CREATE TABLE IF NOT EXISTS `wf_travel_finance_receipt` (
    `id`           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `reimburse_id` BIGINT      NOT NULL COMMENT 'OA报销来源ID',
    `payload_hash` VARCHAR(64) NOT NULL COMMENT '来源快照hash',
    `finance_id`   VARCHAR(64) NOT NULL COMMENT '财务报销单ID',
    `actor_id`     BIGINT      DEFAULT NULL COMMENT '员工ID',
    `dept_id`      BIGINT      DEFAULT NULL COMMENT '部门ID',
    `company_id`   VARCHAR(64) DEFAULT NULL COMMENT '主体ID',
    `book_id`      VARCHAR(64) DEFAULT NULL COMMENT '账套ID',
    `status`       VARCHAR(32) NOT NULL DEFAULT 'CREATED' COMMENT 'CREATED/APPROVED/REJECTED',
    `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tf_receipt_source` (`reimburse_id`),
    UNIQUE KEY `uk_tf_receipt_finance` (`finance_id`),
    KEY `idx_tf_receipt_hash` (`payload_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='差旅业财联动-财务收件（同源幂等）';

CREATE TABLE IF NOT EXISTS `wf_travel_finance_payment` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `payment_no`    VARCHAR(64)  NOT NULL COMMENT '付款单号（幂等键）',
    `reimburse_id`  BIGINT       NOT NULL COMMENT '报销来源ID',
    `amount`        DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '本笔付款金额',
    `status`        VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/CONFIRMED/CANCELLED',
    `idem_key`      VARCHAR(128) DEFAULT NULL COMMENT '调用方幂等键',
    `confirmed_time` DATETIME    DEFAULT NULL COMMENT '付款确认时间',
    `remark`        VARCHAR(500) DEFAULT NULL COMMENT '备注',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tf_payment_no` (`payment_no`),
    KEY `idx_tf_payment_reimburse_status` (`reimburse_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='差旅业财联动-付款单';

CREATE TABLE IF NOT EXISTS `wf_travel_finance_projection` (
    `reimburse_id`   BIGINT       NOT NULL COMMENT '报销来源ID',
    `approved_amount` DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '核准金额',
    `paid_amount`    DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '已确认付款合计',
    `occupied_amount` DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '待付占用合计',
    `available_amount` DECIMAL(18,2) NOT NULL DEFAULT 0.00 COMMENT '可继续付款=核准-已付-占用',
    `verified_time`  DATETIME     DEFAULT NULL COMMENT '最近确认时间（读取财务事实的时间，不等于付款发生时间）',
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`reimburse_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='差旅业财联动-OA结果投影（回查）';

CREATE TABLE IF NOT EXISTS `wf_travel_finance_event` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `instance_id` BIGINT       DEFAULT NULL COMMENT '流程实例ID',
    `node_key`    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '节点key',
    `op`          VARCHAR(32)  NOT NULL COMMENT '机制操作：recalc/deliver/approve/reserve/confirm/project/compensate',
    `idem_key`    VARCHAR(160) NOT NULL COMMENT '幂等键',
    `status`      VARCHAR(16)  NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS/COMPENSATED',
    `detail`      VARCHAR(1000) DEFAULT NULL COMMENT '执行摘要（不记录敏感账户）',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tf_event_idem` (`op`, `idem_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='差旅业财联动-规则执行审计与补偿台账';

INSERT INTO `wf_custom_action`
    (`action_name`, `action_key`, `class_name`, `params_json`, `remark`, `tenant_id`, `status`, `is_deleted`)
VALUES
    ('差旅业财联动-五项机制', 'travel_finance_ledger',
     'org.springblade.workflow.action.TravelFinanceLedgerAction',
     '[{"name":"op","value":"recalc","isDataSource":false}]',
     '节点后操作挂接：action:travel_finance_ledger|{"op":"recalc|deliver|approve|reserve|confirm|project|compensate"}',
     '000000', 1, 0)
ON DUPLICATE KEY UPDATE
    `action_name` = VALUES(`action_name`),
    `class_name` = VALUES(`class_name`),
    `params_json` = VALUES(`params_json`),
    `remark` = VALUES(`remark`),
    `status` = 1,
    `is_deleted` = 0;

-- 校验：6 张台账表 + 1 条动作注册记录，均应为 1
SELECT
    (SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
       AND TABLE_NAME='wf_travel_finance_reimburse') AS reimburse_should_be_1,
    (SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
       AND TABLE_NAME='wf_travel_finance_item') AS item_should_be_1,
    (SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
       AND TABLE_NAME='wf_travel_finance_receipt') AS receipt_should_be_1,
    (SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
       AND TABLE_NAME='wf_travel_finance_payment') AS payment_should_be_1,
    (SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
       AND TABLE_NAME='wf_travel_finance_projection') AS projection_should_be_1,
    (SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
       AND TABLE_NAME='wf_travel_finance_event') AS event_should_be_1,
    (SELECT COUNT(1) FROM wf_custom_action WHERE action_key='travel_finance_ledger') AS action_should_be_1;

-- 回滚脚本（人工执行）：
-- DROP TABLE IF EXISTS `wf_travel_finance_event`;
-- DROP TABLE IF EXISTS `wf_travel_finance_projection`;
-- DROP TABLE IF EXISTS `wf_travel_finance_payment`;
-- DROP TABLE IF EXISTS `wf_travel_finance_receipt`;
-- DROP TABLE IF EXISTS `wf_travel_finance_item`;
-- DROP TABLE IF EXISTS `wf_travel_finance_reimburse`;
-- DELETE FROM `wf_custom_action` WHERE `action_key`='travel_finance_ledger';

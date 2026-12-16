-- E9 风格流转意见扩展表
-- 原则：不修改分区表 wf_approval_log，不污染 imagefile；通过 log_uuid 关联 wf/act 双读源。

CREATE TABLE IF NOT EXISTS `wf_approval_log_ext` (
  `log_uuid` varchar(64) NOT NULL COMMENT '稳定意见UUID，写入 ACT_HI_COMMENT.MESSAGE_.uuid',
  `client_op_id` varchar(64) DEFAULT NULL COMMENT '客户端幂等键',
  `inst_id` bigint NOT NULL COMMENT '流程实例ID',
  `log_type` varchar(8) DEFAULT NULL COMMENT '冗余动作类型',
  `node_key` varchar(64) DEFAULT NULL COMMENT '冗余节点Key',
  `remark_quote` text COMMENT '引用原文',
  `fulltext_annotation` text COMMENT '全文批注',
  `speech_attachment` varchar(500) DEFAULT NULL COMMENT '语音文件ID或URL',
  `remark_location` varchar(500) DEFAULT NULL COMMENT '经纬度/地址',
  `sign_source` varchar(32) DEFAULT NULL COMMENT 'pc/mobile/api',
  `client_ip` varchar(64) DEFAULT NULL,
  `operator_dept` varchar(200) DEFAULT NULL,
  `operator_sub` varchar(200) DEFAULT NULL,
  `operator_job` varchar(200) DEFAULT NULL,
  `sec_level` int DEFAULT NULL,
  `received_person_ids` varchar(1000) DEFAULT NULL COMMENT '历史接收人ID快照',
  `receiver_snapshot` text COMMENT '历史接收人姓名快照(JSON数组)',
  `agent_type` tinyint DEFAULT NULL,
  `agent_or_by_agent_id` bigint DEFAULT NULL,
  `show_order` int DEFAULT NULL,
  `has_handwriting` tinyint NOT NULL DEFAULT 0,
  `has_eseal` tinyint NOT NULL DEFAULT 0,
  `flow_type` varchar(16) NOT NULL DEFAULT 'main' COMMENT 'main/sub/parallel',
  `parent_inst_id` bigint DEFAULT NULL,
  `parallel_group` varchar(64) DEFAULT NULL,
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`log_uuid`),
  UNIQUE KEY `uk_opinion_client_op` (`tenant_id`, `client_op_id`),
  KEY `idx_opinion_ext_inst` (`inst_id`, `flow_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批意见E9扩展';

CREATE TABLE IF NOT EXISTS `wf_approval_log_at` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `log_uuid` varchar(64) NOT NULL,
  `at_user_id` bigint NOT NULL COMMENT '被@用户ID',
  `forward_resource` varchar(500) DEFAULT NULL,
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_opinion_at_user` (`log_uuid`, `at_user_id`),
  KEY `idx_opinion_at_user` (`at_user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见@人关系';

CREATE TABLE IF NOT EXISTS `wf_approval_log_view_user` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `log_uuid` varchar(64) NOT NULL,
  `user_id` bigint NOT NULL COMMENT '-1=全员可见',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_opinion_view_user` (`log_uuid`, `user_id`),
  KEY `idx_opinion_view_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见逐条可见用户';

CREATE TABLE IF NOT EXISTS `wf_approval_log_attach` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `log_uuid` varchar(64) NOT NULL,
  `file_id` bigint NOT NULL,
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_opinion_file` (`log_uuid`, `file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见附件关联';

CREATE TABLE IF NOT EXISTS `wf_approval_log_doc` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `log_uuid` varchar(64) NOT NULL,
  `doc_id` bigint NOT NULL,
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_opinion_doc` (`log_uuid`, `doc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见相关文档关联';

CREATE TABLE IF NOT EXISTS `wf_approval_log_flow` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `log_uuid` varchar(64) NOT NULL,
  `related_inst_id` bigint NOT NULL,
  `relation` varchar(16) NOT NULL COMMENT 'main/sub/parallel',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_opinion_flow` (`log_uuid`, `related_inst_id`, `relation`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见相关流程关联';

CREATE TABLE IF NOT EXISTS `wf_approval_log_sign` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `log_uuid` varchar(64) NOT NULL,
  `sign_type` varchar(16) NOT NULL COMMENT 'handwritten/eseal',
  `file_id` bigint DEFAULT NULL,
  `seal_id` bigint DEFAULT NULL,
  `seal_img` varchar(500) DEFAULT NULL,
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  PRIMARY KEY (`id`),
  KEY `idx_opinion_sign` (`log_uuid`, `sign_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见手写签名/电子签章关联';

CREATE TABLE IF NOT EXISTS `wf_approval_log_reply` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `log_uuid` varchar(64) NOT NULL COMMENT '根意见UUID',
  `parent_reply_id` bigint DEFAULT NULL,
  `reply_type` varchar(16) NOT NULL DEFAULT 'comment' COMMENT 'comment/reply/quote',
  `content` text,
  `quote_uuid` varchar(64) DEFAULT NULL,
  `operator` bigint NOT NULL,
  `operate_time` datetime NOT NULL,
  `is_anonymous` tinyint NOT NULL DEFAULT 0,
  `reply_count` int NOT NULL DEFAULT 0,
  `like_count` int NOT NULL DEFAULT 0,
  `is_pinned` tinyint NOT NULL DEFAULT 0,
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  PRIMARY KEY (`id`),
  KEY `idx_opinion_reply_log` (`log_uuid`, `operate_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见回复/评论/引用';

CREATE TABLE IF NOT EXISTS `wf_approval_log_reaction` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `target_type` varchar(16) NOT NULL COMMENT 'log/reply',
  `target_id` varchar(64) NOT NULL COMMENT 'log_uuid或reply.id字符串',
  `user_id` bigint NOT NULL,
  `kind` varchar(16) NOT NULL COMMENT 'like/collect/pin',
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_opinion_reaction` (`target_type`, `target_id`, `user_id`, `kind`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见赞/收藏/置顶';

CREATE TABLE IF NOT EXISTS `wf_approval_log_client_op` (
  `client_op_id` varchar(64) NOT NULL,
  `log_uuid` varchar(64) NOT NULL,
  `tenant_id` varchar(32) NOT NULL DEFAULT '000000',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`tenant_id`, `client_op_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='意见提交幂等键';

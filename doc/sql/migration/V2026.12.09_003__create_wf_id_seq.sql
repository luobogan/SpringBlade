-- 统一自增ID序列表：替代 IdWorker.getId() 雪花ID
-- 用于「不 insert 业务表、但需要预先拿到全局唯一 bigint id」的场景（如 bizTaskId 写 Flowable BIZ_TASK_ID_）
-- 每次调用 INSERT DEFAULT VALUES 后取 LAST_INSERT_ID()；id 为小自增 bigint，前端无精度问题。
USE blade;

CREATE TABLE IF NOT EXISTS wf_id_seq (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='workflow 统一自增ID序列表';

-- 预占位一行并把计数器从 1 开始（首次 insert 会拿到 1）
-- 注意：不需要 TRUNCATE（可能已有使用），仅确保表存在即可

-- 通用文件 ID 自增序列：新文件 ID 从 1 递增，存量 imagefile 雪花 ID 不迁移。
CREATE TABLE IF NOT EXISTS `blade_file_id_seq` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='通用文件ID自增序列';

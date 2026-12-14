-- 人员拼音搜索字段（阶段二）
-- 说明：dev 不自动执行迁移，需在 blade 库手工执行；等价的幂等脚本见 springBlade/log/backfill_user_pinyin.py
ALTER TABLE `blade_user`
  ADD COLUMN `pinyin` varchar(255) NULL COMMENT '姓名拼音/多音读法（空格分隔）',
  ADD COLUMN `pinyin_initial` varchar(255) NULL COMMENT '姓名拼音首字母/多音读法（空格分隔）',
  ADD INDEX `idx_user_pinyin` (`pinyin`),
  ADD INDEX `idx_user_pinyin_initial` (`pinyin_initial`);

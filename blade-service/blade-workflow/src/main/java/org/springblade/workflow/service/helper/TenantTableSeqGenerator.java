package org.springblade.workflow.service.helper;

import org.springblade.core.redis.cache.BladeRedis;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Collections;

/**
 * 按表全局 ID 发号器（ID 策略 A3）。
 *
 * <p>用于跨租户交换 / 模板发布 / 平台审计表：分库后各租户本地自增会撞号，
 * 这些表统一从 Redis 取全局 ID。key = {@code blade:id:seq:{table_name}}。</p>
 *
 * <p>水位保护：Lua 脚本比较 Redis 当前值与高水位（blade_id_sequence.watermark），
 * 只升不降，避免 Redis 主从切换 / key 丢失后从头发号。分段发号由
 * {@code INCRBY segment} + 本地 AtomicLong 消费实现（见设计文档 T0-4）。</p>
 *
 * <p>注意：本类当前为基础设施准备（P0-T0-4），尚未接入 MyBatis-Plus 主链路；
 * 租户内业务表仍按 A2 保留本地自增，不从此发号器取号。</p>
 */
@Component
public class TenantTableSeqGenerator {

    /** 按表序列 key 前缀 */
    public static final String SEQ_PREFIX = "blade:id:seq:";

    /**
     * 水位保护 Lua：若当前值 < 给定水位，则置为水位；再 INCR 返回。
     * KEYS[1]=序列key  ARGV[1]=水位  ARGV[2]=增量
     */
    private static final String SCRIPT =
        "local cur = tonumber(redis.call('GET', KEYS[1]) or '0') " +
        "local floor = tonumber(ARGV[1]) " +
        "if cur < floor then redis.call('SET', KEYS[1], floor) end " +
        "return redis.call('INCRBY', KEYS[1], ARGV[2])";

    private final RedisTemplate<String, Object> redisTemplate;

    public TenantTableSeqGenerator(BladeRedis bladeRedis) {
        this.redisTemplate = bladeRedis.getRedisTemplate();
    }

    /**
     * 取一个全局 ID（单次 INCR，简单可靠；分段优化后续接入）。
     *
     * @param tableName 表名（对应 blade_id_sequence.table_name）
     * @param floor     高水位（来自 blade_id_sequence.watermark），传 0 表示不做水位保护
     */
    public Long nextId(String tableName, long floor) {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("tableName 不能为空");
        }
        org.springframework.data.redis.core.script.DefaultRedisScript<Long> script =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(SCRIPT, Long.class);
        Object result = redisTemplate.execute(
            script,
            Collections.singletonList(SEQ_PREFIX + tableName),
            String.valueOf(Math.max(floor, 0)), "1");
        if (result == null) {
            throw new IllegalStateException("按表发号失败：table=" + tableName);
        }
        return ((Number) result).longValue();
    }
}

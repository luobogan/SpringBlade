package org.springblade.common.cache;

import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.nio.charset.StandardCharsets;

/**
 * 租户 Redis 缓存 key 隔离（T3-1 / 方案 §4.4）。
 *
 * <p>Blade 框架的 {@code @Cacheable}（如 {@code blade:sys::dept:names:*}）由 RedisCacheManager
 * 生成 key，不走 RedisTemplate。本配置提供 {@link RedisCacheConfiguration} bean，框架
 * {@code BladeRedisCacheAutoConfiguration.determineConfiguration()} 会优先采用它，
 * 从而让所有 Spring Cache 的 key 序列化时自动带 {@code {tenantId}:} 前缀。</p>
 *
 * <p>无租户上下文时不加前缀——验证码/登录锁等认证前 key 本就不属于任何租户，
 * 加了前缀会导致登录逻辑失效；有租户上下文的业务缓存一律带前缀。</p>
 *
 * <p>仅对含 blade-starter-tenant 的服务生效；纯文件服务无租户上下文不覆盖。</p>
 */
@Configuration
@ConditionalOnClass(name = "org.springblade.core.tenant.TenantUtil")
public class TenantRedisCacheConfig {

    @Bean
    public RedisCacheConfiguration tenantRedisCacheConfiguration(
        @org.springframework.beans.factory.annotation.Autowired(required = false)
        RedisSerializer<Object> valueSerializer) {
        RedisSerializer<String> tenantKeySerializer = new TenantCacheKeySerializer();
        RedisCacheConfiguration cfg = RedisCacheConfiguration.defaultCacheConfig()
            .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(tenantKeySerializer));
        // 复用框架 value serializer（ProtoStuff），保持缓存值格式与框架一致，避免旧缓存不可读
        if (valueSerializer != null) {
            cfg = cfg.serializeValuesWith(
                RedisSerializationContext.SerializationPair.fromSerializer(valueSerializer));
        }
        return cfg;
    }

    /** cache key serializer：写入时前置当前租户；读取（scan）时剥离租户前缀。 */
    static final class TenantCacheKeySerializer implements RedisSerializer<String> {
        private static final String PREFIX_SEPARATOR = "::";
        private final RedisSerializer<String> delegate = new StringRedisSerializer();

        @Override
        public byte[] serialize(String key) {
            if (key == null) {
                return null;
            }
            String tenant = org.springblade.core.tenant.TenantUtil.getTenantId();
            String actual = (tenant == null || tenant.isBlank()) ? key : tenant + ":" + key;
            return actual.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public String deserialize(byte[] bytes) {
            String raw = delegate.deserialize(bytes);
            if (raw == null) {
                return null;
            }
            // 去掉 serialize 时加的 {tenantId}: 前缀（只去掉形如 6位数字: 的段）
            int colon = raw.indexOf(':');
            if (colon == 6 && raw.substring(0, colon).chars().allMatch(Character::isDigit)) {
                return raw.substring(colon + 1);
            }
            return raw;
        }
    }
}

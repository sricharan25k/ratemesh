package com.ratemesh.strategy;

import com.ratemesh.config.RateLimitProperties.RuleConfig;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Component
public class FixedWindowStrategy implements RateLimitStrategy {

    private static final String KEY_PREFIX = "ratemesh:fixed";

    private final RedisTemplate<String, String> redisTemplate;

    public FixedWindowStrategy(RedisTemplate<String, String> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean isAllowed(String identifier, String route, RuleConfig rule) {
        String key = buildKey(identifier, route, rule.getWindowSeconds());

        // INCR is atomic — safe under concurrent access across app instances.
        Long count = redisTemplate.opsForValue().increment(key);

        if (count == null) {
            // Redis returned null — treat conservatively as allowed,
            // but this should not happen with a healthy connection.
            return true;
        }

        if (count == 1L) {
            // First request in this window — set expiry now.
            // Only the thread that receives count==1 sets TTL, which is safe
            // because INCR is atomic and exactly one caller ever gets 1 back
            // for a given key. This avoids the TTL-reset race condition.
            redisTemplate.expire(key, rule.getWindowSeconds(), TimeUnit.SECONDS);
        }

        return count <= rule.getLimit();
    }

    @Override
    public long getRetryAfterSeconds(String identifier, String route, RuleConfig rule) {
        String key = buildKey(identifier, route, rule.getWindowSeconds());
        Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);

        if (ttl == null || ttl < 0) {
            // Key missing or no TTL — return full window as safe fallback.
            return rule.getWindowSeconds();
        }
        return ttl;
    }

    @Override
    public String strategyName() {
        return "fixed";
    }

    private String buildKey(String identifier, String route, long windowSeconds) {
        long bucket = Instant.now().getEpochSecond() / windowSeconds;
        // Format: ratemesh:fixed:{identifier}:{route}:{bucket}
        return "%s:%s:%s:%d".formatted(KEY_PREFIX, identifier, route, bucket);
    }
}

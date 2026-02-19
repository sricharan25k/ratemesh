package com.ratemesh.strategy;

import com.ratemesh.config.RateLimitProperties.RuleConfig;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Component
public class SlidingWindowStrategy implements RateLimitStrategy {

    private static final String KEY_PREFIX = "ratemesh:sliding";

    private final RedisTemplate<String, String> redisTemplate;

    public SlidingWindowStrategy(RedisTemplate<String, String> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean isAllowed(String identifier, String route, RuleConfig rule) {
        long windowSeconds = rule.getWindowSeconds();
        long now = Instant.now().getEpochSecond();

        long currentBucket  = now / windowSeconds;
        long previousBucket = currentBucket - 1;

        String currentKey  = buildKey(identifier, route, currentBucket);
        String previousKey = buildKey(identifier, route, previousBucket);

        // Step 1 — Increment current window atomically.
        Long currentCount = redisTemplate.opsForValue().increment(currentKey);
        if (currentCount == null) currentCount = 1L;

        // Step 2 — Set TTL on first write to current window.
        // TTL = 2x windowSeconds so the previous bucket remains readable
        // for the full duration of the window that follows it.
        if (currentCount == 1L) {
            redisTemplate.expire(currentKey, windowSeconds * 2, TimeUnit.SECONDS);
        }

        // Step 3 — Read previous window count.
        // Previous window is a closed (frozen) window — no writes are happening
        // to it, so reading it with GET is safe without any locking.
        String previousRaw = redisTemplate.opsForValue().get(previousKey);
        long previousCount = previousRaw != null ? Long.parseLong(previousRaw) : 0L;

        // Step 4 — Compute weight: fraction of previous window still within
        // the sliding lookback period.
        long elapsedInCurrentWindow = now % windowSeconds;
        double weight = 1.0 - ((double) elapsedInCurrentWindow / windowSeconds);

        // Step 5 — Blended effective count.
        // effectiveCount = (previousCount × weight) + currentCount
        double effectiveCount = (previousCount * weight) + currentCount;

        return effectiveCount <= rule.getLimit();
    }

    @Override
    public long getRetryAfterSeconds(String identifier, String route, RuleConfig rule) {
        // For sliding window, exact Retry-After is non-trivial because the
        // effective count decays continuously. We return the time remaining
        // in the current window as a reasonable upper bound.
        long windowSeconds = rule.getWindowSeconds();
        long elapsedInCurrentWindow = Instant.now().getEpochSecond() % windowSeconds;
        return windowSeconds - elapsedInCurrentWindow;
    }

    @Override
    public String strategyName() {
        return "sliding";
    }

    /**
     * Returns current effective count without incrementing.
     * Useful for test assertions and debug endpoints.
     */
    public double getCurrentEffectiveCount(String identifier, String route, RuleConfig rule) {
        long windowSeconds = rule.getWindowSeconds();
        long now = Instant.now().getEpochSecond();

        long currentBucket  = now / windowSeconds;
        long previousBucket = currentBucket - 1;

        String currentRaw  = redisTemplate.opsForValue()
                .get(buildKey(identifier, route, currentBucket));
        String previousRaw = redisTemplate.opsForValue()
                .get(buildKey(identifier, route, previousBucket));

        long currentCount  = currentRaw  != null ? Long.parseLong(currentRaw)  : 0L;
        long previousCount = previousRaw != null ? Long.parseLong(previousRaw) : 0L;

        long elapsedInCurrentWindow = now % windowSeconds;
        double weight = 1.0 - ((double) elapsedInCurrentWindow / windowSeconds);

        return (previousCount * weight) + currentCount;
    }

    private String buildKey(String identifier, String route, long bucket) {
        // Format: ratemesh:sliding:{identifier}:{route}:{bucket}
        return "%s:%s:%s:%d".formatted(KEY_PREFIX, identifier, route, bucket);
    }
}

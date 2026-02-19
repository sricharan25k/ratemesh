package com.ratemesh.strategy;

import com.ratemesh.RedisIntegrationTest;
import com.ratemesh.config.RateLimitProperties.RuleConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

class SlidingWindowStrategyTest extends RedisIntegrationTest {

    @Autowired
    private SlidingWindowStrategy strategy;

    private RuleConfig rule(long limit, long windowSeconds) {
        RuleConfig r = new RuleConfig();
        r.setStrategy("sliding");
        r.setLimit(limit);
        r.setWindowSeconds(windowSeconds);
        r.setRoute("/api/test");
        return r;
    }

    // -------------------------------------------------------------------
    // Basic enforcement
    // -------------------------------------------------------------------

    @Test
    @DisplayName("Requests within limit are allowed")
    void allowsRequestsWithinLimit() {
        RuleConfig rule = rule(5, 60);

        for (int i = 0; i < 5; i++) {
            boolean allowed = strategy.isAllowed("user:s1", "/api/test", rule);
            assertThat(allowed)
                    .as("Request %d should be allowed", i + 1)
                    .isTrue();
        }
    }

    @Test
    @DisplayName("Request exceeding limit is denied")
    void deniesRequestOverLimit() {
        RuleConfig rule = rule(5, 60);

        for (int i = 0; i < 5; i++) {
            strategy.isAllowed("user:s2", "/api/test", rule);
        }

        boolean sixthRequest = strategy.isAllowed("user:s2", "/api/test", rule);
        assertThat(sixthRequest).isFalse();
    }

    @Test
    @DisplayName("getCurrentEffectiveCount reflects actual weighted count")
    void effectiveCountIsWeighted() {
        RuleConfig rule = rule(100, 60);
        String identifier = "user:s3";
        String route      = "/api/test";

        for (int i = 0; i < 10; i++) {
            strategy.isAllowed(identifier, route, rule);
        }

        double effectiveCount = strategy.getCurrentEffectiveCount(identifier, route, rule);

        // With no previous window, effectiveCount == currentCount == 10
        assertThat(effectiveCount)
                .isGreaterThanOrEqualTo(10.0)
                .isLessThan(11.0);
    }

    // -------------------------------------------------------------------
    // Boundary burst protection — proves sliding window is safer
    // -------------------------------------------------------------------

    @Test
    @DisplayName("Sliding window catches boundary burst that fixed window misses")
    void slidingWindowCatchesBoundaryBurst() throws InterruptedException {
        /*
         * Mirror image of the fixed window flaw test.
         * Same scenario: fill window to limit just before rollover,
         * then burst again immediately after.
         *
         * With sliding window, the previous window's count is still visible
         * and weighted into the effective count. The second burst is denied
         * because the blended count exceeds the limit.
         *
         * We use a 4-second window to give the weight calculation
         * enough resolution to demonstrate the effect.
         */

        RuleConfig rule   = rule(5, 4); // 5 requests per 4-second window
        String identifier = "user:sliding-burst";
        String route      = "/api/test";

        // Sleep until we're in the last 500ms of the current 4-second bucket
        long windowSeconds = 4;
        long now     = System.currentTimeMillis() / 1000;
        long elapsed = now % windowSeconds;
        long sleepMs = ((windowSeconds - elapsed) * 1000) - 500;
        if (sleepMs > 0) Thread.sleep(sleepMs);

        // Batch 1 — fill to limit just before rollover
        int batch1Allowed = 0;
        for (int i = 0; i < 5; i++) {
            if (strategy.isAllowed(identifier, route, rule)) batch1Allowed++;
        }

        // Sleep through the window boundary into a fresh bucket.
        // The previous bucket's count is still heavily weighted.
        Thread.sleep(600);

        // Batch 2 — sliding window sees previous count, blends it in
        int batch2Allowed = 0;
        int batch2Denied  = 0;
        for (int i = 0; i < 5; i++) {
            if (strategy.isAllowed(identifier, route, rule)) {
                batch2Allowed++;
            } else {
                batch2Denied++;
            }
        }

        int totalAllowed = batch1Allowed + batch2Allowed;

        assertThat(batch1Allowed).isEqualTo(5);

        // Sliding window must deny at least some of batch 2.
        assertThat(batch2Denied)
                .as("Sliding window should deny some batch 2 requests due to weighted previous count")
                .isGreaterThan(0);

        assertThat(totalAllowed)
                .as("Sliding window total should be less than 2x limit (unlike fixed window)")
                .isLessThan(10);

        /*
         * Compare with the fixed window test which asserts totalAllowed == 10.
         * Here we assert totalAllowed < 10.
         * That delta is the entire value proposition of sliding window.
         */
    }

    @Test
    @DisplayName("Effective count decays as time passes within window")
    void effectiveCountDecaysOverTime() throws InterruptedException {
        /*
         * Demonstrates that the weighted previous window count decreases
         * as we move further into the current window. This is the continuous
         * decay property that makes sliding window smoother than fixed.
         */

        RuleConfig rule   = rule(100, 4);
        String identifier = "user:decay-test";
        String route      = "/api/test";

        // Sleep to start of a fresh window
        long windowSeconds = 4;
        long now           = System.currentTimeMillis() / 1000;
        long sleepToStart  = (windowSeconds - (now % windowSeconds)) * 1000;
        Thread.sleep(sleepToStart + 100);

        // Fire 50 requests into the first window
        for (int i = 0; i < 50; i++) {
            strategy.isAllowed(identifier, route, rule);
        }

        // Move into next window
        Thread.sleep(windowSeconds * 1000);

        // Read effective count early in new window — previous weight ≈ 1.0
        double countEarly = strategy.getCurrentEffectiveCount(identifier, route, rule);

        // Wait until 75% through the new window — previous weight ≈ 0.25
        Thread.sleep(windowSeconds * 1000 * 3 / 4);

        // Read effective count late in new window
        double countLate = strategy.getCurrentEffectiveCount(identifier, route, rule);

        assertThat(countEarly)
                .as("Early in new window, previous count should be heavily weighted")
                .isGreaterThan(countLate);

        // countEarly ≈ 50 * ~1.0 = ~50
        // countLate  ≈ 50 * ~0.25 = ~12.5
        // The decay demonstrates continuous smoothing.
    }
}

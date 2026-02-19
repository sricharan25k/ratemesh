package com.ratemesh.strategy;

import com.ratemesh.RedisIntegrationTest;
import com.ratemesh.config.RateLimitProperties.RuleConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

class FixedWindowStrategyTest extends RedisIntegrationTest {

    @Autowired
    private FixedWindowStrategy strategy;

    private RuleConfig rule(long limit, long windowSeconds) {
        RuleConfig r = new RuleConfig();
        r.setStrategy("fixed");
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
            boolean allowed = strategy.isAllowed("user:u1", "/api/test", rule);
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
            strategy.isAllowed("user:u2", "/api/test", rule);
        }

        boolean sixthRequest = strategy.isAllowed("user:u2", "/api/test", rule);
        assertThat(sixthRequest).isFalse();
    }

    @Test
    @DisplayName("Different identifiers have independent counters")
    void differentIdentifiersAreIndependent() {
        RuleConfig rule = rule(3, 60);

        // Exhaust limit for u3
        for (int i = 0; i < 3; i++) {
            strategy.isAllowed("user:u3", "/api/test", rule);
        }

        // u4 should be unaffected
        boolean u4allowed = strategy.isAllowed("user:u4", "/api/test", rule);
        assertThat(u4allowed).isTrue();
    }

    @Test
    @DisplayName("RetryAfter returns positive value after limit is hit")
    void retryAfterIsPositive() {
        RuleConfig rule = rule(1, 60);

        strategy.isAllowed("user:u5", "/api/test", rule);
        strategy.isAllowed("user:u5", "/api/test", rule);

        long retryAfter = strategy.getRetryAfterSeconds("user:u5", "/api/test", rule);
        assertThat(retryAfter)
                .isGreaterThan(0)
                .isLessThanOrEqualTo(60);
    }

    // -------------------------------------------------------------------
    // The boundary burst flaw — proves the fixed window structural problem
    // -------------------------------------------------------------------

    @Test
    @DisplayName("FLAW: Fixed window allows 2x limit burst at window boundary")
    void fixedWindowBoundaryFlawAllowsDoubleBurst() throws InterruptedException {
        /*
         * This test deliberately proves the fixed window boundary flaw.
         * It is NOT a bug in our implementation — it is a structural
         * property of the algorithm.
         *
         * Both batches are allowed because each sits in its own discrete window.
         * An observer watching a continuous 2-second view would see 2x the limit.
         *
         * We use a 2-second window and sleep until the last 500ms before rollover,
         * then fire two batches straddling the boundary.
         */

        RuleConfig rule = rule(5, 2); // 5 requests per 2-second window
        String identifier = "user:burst-test";
        String route      = "/api/test";

        // Sleep until we're in the last 500ms of the current 2-second bucket
        long windowSeconds = 2;
        long now      = System.currentTimeMillis() / 1000;
        long elapsed  = now % windowSeconds;
        long sleepMs  = ((windowSeconds - elapsed) * 1000) - 500;
        if (sleepMs > 0) Thread.sleep(sleepMs);

        // Batch 1 — fill window to limit just before rollover
        int batch1Allowed = 0;
        for (int i = 0; i < 5; i++) {
            if (strategy.isAllowed(identifier, route, rule)) batch1Allowed++;
        }

        // Sleep through the window boundary into a fresh bucket
        Thread.sleep(600);

        // Batch 2 — new window, fresh counter, all allowed again
        int batch2Allowed = 0;
        for (int i = 0; i < 5; i++) {
            if (strategy.isAllowed(identifier, route, rule)) batch2Allowed++;
        }

        int totalAllowed = batch1Allowed + batch2Allowed;

        assertThat(batch1Allowed).isEqualTo(5);
        assertThat(batch2Allowed).isEqualTo(5);
        assertThat(totalAllowed).isEqualTo(10); // 2x the limit in ~1 second

        /*
         * This test PASSES, meaning the flaw is real and reproducible.
         * Fixed window is still useful when simplicity and low Redis overhead
         * matter more than burst precision. Use sliding window when burst
         * protection is a hard requirement.
         */
    }
}

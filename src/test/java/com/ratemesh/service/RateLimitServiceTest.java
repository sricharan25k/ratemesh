package com.ratemesh.service;

import com.ratemesh.RedisIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = {
        "ratemesh.default-strategy=fixed",
        "ratemesh.rules[0].route=/api/orders",
        "ratemesh.rules[0].strategy=fixed",
        "ratemesh.rules[0].limit=3",
        "ratemesh.rules[0].window-seconds=60",
        "ratemesh.rules[1].route=/api/search",
        "ratemesh.rules[1].strategy=sliding",
        "ratemesh.rules[1].limit=3",
        "ratemesh.rules[1].window-seconds=60",
        "ratemesh.rules[2].route=DEFAULT",
        "ratemesh.rules[2].strategy=fixed",
        "ratemesh.rules[2].limit=10",
        "ratemesh.rules[2].window-seconds=60"
})
class RateLimitServiceTest extends RedisIntegrationTest {

    @Autowired
    private RateLimitService service;

    @Test
    @DisplayName("Fixed strategy is used for /api/orders")
    void fixedStrategyRoutedCorrectly() {
        RateLimitResult result = service.evaluate("user:t1", "/api/orders");

        assertThat(result.allowed()).isTrue();
        assertThat(result.strategyUsed()).isEqualTo("fixed");
    }

    @Test
    @DisplayName("Sliding strategy is used for /api/search")
    void slidingStrategyRoutedCorrectly() {
        RateLimitResult result = service.evaluate("user:t2", "/api/search");

        assertThat(result.allowed()).isTrue();
        assertThat(result.strategyUsed()).isEqualTo("sliding");
    }

    @Test
    @DisplayName("DEFAULT rule applies to unknown routes")
    void defaultRuleAppliedToUnknownRoute() {
        RateLimitResult result = service.evaluate("user:t3", "/api/unknown");

        assertThat(result.allowed()).isTrue();
        assertThat(result.strategyUsed()).isEqualTo("fixed");
    }

    @Test
    @DisplayName("Denied result carries positive retryAfter")
    void deniedResultCarriesRetryAfter() {
        for (int i = 0; i < 3; i++) {
            service.evaluate("user:t4", "/api/orders");
        }

        RateLimitResult denied = service.evaluate("user:t4", "/api/orders");

        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterSeconds()).isGreaterThan(0);
        assertThat(denied.identifier()).isEqualTo("user:t4");
        assertThat(denied.route()).isEqualTo("/api/orders");
    }

    @Test
    @DisplayName("Allowed result has zero retryAfter")
    void allowedResultHasZeroRetryAfter() {
        RateLimitResult result = service.evaluate("user:t5", "/api/orders");

        assertThat(result.allowed()).isTrue();
        assertThat(result.retryAfterSeconds()).isZero();
    }
}

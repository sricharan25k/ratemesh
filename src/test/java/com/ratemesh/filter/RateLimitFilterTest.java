package com.ratemesh.filter;

import com.ratemesh.RedisIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "ratemesh.rules[0].route=/api/orders",
        "ratemesh.rules[0].strategy=fixed",
        "ratemesh.rules[0].limit=2",
        "ratemesh.rules[0].window-seconds=60",
        "ratemesh.rules[1].route=DEFAULT",
        "ratemesh.rules[1].strategy=fixed",
        "ratemesh.rules[1].limit=10",
        "ratemesh.rules[1].window-seconds=60"
})
class RateLimitFilterTest extends RedisIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Returns 200 while under limit")
    void returns200WhileUnderLimit() throws Exception {
        mockMvc.perform(get("/api/orders")
                        .header("X-User-Id", "filter-test-u1"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Returns 429 when limit exceeded")
    void returns429WhenLimitExceeded() throws Exception {
        // Consume the limit
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(get("/api/orders")
                    .header("X-User-Id", "filter-test-u2"));
        }

        // Third request must be denied
        mockMvc.perform(get("/api/orders")
                        .header("X-User-Id", "filter-test-u2"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.retryAfter").isNumber())
                .andExpect(jsonPath("$.strategy").value("fixed"));
    }

    @Test
    @DisplayName("Retry-After header is a positive integer")
    void retryAfterHeaderIsPositiveInteger() throws Exception {
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(get("/api/orders")
                    .header("X-User-Id", "filter-test-u3"));
        }

        mockMvc.perform(get("/api/orders")
                        .header("X-User-Id", "filter-test-u3"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After",
                        org.hamcrest.Matchers.matchesPattern("\\d+")));
    }

    @Test
    @DisplayName("Actuator endpoints bypass rate limiting")
    void actuatorEndpointsBypassed() throws Exception {
        // Even with a very tight limit, actuator should always pass through
        for (int i = 0; i < 20; i++) {
            mockMvc.perform(get("/actuator/health")
                            .header("X-User-Id", "filter-test-u4"))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("Different users have independent limits")
    void differentUsersAreIndependent() throws Exception {
        // Exhaust limit for u5
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(get("/api/orders")
                    .header("X-User-Id", "filter-test-u5"));
        }

        // u6 should still be allowed
        mockMvc.perform(get("/api/orders")
                        .header("X-User-Id", "filter-test-u6"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("IP-based fallback is used when no user header present")
    void ipBasedFallbackWorks() throws Exception {
        mockMvc.perform(get("/api/orders")) // no X-User-Id header
                .andExpect(status().isOk());
    }
}

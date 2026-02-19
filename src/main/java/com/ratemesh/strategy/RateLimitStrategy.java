package com.ratemesh.strategy;

import com.ratemesh.config.RateLimitProperties.RuleConfig;

public interface RateLimitStrategy {

    /**
     * Evaluate whether this request should be allowed.
     *
     * @param identifier the per-key entity: userId, IP, or API key
     * @param route      the matched route key (e.g. "/api/orders")
     * @param rule       the resolved config for this route
     * @return true if allowed, false if denied
     */
    boolean isAllowed(String identifier, String route, RuleConfig rule);

    /**
     * Seconds the client should wait before retrying.
     * Called only when isAllowed() returns false.
     */
    long getRetryAfterSeconds(String identifier, String route, RuleConfig rule);

    /**
     * Strategy name — must match the value used in application.yml.
     * e.g. "fixed" or "sliding"
     */
    String strategyName();
}

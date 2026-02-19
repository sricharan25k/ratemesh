package com.ratemesh.service;

/**
 * Immutable result of a rate limit evaluation.
 *
 * Carries both the allow/deny decision and the Retry-After value so the
 * filter never needs to call back into the service for additional data.
 * Using a Java record gives us immutability, equals/hashCode/toString for free.
 */
public record RateLimitResult(
        boolean allowed,
        long retryAfterSeconds,
        String strategyUsed,
        String identifier,
        String route
) {
    public static RateLimitResult allowed(String strategy, String identifier, String route) {
        return new RateLimitResult(true, 0L, strategy, identifier, route);
    }

    public static RateLimitResult denied(long retryAfterSeconds,
                                          String strategy,
                                          String identifier,
                                          String route) {
        return new RateLimitResult(false, retryAfterSeconds, strategy, identifier, route);
    }
}

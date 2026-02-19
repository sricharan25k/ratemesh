package com.ratemesh.filter;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
public class RateLimitKeyExtractor {

    private static final String HEADER_API_KEY   = "X-API-Key";
    private static final String HEADER_USER_ID   = "X-User-Id";
    private static final String HEADER_FORWARDED = "X-Forwarded-For";

    /**
     * Extracts the identifier to use as the rate limit key.
     * <p>
     * Priority order:
     *   1. X-API-Key header    — authenticated API clients
     *   2. X-User-Id header    — authenticated user sessions
     *   3. X-Forwarded-For     — proxied requests, take first IP in chain
     *   4. Remote address      — direct connections, last resort fallback
     * <p>
     * Prefer authenticated identity over network identity. An API key
     * uniquely identifies a client regardless of IP. Falling back to IP
     * is correct for anonymous traffic but can be unfair in shared NAT or
     * corporate proxy environments.
     */
    public String extract(HttpServletRequest request) {
        String apiKey = request.getHeader(HEADER_API_KEY);
        if (isPresent(apiKey)) return "apikey:" + apiKey;

        String userId = request.getHeader(HEADER_USER_ID);
        if (isPresent(userId)) return "user:" + userId;

        String forwarded = request.getHeader(HEADER_FORWARDED);
        if (isPresent(forwarded)) {
            // X-Forwarded-For can be a comma-separated chain: client, proxy1, proxy2
            // The leftmost value is the originating client IP.
            String clientIp = forwarded.split(",")[0].trim();
            return "ip:" + clientIp;
        }

        return "ip:" + request.getRemoteAddr();
    }

    /**
     * Extracts the route key used to look up the matching RuleConfig.
     * <p>
     * Strips path variables and query strings so that
     * /api/orders/123 and /api/orders/456 resolve to the same rule.
     * <p>
     * Strategy: match on the first two path segments.
     *   /api/orders/123  → /api/orders
     *   /api/search?q=x  → /api/search
     *   /health          → /health
     */
    public String extractRoute(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String[] segments = uri.split("/");

        StringBuilder route = new StringBuilder();
        int count = 0;
        for (String segment : segments) {
            if (segment.isBlank()) continue;
            if (count == 2) break;
            route.append("/").append(segment);
            count++;
        }

        return route.isEmpty() ? "/" : route.toString();
    }

    private boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }
}

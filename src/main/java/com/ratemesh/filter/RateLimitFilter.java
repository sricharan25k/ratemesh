package com.ratemesh.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ratemesh.service.RateLimitResult;
import com.ratemesh.service.RateLimitService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private static final String HEADER_RETRY_AFTER      = "Retry-After";
    private static final String HEADER_X_RATELIMIT_INFO = "X-RateLimit-Info";

    private final RateLimitService rateLimitService;
    private final RateLimitKeyExtractor keyExtractor;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(RateLimitService rateLimitService,
                           RateLimitKeyExtractor keyExtractor,
                           ObjectMapper objectMapper) {
        this.rateLimitService = rateLimitService;
        this.keyExtractor     = keyExtractor;
        this.objectMapper     = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String identifier = keyExtractor.extract(request);
        String route      = keyExtractor.extractRoute(request);

        RateLimitResult result = rateLimitService.evaluate(identifier, route);

        if (result.allowed()) {
            // Attach informational header even on allowed requests.
            // Useful for clients to understand which strategy is active.
            response.setHeader(HEADER_X_RATELIMIT_INFO,
                    "strategy=%s".formatted(result.strategyUsed()));
            filterChain.doFilter(request, response);
            return;
        }

        writeDeniedResponse(response, result);
    }

    /**
     * Bypass rate limiting for Spring Actuator endpoints.
     *
     * Actuator health and metrics are called by load balancers and monitoring
     * systems at high frequency. Rate limiting these would cause false positives.
     * Also bypass OPTIONS preflight requests — these are not real API calls.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri    = request.getRequestURI();
        String method = request.getMethod();
        return uri.startsWith("/actuator")
                || "OPTIONS".equalsIgnoreCase(method);
    }

    // ---------------------------------------------------------------

    private void writeDeniedResponse(HttpServletResponse response,
                                     RateLimitResult result) throws IOException {

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);

        // Retry-After is defined in RFC 7231.
        // Value is seconds as an integer. Clients and API gateways
        // understand this header natively.
        response.setHeader(HEADER_RETRY_AFTER,
                String.valueOf(result.retryAfterSeconds()));

        // Structured JSON body — gives API clients enough context
        // to log, alert, or back off intelligently.
        Map<String, Object> body = Map.of(
                "status",     429,
                "error",      "Too Many Requests",
                "retryAfter", result.retryAfterSeconds(),
                "identifier", result.identifier(),
                "route",      result.route(),
                "strategy",   result.strategyUsed(),
                "message",    "Rate limit exceeded. Retry after %d seconds."
                                      .formatted(result.retryAfterSeconds())
        );

        response.getWriter().write(objectMapper.writeValueAsString(body));
        response.getWriter().flush();

        log.debug("429 sent identifier={} route={} retryAfter={}s",
                result.identifier(), result.route(), result.retryAfterSeconds());
    }
}

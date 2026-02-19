package com.ratemesh.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class RateLimitMetrics {

    private static final String METRIC_REQUESTS  = "ratemesh.requests";
    private static final String METRIC_DENIED     = "ratemesh.requests.denied";
    private static final String METRIC_EVAL_TIMER = "ratemesh.evaluation.seconds";

    private static final String TAG_RESULT   = "result";
    private static final String TAG_STRATEGY = "strategy";
    private static final String TAG_ROUTE    = "route";

    private final MeterRegistry registry;

    // Cache meters to avoid repeated registry lookups on the hot path.
    // MeterRegistry.counter() is idempotent but involves internal map lookup
    // + tag comparison on every call. Caching gives cleaner performance under
    // high throughput without any correctness risk.
    private final ConcurrentMap<String, Counter> counterCache = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Timer>   timerCache   = new ConcurrentHashMap<>();

    public RateLimitMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    // ---------------------------------------------------------------
    // Public recording methods — called by RateLimitService
    // ---------------------------------------------------------------

    public void recordAllowed(String strategy, String route) {
        getOrCreateCounter(METRIC_REQUESTS, strategy, route, "allowed").increment();
    }

    public void recordDenied(String strategy, String route) {
        // Increment general requests counter tagged as denied.
        getOrCreateCounter(METRIC_REQUESTS, strategy, route, "denied").increment();

        // Also increment dedicated denied counter — allows Prometheus alerts
        // to be written against a single metric without filtering.
        getOrCreateDeniedCounter(strategy, route).increment();
    }

    public Timer.Sample startEvaluationTimer() {
        return Timer.start(registry);
    }

    public void stopEvaluationTimer(Timer.Sample sample, String strategy, String route) {
        Timer timer = timerCache.computeIfAbsent(
                timerCacheKey(strategy, route),
                k -> Timer.builder(METRIC_EVAL_TIMER)
                        .description("Latency of rate limit evaluation including Redis round-trips")
                        .tag(TAG_STRATEGY, strategy)
                        .tag(TAG_ROUTE, route)
                        .register(registry)
        );
        sample.stop(timer);
    }

    // ---------------------------------------------------------------
    // Private helpers
    // ---------------------------------------------------------------

    private Counter getOrCreateCounter(String name, String strategy,
                                        String route, String result) {
        String key = name + ":" + strategy + ":" + route + ":" + result;
        return counterCache.computeIfAbsent(key, k ->
                Counter.builder(name)
                        .description("Rate limit request evaluations")
                        .tag(TAG_STRATEGY, strategy)
                        .tag(TAG_ROUTE, route)
                        .tag(TAG_RESULT, result)
                        .register(registry)
        );
    }

    private Counter getOrCreateDeniedCounter(String strategy, String route) {
        String key = METRIC_DENIED + ":" + strategy + ":" + route;
        return counterCache.computeIfAbsent(key, k ->
                Counter.builder(METRIC_DENIED)
                        .description("Rate limit denials by strategy and route")
                        .tag(TAG_STRATEGY, strategy)
                        .tag(TAG_ROUTE, route)
                        .register(registry)
        );
    }

    private String timerCacheKey(String strategy, String route) {
        return METRIC_EVAL_TIMER + ":" + strategy + ":" + route;
    }
}

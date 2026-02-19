package com.ratemesh.service;

import com.ratemesh.config.RateLimitProperties;
import com.ratemesh.config.RateLimitProperties.RuleConfig;
import com.ratemesh.metrics.RateLimitMetrics;
import com.ratemesh.strategy.RateLimitStrategy;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);

    private final RateLimitProperties properties;
    private final Map<String, RateLimitStrategy> strategyMap;
    private final RateLimitMetrics metrics;

    /**
     * Spring injects all RateLimitStrategy beans as a List.
     * We convert to a Map keyed by strategyName() for O(1) lookup.
     * <p>
     * Adding a new strategy (e.g. token-bucket) requires only:
     * 1. Create a new @Component implementing RateLimitStrategy
     * 2. Add it to application.yml rules
     * No changes needed here — open/closed principle in practice.
     */
    public RateLimitService(RateLimitProperties properties,
                            List<RateLimitStrategy> strategies,
                            RateLimitMetrics metrics) {
        this.properties = properties;
        this.metrics = metrics;
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(
                        RateLimitStrategy::strategyName,
                        Function.identity()
                ));

        log.info("RateLimitService initialized with strategies: {}", strategyMap.keySet());
    }

    /**
     * Main entry point. Called once per request from RateLimitFilter.
     *
     * @param identifier extracted per-key entity (userId, IP, API key)
     * @param route      matched route from request URI
     * @return RateLimitResult — never null
     */
    public RateLimitResult evaluate(String identifier, String route) {
        RuleConfig rule = properties.resolveRule(route);
        RateLimitStrategy strategy = resolveStrategy(rule);

        // Start timer before Redis interaction begins.
        Timer.Sample timerSample = metrics.startEvaluationTimer();

        boolean allowed = strategy.isAllowed(identifier, route, rule);

        // Stop timer after Redis interaction completes.
        metrics.stopEvaluationTimer(timerSample, strategy.strategyName(), route);

        if (allowed) {
            metrics.recordAllowed(strategy.strategyName(), route);
            log.debug("ALLOWED  identifier={} route={} strategy={}",
                    identifier, route, strategy.strategyName());
            return RateLimitResult.allowed(strategy.strategyName(), identifier, route);
        }

        long retryAfter = strategy.getRetryAfterSeconds(identifier, route, rule);
        metrics.recordDenied(strategy.strategyName(), route);

        log.warn("rate_limit_denied identifier={} route={} strategy={} retryAfter={}s",
                identifier, route, strategy.strategyName(), retryAfter);

        return RateLimitResult.denied(retryAfter, strategy.strategyName(), identifier, route);
    }

    /**
     * Resolves strategy from rule config, falling back to the default strategy
     * if the rule doesn't specify one.
     */
    private RateLimitStrategy resolveStrategy(RuleConfig rule) {
        String strategyName = (rule.getStrategy() != null && !rule.getStrategy().isBlank())
                ? rule.getStrategy()
                : properties.getDefaultStrategy();

        RateLimitStrategy strategy = strategyMap.get(strategyName);

        if (strategy == null) {
            throw new IllegalStateException(
                    "No RateLimitStrategy bean found for strategy name: '%s'. "
                            .formatted(strategyName)
                            + "Registered strategies: " + strategyMap.keySet());
        }

        return strategy;
    }
}

package com.ratemesh.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConfigurationProperties(prefix = "ratemesh")
public class RateLimitProperties {

    private String defaultStrategy = "fixed";
    private List<RuleConfig> rules = List.of();

    public String getDefaultStrategy() { return defaultStrategy; }
    public void setDefaultStrategy(String defaultStrategy) {
        this.defaultStrategy = defaultStrategy;
    }

    public List<RuleConfig> getRules() { return rules; }
    public void setRules(List<RuleConfig> rules) { this.rules = rules; }

    /**
     * Resolves the rule for a given route.
     * Falls back to the DEFAULT rule if no explicit match is found.
     */
    public RuleConfig resolveRule(String route) {
        return rules.stream()
                .filter(r -> r.getRoute().equalsIgnoreCase(route))
                .findFirst()
                .orElseGet(() -> rules.stream()
                        .filter(r -> r.getRoute().equalsIgnoreCase("DEFAULT"))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException(
                                "No DEFAULT rule configured in ratemesh.rules")));
    }

    public static class RuleConfig {
        private String route;
        private String strategy;
        private long limit;
        private long windowSeconds;

        public String getRoute() { return route; }
        public void setRoute(String route) { this.route = route; }

        public String getStrategy() { return strategy; }
        public void setStrategy(String strategy) { this.strategy = strategy; }

        public long getLimit() { return limit; }
        public void setLimit(long limit) { this.limit = limit; }

        public long getWindowSeconds() { return windowSeconds; }
        public void setWindowSeconds(long windowSeconds) {
            this.windowSeconds = windowSeconds;
        }
    }
}

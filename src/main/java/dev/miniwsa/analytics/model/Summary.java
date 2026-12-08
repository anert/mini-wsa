package dev.miniwsa.analytics.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record Summary(Long configId, TimeRange timeRange, long totalEvents,
                   Map<String, CategoryStatistics> byCategory, Map<String, Long> byAction,
                   List<Attacker> topAttackers, List<Target> topTargetedPaths) {
    public record TimeRange(Instant from, Instant to) {}
    public record CategoryStatistics(long count, BigDecimal avgThreatScore) {}
    public record Attacker(String clientIp, long count, BigDecimal avgThreatScore) {}
    public record Target(String path, long count) {}
}

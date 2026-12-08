package dev.miniwsa.analytics.model;

import java.time.Instant;
import java.util.List;

public record TimeSeries(Long configId, String interval, List<Bucket> buckets) {
    public record Bucket(Instant start, long count) {}
}

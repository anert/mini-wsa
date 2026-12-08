package dev.miniwsa.events.model;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;

public record SubmittedEvent(SecurityEvent fields, OffsetDateTime eventTime, String clientAddress, String payload) {
    private static final Duration HISTORY_WINDOW = Duration.ofMinutes(10);

    public Instant historyWindowStart() {
        return eventTime.toInstant().minus(HISTORY_WINDOW);
    }
}

package dev.miniwsa.events;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class BatchHistory {
    private static final int PRIOR_EVENTS_FOR_BONUS = 5;
    static final Duration WINDOW = Duration.ofMinutes(10);

    private final Map<String, List<Instant>> bufferedByClient = new HashMap<>();

    int priorEventsNeeded(SubmittedEvent event) {
        var buffered = bufferedByClient.getOrDefault(event.clientAddress(), List.of());
        Instant end = event.eventTime().toInstant();
        Instant start = end.minus(WINDOW);
        long qualifying = buffered.reversed().stream()
                .filter(time -> !time.isBefore(start) && !time.isAfter(end))
                .limit(PRIOR_EVENTS_FOR_BONUS)
                .count();
        return PRIOR_EVENTS_FOR_BONUS - (int) qualifying;
    }

    void record(SubmittedEvent event) {
        bufferedByClient.computeIfAbsent(event.clientAddress(), address -> new ArrayList<>())
                .add(event.eventTime().toInstant());
    }
}

package dev.miniwsa.events;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

final class BatchHistory {
    static final int PRIOR_EVENTS_FOR_BONUS = 5;
    static final Duration WINDOW = Duration.ofMinutes(10);

    private final Map<String, ArrayDeque<Instant>> recentByClient = new HashMap<>();

    boolean provesRepeatOffender(SubmittedEvent event) {
        var recent = recentByClient.get(event.clientAddress());
        Instant end = event.eventTime().toInstant();
        Instant start = end.minus(WINDOW);
        return recent != null && recent.size() == PRIOR_EVENTS_FOR_BONUS
                && recent.stream().allMatch(time -> !time.isBefore(start) && !time.isAfter(end));
    }

    void record(SubmittedEvent event) {
        var recent = recentByClient.computeIfAbsent(event.clientAddress(), address -> new ArrayDeque<>());
        if (recent.size() == PRIOR_EVENTS_FOR_BONUS) {
            recent.removeFirst();
        }
        recent.addLast(event.eventTime().toInstant());
    }
}

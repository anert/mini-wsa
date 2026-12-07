package dev.miniwsa.events;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

interface EventRepository extends JpaRepository<StoredEvent, String> {
    List<EventIdentity> findByClientIpAndEventTimeBetween(
            String clientIp, OffsetDateTime start, OffsetDateTime end, Limit limit);

    default boolean hasFivePriorEvents(SubmittedEvent event) {
        int threshold = BatchHistory.PRIOR_EVENTS_FOR_BONUS;
        var start = event.eventTime().minus(BatchHistory.WINDOW);
        return findByClientIpAndEventTimeBetween(event.clientAddress(), start, event.eventTime(), Limit.of(threshold))
                .size() == threshold;
    }

    interface EventIdentity {
        String getEventId();
    }
}

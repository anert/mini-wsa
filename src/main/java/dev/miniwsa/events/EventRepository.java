package dev.miniwsa.events;

import dev.miniwsa.EpochSeconds;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class EventRepository {
    private static final String EVENT_VALUES = "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcClient database;

    boolean hasPriorEvents(SubmittedEvent event, int needed) {
        Instant end = event.eventTime().toInstant();
        return database.sql("""
                SELECT COUNT(*) FROM (
                    SELECT 1 FROM security_events
                    WHERE client_ip = :client AND event_time_seconds BETWEEN :start AND :end
                    FETCH FIRST :needed ROWS ONLY
                ) AS recent_events
                """)
                .param("client", event.clientAddress())
                .param("start", EpochSeconds.from(end.minus(BatchHistory.WINDOW)))
                .param("end", EpochSeconds.from(end))
                .param("needed", needed)
                .query(Long.class).single() == needed;
    }

    void append(List<ScoredEvent> scored) {
        // Only the number of tuples varies. Every event field is bound.
        String values = String.join(", ", Collections.nCopies(scored.size(), EVENT_VALUES));
        var parameters = new ArrayList<>();
        for (ScoredEvent row : scored) {
            var event = row.event();
            var fields = event.fields();
            var category = fields.rule().category();
            Collections.addAll(parameters, fields.eventId(), EpochSeconds.from(event.eventTime().toInstant()),
                    fields.configId(), event.clientAddress(), fields.path(), category.name(), fields.action().name(),
                    EpochSeconds.from(row.receivedAt()), category.attackType(), row.score(), event.payload());
        }
        var insertedIds = new HashSet<>(database.sql("""
                INSERT INTO security_events
                    (event_id, event_time_seconds, config_id, client_ip, request_path, category, event_action,
                     received_at_seconds, attack_type, threat_score, payload)
                VALUES
                """ + values + """
                 ON CONFLICT (event_id) DO NOTHING
                 RETURNING event_id
                """).params(parameters).query(String.class).list());

        // Consume each returned ID once, so a second occurrence in this chunk is also a conflict.
        for (ScoredEvent row : scored) {
            String eventId = row.event().fields().eventId();
            if (!insertedIds.remove(eventId)) {
                throw new IngestionFailure(HttpStatus.CONFLICT, "Duplicate eventId", List.of(eventId));
            }
        }
    }
}

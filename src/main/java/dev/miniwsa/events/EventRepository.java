package dev.miniwsa.events;

import dev.miniwsa.EpochSeconds;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class EventRepository {
    private final JdbcClient database;

    boolean hasEnoughPriorEvents(SubmittedEvent event) {
        int threshold = BatchHistory.PRIOR_EVENTS_FOR_BONUS;
        Instant end = event.eventTime().toInstant();
        return database.sql("""
                SELECT COUNT(*) FROM (
                    SELECT 1 FROM security_events
                    WHERE client_ip = :client AND event_time_seconds BETWEEN :start AND :end
                    FETCH FIRST :threshold ROWS ONLY
                ) AS recent_events
                """)
                .param("client", event.clientAddress())
                .param("start", EpochSeconds.from(end.minus(BatchHistory.WINDOW)))
                .param("end", EpochSeconds.from(end))
                .param("threshold", threshold)
                .query(Long.class).single() == threshold;
    }

    void append(SubmittedEvent event, int score, Instant receivedAt) {
        var fields = event.fields();
        var category = fields.rule().category();
        try {
            database.sql("""
                    INSERT INTO security_events
                        (event_id, event_time_seconds, config_id, client_ip, request_path, category, event_action,
                         received_at_seconds, attack_type, threat_score, payload)
                    VALUES (:id, :time, :config, :client, :path, :category, :action, :received, :type, :score, :payload)
                    """)
                    .param("id", fields.eventId())
                    .param("time", EpochSeconds.from(event.eventTime().toInstant()))
                    .param("config", fields.configId())
                    .param("client", event.clientAddress())
                    .param("path", fields.path())
                    .param("category", category.name())
                    .param("action", fields.action().name())
                    .param("received", EpochSeconds.from(receivedAt))
                    .param("type", category.attackType())
                    .param("score", score)
                    .param("payload", event.payload()).update();
        } catch (DuplicateKeyException duplicate) {
            throw new IngestionFailure(HttpStatus.CONFLICT, "Duplicate eventId", List.of(fields.eventId()));
        }
    }
}

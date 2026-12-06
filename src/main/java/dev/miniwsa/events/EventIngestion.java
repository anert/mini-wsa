package dev.miniwsa.events;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class EventIngestion {
    private static final int PRIOR_EVENTS_FOR_BONUS = 5;
    private final JdbcTemplate database;
    private final Clock clock;

    EventIngestion(JdbcTemplate database, Clock clock) {
        this.database = database;
        this.clock = clock;
    }

    @Transactional
    public void ingest(List<SubmittedEvent> events) {
        database.queryForObject("SELECT lock_id FROM ingestion_lock WHERE lock_id = 1 FOR UPDATE", Integer.class);
        events.forEach(this::classifyAndStore);
    }

    private void classifyAndStore(SubmittedEvent event) {
        SecurityEvent fields = event.fields();
        int score = ThreatScore.calculate(fields.rule().severity(), fields.action(), fields.path(), isRepeatOffender(event));
        try {
            store(event, fields.rule().category().attackType(), score);
        } catch (DuplicateKeyException duplicate) {
            throw new IngestionFailure(HttpStatus.CONFLICT, "Duplicate eventId", List.of(fields.eventId()));
        }
    }

    private boolean isRepeatOffender(SubmittedEvent event) {
        int priorEvents = database.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT 1 FROM security_events
                    WHERE client_ip = ? AND event_time BETWEEN ? AND ?
                    FETCH FIRST ? ROWS ONLY
                ) recent_events
                """, Integer.class, event.clientAddress(), event.eventTime().minusMinutes(10),
                event.eventTime(), PRIOR_EVENTS_FOR_BONUS);
        return priorEvents == PRIOR_EVENTS_FOR_BONUS;
    }

    private void store(SubmittedEvent event, String attackType, int score) {
        SecurityEvent fields = event.fields();
        database.update("""
                INSERT INTO security_events
                    (event_id, event_time, config_id, client_ip, request_path, category, event_action,
                     received_at, attack_type, threat_score, payload)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, fields.eventId(), event.eventTime(), fields.configId(), event.clientAddress(), fields.path(),
                fields.rule().category().name(), fields.action().name(), OffsetDateTime.now(clock),
                attackType, score, event.payload());
    }
}

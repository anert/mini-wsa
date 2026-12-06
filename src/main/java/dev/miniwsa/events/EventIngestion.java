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
    private final JdbcTemplate database;
    private final Clock clock;

    EventIngestion(JdbcTemplate database, Clock clock) {
        this.database = database;
        this.clock = clock;
    }

    @Transactional
    public void ingest(List<SubmittedEvent> events) {
        events.forEach(this::store);
    }

    private void store(SubmittedEvent event) {
        SecurityEvent fields = event.fields();
        try {
            database.update("""
                    INSERT INTO security_events
                        (event_id, event_time, config_id, client_ip, request_path, category, event_action, received_at, payload)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, fields.eventId(), event.eventTime(), fields.configId(), event.clientAddress(), fields.path(),
                    fields.rule().category().name(), fields.action().name(), OffsetDateTime.now(clock), event.payload());
        } catch (DuplicateKeyException duplicate) {
            throw new IngestionFailure(HttpStatus.CONFLICT, "Duplicate eventId", List.of(fields.eventId()));
        }
    }
}

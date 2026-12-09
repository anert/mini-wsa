package dev.miniwsa.events.repository;

import dev.miniwsa.EpochSeconds;
import dev.miniwsa.events.IngestionFailure;
import dev.miniwsa.events.model.ScoredEvent;
import dev.miniwsa.events.model.SubmittedEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class EventRepository {
    private static final String EVENT_VALUES = "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcClient database;

    private boolean hasPriorEvents(SubmittedEvent event, int needed) {
        Instant end = event.eventTime().toInstant();
        return database.sql("""
                SELECT COUNT(*) FROM (
                    SELECT 1 FROM security_events
                    WHERE client_ip = :client AND event_time_seconds BETWEEN :start AND :end
                    FETCH FIRST :needed ROWS ONLY
                ) AS recent_events
                """)
                .param("client", event.clientAddress())
                .param("start", EpochSeconds.from(event.historyWindowStart()))
                .param("end", EpochSeconds.from(end))
                .param("needed", needed)
                .query(Long.class).single() == needed;
    }

    public record HistoryProbe(SubmittedEvent event, int needed) {}

    public List<Boolean> hasPriorEventsForChunk(List<HistoryProbe> probes) {
        if (probes.isEmpty()) {
            return List.of();
        }
        if (probes.size() == 1) {
            var probe = probes.getFirst();
            return List.of(hasPriorEvents(probe.event(), probe.needed()));
        }
        var clients = new String[probes.size()];
        var starts = new BigDecimal[probes.size()];
        var ends = new BigDecimal[probes.size()];
        var counts = new Integer[probes.size()];
        for (int i = 0; i < probes.size(); i++) {
            var probe = probes.get(i);
            var event = probe.event();
            clients[i] = event.clientAddress();
            starts[i] = EpochSeconds.from(event.historyWindowStart());
            ends[i] = EpochSeconds.from(event.eventTime().toInstant());
            counts[i] = probe.needed();
        }
        return database.sql("""
                SELECT (
                    SELECT COUNT(*) FROM (
                        SELECT 1 FROM security_events
                        WHERE client_ip = probe.client
                          AND event_time_seconds BETWEEN probe.window_start AND probe.window_end
                        LIMIT probe.needed
                    ) AS recent_events
                ) = probe.needed
                FROM unnest(CAST(? AS text[]), CAST(? AS numeric[]),
                            CAST(? AS numeric[]), CAST(? AS integer[])) WITH ORDINALITY
                    AS probe(client, window_start, window_end, needed, position)
                ORDER BY probe.position
                """)
                .param(new SqlArrayValue("text", (Object[]) clients))
                .param(new SqlArrayValue("numeric", (Object[]) starts))
                .param(new SqlArrayValue("numeric", (Object[]) ends))
                .param(new SqlArrayValue("integer", (Object[]) counts))
                .query(Boolean.class).list();
    }

    public void append(List<ScoredEvent> scored) {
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

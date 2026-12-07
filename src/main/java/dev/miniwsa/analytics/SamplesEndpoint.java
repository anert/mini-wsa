package dev.miniwsa.analytics;

import lombok.RequiredArgsConstructor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.miniwsa.EpochSeconds;
import dev.miniwsa.events.Action;
import dev.miniwsa.events.Category;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
class SamplesEndpoint {
    private final NamedParameterJdbcTemplate database;
    private final ObjectMapper json;

    @GetMapping("/v1/events/samples")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Samples samples(@RequestParam(required = false) Long configId,
                           @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                           @RequestParam(required = false) Category category, @RequestParam(required = false) Action action,
                           @RequestParam(defaultValue = "20") int limit, @RequestParam(defaultValue = "0") long offset,
                           @RequestParam(required = false) String afterEventId) {
        validatePage(limit, offset, afterEventId);
        EventSelection selection = new EventSelection(configId, from, to);
        selection.add("category = :category", "category", category == null ? null : category.name());
        selection.add("event_action = :action", "action", action == null ? null : action.name());
        long total = database.queryForObject("SELECT COUNT(*)" + selection.source(), selection.parameters(), Long.class);
        if (afterEventId != null) {
            selection.after(anchor(afterEventId), afterEventId);
        }
        return new Samples(total, limit, offset, page(selection, limit, offset));
    }

    private static void validatePage(int limit, long offset, String afterEventId) {
        if (afterEventId != null && afterEventId.indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "afterEventId must not contain NUL (U+0000)");
        }
        if (afterEventId != null && offset != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use afterEventId with offset zero");
        }
        if (limit < 1 || limit > 100 || offset < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be 1–100 and offset must be nonnegative");
        }
    }

    private BigDecimal anchor(String eventId) {
        return database.query("SELECT event_time_seconds FROM security_events WHERE event_id = :eventId",
                        Map.of("eventId", eventId), (row, index) -> row.getBigDecimal(1))
                .stream().findFirst().orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown afterEventId"));
    }

    private List<ObjectNode> page(EventSelection selection, int limit, long offset) {
        String query = "SELECT payload, attack_type, threat_score, received_at_seconds" + selection.source() +
                "ORDER BY event_time_seconds DESC, event_id ASC LIMIT :limit OFFSET :offset";
        var parameters = new MapSqlParameterSource(selection.parameters())
                .addValue("limit", limit).addValue("offset", offset);
        return database.query(query, parameters, (row, index) -> enrichedEvent(row));
    }

    private ObjectNode enrichedEvent(ResultSet row) throws SQLException {
        try {
            ObjectNode event = json.readValue(row.getString("payload"), ObjectNode.class);
            event.put("attackType", row.getString("attack_type"));
            event.put("threatScore", row.getInt("threat_score"));
            event.put("receivedAt", EpochSeconds.toInstant(row.getBigDecimal("received_at_seconds")).toString());
            return event;
        } catch (JsonProcessingException error) {
            throw new DataRetrievalFailureException("Stored event payload is unreadable", error);
        }
    }

    record Samples(long total, int limit, long offset, List<ObjectNode> events) {}
}

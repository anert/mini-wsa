package dev.miniwsa.analytics.repository;

import dev.miniwsa.EpochSeconds;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class EventSelection {
    private final List<String> conditions = new ArrayList<>();
    private final Map<String, Object> parameters = new LinkedHashMap<>();

    EventSelection(Long configId, Instant from, Instant to) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from must be earlier than to");
        }
        add("config_id = :configId", "configId", configId);
        add("event_time_seconds >= :from", "from", from == null ? null : EpochSeconds.from(from));
        add("event_time_seconds < :to", "to", to == null ? null : EpochSeconds.from(to));
    }

    void add(String condition, String name, Object value) {
        if (value != null) {
            conditions.add(condition);
            parameters.put(name, value);
        }
    }

    void after(BigDecimal time, String eventId) {
        conditions.add("(event_time_seconds < :anchorTime OR (event_time_seconds = :anchorTime AND event_id > :anchorId))");
        parameters.put("anchorTime", time);
        parameters.put("anchorId", eventId);
    }

    String source() {
        return conditions.isEmpty() ? " FROM security_events " :
                " FROM security_events WHERE " + String.join(" AND ", conditions) + " ";
    }

    Map<String, Object> parameters() {
        return Map.copyOf(parameters);
    }
}

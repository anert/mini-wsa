package dev.miniwsa.analytics.repository;

import dev.miniwsa.analytics.model.Summary;
import dev.miniwsa.analytics.model.Summary.Attacker;
import dev.miniwsa.analytics.model.Summary.CategoryStatistics;
import dev.miniwsa.analytics.model.Summary.Target;
import dev.miniwsa.analytics.model.Summary.TimeRange;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class SummaryRepository {
    private final NamedParameterJdbcTemplate database;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary summary(Long configId,
                           Instant from, Instant to) {
        EventSelection selection = new EventSelection(configId, from, to);
        // The time range can select a single event or the entire retained history.
        database.getJdbcTemplate().execute("SET LOCAL plan_cache_mode = force_custom_plan");
        Map<String, CategoryStatistics> categories = categories(selection);
        long total = categories.values().stream().mapToLong(CategoryStatistics::count).sum();
        return new Summary(configId, new TimeRange(from, to), total, categories,
                actions(selection), attackers(selection), paths(selection));
    }

    private Map<String, CategoryStatistics> categories(EventSelection selection) {
        String query = "SELECT category, COUNT(*), ROUND(AVG(threat_score), 1)" +
                selection.source() + "GROUP BY category ORDER BY category";
        Map<String, CategoryStatistics> result = new LinkedHashMap<>();
        database.query(query, selection.parameters(), (RowCallbackHandler) row ->
                result.put(row.getString(1), new CategoryStatistics(row.getLong(2), row.getBigDecimal(3))));
        return result;
    }

    private Map<String, Long> actions(EventSelection selection) {
        String query = "SELECT event_action, COUNT(*)" + selection.source() +
                "GROUP BY event_action ORDER BY event_action";
        Map<String, Long> result = new LinkedHashMap<>();
        database.query(query, selection.parameters(), (RowCallbackHandler) row ->
                result.put(row.getString(1), row.getLong(2)));
        return result;
    }

    private List<Attacker> attackers(EventSelection selection) {
        String query = "SELECT client_ip, COUNT(*) AS hits, ROUND(AVG(threat_score), 1)" +
                selection.source() + "GROUP BY client_ip ORDER BY hits DESC, client_ip LIMIT 10";
        return database.query(query, selection.parameters(), (row, index) ->
                new Attacker(row.getString(1), row.getLong(2), row.getBigDecimal(3)));
    }

    private List<Target> paths(EventSelection selection) {
        String query = "SELECT request_path, COUNT(*) AS hits" + selection.source() +
                "GROUP BY request_path ORDER BY hits DESC, request_path LIMIT 10";
        return database.query(query, selection.parameters(), (row, index) ->
                new Target(row.getString(1), row.getLong(2)));
    }
}

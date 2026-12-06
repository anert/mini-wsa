package dev.miniwsa.analytics;

import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
class SummaryEndpoint {
    private final NamedParameterJdbcTemplate database;

    SummaryEndpoint(NamedParameterJdbcTemplate database) {
        this.database = database;
    }

    @GetMapping("/v1/stats/summary")
    @Transactional(readOnly = true, isolation = Isolation.SERIALIZABLE)
    public Summary summary(@RequestParam(required = false) Long configId,
                           @RequestParam Instant from, @RequestParam Instant to) {
        EventSelection selection = new EventSelection(configId, from, to);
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

    record TimeRange(Instant from, Instant to) {}
    record CategoryStatistics(long count, BigDecimal avgThreatScore) {}
    record Attacker(String clientIp, long count, BigDecimal avgThreatScore) {}
    record Target(String path, long count) {}
    record Summary(Long configId, TimeRange timeRange, long totalEvents,
                   Map<String, CategoryStatistics> byCategory, Map<String, Long> byAction,
                   List<Attacker> topAttackers, List<Target> topTargetedPaths) {}
}

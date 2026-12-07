package dev.miniwsa.analytics;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

@RestController
@RequiredArgsConstructor
class TimeSeriesEndpoint {
    private static final int MAXIMUM_BUCKETS = 10_000;
    private final NamedParameterJdbcTemplate database;

    @GetMapping("/v1/stats/timeseries")
    public TimeSeries timeSeries(@RequestParam(required = false) Long configId,
                                 @RequestParam Instant from, @RequestParam Instant to, @RequestParam String interval) {
        EventSelection selection = new EventSelection(configId, from, to);
        int seconds = intervalSeconds(interval);
        long first = Math.floorDiv(from.getEpochSecond(), seconds);
        long last = Math.floorDiv(to.minusNanos(1).getEpochSecond(), seconds);
        if (last - first + 1 > MAXIMUM_BUCKETS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Time range exceeds 10000 buckets");
        }
        Map<Long, Long> counts = counts(selection, seconds);
        List<Bucket> buckets = LongStream.rangeClosed(first, last)
                .mapToObj(number -> new Bucket(Instant.ofEpochSecond(number * seconds), counts.getOrDefault(number, 0L)))
                .toList();
        return new TimeSeries(configId, interval, buckets);
    }

    private int intervalSeconds(String interval) {
        return switch (interval) {
            case "1m" -> 60;
            case "5m" -> 300;
            case "1h" -> 3600;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "interval must be 1m, 5m, or 1h");
        };
    }

    private Map<Long, Long> counts(EventSelection selection, int seconds) {
        // Drop fractional seconds first and keep enough decimal places to floor the division exactly.
        String query = """
                SELECT FLOOR(FLOOR(event_time_seconds) / CAST(:seconds AS NUMERIC(13, 9))) AS bucket, COUNT(*)
                """ + selection.source() + "GROUP BY bucket";
        var parameters = new MapSqlParameterSource(selection.parameters()).addValue("seconds", seconds);
        Map<Long, Long> result = new HashMap<>();
        database.query(query, parameters, (RowCallbackHandler) row -> result.put(row.getLong(1), row.getLong(2)));
        return result;
    }

    record Bucket(Instant start, long count) {}
    record TimeSeries(Long configId, String interval, List<Bucket> buckets) {}
}

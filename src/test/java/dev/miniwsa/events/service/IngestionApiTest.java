package dev.miniwsa.events.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.miniwsa.PostgresApiTest;
import java.time.Duration;
import java.util.List;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import java.util.stream.IntStream;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

class IngestionApiTest extends PostgresApiTest {
    @Autowired MockMvc api;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper mapper;

    @Test
    void acceptsOneEventAndPersistsItsOriginalFieldsAndReceiptTime() throws Exception {
        var input = event("first", "2026-06-01T02:00:00+02:00");
        submit(input).andExpect(status().isCreated()).andExpect(jsonPath("$.accepted").value(1));
        var stored = database.queryForMap("SELECT attack_type, threat_score, received_at_seconds FROM security_events");
        assertThat(stored).containsEntry("attack_type", "Bot Activity").containsEntry("threat_score", 10);
        assertThat(stored.get("received_at_seconds")).isNotNull();
        String payload = database.queryForObject("SELECT payload FROM security_events", String.class);
        assertThat(mapper.readTree(payload)).isEqualTo(input);
    }

    @Test
    void sixthEventQualifiesAtTenMinutesButEarlierHistoryExpiresImmediatelyAfter() throws Exception {
        var wave = mapper.createArrayNode();
        IntStream.range(0, 5).forEach(index -> wave.add(event("wave-" + index, "2026-06-01T00:00:00Z")));
        wave.add(event("boundary", "2026-06-01T00:10:00Z").put("configId", 17));
        wave.add(event("expired", "2026-06-01T00:10:00.000000001Z"));
        submit(wave).andExpect(status().isCreated()).andExpect(jsonPath("$.accepted").value(7));
        List<Integer> scores = database.queryForList("SELECT threat_score FROM security_events ORDER BY event_time_seconds", Integer.class);
        assertThat(scores).containsExactly(10, 10, 10, 10, 10, 25, 10);
    }

    @Test
    void sixthAndEveryLaterEventEarnTheBonusWhileFivePriorEventsQualify() throws Exception {
        var wave = mapper.createArrayNode();
        IntStream.range(0, 8).forEach(index -> wave.add(event("wave-" + index, "2026-06-01T00:00:00Z")));
        submit(wave).andExpect(status().isCreated()).andExpect(jsonPath("$.accepted").value(8));
        List<Integer> scores = database.queryForList("SELECT threat_score FROM security_events ORDER BY event_id", Integer.class);
        assertThat(scores).containsExactly(10, 10, 10, 10, 10, 25, 25, 25);
    }

    @Test
    void lateArrivalUsesStoredHistoryWhenBatchContainsFutureEvents() throws Exception {
        var baseline = mapper.createArrayNode();
        IntStream.range(0, 5).forEach(index -> baseline.add(event("baseline-" + index, "2026-06-01T00:00:00Z")));
        submit(baseline).andExpect(status().isCreated());
        var arrivals = mapper.createArrayNode();
        IntStream.range(0, 5).forEach(index -> arrivals.add(event("future-" + index, "2026-06-01T01:00:00Z")));
        arrivals.add(event("before-history", "2026-05-31T23:59:59Z"));
        arrivals.add(event("late", "2026-06-01T00:05:00Z"));
        submit(arrivals).andExpect(status().isCreated());
        assertThat(database.queryForObject("SELECT threat_score FROM security_events WHERE event_id = 'before-history'", Integer.class)).isEqualTo(10);
        assertThat(database.queryForObject("SELECT threat_score FROM security_events WHERE event_id = 'late'", Integer.class)).isEqualTo(25);
    }

    @Test
    void repeatOffenderCombinesFlushedAndBufferedEventsAcrossInsertChunks() throws Exception {
        var wave = mapper.createArrayNode();
        IntStream.range(0, EventIngestion.INSERT_CHUNK_SIZE - 4)
                .forEach(index -> wave.add(event("older-" + index, "2026-05-31T23:00:00Z")));
        IntStream.range(0, 4)
                .forEach(index -> wave.add(event("prior-" + index, "2026-06-01T00:00:00Z")));
        wave.add(event("fifth", "2026-06-01T00:10:00Z"));
        wave.add(event("sixth", "2026-06-01T00:10:00Z"));

        submit(wave).andExpect(status().isCreated());
        var scores = database.queryForList("""
                SELECT threat_score FROM security_events
                WHERE event_id IN ('fifth', 'sixth') ORDER BY event_id
                """, Integer.class);
        assertThat(scores).containsExactly(10, 25);
    }

    @Test
    void concurrentBatchesShareOneRepeatOffenderHistory() throws Exception {
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var left = workers.submit(() -> submitWave("left", start));
            var right = workers.submit(() -> submitWave("right", start));
            assertThat(left.get(10, TimeUnit.SECONDS)).isEqualTo(201);
            assertThat(right.get(10, TimeUnit.SECONDS)).isEqualTo(201);
        }
        var scores = database.queryForList("SELECT threat_score FROM security_events ORDER BY threat_score", Integer.class);
        assertThat(scores).containsExactly(10, 10, 10, 10, 10, 25);
    }

    @ParameterizedTest
    @CsvSource({"true, 25, 8", "false, 10, 6"})
    void secondWriterScoresAgainstCommittedFifthEvent(boolean commitFirst, int expectedScore, int expectedCount)
            throws Exception {
        String time = "2026-06-01T00:00:00Z";
        var prior = mapper.createArrayNode();
        IntStream.range(0, 4).forEach(index -> prior.add(event("prior-" + index, time)));
        submit(prior).andExpect(status().isCreated());

        // A second IP in each request makes both writers exercise the grouped history query.
        var first = mapper.createArrayNode().add(event("fifth", time))
                .add(event("first-companion", time).put("clientIp", "192.0.2.2"));
        var second = mapper.createArrayNode().add(event("sixth", time))
                .add(event("second-companion", time).put("clientIp", "192.0.2.3"));
        try (var workers = Executors.newSingleThreadExecutor()) {
            var held = transactions.getTransaction(new DefaultTransactionDefinition());
            try {
                submit(first).andExpect(status().isCreated());
                assertThat(database.queryForObject(
                        "SELECT threat_score FROM security_events WHERE event_id = 'fifth'", Integer.class))
                        .isEqualTo(10);

                var waiting = workers.submit(() -> submit(second).andReturn().getResponse().getStatus());
                await().atMost(Duration.ofSeconds(5)).until(() -> Boolean.TRUE.equals(database.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM pg_stat_activity
                            WHERE datname = current_database() AND wait_event_type = 'Lock'
                              AND query LIKE 'INSERT INTO scoring_clients%'
                        )
                        """, Boolean.class)));

                if (commitFirst) {
                    transactions.commit(held);
                } else {
                    transactions.rollback(held);
                }
                assertThat(waiting.get(10, TimeUnit.SECONDS)).isEqualTo(201);
            } finally {
                if (!held.isCompleted()) {
                    transactions.rollback(held);
                }
            }
        }
        assertThat(eventCount()).isEqualTo(expectedCount);
        assertThat(database.queryForObject(
                "SELECT threat_score FROM security_events WHERE event_id = 'sixth'", Integer.class))
                .isEqualTo(expectedScore);
    }

    @Test
    void unrelatedClientCommitsWhileAnotherClientLockIsHeld() throws Exception {
        try (var workers = Executors.newSingleThreadExecutor()) {
            var held = transactions.getTransaction(new DefaultTransactionDefinition());
            try {
                submit(event("held", "2026-06-01T00:00:00Z")).andExpect(status().isCreated());
                var other = event("independent", "2026-06-01T00:00:00Z").put("clientIp", "192.0.2.2");
                var result = workers.submit(() -> submit(other).andReturn().getResponse().getStatus());
                assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo(201);
            } finally {
                transactions.rollback(held);
            }
        }
        assertThat(eventCount()).isOne();
    }

    @Test
    void scoringLockTimeoutReturnsRetryableConflict() throws Exception {
        var blocked = event("blocked", "2026-06-01T00:00:00Z");
        String address = blocked.get("clientIp").asText();
        database.update("INSERT INTO scoring_clients (client_ip) VALUES (?)", address);

        try (var workers = Executors.newSingleThreadExecutor()) {
            var held = transactions.getTransaction(new DefaultTransactionDefinition());
            try {
                database.queryForObject("SELECT client_ip FROM scoring_clients WHERE client_ip = ? FOR UPDATE",
                        String.class, address);
                var result = workers.submit(() -> {
                    var waiting = transactions.getTransaction(new DefaultTransactionDefinition());
                    try {
                        database.execute("SET LOCAL lock_timeout = '100ms'");
                        return submit(blocked).andReturn().getResponse();
                    } finally {
                        transactions.rollback(waiting);
                    }
                });
                var response = result.get(5, TimeUnit.SECONDS);
                assertThat(response.getStatus()).isEqualTo(409);
                assertThat(mapper.readTree(response.getContentAsString()).get("detail").asText())
                        .isEqualTo("Concurrent write conflict. Retry the complete batch.");
            } finally {
                transactions.rollback(held);
            }
        }

        assertThat(eventCount()).isZero();
        submit(blocked).andExpect(status().isCreated());
    }

    @Test
    void overlappingBatchesCanClaimNewClientsInOppositeInputOrder() throws Exception {
        var first = event("one", "2026-06-01T00:00:00Z").put("clientIp", "198.51.100.10");
        var second = event("two", "2026-06-01T00:00:00Z").put("clientIp", "198.51.100.11");
        var forward = mapper.createArrayNode().add(first).add(second);
        var reverse = mapper.createArrayNode().add(second.deepCopy().put("eventId", "three"))
                .add(first.deepCopy().put("eventId", "four"));
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var left = workers.submit(() -> submitTogether(forward, start));
            var right = workers.submit(() -> submitTogether(reverse, start));
            assertThat(left.get(10, TimeUnit.SECONDS)).isEqualTo(201);
            assertThat(right.get(10, TimeUnit.SECONDS)).isEqualTo(201);
        }
        assertThat(eventCount()).isEqualTo(4);
    }

    private int submitWave(String prefix, CyclicBarrier start) throws Exception {
        var wave = mapper.createArrayNode();
        IntStream.range(0, 3).forEach(index -> wave.add(event(prefix + index, "2026-06-01T00:00:00Z")));
        return submitTogether(wave, start);
    }

    private int submitTogether(JsonNode wave, CyclicBarrier start) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        return submit(wave).andReturn().getResponse().getStatus();
    }

    @Test
    void reportsInvalidNestedFieldsAndRejectsTheEntireBatch() throws Exception {
        var good = event("good", "2026-06-01T00:00:00Z");
        var bad = good.deepCopy();
        ((ObjectNode) bad.get("rule")).put("category", "UNKNOWN");
        submit(mapper.createArrayNode().add(good).add(bad)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0]").value(org.hamcrest.Matchers.containsString("events[1].rule.category")));
        assertThat(eventCount()).isZero();
    }

    @Test
    void eventIdLimitIsMeasuredInUtf8Bytes() throws Exception {
        String atLimit = "é".repeat(1024);
        String time = "2026-06-01T00:00:00Z";
        submit(event(atLimit, time)).andExpect(status().isCreated());
        assertThat(database.queryForObject("SELECT octet_length(event_id) FROM security_events", Integer.class))
                .isEqualTo(2048);

        var wave = mapper.createArrayNode().add(event("valid", time)).add(event(atLimit + "x", time));
        submit(wave).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0]").value("events[1].eventId: must be at most 2048 UTF-8 bytes"));
        assertThat(eventCount()).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"eventId", "path"})
    void rejectsNulInStoredTextBeforeWritingAnyEvents(String field) throws Exception {
        String time = "2026-06-01T00:00:00Z";
        var invalid = event("invalid", time).put(field, "/prefix" + (char) 0 + "suffix");
        var wave = mapper.createArrayNode().add(event("valid", time)).add(invalid);

        submit(wave).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0]").value("events[1]." + field + ": must not contain NUL (U+0000)"));
        assertThat(eventCount()).isZero();
    }

    @Test
    void duplicateIdRollsBackOnlyTheLatestRequest() throws Exception {
        var original = event("existing", "2026-06-01T00:00:00Z");
        submit(original).andExpect(status().isCreated());
        submit(mapper.createArrayNode().add(original.deepCopy().put("eventId", "new")).add(original))
                .andExpect(status().isConflict());
        assertThat(eventCount()).isOne();
    }

    @Test
    void duplicateInOneInsertChunkReturnsItsIdAndRollsBack() throws Exception {
        var event = event("duplicate", "2026-06-01T00:00:00Z");

        submit(mapper.createArrayNode().add(event).add(event))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errors[0]").value("duplicate"));
        assertThat(eventCount()).isZero();
    }

    @Test
    void duplicateInLaterChunkRollsBackPreviouslyInsertedChunks() throws Exception {
        var wave = mapper.createArrayNode();
        IntStream.range(0, EventIngestion.INSERT_CHUNK_SIZE)
                .forEach(index -> wave.add(event("wave-" + index, "2026-06-01T00:00:00Z")));
        wave.add(event("wave-0", "2026-06-01T00:00:01Z"));

        submit(wave).andExpect(status().isConflict()).andExpect(jsonPath("$.errors[0]").value("wave-0"));
        assertThat(eventCount()).isZero();
    }

    @Test
    void rejectsMalformedTimestampsAndIncorrectFieldTypes() throws Exception {
        var input = event("invalid", "2026-06-01");
        submit(input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors").isArray());
        input.put("timestamp", "2026-06-01T00:00:00Z").put("requestSize", "10");
        submit(input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors").isArray());
    }

    private long eventCount() {
        return database.queryForObject("SELECT COUNT(*) FROM security_events", Long.class);
    }

    private ObjectNode event(String id, String time) {
        var input = mapper.createObjectNode().put("eventId", id).put("timestamp", time).put("configId", 1)
                .put("policyId", "edge").put("clientIp", "192.0.2.1").put("hostname", "example.org")
                .put("path", "/catalog").put("method", "GET").put("statusCode", 200).put("userAgent", "test")
                .put("action", "MONITOR").put("requestSize", 10).put("responseSize", 20);
        input.putObject("rule").put("id", "rule-1").put("name", "SCRAPER").put("message", "Bot observed")
                .put("severity", "LOW").put("category", "BOT");
        input.putObject("geoLocation").put("country", "GB").put("city", "London");
        return input;
    }

    private ResultActions submit(JsonNode body) throws Exception {
        return api.perform(post("/v1/events/ingest").contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }
}

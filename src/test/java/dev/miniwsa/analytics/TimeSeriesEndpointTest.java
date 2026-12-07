package dev.miniwsa.analytics;

import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TimeSeriesEndpointTest extends AnalyticsApiTestSupport {
    private static final String SERIES = "/v1/stats/timeseries";

    @Test
    void countsOnlyMatchingEventsAndFillsEmptyUtcBuckets() throws Exception {
        ingest(event("before", START, 1), event("first", "2026-05-20T14:02:00Z", 1),
                event("last", "2026-05-20T14:10:59.999999999Z", 1),
                event("end", "2026-05-20T14:11:00Z", 1), event("another", "2026-05-20T14:06:00Z", 2));
        api.perform(get(SERIES).param("from", "2026-05-20T16:02:00+02:00").param("to", "2026-05-20T14:11:00Z")
                        .param("interval", "5m").param("configId", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets", hasSize(3)))
                .andExpect(jsonPath("$.buckets[0].start").value(START)).andExpect(jsonPath("$.buckets[0].count").value(1))
                .andExpect(jsonPath("$.buckets[1].count").value(0)).andExpect(jsonPath("$.buckets[2].count").value(1));
    }

    @Test
    void keepsNanosecondEdgesOnTheCorrectSideOfTheEpoch() throws Exception {
        ingest(event("negative", "1969-12-31T23:59:59.999999999Z", 1),
                event("zero", "1970-01-01T00:00:00Z", 1),
                event("before-next-minute", "1970-01-01T00:00:59.999999999Z", 1),
                event("next-minute", "1970-01-01T00:01:00Z", 1));
        api.perform(get(SERIES).param("from", "1969-12-31T23:59:59Z").param("to", "1970-01-01T00:02:00Z")
                        .param("interval", "1m")).andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets[0].count").value(1))
                .andExpect(jsonPath("$.buckets[1].count").value(2))
                .andExpect(jsonPath("$.buckets[2].count").value(1));
    }

    @Test
    void supportsMinuteAndHourBucketsAndBoundsTheResponse() throws Exception {
        range(SERIES, "interval", "1m").andExpect(jsonPath("$.buckets", hasSize(60)));
        range(SERIES, "interval", "1h").andExpect(jsonPath("$.buckets", hasSize(1)));
        range(SERIES, "interval", "1d").andExpect(status().isBadRequest());
        api.perform(get(SERIES).param("from", "2025-01-01T00:00:00Z").param("to", END).param("interval", "1m"))
                .andExpect(status().isBadRequest());
    }
}

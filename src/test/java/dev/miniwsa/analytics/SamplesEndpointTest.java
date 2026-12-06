package dev.miniwsa.analytics;

import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SamplesEndpointTest extends AnalyticsApiTestSupport {
    private static final String SAMPLES = "/v1/events/samples";

    @Test
    void filtersAndPagesEnrichedEventsWithStableOrdering() throws Exception {
        var excluded = event("excluded", START, 1);
        excluded.withObject("/rule").put("category", "XSS");
        ingest(event("c", "2026-05-20T14:45:00Z", 1), event("b", START, 1), event("a", START, 1),
                excluded, event("wrong-config", START, 2), event("wrong-action", START, 1).put("action", "MONITOR"),
                event("at-end", END, 1));
        range(SAMPLES, "configId", "1", "category", "BOT", "action", "DENY", "limit", "1", "offset", "1")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.events", hasSize(1))).andExpect(jsonPath("$.events[0].eventId").value("a"))
                .andExpect(jsonPath("$.events[0].attackType").value("Bot Activity"))
                .andExpect(jsonPath("$.events[0].receivedAt").isString())
                .andExpect(jsonPath("$.events[0].threatScore").value(40))
                .andExpect(jsonPath("$.events[0].geoLocation.city").value("Toronto"));
        api.perform(get(SAMPLES).param("offset", "80")).andExpect(jsonPath("$.limit").value(20))
                .andExpect(jsonPath("$.total").value(7)).andExpect(jsonPath("$.events").isEmpty());
    }

    @Test
    void invalidPageOrFilterReturnsBadRequest() throws Exception {
        for (String limit : new String[]{"0", "101", "banana"}) {
            api.perform(get(SAMPLES).param("limit", limit)).andExpect(status().isBadRequest());
        }
        api.perform(get(SAMPLES).param("offset", "-1")).andExpect(status().isBadRequest());
        api.perform(get(SAMPLES).param("category", "INVALID")).andExpect(status().isBadRequest());
        api.perform(get(SAMPLES).param("from", "invalid")).andExpect(status().isBadRequest());
    }
}

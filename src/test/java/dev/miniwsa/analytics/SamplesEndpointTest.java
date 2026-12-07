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
    void continuesAfterTheLastEventWhenNewerEventsArrive() throws Exception {
        ingest(event("a", START, 1), event("b", START, 1), event("older", "2026-05-20T13:00:00Z", 1));
        api.perform(get(SAMPLES).param("limit", "1")).andExpect(jsonPath("$.events[0].eventId").value("a"));
        ingest(event("newer", END, 1));
        api.perform(get(SAMPLES).param("afterEventId", "a"))
                .andExpect(jsonPath("$.total").value(4)).andExpect(jsonPath("$.events", hasSize(2)))
                .andExpect(jsonPath("$.events[0].eventId").value("b")).andExpect(jsonPath("$.events[1].eventId").value("older"));
        api.perform(get(SAMPLES).param("afterEventId", "older")).andExpect(jsonPath("$.events").isEmpty());
        api.perform(get(SAMPLES).param("afterEventId", "missing")).andExpect(status().isBadRequest());
        api.perform(get(SAMPLES).param("afterEventId", "a").param("offset", "1")).andExpect(status().isBadRequest());
    }

    @Test
    void quotedEventValuesRoundTripAndAnchorExactlyOnePosition() throws Exception {
        String anchor = "reader's (first) event";
        ingest(event(anchor, END, 1).put("path", "/books/reader's-choice"), event("second", START, 1));
        api.perform(get(SAMPLES).param("limit", "1")).andExpect(jsonPath("$.events[0].eventId").value(anchor))
                .andExpect(jsonPath("$.events[0].path").value("/books/reader's-choice"));
        api.perform(get(SAMPLES).param("afterEventId", anchor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.events", hasSize(1))).andExpect(jsonPath("$.events[0].eventId").value("second"));
    }

    @Test
    void invalidPageOrFilterReturnsBadRequest() throws Exception {
        for (String limit : new String[]{"0", "101", "banana"}) {
            api.perform(get(SAMPLES).param("limit", limit)).andExpect(status().isBadRequest());
        }
        api.perform(get(SAMPLES).param("offset", "-1")).andExpect(status().isBadRequest());
        api.perform(get(SAMPLES).param("category", "INVALID")).andExpect(status().isBadRequest());
        api.perform(get(SAMPLES).param("afterEventId", "bad" + (char) 0 + "anchor"))
                .andExpect(status().isBadRequest());
        api.perform(get(SAMPLES).param("from", "invalid")).andExpect(status().isBadRequest());
    }
}

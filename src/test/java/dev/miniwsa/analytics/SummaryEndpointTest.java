package dev.miniwsa.analytics;

import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SummaryEndpointTest extends AnalyticsApiTestSupport {
    private static final String SUMMARY = "/v1/stats/summary";

    @Test
    void summaryFiltersBeforeGroupingAndRanking() throws Exception {
        var first = event("first", START, 1);
        var second = event("second", START, 1).put("action", "ALERT");
        var third = event("third", START, 1).put("path", "/login").put("clientIp", "203.0.113.2");
        ingest(first, second, third, event("other-config", START, 2), event("at-end", END, 1));
        range(SUMMARY, "configId", "1").andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEvents").value(3))
                .andExpect(jsonPath("$.byCategory.BOT.count").value(3))
                .andExpect(jsonPath("$.byCategory.BOT.avgThreatScore").value(41.7))
                .andExpect(jsonPath("$.byAction.DENY").value(2))
                .andExpect(jsonPath("$.byAction.ALERT").value(1))
                .andExpect(jsonPath("$.topAttackers[0].clientIp").value("203.0.113.8"))
                .andExpect(jsonPath("$.topAttackers[0].avgThreatScore").value(35.0))
                .andExpect(jsonPath("$.topTargetedPaths[0].path").value("/catalog"))
                .andExpect(jsonPath("$.topTargetedPaths[0].count").value(2));
        range(SUMMARY).andExpect(jsonPath("$.totalEvents").value(4));
    }

    @Test
    void rankingsReturnTenAndResolveEqualCountsLexically() throws Exception {
        for (int number = 1; number <= 11; number++) {
            ingest(event("item-" + number, START, 1).put("path", "/item/" + number)
                    .put("clientIp", "192.0.2." + number));
        }
        range(SUMMARY).andExpect(jsonPath("$.topAttackers", hasSize(10)))
                .andExpect(jsonPath("$.topTargetedPaths", hasSize(10)))
                .andExpect(jsonPath("$.topTargetedPaths[0].path").value("/item/1"))
                .andExpect(jsonPath("$.topTargetedPaths[1].path").value("/item/10"));
    }

    @Test
    void missingOrReversedRangeIsRejected() throws Exception {
        api.perform(get(SUMMARY)).andExpect(status().isBadRequest());
        api.perform(get(SUMMARY).param("from", END).param("to", START)).andExpect(status().isBadRequest());
    }
}

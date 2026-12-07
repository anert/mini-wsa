package dev.miniwsa.analytics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.miniwsa.PostgresApiTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

abstract class AnalyticsApiTestSupport extends PostgresApiTest {
    static final String START = "2026-05-20T14:00:00Z";
    static final String END = "2026-05-20T15:00:00Z";
    @Autowired MockMvc api;
    @Autowired ObjectMapper json;

    ObjectNode event(String id, String timestamp, int config) {
        var event = json.createObjectNode();
        event.put("eventId", id).put("timestamp", timestamp).put("configId", config).put("policyId", "pol_web1");
        event.put("clientIp", "203.0.113.8").put("hostname", "shop.example.com").put("path", "/catalog");
        event.put("method", "GET").put("statusCode", 403).put("userAgent", "Mozilla/5.0");
        event.putObject("rule").put("id", "101").put("name", "SCRAPER").put("message", "Crawler matched")
                .put("severity", "MEDIUM").put("category", "BOT");
        event.put("action", "DENY").put("requestSize", 220).put("responseSize", 50);
        event.putObject("geoLocation").put("country", "CA").put("city", "Toronto");
        return event;
    }

    void ingest(ObjectNode... events) throws Exception {
        api.perform(post("/v1/events/ingest").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(List.of(events))))
                .andExpect(status().isCreated());
    }

    ResultActions range(String endpoint, String... parameters) throws Exception {
        var request = get(endpoint).param("from", START).param("to", END);
        for (int index = 0; index < parameters.length; index += 2) {
            request.param(parameters[index], parameters[index + 1]);
        }
        return api.perform(request);
    }
}

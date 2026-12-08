package dev.miniwsa.analytics.controller;

import dev.miniwsa.analytics.model.Samples;
import dev.miniwsa.analytics.model.Summary;
import dev.miniwsa.analytics.model.TimeSeries;
import dev.miniwsa.analytics.repository.SamplesRepository;
import dev.miniwsa.analytics.repository.SummaryRepository;
import dev.miniwsa.analytics.repository.TimeSeriesRepository;
import dev.miniwsa.events.model.Action;
import dev.miniwsa.events.model.Category;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
class AnalyticsController {
    private final SummaryRepository summaryRepository;
    private final SamplesRepository samplesRepository;
    private final TimeSeriesRepository timeSeriesRepository;

    @GetMapping("/v1/stats/summary")
    public Summary summary(@RequestParam(required = false) Long configId,
                           @RequestParam Instant from, @RequestParam Instant to) {
        return summaryRepository.summary(configId, from, to);
    }

    @GetMapping("/v1/events/samples")
    public Samples samples(@RequestParam(required = false) Long configId,
                           @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
                           @RequestParam(required = false) Category category, @RequestParam(required = false) Action action,
                           @RequestParam(defaultValue = "20") int limit, @RequestParam(defaultValue = "0") long offset,
                           @RequestParam(required = false) String afterEventId) {
        return samplesRepository.samples(configId, from, to, category, action, limit, offset, afterEventId);
    }

    @GetMapping("/v1/stats/timeseries")
    public TimeSeries timeSeries(@RequestParam(required = false) Long configId,
                                 @RequestParam Instant from, @RequestParam Instant to, @RequestParam String interval) {
        return timeSeriesRepository.timeSeries(configId, from, to, interval);
    }
}

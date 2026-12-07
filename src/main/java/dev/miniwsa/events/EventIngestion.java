package dev.miniwsa.events;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class EventIngestion {
    private final EventRepository repository;
    private final Clock clock;

    EventIngestion(EventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional
    public void ingest(List<SubmittedEvent> events) {
        events.stream().map(SubmittedEvent::clientAddress).distinct().sorted().forEach(repository::lockClient);
        var history = new BatchHistory();
        events.forEach(event -> classifyAndStore(event, history));
    }

    private void classifyAndStore(SubmittedEvent event, BatchHistory history) {
        var fields = event.fields();
        boolean repeatOffender = history.provesRepeatOffender(event) || repository.hasFivePriorEvents(event);
        int score = ThreatScore.calculate(fields.rule().severity(), fields.action(), fields.path(), repeatOffender);
        repository.insert(event, fields.rule().category().attackType(), score, OffsetDateTime.now(clock));
        history.record(event);
    }
}

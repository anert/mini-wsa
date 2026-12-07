package dev.miniwsa.events;

import lombok.RequiredArgsConstructor;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class EventIngestion {
    private final EventRepository repository;
    private final Clock clock;
    private final ClientScoringLocks locks;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void ingest(List<SubmittedEvent> events) {
        locks.acquireFor(events);
        var history = new BatchHistory();
        events.forEach(event -> classifyAndStore(event, history));
    }

    private void classifyAndStore(SubmittedEvent event, BatchHistory history) {
        var fields = event.fields();
        boolean repeatOffender = history.provesRepeatOffender(event) || repository.hasEnoughPriorEvents(event);
        int score = ThreatScore.calculate(fields.rule().severity(), fields.action(), fields.path(), repeatOffender);
        repository.append(event, score, clock.instant());
        history.record(event);
    }
}

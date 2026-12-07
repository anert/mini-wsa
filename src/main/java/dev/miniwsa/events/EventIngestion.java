package dev.miniwsa.events;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class EventIngestion {
    static final int INSERT_CHUNK_SIZE = 250;

    private final EventRepository repository;
    private final Clock clock;
    private final ClientScoringLocks locks;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void ingest(List<SubmittedEvent> events) {
        locks.acquireFor(events);
        for (int from = 0; from < events.size(); from += INSERT_CHUNK_SIZE) {
            int to = Math.min(from + INSERT_CHUNK_SIZE, events.size());
            scoreAndAppend(events.subList(from, to));
        }
    }

    private void scoreAndAppend(List<SubmittedEvent> chunk) {
        var history = new BatchHistory();
        var scored = new ArrayList<ScoredEvent>(chunk.size());
        for (SubmittedEvent event : chunk) {
            var fields = event.fields();
            int needed = history.priorEventsNeeded(event);
            boolean repeatOffender = needed == 0 || repository.hasPriorEvents(event, needed);
            int score = ThreatScore.calculate(fields.rule().severity(), fields.action(), fields.path(), repeatOffender);
            scored.add(new ScoredEvent(event, score, clock.instant()));
            history.record(event);
        }
        repository.append(scored);
    }
}

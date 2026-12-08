package dev.miniwsa.events.service;

import dev.miniwsa.events.model.ScoredEvent;
import dev.miniwsa.events.model.SubmittedEvent;
import dev.miniwsa.events.model.ThreatScore;
import dev.miniwsa.events.repository.ClientScoringLocks;
import dev.miniwsa.events.repository.EventRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EventIngestion {
    static final int INSERT_CHUNK_SIZE = 250;
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final EventRepository repository;
    private final Clock clock;
    private final ClientScoringLocks locks;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void ingest(List<SubmittedEvent> events) {
        try {
            locks.acquireFor(events);
            for (int from = 0; from < events.size(); from += INSERT_CHUNK_SIZE) {
                int to = Math.min(from + INSERT_CHUNK_SIZE, events.size());
                scoreAndAppend(events.subList(from, to));
            }
        } catch (UncategorizedSQLException failure) {
            if (LOCK_NOT_AVAILABLE.equals(failure.getSQLException().getSQLState())) {
                throw new CannotAcquireLockException("PostgreSQL lock was unavailable during ingestion", failure);
            }
            throw failure;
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

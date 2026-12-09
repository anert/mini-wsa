package dev.miniwsa.events.service;

import dev.miniwsa.events.model.ScoredEvent;
import dev.miniwsa.events.model.SubmittedEvent;
import dev.miniwsa.events.model.ThreatScore;
import dev.miniwsa.events.repository.ClientScoringLocks;
import dev.miniwsa.events.repository.EventRepository;
import dev.miniwsa.events.repository.EventRepository.HistoryProbe;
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
        var probes = new ArrayList<HistoryProbe>();
        var coveredByBuffer = new boolean[chunk.size()];
        for (int i = 0; i < chunk.size(); i++) {
            SubmittedEvent event = chunk.get(i);
            int needed = history.priorEventsNeeded(event);
            coveredByBuffer[i] = needed == 0;
            if (needed > 0) {
                probes.add(new HistoryProbe(event, needed));
            }
            history.record(event);
        }
        // The client locks are already held. Earlier chunks are visible, and this chunk
        // contributes only through the buffer in submission order.
        var matches = repository.hasPriorEventsForChunk(probes).iterator();
        var scored = new ArrayList<ScoredEvent>(chunk.size());
        for (int i = 0; i < chunk.size(); i++) {
            var event = chunk.get(i);
            var fields = event.fields();
            boolean repeatOffender = coveredByBuffer[i] || matches.next();
            int score = ThreatScore.calculate(fields.rule().severity(), fields.action(), fields.path(), repeatOffender);
            scored.add(new ScoredEvent(event, score, clock.instant()));
        }
        repository.append(scored);
    }
}

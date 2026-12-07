package dev.miniwsa.events;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ClientScoringLocks {
    private final JdbcClient database;

    void acquireFor(List<SubmittedEvent> events) {
        events.stream().map(SubmittedEvent::clientAddress).distinct().sorted().forEach(this::acquire);
    }

    private void acquire(String address) {
        // PostgreSQL locks the conflicting row even when the update predicate is false.
        database.sql("""
                INSERT INTO scoring_clients (client_ip) VALUES (?)
                ON CONFLICT (client_ip) DO UPDATE SET client_ip = EXCLUDED.client_ip WHERE FALSE
                """).param(address).update();
    }
}

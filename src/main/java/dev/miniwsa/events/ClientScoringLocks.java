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
        database.sql("MERGE INTO scoring_clients (client_ip) KEY (client_ip) VALUES (?)").param(address).update();
    }
}

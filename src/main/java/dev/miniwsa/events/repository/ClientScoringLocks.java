package dev.miniwsa.events.repository;

import dev.miniwsa.events.model.SubmittedEvent;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ClientScoringLocks {
    private final JdbcClient database;

    public void acquireFor(List<SubmittedEvent> events) {
        var addresses = events.stream().map(SubmittedEvent::clientAddress).distinct().toArray();
        // Every writer takes locks in the same order. WHERE FALSE locks existing rows without rewriting them.
        database.sql("""
                INSERT INTO scoring_clients (client_ip)
                SELECT address FROM unnest(CAST(? AS text[])) AS clients(address)
                ORDER BY address COLLATE "C"
                ON CONFLICT (client_ip) DO UPDATE SET client_ip = EXCLUDED.client_ip WHERE FALSE
                """).param(new SqlArrayValue("text", addresses)).update();
    }
}

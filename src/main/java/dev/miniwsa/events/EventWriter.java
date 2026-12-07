package dev.miniwsa.events;

import jakarta.persistence.EntityManager;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class EventWriter {
    private final EntityManager entities;

    void append(StoredEvent event) {
        try {
            entities.persist(event);
            entities.flush();
            entities.detach(event);
        } catch (ConstraintViolationException failure) {
            if ("23505".equals(failure.getSQLState())) {
                throw new IngestionFailure(HttpStatus.CONFLICT, "Duplicate eventId", List.of(event.getEventId()));
            }
            throw failure;
        }
    }
}

package dev.miniwsa.events;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;

@RestController
class IngestionController {
    private final EventDecoder decoder;
    private final EventIngestion ingestion;

    IngestionController(EventDecoder decoder, EventIngestion ingestion) {
        this.decoder = decoder;
        this.ingestion = ingestion;
    }

    @PostMapping("/v1/events/ingest")
    @ResponseStatus(HttpStatus.CREATED)
    Receipt ingest(@RequestBody JsonNode body) {
        var events = decoder.decode(body);
        ingestion.ingest(events);
        return new Receipt(events.size());
    }

    @ExceptionHandler(IngestionFailure.class)
    ProblemDetail reject(IngestionFailure failure) {
        var problem = ProblemDetail.forStatusAndDetail(failure.status(), failure.getMessage());
        problem.setProperty("errors", failure.violations());
        return problem;
    }

    @ExceptionHandler(PessimisticLockingFailureException.class)
    ProblemDetail concurrentWriteConflict() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Concurrent write conflict. Retry the complete batch.");
    }

    record Receipt(int accepted) {}
}

package dev.miniwsa.events.controller;

import com.fasterxml.jackson.databind.JsonNode;
import dev.miniwsa.events.IngestionFailure;
import dev.miniwsa.events.service.EventIngestion;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
class IngestionController {
    private final EventDecoder decoder;
    private final EventIngestion ingestion;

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

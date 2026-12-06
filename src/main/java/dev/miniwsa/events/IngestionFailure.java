package dev.miniwsa.events;

import java.util.List;
import org.springframework.http.HttpStatus;

final class IngestionFailure extends RuntimeException {
    private final HttpStatus status;
    private final List<String> violations;

    IngestionFailure(HttpStatus status, String message, List<String> violations) {
        super(message);
        this.status = status;
        this.violations = List.copyOf(violations);
    }

    static IngestionFailure invalid(String location, String reason) {
        return new IngestionFailure(HttpStatus.BAD_REQUEST, "Invalid event data", List.of(location + ": " + reason));
    }

    HttpStatus status() {
        return status;
    }

    List<String> violations() {
        return violations;
    }
}

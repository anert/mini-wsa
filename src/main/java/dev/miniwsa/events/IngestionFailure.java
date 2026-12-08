package dev.miniwsa.events;

import java.util.List;
import org.springframework.http.HttpStatus;

public final class IngestionFailure extends RuntimeException {
    private final HttpStatus status;
    private final List<String> violations;

    public IngestionFailure(HttpStatus status, String message, List<String> violations) {
        super(message);
        this.status = status;
        this.violations = List.copyOf(violations);
    }

    public static IngestionFailure invalid(String location, String reason) {
        return new IngestionFailure(HttpStatus.BAD_REQUEST, "Invalid event data", List.of(location + ": " + reason));
    }

    public HttpStatus status() {
        return status;
    }

    public List<String> violations() {
        return violations;
    }
}

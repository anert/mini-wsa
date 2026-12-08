package dev.miniwsa.events.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public record SecurityEvent(
        @NotBlank String eventId,
        @NotBlank String timestamp,
        @NotNull @PositiveOrZero Long configId,
        @NotBlank String policyId,
        @NotBlank String clientIp,
        @NotBlank String hostname,
        @NotBlank @Pattern(regexp = "/.*", message = "must begin with /") String path,
        @NotBlank String method,
        @NotNull @Min(100) @Max(599) Integer statusCode,
        @NotNull String userAgent,
        @Valid @NotNull Rule rule,
        @NotNull Action action,
        @Valid @NotNull GeoLocation geoLocation,
        @NotNull @PositiveOrZero Long requestSize,
        @NotNull @PositiveOrZero Long responseSize) {

    public record Rule(@NotBlank String id, @NotBlank String name, @NotBlank String message,
                @NotNull Severity severity, @NotNull Category category) {}

    public record GeoLocation(@NotBlank @Pattern(regexp = "[A-Z]{2}") String country, @NotBlank String city) {}
}

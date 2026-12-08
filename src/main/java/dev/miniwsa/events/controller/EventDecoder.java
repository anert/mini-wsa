package dev.miniwsa.events.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import dev.miniwsa.events.IngestionFailure;
import dev.miniwsa.events.model.SecurityEvent;
import dev.miniwsa.events.model.SubmittedEvent;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class EventDecoder {
    private static final int MAXIMUM_BATCH_SIZE = 10_000;
    private static final int MAXIMUM_EVENT_ID_BYTES = 2048;
    private final ObjectMapper mapper;
    private final Validator validator;

    EventDecoder(ObjectMapper mapper, Validator validator) {
        this.validator = validator;
        this.mapper = mapper.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        this.mapper.coercionConfigFor(LogicalType.Integer).setCoercion(CoercionInputShape.String, CoercionAction.Fail);
        for (var shape : List.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean)) {
            this.mapper.coercionConfigFor(LogicalType.Textual).setCoercion(shape, CoercionAction.Fail);
        }
    }

    List<SubmittedEvent> decode(JsonNode body) {
        if (body.isObject()) {
            return List.of(decodeEvent(body, "event"));
        }
        if (!body.isArray() || body.isEmpty() || body.size() > MAXIMUM_BATCH_SIZE) {
            throw IngestionFailure.invalid("body", "expected an event or an array of 1 to 10000 events");
        }
        return IntStream.range(0, body.size())
                .mapToObj(index -> decodeEvent(body.get(index), "events[" + index + "]"))
                .toList();
    }

    private SubmittedEvent decodeEvent(JsonNode input, String location) {
        if (!input.isObject()) {
            throw IngestionFailure.invalid(location, "expected an event object");
        }
        SecurityEvent event = readFields(input, location);
        validate(event, location);
        validateStoredText(event, location);
        return new SubmittedEvent(event, timestamp(event.timestamp(), location),
                ClientAddress.normalize(event.clientIp(), location + ".clientIp"), input.toString());
    }

    private SecurityEvent readFields(JsonNode input, String location) {
        try {
            return mapper.treeToValue(input, SecurityEvent.class);
        } catch (JsonMappingException invalidField) {
            String path = invalidField.getPath().stream().map(JsonMappingException.Reference::getFieldName)
                    .reduce(location, (parent, field) -> parent + "." + field);
            throw IngestionFailure.invalid(path, invalidField.getOriginalMessage());
        } catch (JsonProcessingException unreadable) {
            throw IngestionFailure.invalid(location, "could not read event");
        }
    }

    private void validate(SecurityEvent event, String location) {
        var violations = validator.validate(event).stream()
                .map(error -> location + "." + error.getPropertyPath() + ": " + error.getMessage())
                .sorted().toList();
        if (!violations.isEmpty()) {
            throw new IngestionFailure(HttpStatus.BAD_REQUEST, "Invalid event data", violations);
        }
    }

    private static void validateStoredText(SecurityEvent event, String location) {
        rejectNul(event.eventId(), location + ".eventId");
        rejectNul(event.path(), location + ".path");
        if (event.eventId().getBytes(StandardCharsets.UTF_8).length > MAXIMUM_EVENT_ID_BYTES) {
            throw IngestionFailure.invalid(location + ".eventId",
                    "must be at most " + MAXIMUM_EVENT_ID_BYTES + " UTF-8 bytes");
        }
    }

    private static void rejectNul(String value, String location) {
        if (value.indexOf(0) >= 0) {
            throw IngestionFailure.invalid(location, "must not contain NUL (U+0000)");
        }
    }

    private OffsetDateTime timestamp(String value, String location) {
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException invalidTimestamp) {
            throw IngestionFailure.invalid(location + ".timestamp", "expected an ISO 8601 timestamp with a UTC offset");
        }
    }
}

package dev.miniwsa.events;

import java.time.OffsetDateTime;

record SubmittedEvent(SecurityEvent fields, OffsetDateTime eventTime, String clientAddress, String payload) {}

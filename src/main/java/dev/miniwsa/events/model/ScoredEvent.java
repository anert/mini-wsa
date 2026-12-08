package dev.miniwsa.events.model;

import java.time.Instant;

public record ScoredEvent(SubmittedEvent event, int score, Instant receivedAt) {}

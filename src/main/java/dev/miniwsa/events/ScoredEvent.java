package dev.miniwsa.events;

import java.time.Instant;

record ScoredEvent(SubmittedEvent event, int score, Instant receivedAt) {}

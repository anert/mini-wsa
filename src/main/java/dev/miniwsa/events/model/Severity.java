package dev.miniwsa.events.model;

public enum Severity {
    CRITICAL(40),
    HIGH(30),
    MEDIUM(20),
    LOW(10);

    private final int points;

    Severity(int points) {
        this.points = points;
    }

    int points() {
        return points;
    }
}

package dev.miniwsa.events.model;

public enum Action {
    DENY(20),
    ALERT(10),
    MONITOR(0);

    private final int points;

    Action(int points) {
        this.points = points;
    }

    int points() {
        return points;
    }
}

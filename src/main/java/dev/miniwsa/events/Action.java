package dev.miniwsa.events;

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

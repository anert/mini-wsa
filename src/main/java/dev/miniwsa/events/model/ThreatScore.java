package dev.miniwsa.events.model;

public final class ThreatScore {
    private static final int MAXIMUM_SCORE = 100;
    private static final int SENSITIVE_PATH_BONUS = 15;
    private static final int REPEAT_OFFENDER_BONUS = 15;

    private ThreatScore() {}

    public static int calculate(Severity severity, Action action, String path, boolean repeatOffender) {
        int pathPoints = path.contains("/admin") || path.contains("/login") ? SENSITIVE_PATH_BONUS : 0;
        int repeatPoints = repeatOffender ? REPEAT_OFFENDER_BONUS : 0;
        return Math.min(MAXIMUM_SCORE, severity.points() + action.points() + pathPoints + repeatPoints);
    }
}

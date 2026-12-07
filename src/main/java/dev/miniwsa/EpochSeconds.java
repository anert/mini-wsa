package dev.miniwsa;

import java.math.BigDecimal;
import java.time.Instant;

/** Converts timestamps to the exact decimal UTC seconds stored by PostgreSQL. */
public final class EpochSeconds {
    private EpochSeconds() {}

    public static BigDecimal from(Instant instant) {
        return BigDecimal.valueOf(instant.getEpochSecond()).add(BigDecimal.valueOf(instant.getNano(), 9));
    }

    public static Instant toInstant(BigDecimal value) {
        long seconds = value.longValue();
        long nanos = value.subtract(BigDecimal.valueOf(seconds)).movePointRight(9).longValueExact();
        return Instant.ofEpochSecond(seconds, nanos);
    }
}

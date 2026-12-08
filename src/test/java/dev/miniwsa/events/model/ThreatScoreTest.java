package dev.miniwsa.events.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ThreatScoreTest {
    @ParameterizedTest
    @CsvSource({
            "INJECTION, SQL/Command Injection", "XSS, Cross-Site Scripting",
            "PROTOCOL_VIOLATION, Protocol Anomaly", "DATA_LEAKAGE, Data Exfiltration",
            "BOT, Bot Activity", "DOS, Denial of Service", "RATE_LIMIT, Rate Limiting"
    })
    void describesEveryCategory(Category category, String attackType) {
        assertThat(category.attackType()).isEqualTo(attackType);
    }

    @ParameterizedTest
    @CsvSource({
            "LOW, MONITOR, /catalog, false, 10",
            "MEDIUM, ALERT, /api/login, false, 45",
            "HIGH, DENY, /admin, true, 80",
            "CRITICAL, DENY, /admin/login, true, 90",
            "CRITICAL, ALERT, /Login, true, 65"
    })
    void addsOnlyApplicableThreatSignals(Severity severity, Action action, String path, boolean repeat, int expected) {
        assertThat(ThreatScore.calculate(severity, action, path, repeat)).isEqualTo(expected);
    }
}

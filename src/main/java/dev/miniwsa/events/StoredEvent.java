package dev.miniwsa.events;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name = "security_events")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class StoredEvent {
    @Id
    @Getter
    private String eventId;
    private OffsetDateTime eventTime;
    private long configId;
    private String clientIp;
    private String requestPath;
    private String category;
    private String eventAction;
    private OffsetDateTime receivedAt;
    private String attackType;
    private int threatScore;
    @Lob
    private String payload;

    StoredEvent(SubmittedEvent event, int score, OffsetDateTime receivedAt) {
        var fields = event.fields();
        this.eventId = fields.eventId();
        this.eventTime = event.eventTime();
        this.configId = fields.configId();
        this.clientIp = event.clientAddress();
        this.requestPath = fields.path();
        this.category = fields.rule().category().name();
        this.eventAction = fields.action().name();
        this.receivedAt = receivedAt;
        this.attackType = fields.rule().category().attackType();
        this.threatScore = score;
        this.payload = event.payload();
    }
}

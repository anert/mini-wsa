CREATE TABLE IF NOT EXISTS security_events (
    event_id VARCHAR PRIMARY KEY,
    event_time TIMESTAMP(9) WITH TIME ZONE NOT NULL,
    config_id BIGINT NOT NULL,
    client_ip VARCHAR NOT NULL,
    request_path VARCHAR NOT NULL,
    category VARCHAR NOT NULL,
    event_action VARCHAR NOT NULL,
    received_at TIMESTAMP(9) WITH TIME ZONE NOT NULL,
    payload CLOB NOT NULL
);

CREATE INDEX IF NOT EXISTS events_by_time ON security_events(event_time, event_id);
CREATE INDEX IF NOT EXISTS events_by_configuration ON security_events(config_id, event_time, event_id);

CREATE TABLE security_events (
    event_id TEXT COLLATE "C" PRIMARY KEY,
    event_time_seconds NUMERIC(26, 9) NOT NULL,
    config_id BIGINT NOT NULL,
    client_ip TEXT COLLATE "C" NOT NULL,
    request_path TEXT COLLATE "C" NOT NULL,
    category TEXT NOT NULL,
    event_action TEXT NOT NULL,
    received_at_seconds NUMERIC(26, 9) NOT NULL,
    attack_type TEXT NOT NULL,
    threat_score INTEGER NOT NULL CHECK (threat_score BETWEEN 0 AND 100),
    payload TEXT NOT NULL
);

CREATE INDEX events_by_time ON security_events (event_time_seconds DESC, event_id);
CREATE INDEX events_by_configuration ON security_events (config_id, event_time_seconds DESC, event_id);
CREATE INDEX events_by_client ON security_events (client_ip, event_time_seconds);

CREATE TABLE scoring_clients (client_ip TEXT COLLATE "C" PRIMARY KEY);

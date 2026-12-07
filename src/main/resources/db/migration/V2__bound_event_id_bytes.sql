-- Leave room for the configuration and timestamp in the composite B-tree entries.
ALTER TABLE security_events
    ADD CONSTRAINT security_events_event_id_bytes CHECK (octet_length(event_id) <= 2048);

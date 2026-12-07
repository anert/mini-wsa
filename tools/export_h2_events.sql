CALL CSVWRITE('events.csv', $$
    SELECT event_id, EXTRACT(EPOCH FROM event_time), config_id, client_ip, request_path, category, event_action,
           EXTRACT(EPOCH FROM received_at), attack_type, threat_score, payload
    FROM security_events
$$, 'charset=UTF-8');

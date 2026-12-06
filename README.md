# Mini WSA

Mini WSA turns security event records into scored samples and aggregate statistics. Send it a burst of events from one client, then use the summary to identify the source and the samples endpoint to inspect individual requests.

## Run locally

With Docker and Compose installed, run this from the repository root.

```sh
docker compose up --build
```

The service listens at `http://localhost:8080`. Compose stores events in the named volume `events`. Run `docker compose down` to stop the service and keep the data.

For a native build, use JDK 21 and Maven 3.9. The build runs the unit and API integration tests. The application creates its database under `./data` relative to the working directory.

```sh
mvn clean verify
java -jar target/mini-wsa-1.0.0.jar
```

## Try an attack wave

The generator uses Python 3.8+ and the standard library. It alternates bursts of 8–35 events from one client hitting one path with mixed background traffic across three configurations. Run this in a second terminal against a fresh database.

```sh
base=http://localhost:8080/v1
python3 tools/generate_events.py --count 10000 --post "$base/events/ingest"
range='from=2026-05-20T14:00:00Z&to=2026-05-22T00:00:00Z'
curl -sS "$base/stats/summary?$range"
curl -sS "$base/events/samples?configId=14227&category=BOT&action=DENY&limit=3"
curl -sS "$base/stats/timeseries?$range&interval=1h"
```

The unfiltered summary should report 10,000 events. To generate a JSON array for inspection, omit `--post`. The default seed is 42 and the default start is 2026-05-20 at 14:00 UTC. Reusing both reproduces the event IDs and the traffic pattern. Change `--seed` or `--start` to ingest another run. Direct posting sends 250 events per request by default, configurable with `--batch-size`.

## API

### POST /v1/events/ingest

Send one event or an array of 1–10,000 events with content type `application/json`. All fields below are required. This example scores 75 points from critical severity, denial, and the login path.

```sh
curl -i http://localhost:8080/v1/events/ingest \
  -H 'Content-Type: application/json' --data-binary '{
    "eventId": "login-001", "timestamp": "2026-05-20T14:32:10Z",
    "configId": 14227, "policyId": "pol_web1", "clientIp": "203.0.113.42",
    "hostname": "shop.example.com", "path": "/api/v1/login", "method": "POST",
    "statusCode": 403, "userAgent": "ExampleClient/2.4",
    "rule": {"id": "950001", "name": "SQL_INJECTION", "message": "Injection pattern detected",
             "severity": "CRITICAL", "category": "INJECTION"},
    "action": "DENY", "geoLocation": {"country": "CN", "city": "Beijing"},
    "requestSize": 1024, "responseSize": 256
  }'
```

Success returns HTTP 201 with `{"accepted":1}`. Invalid fields return 400 with details. A duplicate ID, including one repeated within a batch, returns 409. Each request commits atomically. Earlier successful requests in a multi-batch upload remain committed.

| Category | Stored attack type |
| --- | --- |
| INJECTION | SQL/Command Injection |
| XSS | Cross-Site Scripting |
| PROTOCOL_VIOLATION | Protocol Anomaly |
| DATA_LEAKAGE | Data Exfiltration |
| BOT | Bot Activity |
| DOS | Denial of Service |
| RATE_LIMIT | Rate Limiting |

Severity contributes 10, 20, 30, or 40 points for LOW, MEDIUM, HIGH, or CRITICAL. Action adds 0 for MONITOR, 10 for ALERT, or 20 for DENY. A path containing `/admin` or `/login` adds 15 once. The sixth event from a client in a ten-minute window earns another 15. The score is capped at 100. The current rules reach 90.

The repeat check uses the event timestamp. It counts earlier accepted records from the same normalized IP across configurations, including both ends of the ten-minute window. Within a batch, records are evaluated in submission order. Late arrivals see history available at ingestion and keep their assigned score. The server records its own UTC `receivedAt` separately.

### GET /v1/stats/summary

Supply `from` and `to` as ISO 8601 timestamps with offsets. All analytics ranges include `from` and exclude `to`, so adjacent ranges compose without double counting. Add `configId` to scope the result to one configuration.

The response contains `configId`, `timeRange`, `totalEvents`, counts and mean scores in `byCategory`, and counts in `byAction`. Only observed groups appear. `topAttackers` returns up to ten IPs with counts and mean scores. `topTargetedPaths` returns up to ten paths with counts. Rankings sort by descending count, then ascending IP text or path for ties. Averages use one decimal place.

### GET /v1/events/samples

All parameters are optional. Combine `configId`, `from`, `to`, `category`, and `action` with `limit` (1–100, default 20) and `offset` (default 0). The response includes `total` matching records, `limit`, `offset`, and an `events` array. Each entry contains the original fields plus `attackType`, `threatScore`, and `receivedAt`. Samples sort newest first and break timestamp ties by ascending event ID.

### GET /v1/stats/timeseries

Supply `from`, `to`, and `interval` (`1m`, `5m`, or `1h`). Add `configId` as needed. This endpoint returns `configId`, `interval`, and ordered `buckets` with a UTC `start` and a `count`. Bucket boundaries align with the Unix epoch. Partial edge buckets count only events inside the requested range. Empty buckets receive zero. Requests spanning more than 10,000 buckets return 400.

## Architecture and storage

```mermaid
flowchart LR
    Client -->|JSON| Ingestion
    Ingestion --> Validation
    Validation --> Scoring
    Scoring <-->|client history and enriched event| H2[(H2 on disk)]
    H2 -->|indexed filters and SQL aggregates| Analytics
    Analytics -->|summary, samples, time series| Client
```

Spring MVC handles the HTTP contract. Ingestion validates the complete request before opening a write transaction. H2 stores the submitted JSON alongside typed columns for filtering, scoring, and aggregation. Queries can rank thousands of events without deserializing their payloads. Only the selected samples need JSON reconstruction.

Embedded H2 gives a reviewer a persistent transactional database with a single application process. Indexes cover event time, configuration plus time, and client IP plus time. The last one serves the repeat check, which only needs to establish that five qualifying rows exist. H2 fits the local exercise. Its single writer gate and unpartitioned event table set explicit limits on throughput and retention.

## Engineering decisions

**Concurrent scoring.** Two requests from the same client can both see four prior events and both miss the sixth-event bonus. The write transaction locks one database row before reading history and holds it through commit. This keeps batch rollback and scoring order straightforward. It also makes unrelated clients wait behind a large batch.

**What the boundary tests show.** The same timestamp needs different treatment in two places. For scoring, an already stored event at the incoming event’s timestamp belongs in its history. For dashboard queries, an event exactly at the upper bound belongs to the next range. Tests exercise these boundaries independently so that changing a comparison cannot silently shift either result.

**With more time.** Measure ingestion latency under concurrent bursts before replacing the global lock with per-client ordering. For sustained edge volumes, partition a durable input stream by client IP, keep ten minutes of keyed scoring state, and write enriched events to a time-partitioned analytical store. That design needs an explicit late-arrival policy, idempotent writes on replay, and retention limits. Cursor pagination on the timestamp and event ID would also make deep sample reads cheaper as the table grows.

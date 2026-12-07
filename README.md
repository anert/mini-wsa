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

To continue from a returned page, send its last event ID as `afterEventId` with the same filters and offset zero. The database locates the anchor by primary key and selects records after its timestamp and ID in the sample ordering. A newer insertion between requests cannot shift the anchor. The total still covers the whole filtered dataset as of this request. An unknown anchor returns 400. Stop when the page is empty or shorter than the limit.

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

Embedded H2 gives a reviewer a persistent transactional database with a single application process. Indexes cover event time, configuration plus time, and client IP plus time. The last one serves the repeat check, which only needs to establish that five qualifying rows exist. H2 fits the local exercise. Its single application process and unpartitioned event table set limits on availability and retention.

## Engineering decisions

**Concurrent scoring.** Two requests from the same client can both see four prior events and both miss the sixth-event bonus. Each write transaction locks the normalized client addresses in sorted order before processing the batch in its original order. H2’s keyed MERGE creates or acquires each client row, including on first use. The locks last through commit or rollback. Disjoint clients can commit independently. Overlapping batches wait for their shared clients. The lock table retains one row per observed address.

**Scoring a burst.** Within a transaction the service remembers the last five inserted timestamps per client. If all five qualify, they prove the bonus. In every other case it consults indexed history, which also sees earlier inserts in the transaction. This keeps scores correct for out-of-order events and across batch boundaries.

**Java and persistence.** Java records model the API. Lombok generates constructor injection for services and the protected no-argument constructor for the stored event. A Spring Data JPA repository answers the scoring question: find up to five event IDs for this client between the start and end of its window. Hibernate appends the event explicitly because IDs are supplied by the producer and repeats must return 409. Flushing and detaching each insert makes duplicate failures immediate and bounds the number of managed entities per batch. The tradeoff is a database round trip for each insert. The H2 client lock and analytical reads use parameterized SQL.

**SQL injection defenses.** Event values and query parameters travel as bound values through Hibernate or Spring JDBC. Optional filters select fixed predicates in application code. The API owns the sort columns and maps allowed time intervals to numeric durations. A quoted event ID can be stored and reused as a pagination anchor. A security event labeled INJECTION is an observation supplied by the producer; the service classifies its rule category.

**What the boundary tests show.** The same timestamp needs different treatment in two places. For scoring, an already stored event at the incoming event’s timestamp belongs in its history. For dashboard queries, an event exactly at the upper bound belongs to the next range. Tests exercise these boundaries independently so that changing a comparison cannot silently shift either result.

**Local contention measurement.** Eight concurrent HTTP writers each submit batches of 50. After a 4,800-event warm-up, each workload submits another 4,800 events. Results below are medians of three fresh file-backed runs per build on the same machine. Rate is events per second; latency is the 95th percentile per HTTP batch.

| Traffic | v1.0.1 rate | v1.1.0 rate | v1.0.1 p95 | v1.1.0 p95 |
| --- | ---: | ---: | ---: | ---: |
| Eight client IPs | 22,864 | 26,473 | 73 ms | 22 ms |
| One shared IP | 24,183 | 22,254 | 91 ms | 104 ms |

These measurements cover the JDBC implementation through v1.1.0. The independent-client workload gained throughput and lower tail latency. One shared IP still serializes and paid a throughput cost in this run. These short, local measurements characterize the two builds under this workload. Production capacity depends on the traffic distribution, disk, retention, and concurrent analytics.

**With more time at production scale.** For sustained edge volumes, partition a durable input stream by client IP, keep keyed scoring state, and write enriched events to a time-partitioned analytical store. That design needs an explicit late-arrival policy, idempotent writes on replay, and retention limits. The local service acknowledges synchronously after commit, so an asynchronous replacement would need a freshness contract.

**ORM measurement.** A separate comparison used the same workload to measure v1.1.0 (JDBC) against v1.2.0 (Hibernate). Median throughput across eight IPs changed from 25,495 to 15,383 events/s, and median p95 from 23 to 35 ms. With one shared IP, throughput changed from 21,750 to 9,298 events/s and p95 from 61 to 365 ms. The implementation prioritizes explicit append semantics, precise duplicate errors and a readable repository. Batched persistence would need tests for duplicate attribution, transaction rollback and history visibility.

**Moving dashboard reads to ClickHouse.** ClickHouse uses SQL. Its MergeTree primary key permits repeated values, so the current event-ID uniqueness and per-client scoring locks need a separate owner. Keep scoring and deduplication in transactional ingestion or a keyed stream processor. Batch already-scored events into ClickHouse, backfill history, compare summaries and time buckets on both paths, and measure ingestion-to-dashboard delay before switching readers. [ClickHouse MergeTree documentation](https://clickhouse.com/docs/engines/table-engines/mergetree-family/mergetree)

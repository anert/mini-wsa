# Mini WSA

Mini WSA turns security event records into scored samples and aggregate statistics. Send it a burst of events from one client, then use the summary to identify the source and the samples endpoint to inspect individual requests.

## Run locally

With Docker and Compose installed, run this from the repository root.

```sh
docker compose up --build
```

The service listens at `http://localhost:8080`. PostgreSQL 17 stores events in the `postgres-data` volume. Run `docker compose down` to stop both services and keep the data. Set `MINI_WSA_HTTP_PORT` or `MINI_WSA_DB_PORT` if the corresponding host port is occupied.

For a native build, use JDK 21, Maven 3.9, and Docker. The API integration tests start a temporary PostgreSQL container. To run the built application, start the development database separately.

```sh
mvn clean verify
docker compose up -d --wait db
java -jar target/mini-wsa-1.0.0.jar
```

The native application defaults to `jdbc:postgresql://localhost:5432/mini_wsa` with the Compose development credentials. Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` to use another database. Flyway applies the versioned schema on startup.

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

Send one event or an array of 1–10,000 events with content type `application/json`. All fields below are required. Event IDs are limited to 2,048 UTF-8 bytes. Event IDs and paths cannot contain NUL (U+0000). This example scores 75 points from critical severity, denial, and the login path.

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

Success returns HTTP 201 with `{"accepted":1}`. Invalid fields return 400 with details. A duplicate ID, including one repeated within a batch, returns 409. Each request commits atomically. Earlier successful requests in a multi-batch upload remain committed. A write that times out waiting for another transaction returns 409 with a retry message.

| Category | Stored attack type |
| --- | --- |
| INJECTION | SQL/Command Injection |
| XSS | Cross-Site Scripting |
| PROTOCOL_VIOLATION | Protocol Anomaly |
| DATA_LEAKAGE | Data Exfiltration |
| BOT | Bot Activity |
| DOS | Denial of Service |
| RATE_LIMIT | Rate Limiting |

Severity contributes 10, 20, 30, or 40 points for LOW, MEDIUM, HIGH, or CRITICAL. Action adds 0 for MONITOR, 10 for ALERT, or 20 for DENY. A path containing `/admin` or `/login` adds 15 once. The sixth event and each later event earn another 15 whenever at least five prior events from that client fall in the ten-minute window. The score is capped at 100. The current rules reach 90.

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
    Scoring <-->|client history and enriched events| PostgreSQL[(PostgreSQL)]
    PostgreSQL -->|indexed filters and SQL aggregates| Analytics
    Analytics -->|summary, samples, time series| Client
```

PostgreSQL lets multiple application instances share durable event history and the same scoring locks. The application validates the complete request before starting a write transaction. Spring JDBC runs parameterized SQL for writes and aggregates. The database keeps the original JSON alongside the fields used in queries, so only the selected samples need JSON reconstruction.

The timestamp columns store exact decimal UTC seconds since the Unix epoch. This preserves the nanosecond distinctions accepted by the API, including time-window boundaries, pagination order, and timestamps in imported events. Two indexes match sample ordering with and without a configuration filter. The client/time index serves bounded scoring lookups.

| To change | Start here |
| --- | --- |
| Request shape and validation | [EventDecoder](src/main/java/dev/miniwsa/events/EventDecoder.java) and [SecurityEvent](src/main/java/dev/miniwsa/events/SecurityEvent.java) |
| Score weights or repeat window | [ThreatScore](src/main/java/dev/miniwsa/events/ThreatScore.java), [Severity](src/main/java/dev/miniwsa/events/Severity.java), [Action](src/main/java/dev/miniwsa/events/Action.java), and [BatchHistory](src/main/java/dev/miniwsa/events/BatchHistory.java) |
| Write transaction or database queries | [EventIngestion](src/main/java/dev/miniwsa/events/EventIngestion.java), [EventRepository](src/main/java/dev/miniwsa/events/EventRepository.java), and the [analytics package](src/main/java/dev/miniwsa/analytics) |
| Tables and indexes | [Flyway migrations](src/main/resources/db/migration) |

## Engineering decisions

**Concurrent scoring.** A transaction locks the normalized client addresses in sorted order, then scores events in submission order. PostgreSQL inserts a lock row on first use and locks the existing row on conflict. The false update predicate avoids rewriting the row. At read committed, the next scoring query sees events committed by a preceding writer. Disjoint clients can commit independently. Summary and samples use repeatable read so each response has a consistent view across queries.

**Scoring bursts and late arrivals.** Ingestion scores events in input order and writes up to 250 events per SQL statement. The scorer counts qualifying events buffered in the current chunk first. If it still needs history, an indexed query checks earlier chunks and committed events. The database reports which IDs it inserted; a duplicate rolls back the entire request, including previously written chunks.

**Why JDBC.** The write path performs append and bounded history queries. SQL keeps their behavior visible and preserves duplicate-ID attribution. The original H2 measurements also found lower throughput after the Hibernate change under both traffic patterns.

**What I learned.** A slow time-series smoke test led to a smaller prepared-query experiment. On H2, giving the interval parameter an explicit numeric type cut the query time substantially. The PostgreSQL implementation uses exact seconds for filtering and explicitly typed division for bucket assignment. Tests cover a nanosecond on either side of an epoch-aligned boundary.

**With more time.** Measure broad summaries, deep sample pages, and writes under the same mixed workload. Use those plans and latency measurements to decide on additional indexes or rollups. For sustained edge volumes, evaluate a stream partitioned by client IP, an explicit late-arrival policy, and a retention strategy for events and scoring locks.

## Ingestion benchmarks

### Original H2 measurements

These are the historical results from [v1.2.0](https://github.com/anert/mini-wsa/blob/v1.2.0/README.md#engineering-decisions). Each run used eight HTTP writers sending batches of 50 and measured 4,800 events after a 4,800-event warm-up. Each cell shows the median events/s and p95 batch latency across three fresh file-backed runs. Each table came from a separate comparison.

| Traffic | H2 JDBC v1.0.1 | H2 JDBC v1.1.0 |
| --- | ---: | ---: |
| Eight independent IPs | 22,864 events/s · 73 ms | 26,473 events/s · 22 ms |
| One shared IP | 24,183 events/s · 91 ms | 22,254 events/s · 104 ms |

| Traffic | H2 JDBC v1.1.0 | H2 Hibernate v1.2.0 |
| --- | ---: | ---: |
| Eight independent IPs | 25,495 events/s · 23 ms | 15,383 events/s · 35 ms |
| One shared IP | 21,750 events/s · 61 ms | 9,298 events/s · 365 ms |

### Same-host comparison with PostgreSQL

All three builds ran on the same Linux host with a two-vCPU quota, Java 21, and `-Xms256m -Xmx512m -XX:ActiveProcessorCount=2`. H2 2.3.232 used its file-backed defaults in the application process. PostgreSQL 17.12 ran as a separate process over loopback with its default durability settings. Each cell is the median of three trials. Each trial used a fresh database, eight persistent HTTP connections, batches of 50, 4,800 warm-up events, and 4,800 measured events. Event times were held equal so all events for an IP stayed in the scoring window. The benchmark measured ingestion with one application instance.

| Traffic | H2 JDBC v1.1.0 | H2 Hibernate v1.2.0 | PostgreSQL JDBC (`b51ec7e`) |
| --- | ---: | ---: | ---: |
| Eight independent IPs | 5,077 events/s · 164.2 ms | 2,846 events/s · 207.5 ms | 4,248 events/s · 160.2 ms |
| One shared IP | 5,925 events/s · 152.0 ms | 2,584 events/s · 602.7 ms | 4,018 events/s · 153.2 ms |

PostgreSQL handled 49% more events/s than H2/Hibernate with eight IPs and 55% more with one shared IP. H2/JDBC had the highest throughput in both runs, while its p95 batch latency was close to PostgreSQL's. The PostgreSQL revision in this table sent one insert per event over JDBC. These results compare the application builds with their storage defaults; the original H2 measurements above came from separate runs.

To reproduce a trial, start the target build against an empty test database and run:

```sh
python3 tools/benchmark_ingestion.py http://localhost:8080/v1/events/ingest --clients 8
```

Start with another empty database and use `--clients 1` for the shared-IP trial. Repeat three times per build and take the median for each metric.

### PostgreSQL burst with live dashboard reads

Both PostgreSQL builds ran on the same two-vCPU host and database version as above. The baseline used one insert per event at `8c8bdc0`. After a 4,800-event warm-up on a fresh database, the client released 19,200 events into eight connections in batches of 50. Two readers polled summary and samples every 50 ms between requests. Each value is a median across three trials.

| Traffic | Inserts | Events/s | Drain time | Client wait p95 | Ingest p95 |
| --- | --- | ---: | ---: | ---: | ---: |
| Eight independent IPs | Per-row | 4,831 | 3.97 s | 3.75 s | 150 ms |
| Eight independent IPs | Batched | 7,056 | 2.72 s | 2.51 s | 107 ms |
| One shared IP | Per-row | 3,959 | 4.85 s | 4.65 s | 151 ms |
| One shared IP | Batched | 5,355 | 3.59 s | 3.38 s | 117 ms |

| Traffic | Inserts | Summary p95 | Samples p95 | Dashboard visibility after last HTTP 201 |
| --- | --- | ---: | ---: | ---: |
| Eight independent IPs | Per-row | 305 ms | 58 ms | 91 ms |
| Eight independent IPs | Batched | 253 ms | 57 ms | 118 ms |
| One shared IP | Per-row | 79 ms | 32 ms | 119 ms |
| One shared IP | Batched | 109 ms | 45 ms | 81 ms |

Batching increased ingestion throughput by 46% with eight IPs and 35% with one shared IP. The shared-IP run also showed higher dashboard latency while writing faster. Both readers used the same primary as the writers.

Drain time is measured from burst release to the last HTTP 201. Client wait is time spent waiting to send behind earlier batches on the same connection. Dashboard visibility is the time from the last HTTP 201 until both readers observe the final count, including polling and query time.

```sh
python3 tools/benchmark_burst.py http://localhost:8080/v1/events/ingest --clients 8
```

Repeat on another empty database with `--clients 1` to measure one shared IP. The load driver queues the initial burst on the client and validates all responses.

## Upgrade from the H2 releases

The existing assignment milestone tags and `v1.0.0` through `v1.2.0` identify their original builds. `v1.2.0` remains the reference for the H2/Hibernate comparison. Tag the verified PostgreSQL release as `v2.0.0` because it changes the deployment and storage format.

For a new installation, start Compose normally. To carry existing events forward, stop writes to the old application and export from a copy of its H2 database. Use the H2 2.3.232 JAR bundled in the `v1.2.0` application. If the old app used Compose, run `docker compose cp mini-wsa:/app/data/mini-wsa.mv.db ./mini-wsa.mv.db` from the old checkout after stopping the app. For a native H2 installation, copy the file from `./data`.

From the new checkout, set the paths and export the event columns.

```sh
repo_dir="$PWD"
h2_jar=/absolute/path/to/h2-2.3.232.jar
h2_database=/absolute/path/to/copy/mini-wsa # Omit .mv.db
export_dir=$(mktemp -d)
(
  cd "$export_dir"
  java -cp "$h2_jar" org.h2.tools.RunScript \
    -url "jdbc:h2:file:$h2_database;IFEXISTS=TRUE;ACCESS_MODE_DATA=r" \
    -user sa -script "$repo_dir/tools/export_h2_events.sql"
)
```

Start the new application to apply Flyway, keep ingestion paused, and check the export before importing into an empty PostgreSQL event table. The check reports oversized IDs and any NUL characters in IDs or paths. For incompatible records, fix the H2 copy and regenerate the export. Keep the indexed ID and path consistent with the corresponding fields in the event payload.

```sh
python3 tools/check_h2_export.py "$export_dir/events.csv" &&
docker compose exec -T db psql -v ON_ERROR_STOP=1 -U mini_wsa -d mini_wsa \
  -c '\copy security_events (event_id, event_time_seconds, config_id, client_ip, request_path, category, event_action, received_at_seconds, attack_type, threat_score, payload) FROM STDIN WITH (FORMAT csv, HEADER true)' \
  < "$export_dir/events.csv"
```

Compare the imported count and a sample against the old app before resuming writes. This copies the stored scores and receipt times directly. PostgreSQL creates scoring lock rows as new traffic arrives.

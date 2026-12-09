# Mini WSA

Mini WSA is a security analytics backend built with Java 21, Spring Boot and PostgreSQL 17. It takes security events from the edge, classifies and scores each one, and lets an analyst move from a traffic spike to the individual requests behind it.

## Architecture

```mermaid
flowchart TD
    Producer["Event producer or Python generator"] -->|Single event or JSON array| Ingest["Ingestion API"]
    Ingest --> Validate["Validate fields and normalize client IPs"]
    subgraph Tx["One PostgreSQL write transaction per request"]
        Lock["Lock distinct clients in a common order"] --> Score["Classify and score in submission order"]
        Score --> Append["Append up to 250 scored events per insert"]
    end
    Validate --> Lock
    DB[("PostgreSQL 17")]
    DB -->|Prior events for this IP and time window| Score
    Append --> DB
    Analyst["Security analyst"] -->|Time range and filters| Reads["Summary, samples and time-series APIs"]
    DB -->|Aggregates or enriched records| Reads
    Reads -->|JSON| Analyst
```

A successful ingestion response means the whole request has committed. Each stored row contains the submitted JSON, the attack type, the threat score and the server's receipt time. Typed columns let PostgreSQL filter and aggregate events without decoding their JSON. The samples endpoint reads the payload for the selected page.

### Where to find the code

Start in the feature that owns the behavior. Each feature groups its classes by responsibility.

| Package under `dev.miniwsa` | What lives there |
| --- | --- |
| [events.controller](src/main/java/dev/miniwsa/events/controller) | Ingestion HTTP contract, JSON decoding and request validation. |
| [events.service](src/main/java/dev/miniwsa/events/service) | The write transaction, input ordering and within-chunk history. |
| [events.model](src/main/java/dev/miniwsa/events/model) | Event records, category labels, severity and scoring rules. |
| [events.repository](src/main/java/dev/miniwsa/events/repository) | PostgreSQL client locks, history lookups and batched inserts. |
| [analytics.controller](src/main/java/dev/miniwsa/analytics/controller) | HTTP parameters and routing for summary, samples and time series. |
| [analytics.repository](src/main/java/dev/miniwsa/analytics/repository) | One query repository per report, including SQL and snapshot boundaries. |
| [analytics.model](src/main/java/dev/miniwsa/analytics/model) | The response records returned by the three reports. |

For example, to change the repeat bonus, start in `events.model.ThreatScore`. To change how attackers are ranked, start in `analytics.repository.SummaryRepository`.

## Build and run

From the repository root, start the API and PostgreSQL together. Docker Compose builds the Java app inside its image. The first build can take several minutes while Docker pulls images and Maven downloads dependencies.

```sh
docker compose up --build
```

Leave Compose running in that terminal. Once the app logs `Started MiniWsaApplication`, open a second terminal in the repository root and check the API:

```sh
curl -fsS 'http://localhost:8080/v1/events/samples?limit=1'
```

A JSON response means you’re ready to [follow an attack wave](#follow-an-attack-wave). An empty database returns `"total":0`. PostgreSQL keeps its data across ordinary stops and restarts.

<details>
<summary>Alternative for Java development: build and test with Maven locally</summary>

This setup requires JDK 21, Maven 3.9 and a running Docker engine. If the full Compose stack is running, stop its app with `docker compose stop mini-wsa` to free port 8080. Testcontainers starts a separate PostgreSQL instance for the integration tests.

```sh
mvn clean verify && docker compose up -d --wait db && java -jar target/mini-wsa-1.0.0.jar
```

</details>

## Follow an attack wave

With the service running, use the second terminal to upload a wave and query it. The Python 3.8+ generator alternates bursts from the same IP hitting the same path with background traffic across three configurations.

```sh
base=http://localhost:8080/v1
range='from=2026-05-20T14:00:00Z&to=2026-05-22T00:00:00Z'
python3 tools/generate_events.py --count 10000 --post "$base/events/ingest"

curl -fsS "$base/stats/summary?$range"
curl -fsS "$base/stats/timeseries?$range&interval=1h"
curl -fsS "$base/events/samples?limit=6"
```

Each invocation picks a fresh seed and prints it to stderr. Run the upload twice on an empty database and the summary will show **20,000 events**. Both runs use the same default start time. Set `--start` to place a wave in a different time window.

For the worked example below, use `--seed 42` on the first upload to an empty database. Its busiest hour starts at **23:00 UTC on May 20** with **786 events**. This query returns its six opening login requests, newest first:

```sh
curl -fsS "$base/events/samples?configId=14229&from=2026-05-20T14:00:00Z&to=2026-05-20T14:00:03.167Z"
```

| Opening wave, in arrival order | Severity | Action | Sensitive path | Repeat bonus | Score |
| --- | ---: | ---: | ---: | ---: | ---: |
| First five requests, each denied | 40 | 20 | 15 | 0 | **75** |
| Sixth request, an alert | 40 | 10 | 15 | 15 | **80** |

To inspect a complete input document and try the POST endpoint directly, generate one event. Omitting `--post` writes a JSON array to standard output.

```sh
python3 tools/generate_events.py --count 1 > event.json
cat event.json
curl -i -H 'Content-Type: application/json' --data-binary @event.json "$base/events/ingest"
```

This returns HTTP 201 with `{"accepted":1}`. Repeating the same seed and start time reproduces the event IDs. A repeated upload returns 409.

## API contract

| Endpoint | Inputs and behavior |
| --- | --- |
| `POST /v1/events/ingest` | Accepts one event or an array of 1–10,000. Validates required fields, enum values, timestamps and IP literals. Returns 201 with the accepted count. Invalid input returns 400 with details. A duplicate ID or concurrent write conflict returns 409 and the request rolls back. |
| `GET /v1/stats/summary` | Requires `from` and `to`; accepts `configId`. Returns `totalEvents`, counts and average scores in `byCategory`, counts in `byAction`, and the ten busiest attackers and paths. Attackers also include their average score. |
| `GET /v1/events/samples` | All filters are optional: `configId`, `from`, `to`, `category`, `action`. Returns `total`, `limit`, `offset` and `events`. Sorts by descending event time, then ascending ID. Use `limit` (1–100, default 20) and `offset` (default 0). To continue past a known event, pass its ID as `afterEventId` with offset zero and the same filters. |
| `GET /v1/stats/timeseries` **(bonus)** | Requires `from`, `to` and `interval` (`1m`, `5m` or `1h`); accepts `configId`. Returns ordered UTC buckets with `start` and `count`, including zero-count buckets. Limit 10,000 buckets. |

Query ranges use event time, include `from` and exclude `to`. Supply ISO 8601 timestamps with an offset. Omit `configId` to include all configurations. On ingestion, `eventId` is limited to 2,048 UTF-8 bytes. Both `eventId` and `path` must be free of NUL (U+0000).

## Classification and scoring

Each of the seven rule categories maps to a human-readable `attackType`. Severity contributes 10, 20, 30 or 40 points for LOW, MEDIUM, HIGH or CRITICAL. Action contributes 0 for MONITOR, 10 for ALERT and 20 for DENY. A path containing `/admin` or `/login` earns 15 points once. Repeat activity adds 15. The required cap is 100 and the current weights reach 90. [Category mapping](src/main/java/dev/miniwsa/events/model/Category.java) · [Score calculation](src/main/java/dev/miniwsa/events/model/ThreatScore.java)

## Why PostgreSQL?

Concurrent writers need a shared answer to two questions: has this event ID been accepted, and how many qualifying events has this client already sent? PostgreSQL supplies a unique event key, transactional row locks and an index on client IP and event time. Separate indexes support global and configuration-scoped time queries. Summary and samples use repeatable-read snapshots so their component queries agree while ingestion continues. Flyway versions the schema. [Schema and indexes](src/main/resources/db/migration) · [Migrating existing H2 data](docs/h2-upgrade.md)

The earlier embedded H2/JDBC build had higher throughput in the same-host ingestion-only comparison. PostgreSQL was chosen for shared durable state and concurrent readers and writers. The current implementation uses Spring JDBC to bind every event value and write multiple rows per insert.

## Hardest part: scoring consistently during a burst

The sixth and every later event earn the repeat bonus when five earlier accepted events from the same normalized IP fall in the inclusive ten-minute window. The rule spans configurations. Event time preserves the shape of a replayed attack wave; `receivedAt` records when the service processed each event. Late arrivals keep their assigned scores.

Two simultaneous requests could both see four prior events and both miss the bonus. The service acquires locks for distinct client IPs in one ordered database statement, then scores events in their original order. Within each insert chunk, it counts qualifying events already buffered in submission order and checks all remaining shortfalls in one database statement. That statement runs after the client locks are held. A writer waiting on the same IP therefore sees the previous writer's committed history, and a later chunk can see earlier inserts in its own transaction. A duplicate in the last chunk still rolls back the first. [Ingestion flow](src/main/java/dev/miniwsa/events/service/EventIngestion.java) · [Concurrency and rollback tests](src/test/java/dev/miniwsa/events/service/IngestionApiTest.java)

## Verification and performance

CI runs the unit and PostgreSQL integration tests, starts Compose with the JAR it just tested, ingests 10,000 generated events, and checks the summary, samples and time-series responses. [Verification workflow](.github/workflows/verify.yml)

In 18 short burst trials with eight writers and two dashboard readers, batching client locks increased throughput from **1,234 to 1,586 events/s** when each request contained 50 distinct IPs from a warmed pool. Ingest p95 fell from 481 to 379 ms, while summary p95 rose from 292 to 324 ms. With every writer sharing one IP, throughput stayed near 2,410 events/s. [Methodology and reproduction commands](docs/benchmarks.md) · [Raw trials](docs/scoring-lock-trials.csv)

With four producers sending **1,200 events/s** in a 50-second local Docker test, choosing a PostgreSQL plan for each summary’s time range cut p95 for a 300,000-event report from **772 to 327 ms**. A one-event report went from **4.3 to 6.1 ms**. Both versions returned the same results. Sustained throughput and latency with several simultaneous dashboard readers remain open questions. [Dashboard benchmark](docs/benchmarks.md#dashboard-summary-during-ingestion)

## What we learned and what comes next

An early H2 time-series query took about 27 seconds over 10,000 events. Running the prepared query in isolation exposed the cost of an untyped interval parameter. Giving the divisor an explicit numeric type brought the isolated run below 300 ms. The PostgreSQL implementation also stores exact decimal epoch seconds, and boundary tests cover events a nanosecond apart. [Time-series implementation](src/main/java/dev/miniwsa/analytics/repository/TimeSeriesRepository.java) · [Boundary tests](src/test/java/dev/miniwsa/analytics/TimeSeriesEndpointTest.java)

The next experiment should run long enough to cover sustained load, with multiple dashboard readers, a growing history and previously unseen IPs. Measure how client wait, dashboard latency and lock-table size change over time before choosing a retention policy or precomputing summaries. Before serving multiple customers, the API would also need authenticated producers and analysts, configuration-scoped permissions, and request byte limits before JSON parsing.

# Mini WSA

A Java 21 / Spring Boot service that scores security events and exposes a summary, individual samples, and a time series.

## Run it

From the repository root, run `docker compose up --build`. The API listens on localhost:8080. PostgreSQL 17 persists events in a named volume across `docker compose down` and restarts.

In a second terminal, generate a wave and query it (Python 3.8+). On an empty database the summary reports 10,000 events.

```sh
base=http://localhost:8080/v1
python3 tools/generate_events.py --count 10000 --post "$base/events/ingest"
range='from=2026-05-20T14:00:00Z&to=2026-05-22T00:00:00Z'
curl -fsS "$base/stats/summary?$range"
curl -fsS "$base/events/samples?configId=14227&category=BOT&action=DENY&limit=3"
curl -fsS "$base/stats/timeseries?$range&interval=1h"
```

The generator mixes repeated IP/path pairs with background traffic. Omit `--post` for a JSON array. The same seed and start reproduce the same IDs. Choose another `--seed` for a new run.

For a native build, use JDK 21, Maven 3.9 and Docker. The integration suite starts its own PostgreSQL container.

```sh
mvn clean verify
docker compose up -d --wait db
java -jar target/mini-wsa-1.0.0.jar
```

## API

| Endpoint | Request and result |
| --- | --- |
| `POST /v1/events/ingest` | One JSON event or an array of 1–10,000. Returns 201 with `{"accepted":n}`. Invalid fields return 400 with details. Duplicate IDs and concurrent write conflicts return 409. A failed request rolls back the whole batch. |
| `GET /v1/stats/summary` | Requires `from` and `to`. Optional `configId`. Returns total events, category counts and mean scores, action counts, and the ten busiest IPs and paths by count. |
| `GET /v1/events/samples` | All filters optional: `configId`, `from`, `to`, `category`, `action`. Returns enriched events newest first, tied by ascending event ID, and a total matching count. Use `limit` (default 20, max 100) and `offset` (default 0), or the previous page’s last ID as `afterEventId` with offset zero. |
| `GET /v1/stats/timeseries` | Requires `from`, `to` and `interval` (`1m`, `5m`, `1h`). Optional `configId`. Returns UTC-aligned buckets, including zeros, up to 10,000 buckets. |

On ingestion, `eventId` is limited to 2,048 UTF-8 bytes, and both `eventId` and `path` must be free of NUL (U+0000).

Query ranges use event time and include the start only. Use ISO 8601 timestamps with an offset. Omit `configId` to query across configurations. To inspect a complete example and submit it as a batch with one event:

```sh
python3 tools/generate_events.py --count 1 --seed 7 > event.json
cat event.json
curl -i -H 'Content-Type: application/json' --data-binary @event.json \
  http://localhost:8080/v1/events/ingest
```

## Architecture and trade-offs

The `events` package validates the request, classifies each rule category, and scores each event in input order. One JDBC transaction writes the original JSON plus the fields needed for queries. The `analytics` package filters and aggregates in SQL. Summary and samples each read a consistent snapshot.

**Why PostgreSQL?** The history lookup, duplicate-ID check and insert need to agree across concurrent writers. PostgreSQL provides transactions, a unique event key, and a client/time index in one service. Flyway versions the schema. This keeps the demo small enough to run locally and leaves SQL and query plans available for tuning.

**Hardest decision.** When does a client become a repeat offender? The sixth event qualifies if five previously accepted events from its normalized IP fall within the preceding ten minutes, including both boundaries and all configurations. Writers lock clients in a common order. Scoring checks earlier rows in the current insert chunk and indexed history. Late events keep the score assigned at ingestion. The server records receipt time separately.

**What we learned.** An H2 time-series query slowed down unexpectedly. Isolating the prepared query showed that explicitly typing the interval parameter cut query time. Boundary tests now check events a nanosecond apart.

**With more time.** Measure wide summaries and batches dominated by previously unseen IPs under concurrent dashboard reads. Those measurements would guide rollups and changes to history lookups. Production deployment also needs a retention policy for events and client lock rows.

[Benchmark results and reproduction commands](docs/benchmarks.md) · [Import from an earlier H2 release](docs/h2-upgrade.md)

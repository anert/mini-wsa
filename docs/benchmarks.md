# Ingestion benchmarks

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

Both PostgreSQL builds ran on the same two-vCPU host and database version as above. The baseline used one insert per event at `8c8bdc0`. The batched-insert build was `5686a12`. Both acquired scoring locks one client at a time. After a 4,800-event warm-up on a fresh database, the client released 19,200 events into eight connections in batches of 50. Two readers polled summary and samples every 50 ms between requests. Each value is a median across three trials.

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

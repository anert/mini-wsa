"""Measure burst drain time and dashboard latency on a fresh Mini WSA database."""

import json
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
from http.client import HTTPConnection, HTTPSConnection
from threading import Barrier
from time import perf_counter, sleep
from uuid import uuid4

from benchmark_ingestion import (
    BATCH_SIZE, BATCHES_PER_WRITER, EVENTS_PER_PHASE, WRITERS,
    measure, options_for, p95_ms, payloads, send_batches,
)

BURST_BATCHES_PER_WRITER = BATCHES_PER_WRITER * 4
BURST_EVENTS = WRITERS * BURST_BATCHES_PER_WRITER * BATCH_SIZE
POLL_SECONDS = 0.05
DASHBOARDS = {
    "summary": ("/v1/stats/summary?from=2026-05-20T14:00:00Z&to=2026-05-20T14:00:01Z", "totalEvents"),
    "samples": ("/v1/events/samples?limit=20", "total"),
}


def connection_for(endpoint):
    connection_type = HTTPSConnection if endpoint.scheme == "https" else HTTPConnection
    return connection_type(endpoint.hostname, endpoint.port, timeout=30)


def read_count(connection, path, count_field):
    connection.request("GET", path)
    response = connection.getresponse()
    body = response.read()
    if response.status != 200:
        raise RuntimeError(f"Unexpected dashboard response: HTTP {response.status} {body[:500]!r}")
    return json.loads(body)[count_field]


def poll_dashboard(endpoint, path, count_field, start):
    expected = EVENTS_PER_PHASE + BURST_EVENTS
    latencies = []
    with closing(connection_for(endpoint)) as connection:
        start.wait(timeout=10)
        deadline = perf_counter() + 60
        while perf_counter() < deadline:
            sent = perf_counter()
            count = read_count(connection, path, count_field)
            observed = perf_counter()
            latencies.append(observed - sent)
            if count == expected:
                return observed, latencies
            if count > expected:
                raise RuntimeError(f"Expected {expected} events during the burst, observed {count}")
            sleep(POLL_SECONDS)
    raise RuntimeError(f"Dashboard did not reach {expected} events")


def burst(endpoint, clients, run_id, ips_per_batch=1):
    parallelism = WRITERS + len(DASHBOARDS)
    start = Barrier(parallelism + 1)
    with ThreadPoolExecutor(max_workers=parallelism) as workers:
        writers = [workers.submit(send_batches, endpoint, batches, start)
                   for batches in payloads(clients, seed=42, run_id=run_id,
                                           batches_per_writer=BURST_BATCHES_PER_WRITER, ips_per_batch=ips_per_batch)]
        dashboards = {name: workers.submit(poll_dashboard, endpoint, path, field, start)
                      for name, (path, field) in DASHBOARDS.items()}
        started = perf_counter()
        start.wait(timeout=10)
        timings = [batch for writer in writers for batch in writer.result()]
        counts = {name: future.result() for name, future in dashboards.items()}

    last_ack = max(batch.accepted for batch in timings)
    drain = last_ack - started
    return {
        "events_per_second": round(BURST_EVENTS / drain),
        "drain_ms": round(drain * 1000, 1),
        "client_wait_p95_ms": p95_ms(batch.sent - started for batch in timings),
        "ingest_p95_ms": p95_ms(batch.accepted - batch.sent for batch in timings),
        "summary_p95_ms": p95_ms(counts["summary"][1]),
        "samples_p95_ms": p95_ms(counts["samples"][1]),
        "all_events_visible_ms_after_last_ack": round(max(0, max(observed for observed, _ in counts.values()) -
                                                         last_ack) * 1000, 1),
    }


def main():
    options = options_for(__doc__)
    with closing(connection_for(options.endpoint)) as connection:
        if read_count(connection, "/v1/events/samples?limit=1", "total") != 0:
            raise RuntimeError("Start the benchmark with an empty database")
    run_id = uuid4().hex
    measure(options.endpoint, options.clients, seed=41, run_id=run_id, ips_per_batch=options.ips_per_batch)
    print(json.dumps(burst(options.endpoint, options.clients, run_id, options.ips_per_batch)))


if __name__ == "__main__":
    main()

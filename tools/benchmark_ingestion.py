"""Compare ingestion against a fresh, local Mini WSA database."""

import argparse
import json
import math
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from http.client import HTTPConnection, HTTPSConnection
from threading import Barrier
from time import perf_counter
from urllib.parse import urlsplit
from typing import NamedTuple
from uuid import uuid4

from generate_events import generate_events

WRITERS = 8
BATCH_SIZE = 50
BATCHES_PER_WRITER = 12
EVENTS_PER_PHASE = WRITERS * BATCHES_PER_WRITER * BATCH_SIZE
EVENT_TIME = datetime(2026, 5, 20, 14, tzinfo=timezone.utc)


class BatchTiming(NamedTuple):
    sent: float
    accepted: float


def payloads(client_count, seed, run_id, batches_per_writer=BATCHES_PER_WRITER, ips_per_batch=1):
    events = iter(generate_events(WRITERS * batches_per_writer * BATCH_SIZE, seed, EVENT_TIME))
    writers = []
    for writer in range(WRITERS):
        pool = writer % client_count
        addresses = [f"192.0.2.{pool + 1}"]
        if ips_per_batch > 1:
            addresses = [f"10.0.{pool}.{n + 1}" for n in range(ips_per_batch)]
        batches = []
        for _ in range(batches_per_writer):
            batch = []
            for position in range(BATCH_SIZE):
                event = next(events)
                event["eventId"] = f'{run_id}-{event["eventId"]}'
                event["clientIp"] = addresses[position % ips_per_batch]
                event["timestamp"] = EVENT_TIME.isoformat()
                batch.append(event)
            batches.append(json.dumps(batch, separators=(",", ":")).encode())
        writers.append(batches)
    return writers


def send_batches(endpoint, batches, start):
    connection_type = HTTPSConnection if endpoint.scheme == "https" else HTTPConnection
    connection = connection_type(endpoint.hostname, endpoint.port, timeout=30)
    timings = []
    try:
        start.wait(timeout=10)
        for payload in batches:
            sent = perf_counter()
            connection.request("POST", endpoint.path, payload, {"Content-Type": "application/json"})
            response = connection.getresponse()
            body = response.read()
            timings.append(BatchTiming(sent, perf_counter()))
            if response.status != 201 or json.loads(body)["accepted"] != BATCH_SIZE:
                raise RuntimeError(f"Unexpected ingest response: HTTP {response.status} {body[:500]!r}")
    finally:
        connection.close()
    return timings


def p95_ms(durations):
    ordered = sorted(durations)
    return round(ordered[math.ceil(0.95 * len(ordered)) - 1] * 1000, 1)


def measure(endpoint, client_count, seed, run_id, ips_per_batch=1):
    start = Barrier(WRITERS + 1)
    with ThreadPoolExecutor(max_workers=WRITERS) as workers:
        results = [workers.submit(send_batches, endpoint, batches, start)
                   for batches in payloads(client_count, seed, run_id, ips_per_batch=ips_per_batch)]
        started = perf_counter()
        start.wait(timeout=10)
        timings = [batch for result in results for batch in result.result()]
        elapsed = perf_counter() - started
    return {"events_per_second": round(EVENTS_PER_PHASE / elapsed),
            "batch_p95_ms": p95_ms(batch.accepted - batch.sent for batch in timings)}


def options_for(description):
    parser = argparse.ArgumentParser(description=description)
    parser.add_argument("endpoint", type=urlsplit, help="Full POST /v1/events/ingest URL for a fresh test database")
    parser.add_argument("--clients", type=int, choices=(1, WRITERS), default=WRITERS,
                        help="Use one shared IP pool or eight independent pools (one per writer).")
    parser.add_argument("--ips-per-batch", type=int, default=1, metavar="N",
                        help="Cycle through N IPs from the writer's pool per batch (default 1).")
    options = parser.parse_args()
    if not 1 <= options.ips_per_batch <= BATCH_SIZE:
        parser.error(f"--ips-per-batch must be between 1 and {BATCH_SIZE}")
    endpoint = options.endpoint
    if endpoint.scheme not in ("http", "https") or not endpoint.hostname or endpoint.path != "/v1/events/ingest":
        parser.error("endpoint must be an HTTP(S) URL ending in /v1/events/ingest")
    return options


def main():
    options = options_for(__doc__)
    run_id = uuid4().hex
    measure(options.endpoint, options.clients, seed=41, run_id=run_id, ips_per_batch=options.ips_per_batch)
    print(json.dumps(measure(options.endpoint, options.clients, seed=42, run_id=run_id, ips_per_batch=options.ips_per_batch)))


if __name__ == "__main__":
    main()

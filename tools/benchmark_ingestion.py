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
from uuid import uuid4

from generate_events import generate_events

WRITERS = 8
BATCH_SIZE = 50
BATCHES_PER_WRITER = 12
EVENTS_PER_PHASE = WRITERS * BATCHES_PER_WRITER * BATCH_SIZE
EVENT_TIME = datetime(2026, 5, 20, 14, tzinfo=timezone.utc)


def payloads(client_count, seed, run_id):
    events = iter(generate_events(EVENTS_PER_PHASE, seed, EVENT_TIME))
    writers = []
    for writer in range(WRITERS):
        batches = []
        for _ in range(BATCHES_PER_WRITER):
            batch = []
            for _ in range(BATCH_SIZE):
                event = next(events)
                event["eventId"] = f'{run_id}-{event["eventId"]}'
                event["clientIp"] = f"192.0.2.{writer % client_count + 1}"
                event["timestamp"] = EVENT_TIME.isoformat()
                batch.append(event)
            batches.append(json.dumps(batch, separators=(",", ":")).encode())
        writers.append(batches)
    return writers


def send_batches(endpoint, batches, start):
    connection_type = HTTPSConnection if endpoint.scheme == "https" else HTTPConnection
    connection = connection_type(endpoint.hostname, endpoint.port, timeout=30)
    latencies = []
    try:
        start.wait(timeout=10)
        for payload in batches:
            sent = perf_counter()
            connection.request("POST", endpoint.path, payload, {"Content-Type": "application/json"})
            response = connection.getresponse()
            body = response.read()
            latencies.append(perf_counter() - sent)
            if response.status != 201 or json.loads(body)["accepted"] != BATCH_SIZE:
                raise RuntimeError(f"Unexpected ingest response: HTTP {response.status} {body[:500]!r}")
    finally:
        connection.close()
    return latencies


def measure(endpoint, client_count, seed, run_id):
    start = Barrier(WRITERS + 1)
    with ThreadPoolExecutor(max_workers=WRITERS) as workers:
        results = [workers.submit(send_batches, endpoint, batches, start)
                   for batches in payloads(client_count, seed, run_id)]
        started = perf_counter()
        start.wait(timeout=10)
        latencies = sorted(latency for result in results for latency in result.result())
        elapsed = perf_counter() - started
    p95 = latencies[math.ceil(0.95 * len(latencies)) - 1]
    return {"events_per_second": round(EVENTS_PER_PHASE / elapsed),
            "batch_p95_ms": round(p95 * 1000, 1)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("endpoint", type=urlsplit, help="Full POST /v1/events/ingest URL for a fresh test database")
    parser.add_argument("--clients", type=int, choices=(1, WRITERS), default=WRITERS)
    options = parser.parse_args()
    endpoint = options.endpoint
    if endpoint.scheme not in ("http", "https") or not endpoint.hostname or endpoint.path != "/v1/events/ingest":
        parser.error("endpoint must be an HTTP(S) URL ending in /v1/events/ingest")
    run_id = uuid4().hex
    measure(endpoint, options.clients, seed=41, run_id=run_id)
    print(json.dumps(measure(endpoint, options.clients, seed=42, run_id=run_id)))


if __name__ == "__main__":
    main()

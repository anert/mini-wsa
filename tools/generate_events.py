import argparse
import json
import random
import secrets
import sys
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from itertools import islice
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


@dataclass(frozen=True)
class Detection:
    category: str
    rule_id: str
    name: str
    message: str
    severity: str
    path: str
    method: str


DETECTIONS = (
    Detection("INJECTION", "950001", "SQL_INJECTION", "Injection pattern detected",
              "CRITICAL", "/api/v1/login", "POST"),
    Detection("XSS", "941100", "SCRIPT_PATTERN", "Script pattern in comment field",
              "HIGH", "/articles/comments", "POST"),
    Detection("PROTOCOL_VIOLATION", "920100", "INVALID_HEADER", "Malformed request header",
              "LOW", "/api/v1/catalog", "GET"),
    Detection("DATA_LEAKAGE", "951100", "PRIVATE_EXPORT", "Sensitive export detected",
              "CRITICAL", "/admin/reports/export", "GET"),
    Detection("BOT", "990010", "AUTOMATED_CLIENT", "Automated catalog traversal",
              "MEDIUM", "/products/search", "GET"),
    Detection("DOS", "990020", "TRAFFIC_SURGE", "Request rate exceeds baseline",
              "HIGH", "/api/v1/search", "GET"),
    Detection("RATE_LIMIT", "990030", "LOGIN_THROTTLE", "Login quota exhausted",
              "MEDIUM", "/auth/login", "POST"),
)

DEPLOYMENTS = (
    (14227, "pol_storefront", "shop.example.com"),
    (14228, "pol_accounts", "accounts.example.net"),
    (14229, "pol_enterprise", "portal.example.org"),
)

LOCATIONS = (("DE", "Berlin"), ("US", "Seattle"), ("JP", "Tokyo"), ("BR", "Recife"))
NETWORKS = ("192.0.2", "198.51.100", "203.0.113")
USER_AGENTS = ("Mozilla/5.0 (X11; Linux x86_64)", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
               "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)", "ExampleClient/2.4")


@dataclass(frozen=True)
class TrafficSource:
    detection: Detection
    client_ip: str
    location: tuple
    deployment: tuple
    user_agent: str

    @classmethod
    def choose(cls, randomizer):
        network = randomizer.choice(NETWORKS)
        host = randomizer.randint(1, 254)
        return cls(randomizer.choice(DETECTIONS), f"{network}.{host}", LOCATIONS[host % len(LOCATIONS)],
                   randomizer.choice(DEPLOYMENTS), randomizer.choice(USER_AGENTS))

    def event(self, event_id, timestamp, randomizer):
        config_id, policy_id, hostname = self.deployment
        country, city = self.location
        action = randomizer.choices(("DENY", "ALERT", "MONITOR"), weights=(6, 3, 1))[0]
        status = {"DENY": 403, "ALERT": 200, "MONITOR": 200}[action]
        rule = self.detection
        return {
            "eventId": event_id, "timestamp": timestamp.isoformat().replace("+00:00", "Z"),
            "configId": config_id, "policyId": policy_id, "clientIp": self.client_ip,
            "hostname": hostname, "path": rule.path, "method": rule.method,
            "statusCode": status, "userAgent": self.user_agent, "action": action,
            "rule": {"id": rule.rule_id, "name": rule.name, "message": rule.message,
                     "severity": rule.severity, "category": rule.category},
            "geoLocation": {"country": country, "city": city},
            "requestSize": randomizer.randint(128, 2048), "responseSize": randomizer.randint(64, 8192),
        }


def generate_events(count, seed, start):
    randomizer = random.Random(seed)
    timestamp = start
    run_id = f"{start:%Y%m%dT%H%M%S%fZ}-{seed}"
    sequence = 0
    while sequence < count:
        source = TrafficSource.choose(randomizer)
        burst_size = randomizer.randint(8, 35)
        for _ in range(min(burst_size, count - sequence)):
            sequence += 1
            yield source.event(f"evt-{run_id}-{sequence}", timestamp, randomizer)
            timestamp += timedelta(milliseconds=randomizer.randint(50, 1200))
        background_size = randomizer.randint(15, 60)
        for _ in range(min(background_size, count - sequence)):
            sequence += 1
            background = TrafficSource.choose(randomizer)
            yield background.event(f"evt-{run_id}-{sequence}", timestamp, randomizer)
            timestamp += timedelta(seconds=randomizer.randint(2, 12))


def write_array(events):
    separator = ""
    sys.stdout.write("[")
    for event in events:
        sys.stdout.write(separator + json.dumps(event, separators=(",", ":")))
        separator = ",\n"
    sys.stdout.write("]\n")


def post_batches(events, endpoint, batch_size):
    accepted = 0
    while batch := list(islice(events, batch_size)):
        request = Request(endpoint, data=json.dumps(batch).encode(),
                          headers={"Content-Type": "application/json"})
        try:
            with urlopen(request, timeout=60) as response:
                if response.status != 201:
                    raise ValueError(f"Expected HTTP 201, got {response.status}")
        except (HTTPError, URLError, TimeoutError, ValueError) as error:
            detail = error.read(2048).decode(errors="replace") if isinstance(error, HTTPError) else ""
            raise SystemExit(f"Batch starting at event {accepted + 1} failed: {error} {detail}") from error
        accepted += len(batch)
    print(f"Ingested {accepted} events.", file=sys.stderr)


def utc_instant(value):
    try:
        instant = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError as error:
        raise argparse.ArgumentTypeError("Expected an ISO 8601 timestamp with a UTC offset") from error
    if instant.utcoffset() is None:
        raise argparse.ArgumentTypeError("Include Z or a UTC offset")
    return instant.astimezone(timezone.utc)


def positive_integer(value):
    number = int(value)
    if number < 1:
        raise argparse.ArgumentTypeError("Expected a positive integer")
    return number


def main():
    parser = argparse.ArgumentParser(description="Generate synthetic security events with attack waves.")
    parser.add_argument("--count", type=positive_integer, default=10_000)
    parser.add_argument("--seed", type=int, help="Replay a traffic pattern and its event IDs (default: fresh seed per run)")
    parser.add_argument("--start", type=utc_instant, default="2026-05-20T14:00:00Z")
    parser.add_argument("--post", metavar="INGEST_URL", help="Send batches directly to the ingestion API")
    parser.add_argument("--batch-size", type=positive_integer, default=250)
    options = parser.parse_args()
    seed = options.seed if options.seed is not None else secrets.randbits(128)
    print(f"Traffic seed: {seed}", file=sys.stderr)
    events = generate_events(options.count, seed, options.start)
    if options.post:
        post_batches(events, options.post, options.batch_size)
    else:
        write_array(events)


if __name__ == "__main__":
    main()

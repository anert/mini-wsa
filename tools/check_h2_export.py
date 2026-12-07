"""Check for legacy event IDs and paths that PostgreSQL cannot import."""

import argparse
import csv
import sys
from pathlib import Path

MAX_EVENT_ID_BYTES = 2048


def check_export(path):
    csv.field_size_limit(2**31 - 1)
    incompatible = 0
    with path.open(encoding="utf-8", newline="") as source:
        rows = csv.DictReader(source, strict=True)
        if not {"EVENT_ID", "REQUEST_PATH"}.issubset(rows.fieldnames or ()):
            raise ValueError("expected the EVENT_ID and REQUEST_PATH columns from export_h2_events.sql")
        for record, row in enumerate(rows, start=1):
            event_id, request_path = row["EVENT_ID"], row["REQUEST_PATH"]
            if event_id is None or request_path is None:
                raise ValueError(f"missing event ID or path in event record {record}")
            issues = []
            size = len(event_id.encode("utf-8"))
            if size > MAX_EVENT_ID_BYTES:
                issues.append(f"eventId is {size} UTF-8 bytes (maximum {MAX_EVENT_ID_BYTES})")
            if "\0" in event_id:
                issues.append("eventId contains NUL (U+0000)")
            if "\0" in request_path:
                issues.append("path contains NUL (U+0000)")
            if issues:
                incompatible += 1
                print(f"Event record {record} ({event_id[:40]!r}): {', '.join(issues)}", file=sys.stderr)
    return incompatible


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("export", type=Path)
    args = parser.parse_args()
    try:
        incompatible = check_export(args.export)
    except (OSError, ValueError, csv.Error) as error:
        parser.exit(1, f"Could not check export: {error}\n")
    if incompatible:
        parser.exit(1, f"{incompatible} incompatible event record(s); fix the export before importing.\n")
    print("H2 export passed the event ID and path checks.")


if __name__ == "__main__":
    main()

# Import events from H2

To carry existing events forward, stop writes to the old application and export from a copy of its H2 database. Use the H2 2.3.232 JAR bundled in the `v1.2.0` application. If the old app used Compose, run `docker compose cp mini-wsa:/app/data/mini-wsa.mv.db ./mini-wsa.mv.db` from the old checkout after stopping the app. For a native H2 installation, copy the file from `./data`.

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

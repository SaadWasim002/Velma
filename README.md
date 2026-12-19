# Velma

Velma captures checkout incidents from the [OpenTelemetry Demo](https://github.com/open-telemetry/opentelemetry-demo/releases/tag/3.2.0) and replays them through a local Java API. Start with two time windows, compare checkout and payment server errors, then open the exact trace and span behind a count.

The first release covers capture and evidence inspection. The planned diagnosis engine will rank failing services, retrieve troubleshooting steps and compare its decisions against a threshold alert. See the [benchmark protocol](evaluation/protocol.json).

## Replay the included incidents

Use JDK 21 or newer. Run these commands from the repository root in PowerShell. The first build downloads Maven and dependencies. Replay works offline with the built jar and the included datasets.

```powershell
.\mvnw.cmd clean verify
java -jar velma-service/target/velma-service.jar
```

Open a second PowerShell window in the same directory.

```powershell
.\scripts\Test-Replay.ps1 | Format-List
```

The script lists the incidents, compares both windows and verifies a payment span in each. For a manual walkthrough, open the [full outage replay](http://127.0.0.1:8090/v1/incidents/d1bd2365-d19b-4b61-8752-a7ef2365bab0/replay) and this [failed charge span](http://127.0.0.1:8090/v1/incidents/d1bd2365-d19b-4b61-8752-a7ef2365bab0/traces/0c2c7067eaa544118066dfb1c3a2a658/spans/c81041a30a7323d8). Follow its `parentSpanId` in the [same trace](http://127.0.0.1:8090/v1/incidents/d1bd2365-d19b-4b61-8752-a7ef2365bab0/traces/0c2c7067eaa544118066dfb1c3a2a658) to find checkout's outbound charge call.

The bundled examples were recorded at 24 orders per minute, with 36 requests per 90-second window. Every reference window had zero payment errors. The counts below describe these specific development recordings. A fresh 50% run will vary.

| Recorded condition | Replay ID | Payment errors in observation |
| --- | --- | ---: |
| Healthy | [fb01e976-dc12-4a31-9a0f-f93fc8d7b812](http://127.0.0.1:8090/v1/incidents/fb01e976-dc12-4a31-9a0f-f93fc8d7b812/replay) | 0 / 36 |
| Intermittent payment failure | [4bca2b3f-49ba-4433-8b8d-aef4450b2e75](http://127.0.0.1:8090/v1/incidents/4bca2b3f-49ba-4433-8b8d-aef4450b2e75/replay) | 18 / 36 |
| Full payment failure | [d1bd2365-d19b-4b61-8752-a7ef2365bab0](http://127.0.0.1:8090/v1/incidents/d1bd2365-d19b-4b61-8752-a7ef2365bab0/replay) | 36 / 36 |

| GET path under `http://127.0.0.1:8090` | Returns |
| --- | --- |
| `/v1/incidents` | Available snapshot IDs |
| `/v1/incidents/{id}/replay` | Error counts, incomplete trace IDs and stale metric series per window |
| `/v1/incidents/{id}` | Saved trace and metric data verified against its SHA-256 checksum |
| `/v1/incidents/{id}/traces/{traceId}` | One trace, sorted by start time |
| `/v1/incidents/{id}/traces/{traceId}/spans/{spanId}` | One recorded span |

The counters count each request once per service. A partial trace lacks a checkout or payment server span. OTLP `UNSET` means the span has no explicit status. The summary counts a server error when the status is `ERROR` or a nonzero gRPC status was recorded. Span times use nanoseconds, request and metric timestamps use Unix milliseconds, and the metric series carry their own units.

## Record new checkout incidents

Use the demo in a dedicated local checkout next to Velma. Start Docker Desktop with Linux containers. The following commands start Kafka and the observability services, then stop background traffic for controlled captures.

```powershell
git clone --branch 3.2.0 --depth 1 https://github.com/open-telemetry/opentelemetry-demo.git ../opentelemetry-demo
Push-Location ../opentelemetry-demo
$env:DEMO_VERSION = '3.2.0'
$demo = @('--env-file', '.env', '--env-file', '.env.override',
          '-f', 'compose.yaml', '-f', 'compose.full.yaml',
          '-f', 'compose.observability.yaml', '-f', 'compose.extras.yaml')
docker compose @demo up -d
docker compose @demo stop load-generator
docker compose @demo ps
Pop-Location
```

Skip the clone command if the pinned checkout already exists. Check that [the store](http://localhost:8080/), [Jaeger](http://localhost:8080/jaeger/ui/), [Prometheus](http://localhost:9090/) and [Grafana](http://localhost:8080/grafana/) are available. Leave the demo flag file at its original settings. Run one capture at a time from Velma.

```powershell
.\scripts\Capture-Checkout.ps1 -Variant '100%' -Rate 24
.\scripts\Capture-Checkout.ps1 -Variant '50%' -Rate 24
.\scripts\Capture-Checkout.ps1 -Variant off -Rate 24
```

The default demo path is `../opentelemetry-demo`. Pass `-DemoPath` to use a different checkout. The protocol supports 12 or 24 orders per minute. Each capture takes roughly four minutes.

1. The runner warms up checkout and submits orders with fresh synthetic users and trace IDs. It alternates US and international destinations, following the demo's cart and checkout requests.
2. Each run includes a 90-second healthy reference and a 90-second observation. Fault runs temporarily replace the mounted flag configuration with a copy containing the selected `paymentFailure` variant. The runner checks the active variant through flagd, restores the original bytes in cleanup and checks recovery. Leave this demo instance dedicated to the run.
3. After at least 30 seconds, the runner checks a recovery order and waits for active accounting and fraud-detection consumers with zero lag. It stops on a recovery timeout. After a hard interruption, check [flagd](http://localhost:8080/feature) and the demo Git status before resuming.
4. The evaluator collects only the generated trace IDs via Jaeger v3, filters spans and attributes, and reads timestamped Prometheus samples for call counts, consumer membership, offsets and lag. A missing reading stays unknown. Span counters flush roughly once a minute, so use individual traces for exact request counts.
5. Sanitized snapshots go to `captures/{id}/`. The evaluator stores run labels, generated order IDs and image inventories separately in `runner-state/`. Both directories are ignored by Git. If a completed run needs another export, use the saved ID while the backends retain the data.

```powershell
java -jar velma-evaluator/target/velma-evaluator.jar export <incident-id>
```

Replace `<incident-id>` with the UUID printed by the runner. Exports refuse to overwrite an existing snapshot. To replay local captures, stop the first API with Ctrl+C and restart it using the local directory.

```powershell
java -jar velma-service/target/velma-service.jar --velma.captures=captures
```

When finished, stop the demo using the same PowerShell session.

```powershell
Push-Location ../opentelemetry-demo
docker compose @demo stop
Pop-Location
```

## Project layout

- `velma-core` defines the snapshot format and checksum-verified file store.
- `velma-evaluator` generates orders, controls the fault, checks recovery and reads telemetry.
- `velma-service` serves recorded evidence from disk. It only depends on the shared model and Spring Web.
- [Bundled datasets](evaluation/datasets) contain development examples and the demo image inventory. Reserve fresh independent runs for the held-out evaluation.

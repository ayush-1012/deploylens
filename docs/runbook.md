# Runbook

## Trace a failed request

1. Take the id from the `X-Request-Id` response header (500 responses also include `requestId`).
2. Search the logs for it: `docker compose logs app | grep <id>`, or in CloudWatch Logs Insights
   `fields @timestamp, message, error.stack_trace | filter requestId = "<id>"`.

## Health

| Check | Meaning | If it fails |
|---|---|---|
| `GET /livez` | The process is running | Restart the task |
| `GET /readyz` | It can reach the database | Check the database; do not restart the app |

Metrics are on the management port (9464), which is never public: `/actuator/metrics`.

## Drill

1. `docker compose stop db`, then `curl -i localhost:8080/readyz` (expect 503) and `curl localhost:8080/livez` (expect 200).
2. `docker compose start db` and confirm `/readyz` returns 200.

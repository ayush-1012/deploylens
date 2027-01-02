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

## Dead-letter alarm

A job failed five times. Find why: search the worker's logs for `Job failed`. After fixing the cause, move the
messages back: SQS console, `deploylens-jobs-dlq`, **Start DLQ redrive**. Handlers are safe to run twice.
Work whose message was never sent is re-queued automatically, at most three times.

## Backups and restore

| Data | Protection | Restore |
|---|---|---|
| Database | RDS automated backups, 7 days, point in time | RDS console, **Restore to point in time** (creates a new instance); point `DB_URL` at it |
| Documents | S3 versioning, old versions kept 30 days | Restore the previous version in the console |

Deleting an organisation removes its files at once; the old versions expire after 30 days, and database backups after 7.

Drill the database procedure locally with `scripts/restore-drill.sh`. Do the same on RDS after the first deploy and
then quarterly: restore, connect, compare row counts, delete the restored instance.

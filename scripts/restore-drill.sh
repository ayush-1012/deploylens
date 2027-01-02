#!/usr/bin/env bash
# Backs up the local database, restores it into an empty one and checks the result.
# Run from the repository root while `docker compose up` is running.
set -euo pipefail
psql() { docker compose exec -T db psql -U deploylens -v ON_ERROR_STOP=1 -tA "$@"; }
count="select (select count(*) from organisations), (select count(*) from users), (select count(*) from records),
       (select count(*) from documents), (select count(*) from chunks), (select count(*) from pg_policies)"
dump=$(mktemp)
trap 'rm -f "$dump"; psql -d postgres -c "drop database if exists restore_drill" >/dev/null' EXIT

before=$(psql -d deploylens -c "$count")
docker compose exec -T db pg_dump -U deploylens -Fc deploylens > "$dump"
psql -d postgres -c "drop database if exists restore_drill" -c "create database restore_drill" >/dev/null
docker compose exec -T db pg_restore -U deploylens -d restore_drill --exit-on-error < "$dump"
after=$(psql -d restore_drill -c "$count")

echo "organisations|users|records|documents|chunks|policies"
echo "source:   $before"
echo "restored: $after"
[ "$before" = "$after" ] && echo "Restore OK" || { echo "Restore MISMATCH (writes during the drill also cause this)"; exit 1; }

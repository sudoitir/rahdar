#!/usr/bin/env bash
# Brings a backup back into an empty compose stack and proves that Rahdar runs on it.
#
#   scripts/restore.sh COMPOSE_FILE ENV_FILE FILE
#
# ENV_FILE needs the SECRET_KEY the backup was made with. A stack that holds data is refused, and never emptied.
# Stop the Rahdar the backup came from first, or both send the same alerts and work on the same brokers.
# Portable bash 3.2.
set -euo pipefail
say() { echo "→ $*"; }
die() { echo "✗ $*" >&2; exit 1; }
[ $# -eq 3 ] || { sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
for f in "$@"; do [ -f "$f" ] || die "No such file: $f"; done
compose=$1 env_file=$2 dump=$3
dc() { docker compose --env-file "$env_file" -f "$compose" "$@"; }
# shellcheck disable=SC2016  # expanded in the container, which has the names
in_db() { dc exec -T postgres sh -c "$1"; }
# shellcheck disable=SC2016
sql() { in_db 'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At' <<< "$1"; }

services=$(dc config --services | grep -v '^postgres$')
running=$(dc ps --services --status running | grep -v '^postgres$' || true)
[ -z "$running" ] || die "This stack is running ($(echo "$running" | tr '\n' ' ')). Restore into a new one."

say "Starting PostgreSQL alone"
dc up -d --wait --wait-timeout 120 postgres > /dev/null 2>&1 || die "PostgreSQL does not start. See: docker compose logs postgres"
tables=$(sql "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  WHERE c.relkind IN ('r', 'p') AND n.nspname NOT IN ('pg_catalog', 'information_schema', 'pg_toast')")
[ "$tables" = 0 ] || die "This database holds $tables tables already. Restore into an empty one."

say "Restoring $dump"
# In one transaction: a restore that fails leaves the database as empty as it was.
# shellcheck disable=SC2016
in_db 'exec pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --single-transaction --exit-on-error' < "$dump" \
  || die "The restore failed, and nothing was kept."
sql "ANALYZE" > /dev/null

say "Starting Rahdar on it"
# Rahdar says itself when a key is not the backup's, or is missing.
wrong_key="Key version .* is not the key that the stored secrets were sealed with|does not hold key version [0-9]+|[0-9]+ stored secrets are wrapped under key version [0-9]+, which secret provider '[a-z]+' does not hold"
# shellcheck disable=SC2086  # one word per service
if ! dc up -d --wait --wait-timeout 300 $services > /dev/null 2>&1; then
  reason=$(dc logs --no-log-prefix 2> /dev/null | grep -oE "$wrong_key" | tail -1 || true)
  # shellcheck disable=SC2086
  dc stop $services > /dev/null 2>&1 || true
  [ -z "$reason" ] || die "$reason.
  Put the SECRET_KEY the backup was made with into $env_file, then: docker compose --env-file $env_file -f $compose up -d"
  die "The data is back, but Rahdar does not start. See: docker compose --env-file $env_file -f $compose logs"
fi

plugins=$(sql "SELECT count(*) FROM plugin_install")
echo "✓ Rahdar runs on the backup: $(sql "SELECT (SELECT count(*) FROM cluster) + (SELECT count(*) FROM plugin_cluster)") clusters, $(sql "SELECT count(*) FROM app_user") accounts, $plugins plugins."
unread=$(dc logs --no-log-prefix 2> /dev/null | grep -oE "$wrong_key" | tail -1 || true)
[ -z "$unread" ] || die "But not every stored secret can be opened: $unread."

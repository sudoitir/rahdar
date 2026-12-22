#!/usr/bin/env bash
# Runs postgres-upgrade.sh on a throwaway stack: refused runs, runs that fail or are killed at the worst moments, the
# upgrade, the way back, a killed way back, and the upgrade again. Needs Docker; uses its own project, port and volume and removes them.
#
#   scripts/postgres-upgrade-e2e.sh [IMAGE]     default: the newest stable release
#   STACK=deploy/compose/compose.ha.yaml scripts/postgres-upgrade-e2e.sh
set -euo pipefail
cd "$(dirname "$0")/.."

export COMPOSE_PROJECT_NAME="${PROJECT:-rahdar-pg-upgrade-e2e}"
work=$(mktemp -d)
env="$work/.env"
stack=${STACK:-deploy/compose/compose.prod.yaml}
dc() { docker compose --env-file "$env" -f "$stack" "$@"; }
cleanup() { dc down -v --remove-orphans >/dev/null 2>&1 || true; rm -rf "$work"; }
trap cleanup EXIT

sed -e "s|^SECRET_KEY=.*|SECRET_KEY=$(openssl rand -base64 32)|" \
    -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|" \
    -e "s|^RAHDAR_IMAGE=.*|RAHDAR_IMAGE=${1:-sudoit1/rahdar:latest}|" \
    -e "s|^RAHDAR_BIND=.*|RAHDAR_BIND=127.0.0.1:${PORT:-18719}|" \
    -e "/^POSTGRES_VERSION=/d" deploy/compose/.env.example > "$env"
chmod 600 "$env"
# Reached through a link, as when the file is kept elsewhere: the real file has to change.
ln -s "$env" "$work/link.env"

fail() { echo "FAIL: $*" >&2; dc logs --tail 20 >&2 || true; exit 1; }
ok() { echo "ok: $*"; }
sql() { dc exec -T postgres psql -X -v ON_ERROR_STOP=1 -U rahdar -d rahdar -At "$@"; }
major() { sql -c "SELECT current_setting('server_version_num')::int / 10000"; }
upgrade() { scripts/postgres-upgrade.sh "$@" "$stack" "$work/link.env"; }
healthy() { curl -fsS "http://127.0.0.1:${PORT:-18719}/readyz" >/dev/null || fail "Rahdar is not ready"; }
fingerprint() { sql -c "SELECT md5(string_agg(t::text, '|' ORDER BY id)) FROM probe.kept t"; }

echo "== an install made before POSTGRES_VERSION existed"
dc up -d --wait --wait-timeout 300 >/dev/null 2>&1 || fail "the stack does not start"
[ "$(major)" = 18 ] || fail "it does not stay on 18"
ok "stays on 18"
# A second schema, as a plugin has, with what a dump has to carry: identity, trigram index, jsonb, unlogged, partitions.
sql >/dev/null <<'SQL'
CREATE SCHEMA probe;
CREATE TABLE probe.kept (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, body text, doc jsonb, at timestamptz);
INSERT INTO probe.kept (body, doc, at)
  SELECT 'سفارش order ' || i, jsonb_build_object('n', i), timestamptz '2026-01-01' + i * interval '1 minute'
    FROM generate_series(1, 50000) i;
CREATE INDEX ON probe.kept USING gin (body public.gin_trgm_ops);
CREATE UNLOGGED TABLE probe.counter AS SELECT i AS n FROM generate_series(1, 100) i;
CREATE TABLE probe.parted (at date NOT NULL) PARTITION BY RANGE (at);
CREATE TABLE probe.parted_p1 PARTITION OF probe.parted FOR VALUES FROM ('2026-01-01') TO ('2027-01-01');
INSERT INTO probe.parted SELECT date '2026-01-01' + i FROM generate_series(0, 99) i;
SQL
kept=$(fingerprint)

echo "== another client is connected"
dc exec -T postgres psql -U rahdar -d rahdar -c 'SELECT pg_sleep(60)' >/dev/null 2>&1 &
sleep 2
if upgrade > "$work/busy.log" 2>&1; then fail "upgraded under an open connection"; fi
grep -q 'other connections are open' "$work/busy.log" || { cat "$work/busy.log"; fail "wrong reason"; }
[ "$(major)" = 18 ] && [ "$(fingerprint)" = "$kept" ] || fail "18 is not as it was"
healthy
ok "refuses, and leaves Rahdar running"
sql -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE query LIKE 'SELECT pg_sleep%'" >/dev/null
wait || true

# A docker that does what it is asked and then hurts the script at one named point.
mkdir "$work/bin"
real=$(command -v docker)
cat > "$work/bin/docker" <<SHIM
#!/usr/bin/env bash
at=other
case " \$* " in
  *" pg_restore -U "*) at=restore ;;
  *"was set aside as"*) at=aside ;;
  *"docker.rolled-back"*) at=back ;;
  *"rm -rf 19/docker"*) at=undo ;;
esac
[ "\$at" = "\$HURT_AT" ] || exec "$real" "\$@"
case \$HURT in
  fail) "$real" "\$@" --section=pre-data; exit 1 ;;
  error) "$real" "\$@"; exit 125 ;;
  # The power goes between two steps inside the volume: before the first line that holds CUT.
  cut) args=("\$@"); last=\$((\$# - 1)); args[last]="\${args[last]/"\$CUT"/exit 9; }"
       "$real" "\${args[@]}"; kill -KILL \$PPID; exit 9 ;;
  *) [ "\$at" = restore ] && kill -"\$HURT" \$PPID; "$real" "\$@"; code=\$?; [ "\$at" = restore ] || kill -"\$HURT" \$PPID; exit \$code ;;
esac
SHIM
chmod +x "$work/bin/docker"
hurt() { # HOW WHERE [--rollback]: runs the script and expects it to end badly
  local how=$1 where=$2; shift 2
  if HURT=$how HURT_AT=$where PATH="$work/bin:$PATH" upgrade "$@" > "$work/hurt.log" 2>&1; then
    cat "$work/hurt.log"; fail "$how at $where passed"
  fi
}
on_18() {
  if ! { [ "$(major)" = 18 ] && [ "$(fingerprint)" = "$kept" ]; }; then cat "$work/hurt.log"; fail "18 is not back"; fi
  if grep -q '^POSTGRES_VERSION=19' "$env"; then fail "the env file says 19"; fi
  healthy
}

for case in "fail restore" "error aside" "HUP restore" "TERM aside"; do
  echo "== $case"
  # shellcheck disable=SC2086
  hurt $case
  on_18
  ok "18 is back with its data, and Rahdar runs"
done

echo "== killed right after 18 was set aside, then the stack is started as usual"
hurt KILL aside
dc up -d >/dev/null 2>&1 || true
sleep 8
if sql -c 'SELECT 1' >/dev/null 2>&1; then fail "PostgreSQL started on an empty directory"; fi
ok "18 does not start on an empty database"
if upgrade > "$work/again.log" 2>&1; then fail "upgraded from there"; fi
grep -q -- --rollback "$work/again.log" || { cat "$work/again.log"; fail "does not say what to do"; }
upgrade --rollback >/dev/null 2>&1
on_18
ok "--rollback brings the data back"

echo "== killed during the restore"
hurt KILL restore
sleep 3
upgrade --rollback >/dev/null 2>&1
on_18
ok "--rollback brings the data back"

no_empty_database() { # after a power cut, the stack is started as usual
  dc up -d >/dev/null 2>&1 || true
  sleep 8
  if sql -c 'SELECT 1' >/dev/null 2>&1 && [ "$(sql -c "SELECT to_regclass('probe.kept')")" = "" ]; then
    fail "PostgreSQL started on an empty database"
  fi
  dc stop >/dev/null 2>&1
}

echo "== the power goes between two steps of setting 18 aside"
CUT='mkdir 18/docker' hurt cut aside
no_empty_database
upgrade --rollback >/dev/null 2>&1
on_18
ok "no empty database, and --rollback brings the data back"

echo "== the power goes while a failed upgrade is being undone"
hurt KILL restore
sleep 3
CUT='mv -T 18/docker.before-19 18/docker' hurt cut back --rollback
no_empty_database
upgrade --rollback >/dev/null 2>&1
on_18
ok "no empty database, and --rollback finishes"

echo "== Ctrl-C, pressed five times during the restore"
set -m
upgrade > "$work/hurt.log" 2>&1 &
job=$!
set +m
until grep -q 'Restoring' "$work/hurt.log"; do sleep 0.2; done
sleep 3
for _ in 1 2 3 4 5; do kill -INT -- "-$job" 2>/dev/null || true; sleep 1; done
wait "$job" && fail "an interrupted upgrade passed"
grep -q 'as before' "$work/hurt.log" || { cat "$work/hurt.log"; fail "says nothing about what it did"; }
on_18
ok "18 is back, Rahdar runs, and it says so"

echo "== an override file that is not named"
printf 'services:\n  %s:\n    labels: { e2e: kept }\n' "$(dc config --services | grep rahdar | head -1)" > "$work/override.yaml"
docker compose --env-file "$env" -f "$stack" -f "$work/override.yaml" up -d --wait --wait-timeout 300 >/dev/null 2>&1
if upgrade > "$work/files.log" 2>&1; then fail "dropped the override"; fi
grep -q 'override.yaml' "$work/files.log" || { cat "$work/files.log"; fail "does not name the file"; }
healthy
ok "refuses and names it"
dc up -d --wait --wait-timeout 300 >/dev/null 2>&1

echo "== something a dump would leave behind"
sql -c "CREATE ROLE reporting LOGIN" >/dev/null
if upgrade > "$work/role.log" 2>&1; then fail "left a role behind"; fi
grep -q 'role reporting' "$work/role.log" || { cat "$work/role.log"; fail "wrong reason"; }
sql -c "DROP ROLE reporting" >/dev/null
healthy
ok "refuses and names it"

echo "== a rollback on an install that was never upgraded"
if upgrade --rollback > "$work/never.log" 2>&1; then fail "rolled back from nothing"; fi
[ "$(major)" = 18 ] || fail "it touched PostgreSQL"
healthy
ok "refuses, and PostgreSQL keeps running"

echo "== the upgrade"
upgrade | tee "$work/up.log"
[ "$(major)" = 19 ] || fail "not on 19"
[ "$(fingerprint)" = "$kept" ] || fail "the data differs"
[ "$(sql -c "SELECT count(*) FROM probe.kept WHERE body ILIKE '%order 4999%'")" = 11 ] || fail "text search differs"
sql -c "INSERT INTO probe.kept (body) VALUES ('new')" >/dev/null || fail "the identity did not carry over"
[ "$(sql -c "SELECT max(id) FROM probe.kept")" = 50001 ] || fail "the identity restarted"
healthy
[ "$(find "$work" -name '*.dump' -perm 600 | wc -l | tr -d ' ')" -ge 1 ] || fail "the dump is readable by others"
[ "$(find "$env" -perm 600 | wc -l | tr -d ' ')" = 1 ] || fail "the env file lost its mode"
dc down >/dev/null 2>&1
dc up -d --wait --wait-timeout 300 >/dev/null 2>&1 || fail "does not start again"
[ "$(major)" = 19 ] || fail "a restart left 19"
ok "on 19, same data, survives a restart"

upgrade > "$work/again.log" 2>&1 || fail "a second run fails"
grep -q 'already on PostgreSQL 19' "$work/again.log" || { cat "$work/again.log"; fail "upgraded twice"; }
ok "a second run changes nothing"

echo "== and back, killed half way and run again"
hurt KILL back --rollback
upgrade --rollback >/dev/null 2>&1 || fail "cannot finish the way back"
[ "$(major)" = 18 ] && [ "$(fingerprint)" = "$kept" ] || fail "the way back does not return the data"
healthy
ok "on 18 with the data of before the upgrade"

# The command the guide gives to free the space of the old database.
free_old() { docker run --rm -v "${COMPOSE_PROJECT_NAME}_pgdata:/data" --entrypoint sh postgres:19 -c "$(sed -n "s/^  '\(test -s .*\)'$/\1/p" site/src/guide/upgrading.md)"; }
if free_old; then fail "the guide's command deletes something after a rollback"; fi
[ "$(fingerprint)" = "$kept" ] || fail "the guide's command touched 18"
ok "the guide's clean-up does nothing after a rollback"

echo "== the clean-up of the guide after a cut-off upgrade"
hurt KILL restore
sleep 3
if free_old; then fail "the guide's command deletes the only whole copy"; fi
upgrade --rollback >/dev/null 2>&1
on_18
ok "it does nothing, and --rollback brings the data back"

echo "== and forward again"
upgrade >/dev/null
[ "$(major)" = 19 ] && [ "$(fingerprint)" = "$kept" ] || fail "the second upgrade differs"
healthy
free_old || fail "the guide's command does not free the old database"
dc down >/dev/null 2>&1
dc up -d --wait --wait-timeout 300 >/dev/null 2>&1 || fail "does not start after the clean-up"
[ "$(major)" = 19 ] && [ "$(fingerprint)" = "$kept" ] || fail "the clean-up took the wrong one"
ok "on 19 again, and after the clean-up"
echo PASS

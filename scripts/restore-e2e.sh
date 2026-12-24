#!/usr/bin/env bash
# Rehearses a disaster: an install with a broker, whose password is stored, and a second schema, as a plugin has, is
# backed up and removed with its volume. scripts/restore.sh brings it back into an empty stack. Then: Rahdar reads the
# broker with the stored password, the wrong key is named at once, and a stack that holds data is refused. Last, the key
# is lost for good, and the steps of the guide bring the administrator back in.
#
#   scripts/restore-e2e.sh [IMAGE]     default: the newest stable release
#
# Needs Docker with Compose, curl and python3; uses its own project, port and volume and removes them.
set -euo pipefail
cd "$(dirname "$0")/.."

export COMPOSE_PROJECT_NAME="${PROJECT:-rahdar-restore-e2e}"
# Compose prefers the shell's values to those of the .env, so a key exported for another stack would be every key here.
unset SECRET_KEY DB_PASSWORD RAHDAR_IMAGE RAHDAR_BIND
work=$(mktemp -d)
env="$work/.env"
stack=deploy/compose/compose.prod.yaml
port=${PORT:-18729}
broker="$COMPOSE_PROJECT_NAME-broker"
dc() { docker compose --env-file "$env" -f "$stack" "$@"; }
cleanup() {
  docker rm -f "$broker" > /dev/null 2>&1 || true
  dc down -v --remove-orphans > /dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT
fail() { echo "FAIL: $*" >&2; dc logs --tail 30 rahdar 2>&1 | grep -vi password >&2 || true; exit 1; }
ok() { echo "ok: $*"; }
# shellcheck disable=SC2016
sql() { dc exec -T postgres psql -X -v ON_ERROR_STOP=1 -U rahdar -d rahdar -At "$@"; }
set_key() { awk '!/^SECRET_KEY=/' "$env" > "$env.new"; echo "SECRET_KEY=$1" >> "$env.new"; mv "$env.new" "$env"; }

key=$(openssl rand -base64 32)
sed -e "s|^SECRET_KEY=.*|SECRET_KEY=$key|" \
    -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|" \
    -e "s|^RAHDAR_IMAGE=.*|RAHDAR_IMAGE=${1:-sudoit1/rahdar:latest}|" \
    -e "s|^RAHDAR_BIND=.*|RAHDAR_BIND=127.0.0.1:$port|" deploy/compose/.env.example > "$env"

# A broker that lets nobody in without its password. It outlives the disaster, as a real one does.
broker_password=$(openssl rand -hex 16)
start_broker() {
  docker run -d --name "$broker" --network "${COMPOSE_PROJECT_NAME}_default" --network-alias rabbit --hostname rabbit \
    -e RABBITMQ_DEFAULT_USER=ops -e RABBITMQ_DEFAULT_PASS="$broker_password" rabbitmq:4.4.0-management > /dev/null
  for _ in $(seq 60); do
    # Not rabbitmq-diagnostics: before the broker is up it writes the Erlang cookie as root, and the broker then stops.
    docker logs "$broker" 2>&1 | grep 'Time to start RabbitMQ' > /dev/null && return
    sleep 2
  done
  fail "the broker does not start"
}

export RAHDAR="http://127.0.0.1:$port" COOKIES="$work/cookies" ADMIN_USER=admin
# shellcheck source=lib/signin.sh
. scripts/lib/signin.sh
health() { api GET "/clusters?size=50" | python3 -c 'import json,sys; print(" ".join(c["name"] + "=" + str(c["health"]) for c in json.load(sys.stdin)["data"]))'; }
register() { # NAME, in place of an earlier one of that name
  register_cluster "$1" "$(python3 -c 'import json,sys
print(json.dumps({"system": "rabbitmq", "name": sys.argv[2], "connection": {"system": "rabbitmq",
  "managementUrls": ["http://rabbit:15672"], "amqpEndpoints": ["amqp://rabbit:5672"],
  "credentials": {"username": "ops", "password": sys.argv[1]}}}))' "$broker_password" "$1")" > /dev/null 2>&1 || fail "cannot register the broker"
}
until_healthy() {
  for _ in $(seq 40); do [ "$(health 2> /dev/null)" = "orders=OK" ] && return; sleep 3; done
  fail "the broker is not healthy: $(health)"
}

echo "== an install with a broker and a second schema"
dc up -d --wait --wait-timeout 300 > /dev/null 2>&1 || fail "the stack does not start"
start_broker
ADMIN_PASSWORD=$(dc logs --no-log-prefix rahdar | sed -n 's/.*password: *\([^ ]*\).*/\1/p' | head -1)
chosen="Aa1-$(openssl rand -hex 16)"
rahdar_sign_in "$chosen" 2> /dev/null || fail "cannot sign in"
register orders
until_healthy
sql > /dev/null << 'SQL'
CREATE SCHEMA plugin_probe;
CREATE TABLE plugin_probe.kept (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, body text, doc jsonb);
INSERT INTO plugin_probe.kept (body, doc) SELECT 'سفارش order ' || i, jsonb_build_object('n', i) FROM generate_series(1, 5000) i;
SQL
print_of() { sql -c "SELECT md5(string_agg(t::text, '|' ORDER BY id)) FROM plugin_probe.kept t"; }
kept=$(print_of)
audited=$(sql -c "SELECT max(ts) FROM audit_event")
ok "the broker is read with its password"

echo "== the backup, taken while it runs"
scripts/backup.sh "$stack" "$env" "$work/rahdar.dump"
[ "$(find "$work/rahdar.dump" -perm 600 | wc -l | tr -d ' ')" = 1 ] || fail "others can read the backup"

echo "== a stack that holds data"
if scripts/restore.sh "$stack" "$env" "$work/rahdar.dump" > "$work/log" 2>&1; then fail "restored over a running install"; fi
grep -q 'is running' "$work/log" || { cat "$work/log"; fail "wrong reason"; }
dc stop rahdar > /dev/null 2>&1
if scripts/restore.sh "$stack" "$env" "$work/rahdar.dump" > "$work/log" 2>&1; then fail "restored over data"; fi
grep -q 'tables already' "$work/log" || { cat "$work/log"; fail "wrong reason"; }
[ "$(print_of)" = "$kept" ] || fail "it touched the data"
ok "is refused, and keeps its data"

echo "== the disaster"
docker rm -f "$broker" > /dev/null
dc down -v > /dev/null 2>&1

echo "== a backup that was cut short"
head -c 20000 "$work/rahdar.dump" > "$work/short.dump"
if scripts/restore.sh "$stack" "$env" "$work/short.dump" > "$work/log" 2>&1; then fail "restored half a backup"; fi
[ "$(sql -c "SELECT count(*) FROM pg_tables WHERE schemaname = 'public'")" = 0 ] || fail "it left half a database"
ok "leaves the database empty"

echo "== the wrong key"
set_key "$(openssl rand -base64 32)"
if scripts/restore.sh "$stack" "$env" "$work/rahdar.dump" > "$work/log" 2>&1; then fail "the wrong key passed"; fi
grep -q 'is not the key that the stored secrets were sealed with' "$work/log" || { cat "$work/log"; fail "wrong reason"; }
ok "is named at once"
dc down -v > /dev/null 2>&1

echo "== the restore"
set_key "$key"
scripts/restore.sh "$stack" "$env" "$work/rahdar.dump"
start_broker
[ "$(print_of)" = "$kept" ] || fail "the second schema differs"
[ "$(sql -c "SELECT count(*) FROM audit_event WHERE ts = '$audited'")" -ge 1 ] || fail "the audit trail is cut"
rm -f "$COOKIES"
ADMIN_PASSWORD=$chosen
rahdar_sign_in || fail "the account of before does not sign in"
until_healthy
ok "the same account signs in, and Rahdar reads the broker with the password from the backup"

echo "== the key is lost for good"
sql -c "$(sed -n "s/^ *'\(DELETE FROM local_totp;.*\)'$/\1/p" site/src/guide/backup.md | head -1)" > /dev/null || fail "the guide's command fails"
# As after a rotation: the database asks for version 2, and the new key has to say that it is.
sql -c "UPDATE secret_key_state SET current_kek_version = 2" > /dev/null
set_key "2=$(openssl rand -base64 32)"
echo "SECRETS_START_WITHOUT_STORED=true" >> "$env"
dc up -d --wait --wait-timeout 300 > /dev/null 2>&1 || fail "it does not start without the key"
rm -f "$COOKIES"
unset ADMIN_TOTP_SECRET TOTP_LAST_STEP
rahdar_sign_in 2> /dev/null || fail "the password and a new authenticator app do not sign in"
register orders
until_healthy
awk '!/^SECRETS_START_WITHOUT_STORED=/' "$env" > "$env.new" && mv "$env.new" "$env"
dc up -d --wait --wait-timeout 300 > /dev/null 2>&1 || fail "it does not start once a password was entered again"
ok "the guide's steps bring the administrator and the broker back"
echo PASS

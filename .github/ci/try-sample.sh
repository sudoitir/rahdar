#!/usr/bin/env bash
# Runs the sample of https://rahdar.dev/try.yaml as a newcomer does: the file on Compose's standard input, then the
# address, user and password it prints. Passes when that account signs in and sees the three sample clusters healthy.
#
#   .github/ci/try-sample.sh [try.yaml]
#   RAHDAR_IMAGE     another image than the latest release
#   RAHDAR_TRY_PORT  another port than 8080
#
# Needs Docker with Compose, curl and jq. Removes the sample at the end. Runs on bash 3.2 and Linux bash.
set -euo pipefail

FILE="${1:-site/src/public/try.yaml}"
URL="http://localhost:${RAHDAR_TRY_PORT:-8080}"
READY_SECONDS=300
HEALTHY_SECONDS=120

WORK="$(mktemp -d)"
OUT="$WORK/out"
finish() {
  result=$?
  if [ "$result" -ne 0 ]; then
    echo "--- what the sample printed"
    grep -v 'password ' "$OUT" || true
    docker compose -p rahdar-try ps -a || true
  fi
  docker compose -p rahdar-try down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$WORK"
  exit "$result"
}
trap finish EXIT

docker compose -f - pull --quiet --policy missing <"$FILE"
started=$SECONDS
docker compose -f - up <"$FILE" >"$OUT" 2>&1 &
compose=$!

until grep -q 'Rahdar is ready' "$OUT" && grep -q ' password  ' "$OUT"; do
  kill -0 "$compose" 2>/dev/null || { echo "The sample stopped before it was ready."; exit 1; }
  [ $((SECONDS - started)) -lt "$READY_SECONDS" ] || { echo "Not ready after $READY_SECONDS seconds."; exit 1; }
  sleep 1
done
echo "Ready $((SECONDS - started)) seconds after the images were there."

user="$(sed -n 's/.* user  *\([^ ]*\) *$/\1/p' "$OUT" | head -n 1)"
password="$(sed -n 's/.* password  *\([^ ]*\) *$/\1/p' "$OUT" | head -n 1)"
jar="$WORK/cookies"
curl -s -o /dev/null -c "$jar" "$URL/api/v1/auth/me"
token="$(awk '$6 == "XSRF-TOKEN" { print $7 }' "$jar")"
jq -n --arg username "$user" --arg password "$password" '{$username, $password}' |
  curl -fsS -b "$jar" -c "$jar" -H 'Content-Type: application/json' -H "X-XSRF-TOKEN: $token" -d @- \
    "$URL/api/v1/auth/login" | jq -e '.status == "AUTHENTICATED"' >/dev/null

healthy=0
until [ "$healthy" -eq 3 ]; do
  [ $((SECONDS - started)) -lt $((READY_SECONDS + HEALTHY_SECONDS)) ] || { echo "Not every cluster is healthy."; exit 1; }
  sleep 3
  clusters="$(curl -fsS -b "$jar" "$URL/api/v1/clusters" | jq -c '[.data[] | {name, health, healthCause}]')"
  healthy="$(printf '%s' "$clusters" | jq '[.[] | select(.health == "OK")] | length')"
done
echo "Signed in as $user. Healthy after $((SECONDS - started)) seconds: $clusters"

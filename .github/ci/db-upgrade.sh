#!/usr/bin/env bash
# Proves that the schema upgrades in place and that a rolling upgrade is safe (ADR-0254).
#
# Baseline releases are the CalVer tags whose tree holds this script. With none, there is nothing to
# upgrade from yet and the script passes. Otherwise it tests the oldest (the baseline) and the newest
# of them, and for each:
#   1. no changeset the release shipped has been changed since (a released changeset is never edited; the
#      changelog.xml files that include them may change, since they carry no checksum);
#   2. the release image migrates an empty database and becomes ready;
#   3. this checkout's jar upgrades that database in place and becomes ready;
#   4. the upgraded schema equals the schema this checkout builds on a fresh database;
#   5. the newest release image still runs on the upgraded schema (the previous release keeps running
#      while replicas are replaced; Hibernate validates every mapped column on boot).
#
# Needs a full clone with tags, Docker, curl, git, java, and the jar built beforehand
# (./mvnw -B -DskipTests package). Runs on bash 3.2 and Linux bash.
#   JAR      the jar to upgrade with (default target/rahdar-exec.jar)
#   IMAGE    the release image repository (default sudoit1/rahdar)
#   POSTGRES_VERSION  the major version to run on (default 19; 18 is the oldest supported)
set -euo pipefail

JAR="${JAR:-target/rahdar-exec.jar}"
IMAGE="${IMAGE:-sudoit1/rahdar}"
POSTGRES_VERSION="${POSTGRES_VERSION:-19}"
CHANGELOG="src/main/resources/db/changelog"
SELF=".github/ci/db-upgrade.sh"
TAG_PATTERN='^[0-9]{4}\.[0-9]{2}\.[0-9]+$'
READY_SECONDS=300

WORK="$(mktemp -d)"
NETWORK="rahdar-db-upgrade-$$"
PG="rahdar-db-upgrade-pg-$$"
APP="rahdar-db-upgrade-app-$$"
APP_PID=""
DB_USER="rahdar"
DB_PASSWORD="$(openssl rand -hex 16)"
SECRET_KEY="$(openssl rand -base64 32)"
PG_PORT=""

stop_app() {
  docker rm -f "$APP" >/dev/null 2>&1 || true
  if [ -n "$APP_PID" ]; then
    kill "$APP_PID" >/dev/null 2>&1 || true
    wait "$APP_PID" >/dev/null 2>&1 || true
    APP_PID=""
  fi
}

cleanup() {
  stop_app
  docker rm -f "$PG" >/dev/null 2>&1 || true
  docker network rm "$NETWORK" >/dev/null 2>&1 || true
  rm -rf "$WORK"
}
trap cleanup EXIT

# The baseline releases: tags of the CalVer shape that already ship this script, oldest first.
baseline_tags() {
  local tag
  git tag --list | grep -E "$TAG_PATTERN" | sort -t. -k1,1n -k2,2n -k3,3n | while read -r tag; do
    if [ -n "$(git ls-tree -r --name-only "$tag" -- "$SELF")" ]; then
      echo "$tag"
    fi
  done
}

sql() {
  docker exec -e PGPASSWORD="$DB_PASSWORD" "$PG" psql -v ON_ERROR_STOP=1 -U "$DB_USER" -d postgres -qtAc "$1"
}

start_postgres() {
  docker network create "$NETWORK" >/dev/null
  docker run -d --name "$PG" --network "$NETWORK" --network-alias pg \
    -e POSTGRES_USER="$DB_USER" -e POSTGRES_PASSWORD="$DB_PASSWORD" -e POSTGRES_DB=postgres \
    -p 127.0.0.1::5432 "postgres:$POSTGRES_VERSION" >/dev/null
  local i=0
  until docker exec "$PG" pg_isready -U "$DB_USER" -d postgres >/dev/null 2>&1; do
    i=$((i + 1))
    if [ "$i" -gt 60 ]; then
      echo "::error::Postgres did not start"
      docker logs "$PG" | tail -50
      exit 1
    fi
    sleep 2
  done
  # The entrypoint restarts the server once after initdb; wait until it holds.
  sleep 3
  until docker exec "$PG" pg_isready -U "$DB_USER" -d postgres >/dev/null 2>&1; do sleep 1; done
  PG_PORT="$(docker port "$PG" 5432/tcp | head -1 | sed 's/.*://')"
}

# wait_ready <port> <log file> <alive command...>: /readyz answers 200 while the process is still alive.
wait_ready() {
  local port="$1" log="$2" i=0
  shift 2
  until curl -sf "http://127.0.0.1:$port/readyz" >/dev/null 2>&1; do
    if ! "$@"; then
      echo "::error::The application stopped before it was ready"
      tail -100 "$log"
      return 1
    fi
    i=$((i + 5))
    if [ "$i" -gt "$READY_SECONDS" ]; then
      echo "::error::The application was not ready after ${READY_SECONDS}s"
      tail -100 "$log"
      return 1
    fi
    sleep 5
  done
}

app_container_alive() {
  [ "$(docker inspect -f '{{.State.Running}}' "$APP" 2>/dev/null)" = "true" ]
}

app_process_alive() {
  kill -0 "$APP_PID" >/dev/null 2>&1
}

# run_image <tag> <database>: the release image on the database, until ready, then stopped.
run_image() {
  local tag="$1" database="$2" log="$WORK/image-$1-$2.log"
  echo "::group::$IMAGE:$tag on $database"
  docker run -d --name "$APP" --network "$NETWORK" -p 127.0.0.1:18081:8080 \
    -e RAHDAR_DB_URL="jdbc:postgresql://pg:5432/$database" \
    -e RAHDAR_DB_USER="$DB_USER" -e RAHDAR_DB_PASSWORD="$DB_PASSWORD" \
    -e RAHDAR_SECRET_KEY="$SECRET_KEY" \
    "$IMAGE:$tag" >/dev/null
  (docker logs -f "$APP" >"$log" 2>&1 &)
  local status=0
  wait_ready 18081 "$log" app_container_alive || status=1
  stop_app
  echo "::endgroup::"
  return "$status"
}

# run_jar <database>: this checkout's jar on the database, until ready, then stopped.
run_jar() {
  local database="$1" log="$WORK/jar-$1.log"
  echo "::group::this checkout's jar on $database"
  RAHDAR_DB_URL="jdbc:postgresql://127.0.0.1:$PG_PORT/$database" \
    RAHDAR_DB_USER="$DB_USER" RAHDAR_DB_PASSWORD="$DB_PASSWORD" \
    RAHDAR_SECRET_KEY="$SECRET_KEY" SERVER_PORT=18080 \
    java -jar "$JAR" >"$log" 2>&1 &
  APP_PID=$!
  local status=0
  wait_ready 18080 "$log" app_process_alive || status=1
  stop_app
  echo "::endgroup::"
  return "$status"
}

# schema <database> <file>: the schema without blank lines, comments, session settings, the migration history and the
# time partitions (the maintainer creates those at run time, so their names differ between two databases).
schema() {
  docker exec -e PGPASSWORD="$DB_PASSWORD" "$PG" pg_dump -U "$DB_USER" -d "$1" \
    --schema-only --no-owner --no-privileges \
    --exclude-table='databasechangelog*' --exclude-table='*_p[0-9]*' \
    | grep -v -e '^$' -e '^--' -e '^SET ' -e '^SELECT pg_catalog.set_config' -e '^\\restrict' -e '^\\unrestrict' >"$2"
}

# released_files_unchanged <tag>: every changeset the release shipped is byte for byte the same here.
released_files_unchanged() {
  local tag="$1" file status=0
  while read -r file; do
    if ! git diff --exit-code "$tag" HEAD -- "$file" >/dev/null; then
      echo "::error file=$file::$file was released in $tag and has changed; add a new changeset instead (ADR-0254)"
      git diff "$tag" HEAD -- "$file" | head -40
      status=1
    fi
  done < <(git ls-tree -r --name-only "$tag" -- "$CHANGELOG" | grep '/changes/[^/]*\.sql$')
  return "$status"
}

test_release() {
  local tag="$1" newest="$2" key
  key="$(echo "$tag" | tr -c 'a-z0-9\n' '_')"
  echo "== Upgrade from $tag"

  released_files_unchanged "$tag"

  docker pull "$IMAGE:$tag" >/dev/null
  sql "CREATE DATABASE upgraded_$key"
  sql "CREATE DATABASE fresh_$key"

  run_image "$tag" "upgraded_$key"
  run_jar "upgraded_$key"
  run_jar "fresh_$key"

  schema "upgraded_$key" "$WORK/upgraded-$key.sql"
  schema "fresh_$key" "$WORK/fresh-$key.sql"
  if ! diff -u "$WORK/fresh-$key.sql" "$WORK/upgraded-$key.sql" >"$WORK/schema-$key.diff"; then
    echo "::error::The schema upgraded from $tag differs from a fresh install (--- fresh, +++ upgraded):"
    cat "$WORK/schema-$key.diff"
    return 1
  fi
  echo "The schema upgraded from $tag equals a fresh install."

  if [ "$newest" != "$tag" ]; then
    docker pull "$IMAGE:$newest" >/dev/null
  fi
  run_image "$newest" "upgraded_$key"
  echo "Release $newest runs on the schema upgraded from $tag."
}

main() {
  local tags oldest newest
  tags="$(baseline_tags)"
  if [ -z "$tags" ]; then
    echo "::notice::No baseline release exists yet (no release tag ships $SELF), so there is nothing to upgrade from."
    exit 0
  fi
  oldest="$(echo "$tags" | head -1)"
  newest="$(echo "$tags" | tail -1)"
  [ -f "$JAR" ] || { echo "::error::$JAR is not built (./mvnw -B -DskipTests package)"; exit 1; }

  start_postgres
  test_release "$oldest" "$newest"
  if [ "$newest" != "$oldest" ]; then
    test_release "$newest" "$newest"
  fi
}

main "$@"

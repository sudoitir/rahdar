#!/usr/bin/env bash
# Moves the PostgreSQL 18 of a Rahdar compose stack to 19, by dump and restore, and back again.
#
#   scripts/postgres-upgrade.sh COMPOSE_FILE[,OVERRIDE...] ENV_FILE              upgrade
#   scripts/postgres-upgrade.sh --rollback COMPOSE_FILE[,OVERRIDE...] ENV_FILE   return to the 18 the upgrade kept
#
# Rahdar is stopped while it runs. The 18 cluster is set aside inside the volume and never deleted; a failure or an
# interruption puts it back. POSTGRES_VERSION in ENV_FILE says which version the stack runs.
#
# What is done next is always read from the volume, never remembered, so a run that was killed can be finished by
# --rollback. PostgreSQL's image creates a new, empty database wherever it finds none, and Rahdar would start on it, so
# something always stands in the way: a marker where 18 was, and a guard while directories are moved.
#
# Portable bash 3.2: no mapfile, no ${v,,}, no sed -i, no readlink -f.
set -euo pipefail
# Messages of the clean-up go here: a signal can arrive while a command's own output is thrown away.
exec 3>&2

FROM=18
TO=19
KEPT="docker.before-$TO"

say() { echo "→ $*"; }
die() { echo "✗ $*" >&2; exit 1; }

rollback=false
if [ "${1:-}" = "--rollback" ]; then rollback=true; shift; fi
[ $# -eq 2 ] || { sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
files=()
IFS=, read -r -a names <<< "$1"
for f in "${names[@]}"; do
  [ -f "$f" ] || die "No such file: $f"
  files+=(-f "$f")
done
given=$1
env_file=$2
[ -f "$env_file" ] || die "No such file: $env_file"
env_given=$env_file
while [ -L "$env_file" ]; do
  link=$(readlink "$env_file")
  case $link in /*) env_file=$link ;; *) env_file="$(dirname "$env_file")/$link" ;; esac
done
# shellcheck disable=SC2016  # the literal text is looked for
grep -q 'postgres:${POSTGRES_VERSION' "${names[@]}" \
  || die "$given does not read POSTGRES_VERSION. Update it from the Rahdar release first."

# POSTGRES_VERSION from this shell would win over ENV_FILE, so it is only ever set per call.
unset POSTGRES_VERSION
dc() { docker compose --env-file "$env_file" "${files[@]}" "$@"; }
dc_on() { local v=$1; shift; POSTGRES_VERSION=$v docker compose --env-file "$env_file" "${files[@]}" "$@"; }
others() { dc config --services | grep -v '^postgres$'; }
psql_() { dc exec -T postgres psql -X -v ON_ERROR_STOP=1 -U "$db_user" -d "$db_name" -At "$@"; }

read_version() { grep '^POSTGRES_VERSION=' "$env_file" | tail -1 | cut -d= -f2 | tr -d "\"' \r" || true; }
set_version() {
  local tmp
  tmp=$(mktemp "$env_file.XXXXXX")
  # The copy keeps the file's mode, so secrets in it stay as private as they were.
  cp -p "$env_file" "$tmp"
  # awk ends the last line even when the file does not.
  awk '!/^POSTGRES_VERSION=/' "$env_file" > "$tmp"
  echo "POSTGRES_VERSION=$1" >> "$tmp"
  mv "$tmp" "$env_file"
}

lock="$env_file.upgrading"
if ! (set -C; echo $$ > "$lock") 2>/dev/null; then
  # The number may belong to another program by now, after a kill or a restart.
  if ps -p "$(cat "$lock")" -o args= 2>/dev/null | grep -q postgres-upgrade; then
    die "Another run is at work (process $(cat "$lock")). If that is not so, delete $lock."
  fi
  echo $$ > "$lock"
fi
trap 'rm -f "$lock"' EXIT

configured=$(read_version)
configured=${configured:-$FROM}

# The container that is there is only read. One is made only when there is none, to learn the volume's name.
container=$(dc ps -aq postgres | head -1)
if [ -z "$container" ]; then
  dc_on "$configured" create --no-recreate postgres >/dev/null 2>&1 || true
  container=$(dc ps -aq postgres | head -1)
fi
[ -n "$container" ] || die "Could not find or create the postgres container of $given"

# Every file any container of the stack was started with has to be named, or its settings would be lost on the way.
whole() { if [ -d "$(dirname "$1")" ]; then echo "$(cd "$(dirname "$1")" && pwd -P)/$(basename "$1")"; else echo "$1"; fi; }
mine=$(for f in "${names[@]}"; do whole "$f"; done)
missing=$(dc ps -aq | while read -r id; do
  docker inspect -f '{{index .Config.Labels "com.docker.compose.project.config_files"}}' "$id" | tr ',' '\n'
done | sort -u | while read -r f; do
  if [ -n "$f" ] && ! echo "$mine" | grep -Fxq "$(whole "$f")"; then echo "    $f"; fi
done)
[ -z "$missing" ] || die "This stack also uses compose files that were not named, and would lose their settings:
$missing
  Name all of its files, in the order you start it with, separated by commas."
volume=$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/var/lib/postgresql"}}{{.Name}}{{end}}{{end}}' "$container")
[ -n "$volume" ] || die "The postgres service keeps its data in no named volume; upgrade it by hand."

in_volume() { docker run --rm -v "$volume:/data" --entrypoint bash "postgres:$TO" -euc "cd /data; $1"; }

# Prints "OLD KEPT NEW DONE": whether each place holds a cluster, and whether 19 was compared with 18 and found the same.
look() {
  in_volume "for f in $FROM/docker/PG_VERSION $FROM/$KEPT/PG_VERSION $TO/docker/PG_VERSION $FROM/docker/COMPARED; do
    if [ -s \$f ]; then echo yes; else echo no; fi; done" | tr '\n' ' '
}

# The image creates no database while any */docker/PG_VERSION exists. A guard left by a power cut blocks nothing that
# already holds a cluster, and the next move takes it away.
GUARD="mkdir -p upgrading/docker; echo guard > upgrading/docker/PG_VERSION; sync"
UNGUARD="sync; rm -rf upgrading"

# Sets 18 aside and leaves the marker in its place.
SET_ASIDE="
  test -s $FROM/docker/PG_VERSION
  test ! -e $FROM/$KEPT
  test ! -e $TO/docker/PG_VERSION
  $GUARD
  if [ -d $TO/docker ]; then rmdir $TO/docker; fi
  mv -T $FROM/docker $FROM/$KEPT
  mkdir $FROM/docker
  echo 'PostgreSQL $FROM was set aside as $FROM/$KEPT by postgres-upgrade.sh. Run it with --rollback to return to it.' > $FROM/docker/README
  $UNGUARD"

# Puts 18 back in its place, which holds nothing but the marker.
PUT_BACK="
  test -s $FROM/$KEPT/PG_VERSION
  test ! -e $FROM/docker/PG_VERSION
  $GUARD
  if [ -d $FROM/docker ]; then
    rm -f $FROM/docker/README $FROM/docker/COMPARED
    rmdir $FROM/docker
  fi
  mv -T $FROM/$KEPT $FROM/docker
  $UNGUARD"

if $rollback; then
  seen=$(look) || die "Could not read the volume $volume."
  read -r old kept new compared <<< "$seen"
  if [ "$old" = yes ] && [ "$kept" = no ] && [ "$new" = no ] && [ "$configured" = "$TO" ]; then
    say "PostgreSQL $FROM is already back in place; finishing an earlier return."
  elif [ "$kept" = no ]; then
    die "This volume holds no PostgreSQL $FROM cluster kept by an upgrade. Nothing was changed."
  elif [ "$old" = yes ]; then
    die "The volume holds two PostgreSQL $FROM clusters: $FROM/docker, which the stack uses, and $FROM/$KEPT, set aside by an upgrade.
  Look at both before you remove either. Nothing was changed."
  else
    say "Going back to PostgreSQL $FROM. What Rahdar stored since the upgrade stays in the $TO cluster and is not carried over."
    dc stop >/dev/null 2>&1
    aside="docker.rolled-back-$(date +%Y%m%d%H%M%S)"
    in_volume "$GUARD; [ ! -d $TO/docker ] || rmdir $TO/docker 2>/dev/null || mv -T $TO/docker $TO/$aside; $PUT_BACK"
    [ "$new" = no ] || say "The $TO cluster is kept in the volume $volume as $TO/$aside."
  fi
  set_version "$FROM"
  dc up -d --wait --wait-timeout 300 || die "PostgreSQL $FROM is back in place, but the stack does not come up; see its logs."
  say "Running on PostgreSQL $FROM."
  exit 0
fi

docker pull -q "postgres:$TO" >/dev/null
seen=$(look) || die "Could not read the volume $volume."
read -r old kept new compared <<< "$seen"
if [ "$kept" = yes ] && [ "$new" = yes ] && [ "$compared" = yes ]; then
  [ "$configured" = "$TO" ] || { set_version "$TO"; dc up -d --wait --wait-timeout 300; }
  say "This stack is already on PostgreSQL $TO."
  exit 0
fi
[ "$kept" = no ] || die "An earlier upgrade was cut off. PostgreSQL $FROM is safe in the volume, in $FROM/$KEPT.
  Return to it with --rollback, and then upgrade again."
[ "$configured" = "$FROM" ] || die "$env_given has POSTGRES_VERSION=$configured, so there is nothing to upgrade from $FROM."
[ "$old" = yes ] || die "The volume $volume holds no PostgreSQL $FROM cluster."
[ "$new" = no ] || die "The volume already holds a PostgreSQL $TO cluster. Nothing was changed."

if [ "$(docker inspect -f '{{.State.Running}}' "$container")" != true ]; then
  dc up -d --wait --wait-timeout 120 postgres >/dev/null 2>&1 || die "PostgreSQL $FROM does not start; see its logs."
fi
db_user=$(dc exec -T postgres printenv POSTGRES_USER)
db_name=$(dc exec -T postgres printenv POSTGRES_DB)

# A release without commit_counter (ADR-0296) would lose track of which audit records its plugins have, once its server is a new one.
[ -n "$(psql_ -c "SELECT to_regclass('commit_counter')")" ] \
  || die "This Rahdar release cannot follow its audit trail to a new server. Nothing was changed.
  Set RAHDAR_IMAGE in $env_given to the newest release (https://github.com/sudoitir/rahdar/releases) and start it:
    docker compose --env-file $env_given ${files[*]} pull
    docker compose --env-file $env_given ${files[*]} up -d --wait
  Then run this again."

# A dump holds one database, without what belongs to the server.
extra=$(psql_ -c "SELECT 'role ' || rolname FROM pg_roles WHERE rolname !~ '^pg_' AND rolname <> current_user
  UNION ALL SELECT 'database ' || datname FROM pg_database WHERE NOT datistemplate AND datname NOT IN (current_database(), 'postgres')
  UNION ALL SELECT 'setting ' || array_to_string(setconfig, ', ') FROM pg_db_role_setting ORDER BY 1")
[ -z "$extra" ] || die "This server holds more than Rahdar's database, and a dump would leave it behind:
$extra
  Move it by hand (pg_dumpall), or remove it, and run this again. Nothing was changed."

size=$(psql_ -c 'SELECT pg_database_size(current_database()) / 1024')
free=$(dc exec -T postgres df -Pk /var/lib/postgresql | awk 'NR == 2 { print $4 }')
[ "$free" -gt $((size * 3 / 2)) ] || die "The database takes $((size / 1024)) MB and only $((free / 1024)) MB is free where Docker keeps it. $((size * 3 / 2048)) MB is needed."

finished=false
dump=""
# Docker's programs listen for Ctrl-C even when told to ignore it, so the clean-up runs them where the key does not reach.
apart() { set -m; "$@" < /dev/null & wait $!; }
undo() {
  code=$?
  # From here nothing may stop it half way: not a second signal, not a terminal that is gone.
  trap '' HUP INT TERM PIPE
  set +e
  if $finished; then
    [ "$code" -eq 0 ] || echo "✗ Stopped after the upgrade had finished. The stack is on PostgreSQL $TO; start it with docker compose up -d." >&3
    rm -f "$lock"; exit "$code"
  fi
  [ "$code" -ne 0 ] || code=1
  echo "✗ The upgrade stopped. Putting PostgreSQL $FROM back; this takes a minute." >&3
  if ! seen=$(apart look); then
    echo "  The volume $volume cannot be read, so nothing was started. When Docker works again, run this with --rollback." >&3
    rm -f "$lock"; exit "$code"
  fi
  read -r old kept new compared <<< "$seen"
  if [ "$kept" = yes ]; then
    apart dc stop >/dev/null 2>&1
    # The $TO cluster is this run's own: there was none when it began, and Rahdar has not run on it.
    if ! apart in_volume "$GUARD; rm -rf $TO/docker; $PUT_BACK" 2>&3; then
      echo "  Could not. PostgreSQL $FROM is safe in the volume $volume as $FROM/$KEPT; run this with --rollback." >&3
      rm -f "$lock"; exit "$code"
    fi
  fi
  [ "$(read_version)" != "$TO" ] || set_version "$FROM"
  if apart dc up -d --wait --wait-timeout 300 >/dev/null 2>&1; then
    echo "  Rahdar runs on PostgreSQL $FROM as before." >&3
  else
    echo "  PostgreSQL $FROM is in place; start the stack to see why it does not come up." >&3
  fi
  [ -z "$dump" ] || echo "  The dump is in $dump." >&3
  rm -f "$lock"
  exit "$code"
}
trap undo EXIT
# Without these, bash runs the exit trap with a status of 0 when a session drops.
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

say "Stopping Rahdar."
# shellcheck disable=SC2046  # one word per service
dc stop $(others) >/dev/null 2>&1
clients=$(psql_ -c "SELECT count(*) FROM pg_stat_activity WHERE backend_type = 'client backend' AND pid <> pg_backend_pid()")
[ "$clients" = 0 ] || die "$clients other connections are open on this database. Close them first, or what they write is lost."

# Every table with its exact number of rows, plugin schemas included.
count_rows() {
  psql_ -c "SELECT format('SELECT %L, count(*) FROM %I.%I;', n.nspname || '.' || c.relname, n.nspname, c.relname)
              FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
             WHERE c.relkind = 'r' AND n.nspname !~ '^pg_' AND n.nspname <> 'information_schema'
             ORDER BY 1" | psql_ -f -
}

dump="$(cd "$(dirname "$env_file")" && pwd)/rahdar-postgres-$FROM-$(date +%Y%m%d%H%M%S).dump"
say "Writing a dump to $dump"
before=$(count_rows)
(umask 077; dc exec -T postgres pg_dump -U "$db_user" -Fc "$db_name" > "$dump")
dc exec -T postgres pg_restore --list < "$dump" >/dev/null || die "The dump cannot be read back."

say "Restoring it into PostgreSQL $TO"
dc stop postgres >/dev/null 2>&1
in_volume "$SET_ASIDE"
dc_on "$TO" up -d --wait --wait-timeout 180 postgres >/dev/null 2>&1 || die "PostgreSQL $TO does not start."
dc exec -T postgres pg_restore -U "$db_user" -d "$db_name" --exit-on-error < "$dump"

after=$(count_rows)
if [ "$before" != "$after" ]; then
  diff <(echo "$before") <(echo "$after") >&2 || true
  die "The tables differ after the restore."
fi
psql_ -c 'ANALYZE' >/dev/null
say "$(echo "$after" | wc -l | tr -d ' ') tables, $(echo "$after" | awk -F'|' '{ s += $2 } END { print s + 0 }') rows: the same in both."

# Said in the volume first: from here on the $TO cluster is known to be whole, whatever happens next.
in_volume "echo 'PostgreSQL $TO holds the same rows.' > $FROM/docker/COMPARED; sync"
set_version "$TO"
finished=true
say "Starting Rahdar on PostgreSQL $TO"
undo_cmd="$0 --rollback $given $env_given"
dc up -d --wait --wait-timeout 300 || die "Rahdar does not start on PostgreSQL $TO. Go back with: $undo_cmd"

cat <<DONE
✓ Rahdar runs on PostgreSQL $TO.
  To go back:  $undo_cmd
               (what is stored from now on is not carried back)
  PostgreSQL $FROM is kept in the volume $volume as $FROM/$KEPT, and the dump in $dump.
  Each holds everything Rahdar stored. Delete them once you are sure of the upgrade; the guide says how.
DONE

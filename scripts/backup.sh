#!/usr/bin/env bash
# Writes one file with everything Rahdar stores: its own tables and every plugin's schema. Rahdar goes on running.
#
#   scripts/backup.sh COMPOSE_FILE ENV_FILE [FILE]     FILE: rahdar-<date>-<time>.dump here, unless given
#
# The key that opens the stored secrets (SECRET_KEY in ENV_FILE) is not in it. Keep a copy of the key somewhere else:
# a backup without its key brings back no broker password, and one stored beside its key protects nothing.
# Portable bash 3.2.
set -euo pipefail
die() { echo "✗ $*" >&2; exit 1; }
[ $# -ge 2 ] && [ $# -le 3 ] || { sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
[ -f "$1" ] || die "No such file: $1"
[ -f "$2" ] || die "No such file: $2"
compose=$1 env_file=$2 out=${3:-rahdar-$(date +%Y%m%d-%H%M%S).dump}
[ ! -e "$out" ] || die "$out is there already."
dc() { docker compose --env-file "$env_file" -f "$compose" "$@"; }

umask 077
trap 'rm -f "$out.part"' EXIT
# shellcheck disable=SC2016  # expanded in the container, which has the names
dc exec -T postgres sh -c 'exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$out.part" || die "The dump failed."
# Read back to its end: one that was cut short still has a whole table of contents.
dc exec -T postgres pg_restore -f /dev/null < "$out.part" || die "The dump cannot be read back."
dc exec -T postgres pg_restore --list < "$out.part" | grep 'TABLE DATA .* databasechangelog ' > /dev/null \
  || die "What was written is not a backup of Rahdar."
mv "$out.part" "$out"
echo "✓ $out ($(du -h "$out" | cut -f1 | tr -d ' ')). Keep SECRET_KEY of $env_file too, somewhere else."

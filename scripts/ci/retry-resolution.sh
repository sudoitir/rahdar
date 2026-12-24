#!/usr/bin/env bash
# Runs a Maven command and runs it again, at most three times in all, when it failed only because a download from
# Maven Central did not complete. The second attempt reads Google's mirror of Central, because Central keeps
# refusing an address it has throttled. The third goes back to Central, because the mirror is days behind and lacks a
# version that was just released. Any other failure (a test, the format check, the quality gate) ends the run at once,
# so a real failure is never retried into a pass.
#
#   scripts/ci/retry-resolution.sh ./mvnw -B verify
#
# Never wrap `deploy`: the mirror goes in as a settings file (-s), which replaces the one that holds the credentials.
#
# Portable bash 3.2: no mapfile, no ${v,,}.
set -u

attempts=3
pause="${RETRY_PAUSE_SECONDS:-15}"
mirror="$(cd "$(dirname "$0")/../.." && pwd)/.github/ci/maven-mirror.xml"
# Only Maven's own resolution errors count, and the wrapper's when it cannot fetch Maven itself: a test that fails on
# a reset connection must still fail.
pattern='^\[ERROR\].*(Could not transfer artifact|could not be resolved|Non-resolvable (import|parent) POM|Could not resolve (dependencies|artifact)|HTTP Status: (429|5[0-9][0-9])|status code: (429|5[0-9][0-9]))|^(wget|curl): Failed to fetch '
log=$(mktemp "${TMPDIR:-/tmp}/retry-resolution.XXXXXX")
trap 'rm -f "$log"' EXIT

n=1
while :; do
  if [ "$n" -ne 2 ]; then
    "$@" 2>&1 | tee "$log"
  else
    MVNW_REPOURL="https://maven-central.storage-download.googleapis.com/maven2" "$@" -s "$mirror" 2>&1 | tee "$log"
  fi
  code=${PIPESTATUS[0]}
  [ "$code" -eq 0 ] && exit 0
  if [ "$n" -ge "$attempts" ] || ! grep -Eq "$pattern" "$log"; then
    exit "$code"
  fi
  from=Central
  [ "$n" -eq 1 ] && from="the mirror"
  echo "::warning::attempt $n of $attempts failed on a download; trying again from $from in $pause seconds"
  # A failed lookup is cached as a .lastUpdated marker and would fail the next attempt the same way.
  find "$HOME/.m2/repository" -name '*.lastUpdated' -delete 2>/dev/null || true
  sleep "$pause"
  n=$((n + 1))
done

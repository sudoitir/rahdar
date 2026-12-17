#!/usr/bin/env bash
# Runs a command and runs it again, at most three times in all, when it failed only because a download from Maven
# Central did not complete. Any other failure (a test, the format check, the quality
# gate) ends the run at once, so a real failure is never retried into a pass.
#
#   scripts/ci/retry-resolution.sh ./mvnw -B verify
#
# Portable bash 3.2: no mapfile, no ${v,,}.
set -u

attempts=3
pattern='could not be resolved|Could not transfer artifact|Could not resolve dependencies|Could not resolve artifact|Connection reset|Connection timed out|Read timed out|Remote host terminated|Premature end of Content-Length|status: 5[0-9][0-9]|Received fatal alert'
log=$(mktemp "${TMPDIR:-/tmp}/retry-resolution.XXXXXX")
trap 'rm -f "$log"' EXIT

n=1
while :; do
  "$@" 2>&1 | tee "$log"
  code=${PIPESTATUS[0]}
  [ "$code" -eq 0 ] && exit 0
  if [ "$n" -ge "$attempts" ] || ! grep -Eq "$pattern" "$log"; then
    exit "$code"
  fi
  echo "::warning::attempt $n of $attempts failed on a download; trying again in $((n * 20)) seconds"
  # A failed lookup is cached as a .lastUpdated marker and would fail the next attempt the same way.
  find "$HOME/.m2/repository" -name '*.lastUpdated' -delete 2>/dev/null || true
  sleep $((n * 20))
  n=$((n + 1))
done

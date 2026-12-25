#!/usr/bin/env bash
#
# Breaking-change gate for the plugin API (ADR-0315): compares docs/plugin-api.txt, which PluginApiSurfaceTest
# writes, with the same file of the newest release. A line that is gone, or one more method to implement on a type
# that was already there, breaks a plugin built for that release. It passes only when Contract.API was raised since.
#
#   scripts/plugin-api-compat.sh [RELEASE]     RELEASE defaults to the newest release tag
#
# Needs the tags (fetch-depth: 0 in CI).
set -euo pipefail

FILE=docs/plugin-api.txt
CONTRACT=src/main/java/io/github/sudoitir/rahdar/kernel/plugin/Contract.java
TAB=$(printf '\t')

# Read the tags whole: with pipefail, a reader that stops early would fail the pipeline.
tags=$(git tag -l | grep -E '^[0-9]{4}\.[0-9]{2}\.[0-9]+$' | sort -t. -k1,1n -k2,2n -k3,3n) || true
RELEASE=${1:-$(tail -n 1 <<<"$tags")}
[ -n "$RELEASE" ] || { echo "::error::no release tag here (fetch the tags)" >&2; exit 2; }

dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
if ! git show "$RELEASE:$FILE" > "$dir/base" 2>/dev/null; then
  git rev-parse -q --verify "$RELEASE^{commit}" >/dev/null || { echo "::error::no release $RELEASE (fetch the tags)" >&2; exit 2; }
  echo "Release $RELEASE has no $FILE yet: nothing to compare."
  exit 0
fi

LC_ALL=C sort "$dir/base" > "$dir/old"
LC_ALL=C sort "$FILE" > "$dir/new"
# A method that no longer has to be implemented breaks nobody.
LC_ALL=C comm -23 "$dir/old" "$dir/new" | grep -v "${TAB}must implement " > "$dir/gone" || true
cut -f1 "$dir/old" | LC_ALL=C sort -u > "$dir/types"
LC_ALL=C comm -13 "$dir/old" "$dir/new" \
  | awk -F"$TAB" 'NR == FNR { known[$1] = 1; next } ($1 in known) && $2 ~ /^must implement /' "$dir/types" - > "$dir/owed"

if [ ! -s "$dir/gone" ] && [ ! -s "$dir/owed" ]; then
  echo "The plugin API of $RELEASE is intact."
  exit 0
fi
[ ! -s "$dir/gone" ] || { echo "Gone or changed since $RELEASE:"; sed 's/^/  - /' "$dir/gone"; }
[ ! -s "$dir/owed" ] || { echo "New methods an existing implementation lacks:"; sed 's/^/  + /' "$dir/owed"; }

api() { sed -n 's/.* int API = \([0-9]*\);.*/\1/p'; }
before=$(git show "$RELEASE:$CONTRACT" | api)
before=${before:-1} # a release from before the number
now=$(api < "$CONTRACT")
if [ "$now" -gt "$before" ]; then
  echo "Plugin API $before -> $now: a deliberate break."
  exit 0
fi
echo "::error::the plugin API breaks plugins built for $RELEASE. Keep the old member, give a new method a default, or raise Contract.API." >&2
exit 1

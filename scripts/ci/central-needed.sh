#!/usr/bin/env bash
# Whether a release's artifact has to go to Maven Central, for publish-central.yml. Run it in a full clone with tags.
#
#   scripts/ci/central-needed.sh <artifact> <version> <path>...
#
# Writes publish=true or publish=false, and last=<newest version on Central, may be empty>, to $GITHUB_OUTPUT.
# Nothing is published when Central already serves this version (a run that timed out while Central was publishing,
# then ran again: a version cannot be uploaded twice, and jars built again are not the bytes it serves), or when
# none of the paths changed since the newest version there.
#
# Portable bash 3.2.
set -euo pipefail

artifact="$1" version="$2"
shift 2
base="${CENTRAL_BASE:-https://repo1.maven.org/maven2/io/github/sudoitir}/$artifact"
output="${GITHUB_OUTPUT:-/dev/stdout}"
body=$(mktemp "${TMPDIR:-/tmp}/central-needed.XXXXXX")
trap 'rm -f "$body"' EXIT

# get <url>: 0 when Central serves it, 1 when it answers 404. Anything else ends the run: not knowing is not "absent".
get() {
  local status
  status=$(curl -sS --retry 5 --retry-delay 5 -o "$body" -w '%{http_code}' "$1") || status="no answer"
  case "$status" in
    200) return 0 ;;
    404) return 1 ;;
    *) echo "::error::$1: $status"; exit 1 ;;
  esac
}

last=""
if get "$base/maven-metadata.xml"; then
  last=$(sed -n 's:.*<release>\(.*\)</release>.*:\1:p' "$body")
fi

if get "$base/$version/$artifact-$version.pom"; then
  echo "::warning::$artifact $version is already on Central: nothing to publish or attest."
  publish=false
elif [ -n "$last" ] && git rev-parse -q --verify "refs/tags/$last" >/dev/null \
  && git diff --quiet "$last" "$version" -- "$@"; then
  echo "$artifact is unchanged since $last on Central: nothing to publish."
  publish=false
else
  echo "$artifact changed since ${last:-nothing on Central}: publishing $version."
  publish=true
fi
{
  echo "publish=$publish"
  echo "last=$last"
} >> "$output"

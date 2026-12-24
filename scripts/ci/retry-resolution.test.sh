#!/usr/bin/env bash
# retry-resolution.sh retries a download that failed, from the mirror, and nothing else. No Maven and no network: a
# fake command plays each failure and counts its calls.
set -u

here="$(cd "$(dirname "$0")" && pwd)"
work=$(mktemp -d "${TMPDIR:-/tmp}/retry-resolution-test.XXXXXX")
trap 'rm -rf "$work"' EXIT
export RETRY_PAUSE_SECONDS=0 HOME="$work"
failed=0

# play <file of the failure's output> <attempt that succeeds, 0 for none>
cat > "$work/maven" <<'FAKE'
#!/usr/bin/env bash
echo "$*" >> "$CALLS"
n=$(wc -l < "$CALLS" | tr -d ' ')
if [ "$n" = "$2" ]; then echo "BUILD SUCCESS"; exit 0; fi
cat "$1"
exit 7
FAKE
chmod +x "$work/maven"

# check <name> <output> <attempt that succeeds> <expected exit> <expected calls>
check() {
  export CALLS="$work/calls"
  : > "$CALLS"
  printf '%s\n' "$2" > "$work/output"
  "$here/retry-resolution.sh" "$work/maven" "$work/output" "$3" > "$work/log" 2>&1
  local code=$? calls
  calls=$(wc -l < "$CALLS" | tr -d ' ')
  if [ "$code" != "$4" ] || [ "$calls" != "$5" ]; then
    echo "FAIL $1: exit $code after $calls calls, expected exit $4 after $5"
    failed=1
  else
    echo "ok   $1: exit $code after $calls calls"
  fi
}

throttled='[ERROR] Failed to execute goal on project rahdar: Could not transfer artifact org.a:b:jar:1 from/to central (https://repo.maven.apache.org/maven2): status code: 429, reason phrase: Too Many Requests (429)'
missing='[ERROR] Plugin com.a:b:2.0.2 or one of its dependencies could not be resolved:'
wrapper='curl: Failed to fetch https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.16/apache-maven-3.9.16-bin.zip'
test_failure='[ERROR] Tests run: 1, Failures: 1 -- in a.BTest
java.io.IOException: status code: 429, Could not transfer artifact'

check "a throttled download that then works" "$throttled" 2 0 2
if ! tail -1 "$work/calls" | grep -q -- '-s .*/.github/ci/maven-mirror.xml$' || head -1 "$work/calls" | grep -q -- ' -s '; then
  echo "FAIL the mirror is for the second attempt, not the first"
  failed=1
fi
check "a throttled download that never works" "$throttled" 0 7 3
check "a new version the mirror does not have yet" "$missing" 3 0 3
if [ "$(grep -c -- ' -s ' "$work/calls")" != 1 ] || tail -1 "$work/calls" | grep -q -- ' -s '; then
  echo "FAIL the third attempt goes back to Central"
  failed=1
fi
check "an artifact Central says it does not have" "$missing" 3 0 3
check "Maven itself could not be fetched" "$wrapper" 2 0 2
check "a failing test, even one that mentions a 429" "$test_failure" 2 7 1
exit "$failed"

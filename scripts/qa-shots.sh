#!/usr/bin/env bash
# Captures the estate Dashboard sweep and the README and site screenshots from an isolated QA stack with the
# demo's brokers and traffic, once more with one Kafka broker stopped, then packs them and, given a destination,
# copies the archive there with scp. Runs on macOS (bash 3.2) and Linux; needs Docker, just and Node.
#
#   scripts/qa-shots.sh [user@host:/path/]
#
# Environment: QA_NAME (default shots), QA_PORT (18480), TRAFFIC_MINUTES (5), LABEL (shots-<date>),
# QA_REBUILD=1 to build the image again (by default the image an earlier run built is reused), KEEP=1 to leave the
# stack running at the end, SKIP_SWEEP=1 (with the LABEL of the run that swept) to take only the shots. A run that fails leaves the stack up, and the next run carries on from it.
set -euo pipefail

dest=${1:-}
name=${QA_NAME:-shots}
port=${QA_PORT:-18480}
label=${LABEL:-shots-$(date +%Y%m%d-%H%M)}
root=$(cd "$(dirname "$0")/.." && pwd)
out="$root/web/.shots/$label"
cd "$root"

[ -d web/node_modules ] || npm --prefix web ci --no-audit --no-fund
(cd web && npx playwright install chromium)

# A stack an earlier run left up, seeded and signed in, is used as it is.
health=$(docker inspect -f '{{.State.Health.Status}}' "rahdar-qa-$name-rahdar-1" 2>/dev/null || true)
if [ "$health" = healthy ] && [ -f web/.sweep/auth/admin.json ]; then
  echo "→ using the running stack rahdar-qa-$name"
else
  if [ -z "${QA_REBUILD:-}" ]; then export QA_NO_BUILD=1; fi
  TRAFFIC_MINUTES=${TRAFFIC_MINUTES:-5} just qa-up "$name" "$port" demo
fi
export RAHDAR="http://127.0.0.1:$port"

# The Dashboard (area shell) and the estate's pages, in every state, at every desktop width and a tablet, light and dark, with axe and the layout checks.
if [ -z "${SKIP_SWEEP:-}" ]; then
  npm --prefix web run sweep -- --label "$label" --only "${SWEEP_ONLY:-shell,estate}" --widths 1920,1440,1280,1024 \
    || echo "the sweep reported failures: see $out/sweep/report.json"
fi

node --experimental-strip-types web/scripts/readme-shots.ts --set readme --out "$out"
node --experimental-strip-types web/scripts/readme-shots.ts --set home --out "$out"

# One broker down: the Dashboard should name it, never show it as zero.
docker compose -p "rahdar-qa-$name" stop kafka-2
sleep 90
node --experimental-strip-types web/scripts/readme-shots.ts --set readme --only dashboard,dashboard-clusters \
  --out "$out/broker-stopped"
docker compose -p "rahdar-qa-$name" start kafka-2

mkdir -p "$out/sweep"
if [ -d "web/.sweep/$label" ]; then cp -R "web/.sweep/$label/." "$out/sweep/"; fi
tar -czf "web/.shots/$label.tgz" -C web/.shots "$label"
echo "packed web/.shots/$label.tgz"
if [ -n "$dest" ]; then
  scp "web/.shots/$label.tgz" "$dest"
  echo "copied to $dest"
fi
if [ -z "${KEEP:-}" ]; then just qa-down "$name"; fi

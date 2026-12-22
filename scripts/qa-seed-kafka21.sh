#!/usr/bin/env bash
#
# Register the Kafka 2.1 cluster that compose.qa-kafka21.yaml starts, as KAFKA21_NAME of lib/estate.sh, and give it two topics, for the
# sweep of what an old cluster shows. Everything goes through Rahdar's own API; nothing reaches ZooKeeper.
#
# Idempotent by name. Needs what `just qa-up` exports: RAHDAR, ADMIN_PASSWORD, ADMIN_TOTP_SECRET.
set -euo pipefail

RAHDAR=${RAHDAR:?set RAHDAR to the isolated stack, e.g. http://127.0.0.1:18080}
ADMIN_USER=${ADMIN_USER:-admin}
ADMIN_PASSWORD=${ADMIN_PASSWORD:?set ADMIN_PASSWORD to the admin password}
ADMIN_TOTP_SECRET=${ADMIN_TOTP_SECRET:-}

COOKIES=$(mktemp)
trap 'rm -f "$COOKIES"' EXIT

# shellcheck source=lib/estate.sh
. "$(dirname "${BASH_SOURCE[0]}")/lib/estate.sh"
# shellcheck source=lib/signin.sh
. "$(dirname "${BASH_SOURCE[0]}")/lib/signin.sh"
rahdar_sign_in "" || exit 1

legacy=$(register_cluster "$KAFKA21_NAME" '{
  "system": "kafka",
  "name": "'"$KAFKA21_NAME"'",
  "description": "Orders and payments of the southern stores, on Kafka 2.1 until it is migrated",
  "connection": {"system": "kafka", "bootstrapServers": ["kafka-21:9092"], "securityProtocol": "PLAINTEXT"}
}') || exit 1
echo "registered: $legacy"

# A topic is made through Rahdar: preview, then apply with the preview's etag.
for topic in orders payments; do
  etag=$(api POST "/clusters/$legacy/kafka/topics:create-preview" \
    -d "{\"name\": \"$topic\", \"partitions\": 3, \"replicationFactor\": 1, \"settings\": {}}" \
    | python3 -c 'import json, sys; print(json.load(sys.stdin).get("etag", ""))')
  api POST "/clusters/$legacy/kafka/topics:create" \
    -d "{\"name\": \"$topic\", \"partitions\": 3, \"replicationFactor\": 1, \"settings\": {}, \"etag\": \"$etag\"}" \
    -o /dev/null -w "  topic $topic: HTTP %{http_code}\n" || true
done

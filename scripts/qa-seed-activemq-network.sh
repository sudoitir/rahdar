#!/usr/bin/env bash
#
# Register the two ActiveMQ Classic brokers that compose.qa-activemq-network.yaml starts, joined by a network of
# brokers, as one cluster (ACTIVEMQ_NETWORK_NAME of lib/estate.sh) with no shared store declared, and give it queues, a topic, messages
# and two dead-lettered messages. Queues, topic and messages go through Rahdar's own API; the dead letters are made
# with the broker's Jolokia, because Rahdar's send cannot set an expiry.
#
# Idempotent by name. Needs what `just qa-up` exports: COMPOSE, RAHDAR, ADMIN_PASSWORD, ADMIN_TOTP_SECRET.
set -euo pipefail

COMPOSE=${COMPOSE:?set COMPOSE to the docker compose command of the stack}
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

cluster=$(register_cluster "$ACTIVEMQ_NETWORK_NAME" '{
  "system": "activemq",
  "name": "'"$ACTIVEMQ_NETWORK_NAME"'",
  "description": "Store and warehouse messaging: two brokers joined by a network connector",
  "connection": {
    "system": "activemq",
    "nodes": [
      {"name": "broker-a", "openwireUrl": "tcp://activemq-net-a:61616", "jolokiaUrl": "http://activemq-net-a:8161/api/jolokia"},
      {"name": "broker-b", "openwireUrl": "tcp://activemq-net-b:61616", "jolokiaUrl": "http://activemq-net-b:8161/api/jolokia"}
    ],
    "credentials": {"username": "admin", "password": "admin"}
  }
}') || exit 1
echo "registered: $cluster"

# create LABEL PATH BODY: a name that exists already (409) is fine.
create() {
  local code
  code=$(api POST "$2" -d "$3" -o /dev/null -w '%{http_code}') || code=000
  case $code in
    2??) echo "  created: $1" ;;
    409) echo "  exists: $1" ;;
    *) echo "  HTTP $code: $1" >&2 ;;
  esac
}

create "queue rd.qa.queue.a" "/clusters/$cluster/subscriptions" '{"kind":"activemq.queue","name":"rd.qa.queue.a"}'
create "queue rd.qa.queue.b" "/clusters/$cluster/subscriptions" '{"kind":"activemq.queue","name":"rd.qa.queue.b"}'
create "topic rd.qa.topic" "/clusters/$cluster/destinations" '{"kind":"activemq.topic","name":"rd.qa.topic"}'

# Messages are added only to an empty queue, so a rerun does not pile up.
backlog=$(api GET "/clusters/$cluster/subscriptions?size=500" | python3 -c 'import json, sys
print(next((s.get("backlog", s.get("messages", 0)) or 0 for s in json.load(sys.stdin)["data"] if s["name"] == "rd.qa.queue.a"), 0))' 2>/dev/null || echo 0)
if [ "${backlog:-0}" = 0 ]; then
  for n in 1 2 3; do
    api POST "/clusters/$cluster/resources/activemq.queue/rd.qa.queue.a/messages" -o /dev/null -w "  message $n: HTTP %{http_code}\n" \
      -d "{\"kind\":\"TEXT\",\"durable\":true,\"body\":\"{\\\"n\\\":$n}\"}" || true
  done
fi

# Two dead letters: put messages on rd.qa.dlq with the broker's own Jolokia, then move them to ActiveMQ.DLQ. The broker
# image has no curl or wget, so bash speaks HTTP itself, with the Basic credentials admin:admin.
jolokia() {
  $COMPOSE exec -T activemq-net-a bash -c 'exec 3<>/dev/tcp/localhost/8161 \
    && printf "GET /api/jolokia/%s HTTP/1.0\r\nOrigin: http://localhost:8161\r\nAuthorization: Basic %s\r\n\r\n" "$1" "$(printf admin:admin | base64)" >&3 \
    && cat <&3' _ "$1"
}
broker='org.apache.activemq:type=Broker,brokerName=broker-a'
queue="$broker,destinationType=Queue,destinationName=rd.qa.dlq"
dlq_depth=$(jolokia "read/$broker,destinationType=Queue,destinationName=ActiveMQ.DLQ/QueueSize" \
  | python3 -c 'import json, sys; print(json.loads(sys.stdin.read().split("\r\n\r\n", 1)[1]).get("value", 0))' 2>/dev/null || echo 0)
if [ "${dlq_depth:-0}" = 0 ]; then
  jolokia "exec/$broker/addQueue/rd.qa.dlq" >/dev/null
  for n in 1 2; do
    jolokia "exec/$queue/sendTextMessage(java.lang.String,java.lang.String,java.lang.String)/dead-letter-$n/admin/admin" >/dev/null
  done
  jolokia "exec/$queue/moveMatchingMessagesTo(java.lang.String,java.lang.String)/1=1/ActiveMQ.DLQ" >/dev/null
  echo "  two messages dead-lettered"
else
  echo "  ActiveMQ.DLQ holds messages already"
fi

# shellcheck shell=bash
#
# Seeds a Kafka cluster with the states a demo or a screenshot sweep needs, using the Kafka image's own tools.
# Sourced by demo-seed.sh and qa-seed.sh; needs `say`, `api` (lib/signin.sh) and $COMPOSE, the docker compose
# invocation of the stack. Bash 3.2: no mapfile, no associative arrays, no ${x,,}.
#
# The stack has either the demo's three brokers (kafka-1 to kafka-3) or the dev stack's single `kafka`
# (which also answers to kafka-1), and the seed adapts: the replication factor is the number of brokers.

# shellcheck source=estate.sh
. "$(dirname "${BASH_SOURCE[0]}")/estate.sh"

# Sets KAFKA_BOOTSTRAP (as Rahdar reaches the brokers), KAFKA_RF and the services the seed's tools run in.
kafka_init() {
  if grep -qx kafka-1 <<<"$($COMPOSE config --services 2>/dev/null || true)"; then
    KAFKA_BOOTSTRAP=kafka-1:9092,kafka-2:9092,kafka-3:9092
    KAFKA_RF=3
    KAFKA_A=kafka-1 KAFKA_B=kafka-2 KAFKA_C=kafka-3
  else
    KAFKA_BOOTSTRAP=kafka:9092
    KAFKA_RF=1
    KAFKA_A=kafka KAFKA_B=kafka KAFKA_C=kafka
  fi
  # Each client JVM is small: a dozen of them would not fit in a laptop's Docker VM at the broker's heap.
  KAFKA_JVM=(-e 'KAFKA_HEAP_OPTS=-Xms16m -Xmx128m')
}

kafka() { # tool args…, run in the first broker
  local tool=$1; shift
  $COMPOSE exec -T "${KAFKA_JVM[@]}" "$KAFKA_A" "/opt/kafka/bin/$tool" "$@"
}

# Registers the cluster as KAFKA_NAME through Rahdar's API, replacing a previous registration of that name.
kafka_register() {
  local servers
  servers=$(printf '%s' "$KAFKA_BOOTSTRAP" | python3 -c 'import json,sys; print(json.dumps(sys.stdin.read().split(",")))')
  # A schema registry when the stack has one (compose.qa-registry.yaml). Without it the cluster registers with
  # none, which is the no-registry state the sweep captures.
  local registry=''
  if grep -qx apicurio <<<"$($COMPOSE config --services 2>/dev/null || true)"; then
    registry=', "registryKind": "confluent", "registryUrl": "http://apicurio:8080/apis/ccompat/v7"'
  fi
  # A Connect worker when the stack has one (compose.qa-connect.yaml): the Connectors screens need its endpoint.
  if grep -qx connect <<<"$($COMPOSE config --services 2>/dev/null || true)"; then
    registry="$registry, \"connectUrl\": \"http://connect:8083\""
  fi
  kafka_cluster=$(register_cluster "$KAFKA_NAME" "{
    \"system\": \"kafka\",
    \"name\": \"$KAFKA_NAME\",
    \"description\": \"Order, payment and inventory events of the shop\",
    \"connection\": {\"system\": \"kafka\", \"bootstrapServers\": $servers, \"securityProtocol\": \"PLAINTEXT\"$registry}
  }") || return 1
  echo "registered: $kafka_cluster"
}

kafka_quota() { # kafka-configs.sh arguments after the bootstrap server
  kafka kafka-configs.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --alter "$@" >/dev/null 2>&1 || echo "  quota not set: $*" >&2
}

kafka_produce() { # topic records throughput
  kafka kafka-producer-perf-test.sh --topic "$1" --num-records "$2" --record-size 256 --throughput "$3" \
    --producer-props "bootstrap.servers=$KAFKA_BOOTSTRAP" >/dev/null 2>&1 || true
}

# Orders as a shop writes them, keyed by their id: records, then how many a second (0 for all at once).
kafka_orders() { # records throughput
  python3 -c '
import json, random, sys, time
count, rate = int(sys.argv[1]), float(sys.argv[2])
first = int(time.time() * 10) % 900000 + 100000
for i in range(count):
    order = first + random.randint(0, i // 4 + 1)
    print("order-%d\t%s" % (order, json.dumps({
        "orderId": order,
        "customer": random.choice(["acme", "globex", "initech", "umbrella", "hooli"]),
        "status": random.choice(["PLACED", "PAID", "PACKED", "SHIPPED"]),
        "items": [{"sku": random.choice(["SKU-1042", "SKU-2210", "SKU-3307", "SKU-4815"]), "quantity": random.randint(1, 6)}],
        "total": round(random.uniform(12, 480), 2),
        "currency": "EUR",
    })), flush=rate > 0)
    if rate:
        time.sleep(1 / rate)
' "$1" "$2" | kafka kafka-console-producer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --topic orders \
    --property parse.key=true >/dev/null 2>&1 || true
}

# One transaction left open. The perf test opens a transaction and holds it for an hour; killing the client
# in mid-transaction leaves it ongoing, holding back every reader of payments that reads only committed
# records, until the broker times it out (the producer asks for the broker's 15 minute maximum, or
# KAFKA_TXN_TIMEOUT_MS: the QA stack sets one minute and a stuck coordinator that never aborts it). Run again
# before that. Nothing here is a Java program: it is the image's own tool.
open_hanging_transaction() {
  $COMPOSE exec -T "${KAFKA_JVM[@]}" "$KAFKA_B" sh -c "/opt/kafka/bin/kafka-producer-perf-test.sh --topic payments \
    --num-records 1000000 --record-size 128 --throughput 20 --transactional-id payments-settlement \
    --transaction-duration-ms 3600000 \
    --producer-props bootstrap.servers=$KAFKA_BOOTSTRAP transaction.timeout.ms=${KAFKA_TXN_TIMEOUT_MS:-900000} >/dev/null 2>&1 & \
    pid=\$!; sleep 25; kill -9 \$pid" >/dev/null 2>&1 || echo "  the open transaction could not be started" >&2
}

kafka_topic() { # name partitions [--config key=value …]
  local name=$1 partitions=$2; shift 2
  kafka kafka-topics.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --create --if-not-exists \
    --topic "$name" --partitions "$partitions" --replication-factor "$KAFKA_RF" "$@" >/dev/null 2>&1 \
    || echo "  topic $name: not created" >&2
}

# Share groups, topics, access rules, records, the consumer groups and the open transaction.
kafka_seed_data() {
  say "preparing Kafka: share groups, topics, access rules"
  # Share groups are a cluster feature that has to be finalised; 2 adds dead-lettering to 1, so ask for the
  # higher and fall back. A cluster that supports neither simply has no share group below.
  kafka kafka-features.sh --bootstrap-server "$KAFKA_BOOTSTRAP" upgrade --feature share.version=2 >/dev/null 2>&1 \
    || kafka kafka-features.sh --bootstrap-server "$KAFKA_BOOTSTRAP" upgrade --feature share.version=1 >/dev/null 2>&1 \
    || echo "  share.version could not be finalised: no share group will be seeded" >&2

  kafka_topic orders 6
  kafka_topic payments 3
  kafka_topic inventory 3
  kafka_topic audit-log 1 --config retention.ms=86400000
  # The compacted one: keyed state, where only the last value of a key survives compaction.
  kafka_topic customer-state 3 --config cleanup.policy=compact --config min.cleanable.dirty.ratio=0.1 --config segment.ms=60000
  kafka_topic orders.dlq 1

  # Who may do what: a reader of orders, and a writer that is turned away from payments.
  kafka kafka-acls.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --add --allow-principal User:billing-service \
    --operation Read --operation Describe --topic orders --group billing >/dev/null 2>&1 || true
  kafka kafka-acls.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --add --allow-principal User:order-service \
    --operation Write --topic orders >/dev/null 2>&1 || true
  kafka kafka-acls.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --add --deny-principal User:contractor \
    --operation Write --topic payments >/dev/null 2>&1 || true

  # Client quotas: one user, one client id, a user with a client id, the default for users, and an address.
  kafka_quota --entity-type users --entity-name app --add-config 'producer_byte_rate=1048576,consumer_byte_rate=2097152'
  kafka_quota --entity-type clients --entity-name loader --add-config 'producer_byte_rate=524288,request_percentage=25'
  kafka_quota --entity-type users --entity-name app --entity-type clients --entity-name reporting \
    --add-config 'consumer_byte_rate=262144'
  kafka_quota --entity-type users --entity-default --add-config 'producer_byte_rate=10485760'
  kafka_quota --entity-type ips --entity-name 10.1.2.3 --add-config 'connection_creation_rate=20'

  say "producing Kafka records, keyed state and tombstones"
  kafka_orders 3000 0
  kafka_produce payments 1500 600
  kafka_produce inventory 800 400
  # Keys written more than once, so compaction has something to remove; a key with no value is a tombstone.
  # The null marker is a console-producer option of recent releases: where it is missing the tombstones are skipped.
  local round
  for round in 1 2 3; do
    printf 'c1:{"tier":"bronze","round":%s}\nc2:{"tier":"silver","round":%s}\nc3:{"tier":"gold","round":%s}\nc4:{"tier":"gold","round":%s}\n' \
      "$round" "$round" "$round" "$round" \
      | kafka kafka-console-producer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --topic customer-state \
          --property parse.key=true --property key.separator=: >/dev/null 2>&1 || true
  done
  printf 'c4:NULL\n' | kafka kafka-console-producer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --topic customer-state \
    --property parse.key=true --property key.separator=: --property null.marker=NULL >/dev/null 2>&1 || true

  say "starting the consumer groups"
  # billing keeps up and stays connected, so it has members and a lag near zero.
  $COMPOSE exec -d "${KAFKA_JVM[@]}" "$KAFKA_B" /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" \
    --topic orders --group billing --from-beginning >/dev/null 2>&1 || true
  # analytics read two hundred records and left: an empty group far behind, which is the one to reset.
  kafka kafka-console-consumer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --topic orders --group analytics \
    --from-beginning --max-messages 200 --timeout-ms 30000 >/dev/null 2>&1 || true
  # reporting read everything on payments once and left, so it is empty with a lag that grows with the traffic.
  kafka kafka-console-consumer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --topic payments --group reporting \
    --from-beginning --timeout-ms 15000 >/dev/null 2>&1 || true
  # state-reader reads the compacted topic with its tombstone, so a subscription exists to browse it by.
  kafka kafka-console-consumer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --topic customer-state --group state-reader \
    --from-beginning --timeout-ms 15000 >/dev/null 2>&1 || true
  # A share group: its members share the records of orders without owning partitions. Skipped where the image
  # has no share consumer or the feature could not be finalised.
  $COMPOSE exec -d "${KAFKA_JVM[@]}" "$KAFKA_C" /opt/kafka/bin/kafka-console-share-consumer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" \
    --topic orders --group fulfilment >/dev/null 2>&1 || echo "  no share consumer in this image: no share group" >&2

  say "leaving one transaction open"
  open_hanging_transaction
  hanging_at=$(date +%s)
}

# What only a sweep wants: names and lag built to break a layout. A 200-character group and topic, and a group
# that is a million records behind.
kafka_seed_long() {
  local group topic
  group="qa.$(printf 'consumer-group-segment-%02d.' $(seq 1 8))terminal"
  topic="qa.$(printf 'topic-segment-%02d.' $(seq 1 8))terminal"
  say "building long Kafka names"
  kafka_topic "$topic" 12
  kafka_produce "$topic" 5000 1000
  kafka kafka-console-consumer.sh --bootstrap-server "$KAFKA_BOOTSTRAP" --topic "$topic" --group "$group" \
    --from-beginning --max-messages 50 --timeout-ms 20000 >/dev/null 2>&1 || true
}


# Schemas, for the registry screens: three types, a second version of one subject so there is a version list,
# a compatibility level, and the binding the browse screen decodes orders by. Registered through Rahdar's own
# API, so a stack whose cluster has no registry seeds nothing and says so.
kafka_seed_schemas() {
  local cluster base body
  cluster=$(find_id /clusters name "$KAFKA_NAME")
  if [ -z "$cluster" ]; then
    echo "  no Kafka cluster to seed schemas into" >&2
    return 0
  fi
  base="/clusters/$cluster/kafka/schemas"
  if ! api GET "$base?q=" | grep -q '"data"'; then
    echo "  the cluster has no schema registry: nothing to seed" >&2
    return 0
  fi
  say "registering schemas"

  # register SUBJECT TYPE JSON-SCHEMA: preview to take the etag, then apply it, as the screen does. The apply
  # refuses without an etag, so a one-call seed would write nothing and report success anyway.
  register() {
    local etag
    etag=$(printf '%s' "$3" | python3 -c 'import json,sys; print(json.dumps({"subject":sys.argv[1],"type":sys.argv[2],"schema":sys.stdin.read()}))' "$1" "$2" \
      | api POST "$base:register-preview" -d @- \
      | python3 -c 'import json,sys; print(json.load(sys.stdin)["etag"])' 2>/dev/null)
    if [ -z "$etag" ]; then
      echo "  schema $1: no preview, nothing registered" >&2
      return 0
    fi
    body=$(printf '%s' "$3" | python3 -c 'import json,sys; print(json.dumps({"subject":sys.argv[1],"type":sys.argv[2],"schema":sys.stdin.read(),"etag":sys.argv[3]}))' "$1" "$2" "$etag")
    if api POST "$base:register" -d "$body" | grep -q '"version"'; then
      echo "  schema $1"
    else
      echo "  schema $1: the apply was refused" >&2
    fi
  }

  local order='{"type":"record","name":"Order","fields":[{"name":"id","type":"string"},{"name":"total","type":"double"}]}'
  local orderV2='{"type":"record","name":"Order","fields":[{"name":"id","type":"string"},{"name":"total","type":"double"},{"name":"currency","type":"string","default":"EUR"}]}'
  # A PROTOBUF subject is .proto source, not a JSON schema: the registry compiles it.
  local payment='syntax = "proto3"; message Payment { string id = 1; double amount = 2; bool settled = 3; }'
  local state='{"type":"object","properties":{"account":{"type":"string"},"balance":{"type":"number"}},"required":["account"]}'

  register orders-value AVRO "$order"
  register orders-value AVRO "$orderV2"
  register payments-value PROTOBUF "$payment"
  register customer-state-value JSON "$state"

  # Forward compatibility on one subject, so a subject page shows a level that was chosen rather than the default.
  # It is a preview and an apply too, for the same reason.
  etag=$(api POST "$base/orders-value:compatibility-preview" -d '{"level":"FORWARD"}' \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)["etag"])' 2>/dev/null)
  if [ -n "$etag" ]; then
    api POST "$base/orders-value:compatibility" -d "{\"level\":\"FORWARD\",\"etag\":\"$etag\"}" >/dev/null \
      || echo "  no compatibility level on orders-value" >&2
  fi
  # The binding a browsed orders record is decoded by: preview, then apply with its etag.
  etag=$(api POST "$base/bindings:preview" -d '{"topic":"orders","side":"value","serde":"avro"}' \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)["etag"])' 2>/dev/null)
  if [ -n "$etag" ]; then
    api PUT "$base/bindings" -d "{\"topic\":\"orders\",\"side\":\"value\",\"serde\":\"avro\",\"etag\":\"$etag\"}" >/dev/null \
      || echo "  no binding for orders" >&2
  fi
}


# Connectors, for the Connect screens: a running sink with a secret, a running source, a paused source and a sink whose
# task fails at once. Created through Rahdar's own API, a preview first and then the apply with its etag, as the screen
# does. A stack with no Connect worker seeds nothing and says so.
kafka_seed_connect() {
  local cluster base
  cluster=$(find_id /clusters name "$KAFKA_NAME")
  base="/clusters/$cluster/kafka/connect/connectors"
  if [ -z "$cluster" ] || ! grep -qx connect <<<"$($COMPOSE config --services 2>/dev/null || true)"; then
    echo "  the stack has no Connect worker: no connectors to seed" >&2
    return 0
  fi
  say "creating connectors"
  # Connect takes a while to answer after its container is up.
  local _
  for _ in $(seq 1 30); do
    api GET "$base" | grep -q '"reachable":true' && break
    sleep 4
  done

  # connector NAME CLASS KEY=VALUE…
  connector() {
    local name=$1 class=$2 etag body
    shift 2
    body=$(python3 - "$name" "$class" "$@" <<'PY'
import json, sys
name, cls, *pairs = sys.argv[1:]
config = {"connector.class": cls}
for pair in pairs:
    key, _, value = pair.partition("=")
    config[key] = value
print(json.dumps({"name": name, "config": config}))
PY
)
    etag=$(printf '%s' "$body" | api POST "$base:preview" -d @- | python3 -c 'import json,sys; print(json.load(sys.stdin)["etag"])' 2>/dev/null)
    if [ -z "$etag" ]; then
      echo "  connector $name: no preview, nothing created" >&2
      return 0
    fi
    if printf '%s' "$body" | python3 -c 'import json,sys; b=json.load(sys.stdin); b["etag"]=sys.argv[1]; print(json.dumps(b))' "$etag" \
      | api POST "$base:apply" -d @- -o /dev/null -w '%{http_code}' | grep -q '^2'; then
      echo "  connector $name"
    else
      echo "  connector $name: the apply was refused" >&2
    fi
  }

  local file=org.apache.kafka.connect.file
  connector orders-archive-sink "$file.FileStreamSinkConnector" topics=orders file=/tmp/orders.out tasks.max=1 \
    connection.password=qa-secret-value
  connector audit-log-source "$file.FileStreamSourceConnector" topic=audit-log file=/etc/hostname tasks.max=1
  connector inventory-source "$file.FileStreamSourceConnector" topic=inventory file=/etc/hostname tasks.max=1
  connector payments-ledger-sink "$file.FileStreamSinkConnector" topics=payments file=/proc/qa/no/such/dir/out tasks.max=1

  # One connector paused, so the list shows a state that is neither running nor failed.
  local etag
  etag=$(api POST "$base/inventory-source:preview" -d '{"action":"pause","includeTasks":true}' \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)["etag"])' 2>/dev/null) || etag=''
  if [ -n "$etag" ]; then
    api POST "$base/inventory-source:apply" -d "{\"action\":\"pause\",\"includeTasks\":true,\"etag\":\"$etag\"}" -o /dev/null || true
  fi
}

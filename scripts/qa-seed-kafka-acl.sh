#!/usr/bin/env bash
#
# Make the topic and the ACLs of the cluster compose.qa-kafka-acl.yaml starts, then register it in Rahdar as
# KAFKA_ACL_NAME (lib/estate.sh), as the account "nova": Describe, Read and Write on the topic orders.acl, Read on every group, and
# nothing on the Cluster resource. Rahdar then shows what an account without a cluster-level describe sees.
# The topic and the ACLs are made with the broker image's own tools against ZooKeeper (that release has no other
# way); Rahdar never touches ZooKeeper.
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

zk=zookeeper-acl:2181
broker() { $COMPOSE exec -T kafka-acl "$@"; }

echo "→ making the topic orders.acl and the ACLs of nova"
broker kafka-topics --zookeeper "$zk" --create --if-not-exists --topic orders.acl --partitions 3 --replication-factor 1
# kafka-acls adds what is missing, so a rerun changes nothing.
broker kafka-acls --authorizer-properties "zookeeper.connect=$zk" --add --force --allow-principal User:nova \
  --operation Describe --operation Read --operation Write --topic orders.acl
broker kafka-acls --authorizer-properties "zookeeper.connect=$zk" --add --force --allow-principal User:nova \
  --operation Read --group '*'

rahdar_sign_in "" || exit 1

acl=$(register_cluster "$KAFKA_ACL_NAME" '{
  "system": "kafka",
  "name": "'"$KAFKA_ACL_NAME"'",
  "description": "Shared Kafka 2.1 with ACLs: our account may use one topic",
  "connection": {
    "system": "kafka",
    "bootstrapServers": ["kafka-acl:9092"],
    "securityProtocol": "SASL_PLAINTEXT",
    "saslMechanism": "PLAIN",
    "credentials": {"username": "nova", "password": "nova-secret"}
  }
}') || exit 1
echo "registered: $acl"

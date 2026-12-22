# shellcheck shell=bash
# shellcheck disable=SC2034 # read by the scripts that source this
#
# The names the seeds give the clusters and accounts of a demo or QA stack. Sourced, not run. They read like a real
# company's, because they show in every screen and screenshot. The seeds create them and later steps look them up, so
# nothing writes one down a second time; web/scripts/estate.ts is the same list for the browser scripts
# (estate.test.ts compares the two). To use another name, export its variable for every script that runs.

: "${ARTEMIS_NAME:=eu-west-artemis}"
: "${KAFKA_NAME:=us-east-kafka}"
: "${RABBITMQ_NAME:=ap-south-rabbitmq}"
: "${ACTIVEMQ_NAME:=eu-north-activemq}"

# Clusters only a QA stack has, when it is asked for them (justfile, qa-up): two ActiveMQ Classic brokers joined by a
# network connector, a Kafka 2.1 in ZooKeeper mode, and a Kafka 2.1 whose ACLs give the account one topic.
: "${ACTIVEMQ_NETWORK_NAME:=us-west-activemq}"
: "${KAFKA21_NAME:=eu-south-kafka}"
: "${KAFKA_ACL_NAME:=us-central-kafka}"

# The QA accounts: one that only reads, one granted a single cluster, the second approver and the requester.
: "${READER_USER:=elena.rossi}"
: "${ONE_CLUSTER_USER:=marco.silva}"
: "${APPROVER_USER:=priya.raman}"
: "${REQUESTER_USER:=jonas.weber}"

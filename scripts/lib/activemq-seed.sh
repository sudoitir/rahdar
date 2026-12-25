# shellcheck shell=bash
#
# Registers the stack's ActiveMQ Classic broker (compose.isolated.yaml's, with queue mirroring on, for message search),
# reached on the compose network. Sourced by demo-seed.sh and qa-seed.sh; needs `say`, `api` and `register_cluster`
# (lib/signin.sh), estate.sh and $COMPOSE. Not every stack has the service, so without it nothing is registered.
activemq_register() {
  grep -qx activemq <<<"$($COMPOSE config --services 2>/dev/null || true)" || return 0
  if [ -n "$(find_id /clusters name "$ACTIVEMQ_NAME")" ]; then
    echo "  the ActiveMQ Classic cluster is registered already"
    return 0
  fi
  say "registering the ActiveMQ Classic cluster"
  local registered
  registered=$(register_cluster "$ACTIVEMQ_NAME" '{
    "system": "activemq",
    "name": "'"$ACTIVEMQ_NAME"'",
    "description": "Back-office queues, reports and document exports",
    "connection": {
      "system": "activemq",
      "nodes": [{"name": "primary", "openwireUrl": "tcp://activemq:61616", "jolokiaUrl": "http://activemq:8161/api/jolokia"}],
      "credentials": {"username": "admin", "password": "admin"}
    }
  }') || return 1
  echo "registered: $registered"
}

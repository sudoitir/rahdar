# ActiveMQ Classic

One broker, or a pair that shares a store. Name **every** node, the standby too: Rahdar asks each one which of them serves.

```json
{ "nodes": [
    { "name": "amq-1", "openwireUrl": "ssl://amq-1.example.com:61617", "jolokiaUrl": "https://amq-1.example.com:8161/api/jolokia", "storeGroup": "a" },
    { "name": "amq-2", "openwireUrl": "ssl://amq-2.example.com:61617", "jolokiaUrl": "https://amq-2.example.com:8161/api/jolokia", "storeGroup": "a" } ],
  "credentials": { "username": "rahdar" } }
```

- **`openwireUrl`**: `tcp` or `ssl`, one host. A `failover:` address from a client's configuration is refused: take the hosts out of it.
- **`jolokiaUrl`**: required on every node, on the web console's port, usually 8161.
- **`storeGroup`**: the same word on nodes that share one store. Leave it out for a single broker or a network of brokers. Ask, when there are
  two nodes: "do they share one store, so that only one serves at a time?" That decides whether two serving nodes are an alarm.
- At most 8 nodes.

## The account

One user name and password for both OpenWire and Jolokia. The console keeps its own in `conf/jetty-realm.properties`, apart from the broker's
login, so the account must exist in both with the same password.

## When the check fails

| It says | Look at |
| --- | --- |
| Jolokia unreachable | The console may listen on 127.0.0.1 only: `host` in `conf/jetty.xml` |
| Jolokia refuses, with a correct password | `conf/jolokia-access.xml`: its rules on origin and host |
| Two nodes both serve | A split brain on one store, or two brokers with stores of their own: then leave `storeGroup` out |

More: <https://rahdar.dev/guide/activemq>.

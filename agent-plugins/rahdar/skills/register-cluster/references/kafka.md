# Kafka

Kafka 2.1 or later. One reachable broker is enough to start, two or three survive one being down.

```json
{ "bootstrapServers": ["kafka-1.example.com:9093", "kafka-2.example.com:9093"],
  "securityProtocol": "SASL_SSL",
  "saslMechanism": "SCRAM-SHA-512",
  "credentials": { "username": "rahdar" } }
```

| The brokers' listener | `securityProtocol` | `saslMechanism` |
| --- | --- | --- |
| Open, for development | `PLAINTEXT` | none, and no credentials |
| TLS only | `SSL` | none |
| TLS with an account (recommended) | `SASL_SSL` | `SCRAM-SHA-512`, `SCRAM-SHA-256` or `PLAIN`, as the brokers are set up |
| OAuth | `SASL_SSL` | `OAUTHBEARER`, with `"credentials": {"oauth": {"tokenUrl": "...", "clientId": "..."}}` |

Optional: `"registryKind": "confluent", "registryUrl": "https://..."` for a schema registry, and `"connectUrl"` for Kafka Connect.

**Managed services**

| Service | Mechanism | User name |
| --- | --- | --- |
| Confluent Cloud | `PLAIN` | A cluster API key |
| Amazon MSK | `SCRAM-SHA-512`, port 9096 inside AWS. IAM is not supported | From the cluster's secret |
| Aiven | `SCRAM-SHA-256`, on the SASL port, with the project's CA | A service user |
| Azure Event Hubs | `PLAIN`, port 9093 | `$ConnectionString` |

All of them use `SASL_SSL`. With OAuth, Confluent Cloud also needs `logicalCluster` under **Extensions**: the person types it in the form.

## The account

To see everything it needs `Describe` on every topic, group and transactional id. Kafka leaves out the rest without saying so.

```bash
for r in topic group transactional-id; do
  kafka-acls.sh --bootstrap-server HOST:PORT --add --allow-principal User:rahdar --operation Describe --$r '*'
done
```

**Do not run this on a cluster with `allow.everyone.if.no.acl.found=true`**: a first rule for every topic takes access from everybody who
had it because no rule named their topic. Ask first. Reading messages, resetting offsets and changing topics need further rights, so ask
which of these the team wants from Rahdar.

## When the check fails

| It says | Look at |
| --- | --- |
| Unreachable, although the port is open | `advertised.listeners`: after the first contact, brokers send Rahdar to the names there. They must resolve from Rahdar's server |
| A timeout during the handshake | `securityProtocol` does not match the listener |
| Authentication | The mechanism, then the password |
| Certificate | The CA certificate is missing in the form, or the host name is not in the broker's certificate |

More: <https://rahdar.dev/guide/kafka>.

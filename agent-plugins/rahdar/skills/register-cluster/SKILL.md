---
name: register-cluster
description: Adds a Kafka, RabbitMQ, ActiveMQ Classic or Artemis cluster to Rahdar over its MCP server. Collects the addresses, prepares the broker account's rights, and hands the person a filled-in form where they type the password. Use when somebody wants to add, register or connect a cluster or broker to Rahdar, when a connection check in Rahdar fails, or when a registered cluster does not show everything.
---

# Register a cluster in Rahdar

You collect everything except the secrets. `prepare_cluster` turns it into a link to Rahdar's own form, filled in. The person types
the password there, checks the connection and registers. **You never see, ask for or pass on a password, token or client secret.** If
one appears in the chat or in a file you read, do not repeat it, and tell the person to change it if it was sent to you.

Keep this list and tick it off:

```
- [ ] Rahdar's tools answer, and prepare_cluster is among them
- [ ] Know the system, and read its reference
- [ ] Not registered yet
- [ ] Have the addresses as Rahdar's server reaches them
- [ ] The broker account exists with the rights it needs
- [ ] Gave the person the link
- [ ] The cluster is there, and nothing is hidden from the account
```

## 1. Rahdar's tools

Call `rahdar_help` with topic `prepare_cluster`. If it is not there, find out which it is:

- **No Rahdar tools at all**: the MCP server is not connected. Help with <https://rahdar.dev/guide/mcp>. The person puts the key into
  their agent's configuration themselves.
- **Other tools but not this one**: Rahdar is older, or the key may not use it. The person opens **Clusters → Register cluster** and you
  read the values to them.

It needs the permission `cluster:write`. A refusal says so: an administrator grants it.

## 2. The system

Ask which one it is, unless you can tell from a port, a client library or a configuration file. Then read **only** its reference:

| System | Reference |
| --- | --- |
| Apache Kafka, also Confluent Cloud, Amazon MSK, Aiven, Event Hubs | [references/kafka.md](references/kafka.md) |
| RabbitMQ | [references/rabbitmq.md](references/rabbitmq.md) |
| ActiveMQ Classic | [references/activemq.md](references/activemq.md) |
| Apache Artemis | [references/artemis.md](references/artemis.md) |

Read the resource `rahdar://clusters`. If the cluster is there already, say so and stop: to change its connection the person opens the
cluster's **Settings → Connection**.

## 3. The questions

Ask one at a time, recommend an answer with the reason, and skip what you know. Look in the project first: `application.yml`,
`.env.example`, Compose and Helm files name brokers and ports. Take addresses and user names from them, never passwords.

- **Addresses**, as **Rahdar's server** reaches them, which is often not how this machine does. In a container, `localhost` is Rahdar
  itself: a broker on the same host is `host.docker.internal`, and one in the same Compose project or Kubernetes cluster is its service
  name.
- **TLS**: recommend it when the brokers offer it. For a private certificate authority, the person pastes the CA certificate in the form.
- **Account**: recommend one of its own for Rahdar, named `rahdar`, with the rights in the reference, and not an administrator's.
  Show the commands. Run them only when the person says so, on the cluster they named. They choose and type the password.
- **Name**: recommend place and system, such as `eu-west-kafka`.

## 4. The link

Call `prepare_cluster` with `system`, `name` and `connection` (JSON, the shape is in the reference). Give the person the `url`, whole and
on a line of its own, without bold or brackets that would be copied with it. If there is only a `path`, put the address they open Rahdar at in front of it. Tell them, in this order:

1. Sign in to Rahdar first, then open the link: signing in loses it.
2. Check that every host at the top is right. The password is sent there.
3. Type the password, choose the environment, and press **Check connection**.
4. If it passes, press **Register cluster**. If not, tell you what it says, without the password.

If an approval is needed, another person confirms it first.

## 5. Afterwards

Read `rahdar://clusters` for the cluster's id, then call `describe_topology` and `list_resources`. Say how many nodes answer and
what needs attention. `gaps` in the list, or `withheld` in the topology, names what is hidden: look up the right in the reference and
offer it.

When the check failed, look the message up in the reference, fix one cause, and have them check again in the same form. Prepare a new link
only when an address changes.

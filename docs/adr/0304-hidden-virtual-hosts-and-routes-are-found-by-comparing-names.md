# ADR-0304: Hidden virtual hosts and routes are found by comparing names

- **Status**: accepted
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi
- **Extends**: [ADR-0303](0303-a-list-says-when-it-may-be-short.md) (what a list says when it may be short)

## Context

RabbitMQ and Artemis leave things out of a list for the account as Kafka does, but neither refuses a name in a way that can
be asked about cheaply. RabbitMQ answers a monitoring account with empty lists for every virtual host it has no permission
on, and the virtual hosts page then said that they hold no queue. Artemis drops each divert and bridge the account may not
read. What follows was measured on RabbitMQ 3.13.7 and 4.4.0 and on Artemis 2.33.0, 2.44.0 and 2.57.0.

## Decision

1. **Two lists the broker cuts differently are compared, and the difference is named.** What is missing is known, so these gaps
   are certain. A difference is looked at again a second later and kept only when it is still there, because things are made and
   deleted between two reads.
2. **RabbitMQ: the virtual hosts, and the exchange `amq.direct` in each.** A monitoring account is told every virtual host's
   name; the exchange is in each of them, nobody can delete it, and it is listed only where the account has a permission. An
   empty virtual host has it too. It costs two reads, or four when something is hidden.
3. **The grant is `'^$' '^$' '^$'`**, the least that RabbitMQ has: it shows what a virtual host holds and allows nothing else. It
   replaces nothing, because the account has no permission there.
4. **A count that is not known is null.** A hidden virtual host had 0 queues and 0 messages. The page of the virtual hosts
   reads the queues live, so where one lists none it asks for the exchange too and does not wait for the next look.
5. **A hidden virtual host is a list of its own**, by its resource id, so that a list narrowed to it says why it is empty.
   RabbitMQ answers that not authorised in 3.13, not found in 4.4 (which a missing plugin looks like too) and, for federation
   links, with an empty list. The list then names that virtual host alone, with its one command, however many are hidden.
   Deleting it is refused at the preview with the reason: only an administrator may, and that account sees every one.
6. **Artemis: `DivertNames` and `BridgeNames` of the broker, and the rows.** The names are cut by neither of the two ways a
   broker guards its objects. A boolean attribute is read with each name, because it takes a right (`is*`) of its own that the
   whole row needs. Each node is asked once, with one queue of its list. Where the names are refused too, there may be more.
7. **The snippet says to list every role.** In `management.xml` and in `broker.xml` only the closest match counts, so an entry
   with the account's role alone would shut out all others. In `broker.xml` it replaces every permission type of the wider
   match, so the entries for diverts and bridges carry `edit` too: without it nobody could stop or start a bridge.
8. **A node that cannot be asked keeps what was last found on it**, and the cluster is asked again with the next assessment. That
   it is down or refuses the account is not stored: the lists say it from their own read or the node's last probe.

## Consequences

- Connections and channels carry no such gap: a monitoring account sees them all.
- The estate's subscriptions, the dead letters and consumer health carry the gaps of the queue lists they are made of. On the
  estate each reason starts with the cluster's name.
- A virtual host that is deleted and made again under one name, more than once a second, can be called hidden until the next look.
- Not noticed on RabbitMQ: a shovel defined in a node's configuration, which only an administrator is shown.
- A virtual host made since the last look, or before the first one, has unknown counts at once. For up to ten minutes no list
  names it, and its shovels and federation links, narrowed to it, may still ask for a missing plugin.
- While a node cannot be asked, the others are asked every minute and not every ten.

## Alternatives considered

**Ask for the queues of each virtual host.** Up to 3.13 every refusal is a warning in the broker's log, and it is a request for
each host.

**Read the account's own permissions.** RabbitMQ gives them to an administrator only, who does not need them.

**Compare the number of queues with the overview's total.** It names nothing, and the two reads never agree on a busy broker.

---
title: "Replay a RabbitMQ dead letter queue with shovel, tested"
description: "How to replay a RabbitMQ dead letter queue with a dynamic shovel, and what each ack mode lost or duplicated when the broker was killed halfway."
date: 2027-01-07
author: Mahdi Amirabdollahi
tags:
  - dead-letter-queue
  - rabbitmq
  - shovel
  - operations
image: /blog/rabbitmq-replay-dead-letter-queue-shovel/killed-mid-run.webp
---

# Replay a RabbitMQ dead letter queue with shovel

To send dead letters back to their queue in RabbitMQ, create a dynamic shovel with `"src-delete-after": "queue-length"` and leave `ack-mode` at its default, `on-confirm`. The shovel moves what is in the queue when it starts, then deletes itself. I killed the broker in the middle of that five times with 100,000 messages: nothing was lost, and 379 to 731 messages arrived twice. With `no-ack`, the same kill lost between 22,362 and 50,558.

The default is not safe in every case, though. A full target queue or a misspelled routing key made it lose messages with no crash at all.

I ran this on 24 December 2026 with the `rabbitmq:4.4.0-management` image, on single nodes with quorum queues unless I say otherwise. Every message had its own id, and I counted ids in both queues afterwards.

## The replay {#the-replay}

`orders` has a policy that sends rejected messages to the exchange `shop.dlx`, and `orders.dlq` is bound to it. This moves them back:

```bash
rabbitmq-plugins enable rabbitmq_shovel rabbitmq_shovel_management

rabbitmqctl set_parameter shovel replay-orders '{
  "src-protocol": "amqp091", "src-uri": "amqp://", "src-queue": "orders.dlq",
  "dest-protocol": "amqp091", "dest-uri": "amqp://", "dest-queue": "orders",
  "ack-mode": "on-confirm", "src-delete-after": "queue-length"
}'

rabbitmqctl shovel_status --formatter=json
```

The status while it ran on a queue of 200,000, trimmed:

```text
"name":"replay-orders","state":"running","source_queue":"orders.dlq","destination_queue":"orders","remaining":136838,"remaining_unacked":136780,"forwarded":63220
```

When it finishes, the shovel is gone from `shovel_status` and from `list_parameters`. The **Move messages** form on a queue's page in the management UI creates the same kind of shovel, with `on-confirm` and `queue-length`.

For a first try, replace `"queue-length"` with a number. With `"src-delete-after": 10`, ten messages moved and 990 of my 1,000 stayed. A number is refused together with `no-ack`.

## Killed halfway, in each ack mode {#killed-halfway}

I killed the broker with `docker kill` once 30% of the messages had arrived, and started it again. The shovel's definition survives, so it reconnected and carried on by itself.

![Lost and duplicated messages in five runs for each ack mode. on-confirm lost 0 every time and 379 to 731 arrived twice. on-publish lost 578 in one run and left up to 766 delivered messages in the dead letter queue. no-ack lost 22,362 to 50,558](/blog/rabbitmq-replay-dead-letter-queue-shovel/killed-mid-run.webp)

- **`on-confirm`** acknowledges a dead letter after the target has confirmed it. A crash between the two gives you a second copy. The shovel has up to 1,000 messages in flight by default (`src-prefetch-count`), and the duplicates stayed below that. On classic queues two runs went past it, with 1,475 and 2,792.
- **`on-publish`** acknowledges as soon as it has sent the message. It can lose and duplicate. One of the five runs lost 578, and a sixth lost 193.
- **`no-ack`** has no prefetch limit. The broker pushes the queue at the shovel and forgets it, so whatever the shovel still held in memory was gone.

I repeated some of it later on a fresh broker. `on-confirm` again lost nothing in three runs, and `no-ack` lost 14,508 and 44,854.

`on-publish` has a flaw without any crash. In 15 of 16 undisturbed runs with 1,000 messages, the shovel deleted itself while 91 to 168 messages that had already arrived were still in the dead letter queue. Start it again and those go twice.

## The target goes down, or you cancel {#target-down-or-cancelled}

With the target on a second broker, I killed only that one. I also cancelled a replay halfway with a delete of the shovel. Again 100,000 messages:

| `ack-mode` | Target broker killed | Shovel deleted halfway |
| --- | --- | --- |
| `on-confirm` | 0 lost, 34 to 68 arrived twice (3 runs) | 0 lost, 368 and 971 arrived but also still in the DLQ |
| `on-publish` | 4,220 to 13,969 lost (3 runs) | 0 lost, 0 and 74 arrived but also still in the DLQ |
| `no-ack` | 68,790 lost (1 run) | 65,724 and 69,346 lost |

So a cancelled replay is not a clean cut. Start it again and some messages go a second time, even with `on-confirm`.

The `no-ack` row has only one run with the target killed. When I tried it again, the source broker ran out of memory, in a container limited to 1.5 GB. I did not look for the cause.

## How on-confirm still loses messages {#how-on-confirm-loses-messages}

**The target is full and refuses.** I gave `orders` a `max-length` of 100 with `overflow: reject-publish` and replayed 1,000 messages. The result depends on `src-delete-after`:

- With `queue-length`, the shovel counted a refusal as done. It deleted itself after moving 234 to 401 messages and left the rest in the dead letter queue. Nothing lost, but "the shovel finished" did not mean "the messages moved".
- With `never`, which is the default, 264 to 750 of the 1,000 were gone. In the two runs I timed, that took under 0.3 seconds, and the shovel still said `running`.

The shovel hands a refused message back with `basic.reject`, and that counts as a failed delivery. A quorum queue allows 20 of them by [default](https://www.rabbitmq.com/docs/quorum-queues#poison-message-handling), then drops the message or dead-letters it. A dead letter queue usually has no dead letter exchange of its own, so it drops. With `delivery-limit: -1` on `orders.dlq`, or with classic queues, the same test lost nothing.

**The message has nowhere to go.** With `dest-exchange` and a typo in `dest-exchange-key`, the broker confirms a message that no queue receives. In twelve runs with 1,000 messages, 206 to 1,000 vanished. The rest stayed in the dead letter queue, and the shovel finished normally every time.

A typo in `dest-queue` is milder: the shovel [creates that queue](https://www.rabbitmq.com/docs/shovel-dynamic), classic and durable, and fills it. If you leave out every `dest-` target, messages go back to the exchange they came from, which here is the dead letter exchange. All 1,000 went in a circle and ended up in `orders.dlq` again.

## What x-death says after a replay {#x-death-after-a-replay}

I replayed a message, rejected it again, and compared the headers:

```text
first death   count:1  exchange:shop  routing-keys:order.created  x-first-death-exchange:shop
after replay  count:1  exchange:""    routing-keys:orders         x-first-death-exchange:""
```

The count did not go to 2. It stayed at 1 after three replays, so a consumer that gives up at `count > 3` never gives up on replayed messages. The original exchange and routing key are gone too, because `dest-queue` publishes through the default exchange. If you need them later, save them before the replay.

Publishing to the original exchange keeps those two right, and one more setting leaves a trace of each replay:

```json
"dest-exchange": "shop", "dest-exchange-key": "order.created", "dest-add-forward-headers": true
```

The count is still 1, but `x-shovelled` gets one entry per replay. After two replays it had two. Keep in mind that an exchange delivers to every queue bound with that key, and not only to the one that failed.

The `local` protocol, for queues in the same cluster, does count: 2, 3, 4. It has a trap of its own. With `queue-length` on a quorum queue filled a moment earlier, it read a length of 0, deleted itself and moved nothing. Ten seconds later the same shovel worked.

## If the cause is not fixed {#if-the-cause-is-not-fixed}

I replayed 1,000 messages to a consumer that still rejected everything. With `queue-length` and `on-confirm`, each one was tried once and came back, and the shovel stopped. With `never`, the consumer had rejected 48,521 deliveries after ten seconds, about 50 rounds of the same messages, and the loop went on until I deleted the shovel.

`no-ack` with `queue-length` lost messages here with no crash, 290 of the 1,000 in one run and 62 in another. The shovel had its count, but the broker kept pushing the returning messages, and those were already acknowledged.

## After a crash, check what is left {#after-a-crash}

Two things surprised me here:

- **The shovel may still be there.** In 2 of the 5 `on-confirm` runs, everything had arrived but the shovel was still defined two minutes later. A shovel like that sends the next dead letters straight back. One of mine also created `orders` again, as a classic queue, after I had deleted it for the next test.
- **The dead letter queue may be wrong before you start.** I killed the broker right after the rejects, with no shovel. The quorum queue then held 102,391 to 117,464 messages for 100,000 ids. The classic queue had lost the last 1,696. After a wait of one minute, a kill changed neither. For this reason the five runs in the picture used messages published directly to `orders.dlq`.

```bash
rabbitmqctl list_parameters
rabbitmqctl list_queues name messages type
rabbitmqctl clear_parameter shovel replay-orders
```

## What I would do {#what-i-would-do}

- Fix the consumer first, then move ten messages and watch them being processed.
- Set `queue-length` yourself, since the default is `never`, and keep `on-confirm`.
- Check that the target has room and does not use `reject-publish`.
- Make the consumer skip an id it has already handled. The shovel kept `message_id` in all my runs, but the publisher has to set it.
- Afterwards, compare the counts of both queues and check that the shovel is gone. In 4.4, `src-delete-after-duration` also sets a [time limit](https://www.rabbitmq.com/docs/shovel-dynamic#time-based-deletion), of 60 seconds or more by default. It starts again when the shovel reconnects.

I tested single nodes with small messages. I did not test a cluster with several replicas, a power loss, AMQP 1.0 shovels or streams.

## Where Rahdar stands {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) is an open-source console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis. It does not replay dead letters on RabbitMQ yet, so use a shovel. It does list dynamic shovels with their state, source and destination, and can delete a forgotten one after a preview. The [RabbitMQ guide](/guide/rabbitmq#shovels-and-federation) has the details. How the brokers differ is in [dead letter queues in Kafka, RabbitMQ and Artemis](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis).

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>

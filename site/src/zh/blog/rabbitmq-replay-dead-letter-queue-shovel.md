---
title: "用 shovel 重放 RabbitMQ 死信队列：三种 ack 模式实测"
description: "如何用动态 shovel 把 RabbitMQ 死信队列里的消息送回原队列，以及中途杀掉 broker 时，三种 ack-mode 各丢了多少、重复了多少条消息。"
date: 2027-01-07
author: Mahdi Amirabdollahi
tags:
  - dead-letter-queue
  - rabbitmq
  - shovel
  - operations
image: /blog/rabbitmq-replay-dead-letter-queue-shovel/killed-mid-run.webp
---

# 用 shovel 重放 RabbitMQ 死信队列 {#replay-a-rabbitmq-dead-letter-queue-with-shovel}

要把 RabbitMQ 的死信送回原队列，可以创建一个动态 shovel，设置 `"src-delete-after": "queue-length"`，`ack-mode` 保持默认的 `on-confirm`。它会搬完启动那一刻队列里的消息，然后删除自己。我用 100,000 条消息试了五次，每次都在中途杀掉 broker：一条没丢，有 379 到 731 条到达了两次。换成 `no-ack`，同样的操作丢了 22,362 到 50,558 条。

不过默认设置也不是任何情况下都安全。目标队列满了，或者路由键写错了，没有任何崩溃它也会丢消息。

测试时间是 2026 年 12 月 24 日，镜像为 `rabbitmq:4.4.0-management`，单节点；除非特别说明，用的都是 quorum 队列。每条消息都有自己的 id，结束后我按 id 清点了两个队列。

## 重放操作 {#the-replay}

`orders` 上有一条策略，把被拒绝的消息送到交换机 `shop.dlx`，`orders.dlq` 绑定在这个交换机上。下面的命令把消息搬回去：

```bash
rabbitmq-plugins enable rabbitmq_shovel rabbitmq_shovel_management

rabbitmqctl set_parameter shovel replay-orders '{
  "src-protocol": "amqp091", "src-uri": "amqp://", "src-queue": "orders.dlq",
  "dest-protocol": "amqp091", "dest-uri": "amqp://", "dest-queue": "orders",
  "ack-mode": "on-confirm", "src-delete-after": "queue-length"
}'

rabbitmqctl shovel_status --formatter=json
```

在一个有 200,000 条消息的队列上运行时的状态（有删减）：

```text
"name":"replay-orders","state":"running","source_queue":"orders.dlq","destination_queue":"orders","remaining":136838,"remaining_unacked":136780,"forwarded":63220
```

搬完之后，`shovel_status` 和 `list_parameters` 里都不再有这个 shovel。管理界面队列页面上的 **Move messages** 表单创建的也是这种 shovel，同样使用 `on-confirm` 和 `queue-length`。

第一次尝试时，可以把 `"queue-length"` 换成一个数字。设置 `"src-delete-after": 10` 后，1,000 条里搬走了 10 条，留下 990 条。数字不能和 `no-ack` 一起用，broker 会拒绝。

## 中途杀掉 broker，三种 ack 模式的结果 {#killed-halfway}

等 30% 的消息到达后，我用 `docker kill` 杀掉 broker，再重新启动。shovel 的定义不会丢，它会自己重连并继续搬。

![每种 ack-mode 各运行五次的丢失和重复数量。on-confirm 每次丢失 0 条，379 到 731 条到达两次；on-publish 有一次丢失 578 条，最多有 766 条已送达的消息还留在死信队列；no-ack 丢失 22,362 到 50,558 条](/blog/rabbitmq-replay-dead-letter-queue-shovel/killed-mid-run.webp)

- **`on-confirm`** 等目标确认之后才确认死信。如果崩溃正好发生在两者之间，就会多出一份。shovel 默认最多有 1,000 条消息在途（`src-prefetch-count`），重复的数量都没有超过它。在 classic 队列上有两次超过了，分别是 1,475 条和 2,792 条。
- **`on-publish`** 发出去就确认，既可能丢，也可能重复。五次里有一次丢了 578 条，另外加跑的第六次丢了 193 条。
- **`no-ack`** 没有预取上限。broker 把整个队列推给 shovel，推完就不管了，所以崩溃时还在 shovel 内存里的消息全都没了。

后来我在一个全新的 broker 上重做了一部分：`on-confirm` 三次仍然一条没丢，`no-ack` 两次分别丢了 14,508 和 44,854 条。

`on-publish` 不崩溃也有问题。用 1,000 条消息不受干扰地跑了 16 次，其中 15 次 shovel 删除自己时，死信队列里还留着 91 到 168 条其实已经送达的消息。再启动一次，这些消息就会重复发送。

## 目标宕机，或中途取消 {#target-down-or-cancelled}

我把目标放到第二个 broker 上，只杀掉它。另外也试了中途删除 shovel 来取消重放。消息数同样是 100,000：

| `ack-mode` | 杀掉目标 broker | 中途删除 shovel |
| --- | --- | --- |
| `on-confirm` | 丢失 0，34 到 68 条到达两次（3 次） | 丢失 0，368 和 971 条已到达但仍在死信队列 |
| `on-publish` | 丢失 4,220 到 13,969（3 次） | 丢失 0，0 和 74 条已到达但仍在死信队列 |
| `no-ack` | 丢失 68,790（1 次） | 丢失 65,724 和 69,346 |

可见取消重放并不会停得干干净净。再次启动时，即使是 `on-confirm`，也会有一部分消息发送第二遍。

`no-ack` 在杀掉目标的情况下只有一次结果。再试时，源 broker 耗尽了内存，容器的内存上限是 1.5 GB。原因我没有深究。

## on-confirm 仍会丢消息的情况 {#how-on-confirm-loses-messages}

**目标队列满了，拒收消息。** 我给 `orders` 设置 `max-length` 为 100、`overflow: reject-publish`，然后重放 1,000 条消息。结果取决于 `src-delete-after`：

- 用 `queue-length` 时，shovel 把被拒收的消息也算作处理完成。它只搬了 234 到 401 条就删除了自己，其余的留在死信队列。没有丢失，但 shovel 结束了并不等于消息都搬过去了。
- 用默认值 `never` 时，1,000 条里有 264 到 750 条消失。在我计时的两次里，整个过程不到 0.3 秒，而 shovel 的状态仍然是 `running`。

原因在于，shovel 用 `basic.reject` 退回被拒收的消息，这算一次投递失败。quorum 队列[默认](https://www.rabbitmq.com/docs/quorum-queues#poison-message-handling)允许 20 次，超过后就丢弃消息，或者转为死信。死信队列自己通常没有配置死信交换机，于是只能丢弃。在 `orders.dlq` 上设置 `delivery-limit: -1`，或者改用 classic 队列，同样的测试一条都没丢。

**消息无处可去。** 如果使用 `dest-exchange`，而 `dest-exchange-key` 写错了，没有任何队列收到消息，broker 也照样确认。用 1,000 条消息试了十二次，消失了 206 到 1,000 条，其余的留在死信队列里，而 shovel 每次都正常结束。

`dest-queue` 写错的后果轻一些：shovel 会[创建这个队列](https://www.rabbitmq.com/docs/shovel-dynamic)（classic、持久化），把消息放进去。如果一个 `dest-` 目标都不写，消息会回到它来时的交换机，在这里就是死信交换机。1,000 条消息转了一圈，又全部回到 `orders.dlq`。

## 重放之后的 x-death {#x-death-after-a-replay}

我重放一条消息，再拒绝一次，然后对比 header：

```text
first death   count:1  exchange:shop  routing-keys:order.created  x-first-death-exchange:shop
after replay  count:1  exchange:""    routing-keys:orders         x-first-death-exchange:""
```

计数没有变成 2。重放三次之后它仍然是 1，所以靠 `count > 3` 来放弃的消费者，对重放的消息永远不会放弃。原来的交换机和路由键也不见了，因为 `dest-queue` 是通过默认交换机发布的。如果以后还需要这些信息，请在重放之前保存下来。

发布到原来的交换机，可以保住这两项；再加一个设置，每次重放都会留下记录：

```json
"dest-exchange": "shop", "dest-exchange-key": "order.created", "dest-add-forward-headers": true
```

计数仍然是 1，但 `x-shovelled` 每重放一次就多一项，重放两次后有两项。要注意，交换机会把消息投递给用这个键绑定的所有队列，而不只是出问题的那一个。

用于同一集群内队列的 `local` 协议会正常计数：2、3、4。但它有自己的坑：对刚刚写入消息的 quorum 队列使用 `queue-length` 时，它读到的长度是 0，于是一条没搬就删除了自己。十秒之后，同样的 shovel 就正常了。

## 如果根本原因没有修复 {#if-the-cause-is-not-fixed}

我把 1,000 条消息重放给一个仍然全部拒绝的消费者。用 `queue-length` 和 `on-confirm` 时，每条消息被尝试一次后又回到死信队列，shovel 随即停止。用 `never` 时，十秒之内消费者拒绝了 48,521 次，相当于同一批消息转了大约 50 圈，直到我删除 shovel 才停下来。

这里 `no-ack` 加 `queue-length` 在没有崩溃的情况下也丢了消息，1,000 条里一次丢了 290 条，另一次丢了 62 条。shovel 已经搬够了数，broker 却还在推送回流的消息，而这些消息在推送时就已经被确认了。

## 崩溃之后，检查还剩什么 {#after-a-crash}

有两件事出乎我的意料：

- **shovel 可能还在。** 五次 `on-confirm` 测试里有两次，消息已经全部到达，两分钟后 shovel 的定义却还在。这样的 shovel 会把之后新来的死信直接送回去。有一个残留的 shovel，在我为下一次测试删掉 `orders` 之后又把它建了出来，而且是 classic 队列。
- **死信队列在重放之前就可能不准。** 我在消息刚被拒绝之后就杀掉 broker，没有使用 shovel。结果 quorum 队列里 100,000 个 id 对应 102,391 到 117,464 条消息，classic 队列则丢了最后 1,696 条。等一分钟再杀，两者都没有变化。因此，图中的五次测试是把消息直接发布到 `orders.dlq` 的。

```bash
rabbitmqctl list_parameters
rabbitmqctl list_queues name messages type
rabbitmqctl clear_parameter shovel replay-orders
```

## 我会怎么做 {#what-i-would-do}

- 先修好消费者，然后搬十条消息，看着它们被正常处理。
- 自己写上 `queue-length`，因为默认值是 `never`；`on-confirm` 保持不变。
- 确认目标队列有空间，并且没有使用 `reject-publish`。
- 让消费者跳过已经处理过的 id。在我的所有测试中 shovel 都保留了 `message_id`，但这个值要由发布方设置。
- 结束后对比两个队列的消息数，并确认 shovel 已经消失。4.4 里还可以用 `src-delete-after-duration` 设置[时限](https://www.rabbitmq.com/docs/shovel-dynamic#time-based-deletion)，默认最短 60 秒，shovel 重连后会重新计时。

我只测试了单节点和小消息，没有测试多副本集群、断电、AMQP 1.0 shovel 和 stream。

## Rahdar 目前的情况 {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) 是面向 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis 的开源控制台。它目前还不能重放 RabbitMQ 的死信，所以请使用 shovel。它可以列出动态 shovel 的状态、来源和目标，并在预览之后删除被遗忘的 shovel，详见 [RabbitMQ 指南](/zh/guide/rabbitmq#shovels-and-federation)。各个 broker 的区别见 [Kafka、RabbitMQ 和 Artemis 的死信队列](/zh/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis)。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>

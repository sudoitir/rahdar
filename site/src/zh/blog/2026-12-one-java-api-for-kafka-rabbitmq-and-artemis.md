---
title: "一套 Java API 对接 Kafka、RabbitMQ 和 Artemis：OpenBroker"
description: "OpenBroker 是面向消息 broker 的 JDBC 式驱动：用一套 Java API 查看、运维并收发 Kafka、RabbitMQ 和 ActiveMQ Artemis 的消息，并支持 Spring Boot。"
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis/dashboard-clusters-light.webp
tags:
  - java
  - openbroker
  - spring-boot
  - kafka
  - rabbitmq
  - artemis
---

# 一套 Java API 对接 Kafka、RabbitMQ 和 Artemis：OpenBroker {#one-java-api-for-kafka-rabbitmq-and-artemis-openbroker}

写一个列出所有队列积压的小工具，你会把它写三遍。Kafka 要用 `Admin` 客户端再做 offset 运算；RabbitMQ 要调管理 HTTP API 再解析 JSON；ActiveMQ Artemis 要走 Jolokia 或 JMX，再记一串 MBean 名字。每个答案都用自己的术语返回，各有各的“队列”概念，而且没有一个会告诉你这个数字是否精确。

Java 在 1990 年代就为数据库解决了这个问题。JDBC 给所有数据库一套 API，把差异交给放进 class path 的驱动。[OpenBroker](https://github.com/sudoitir/openbroker) 为消息 broker 做了同样的事。它是 Rahdar 所依托的 SDK，采用 Apache-2.0 协议，已发布到 Maven Central。本文从应用程序的角度展示它的用法，所有代码都针对已发布的 `0.27.0` 构件编译过。

**要点速览**

- `openbroker-api` 是一套不依赖任何框架的 Java API（只依赖 JSpecify）。Kafka、RabbitMQ 和 Artemis 的驱动像 JDBC 驱动一样，通过 `ServiceLoader` 接入。
- 每个资源都有一个与 broker 无关的类别（destination、subscription、consumer 等），同时保留原生类型，所以 RabbitMQ 的 quorum queue 依然叫 quorum queue。
- 数字会说明自己有多可靠：精确、估算或不可用，绝不悄悄变成 0。面向整个集群的调用会返回每个节点的结果。
- 变更先预览，再凭 etag 执行，所以“删除我刚才看过的那个 topic”是 API 能表达的事情。
- Spring Boot 4 starter 把 `application.yml` 变成 `ClusterConnection` bean，并带有健康检查、指标和链路追踪。它仍处于 1.0 之前，minor 版本之间 API 可能变化。

## 引入依赖 {#add-it}

导入 BOM，再加上 API 和需要的驱动。驱动是运行时依赖，因为你的代码从不直接使用它们的类：

~~~xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>io.github.sudoitir</groupId>
      <artifactId>openbroker-bom</artifactId>
      <version>0.27.0</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
<dependencies>
  <dependency>
    <groupId>io.github.sudoitir</groupId>
    <artifactId>openbroker-api</artifactId>
  </dependency>
  <dependency>
    <groupId>io.github.sudoitir</groupId>
    <artifactId>openbroker-kafka</artifactId>
    <scope>runtime</scope>
  </dependency>
  <dependency>
    <groupId>io.github.sudoitir</groupId>
    <artifactId>openbroker-rabbitmq</artifactId>
    <scope>runtime</scope>
  </dependency>
</dependencies>
~~~

需要 Java 25。写作本文时 Maven Central 上的最新版本是 `0.27.0`；当前版本请看 [README 徽章](https://github.com/sudoitir/openbroker)。

## 两个不同系统的所有积压 {#every-backlog-from-two-different-systems}

这就是第一段里那个工具，只写一遍，同时用于一个 RabbitMQ 集群和一个 Kafka 集群。只有 `ConnectRequest` 不同：RabbitMQ 通过管理面和 AMQP 访问，Kafka 通过 bootstrap 地址访问。

~~~java
import io.github.sudoitir.openbroker.BrokerDrivers;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.ClusterSpec;
import io.github.sudoitir.openbroker.ConnectOptions;
import io.github.sudoitir.openbroker.ConnectRequest;
import io.github.sudoitir.openbroker.CredentialSource;
import io.github.sudoitir.openbroker.Credentials;
import io.github.sudoitir.openbroker.Endpoint;
import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.NodeSpec;
import io.github.sudoitir.openbroker.Plane;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.Precision;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import java.util.List;

public class Backlogs {

    public static void main(String[] args) {
        ConnectRequest rabbit = new ConnectRequest(
                "rabbitmq",
                ClusterSpec.ofNodes(List.of(new NodeSpec(
                        NodeId.of("rabbit@rabbit1"),
                        List.of(
                                Endpoint.of(Plane.MANAGEMENT, "http", "http://rabbit1:15672"),
                                Endpoint.of(Plane.DATA, "amqp", "rabbit1:5672"))))),
                CredentialSource.of(Credentials.usernamePassword("monitor", System.getenv("RABBIT_PASSWORD"))),
                ConnectOptions.defaults());

        ConnectRequest kafka = new ConnectRequest(
                "kafka",
                ClusterSpec.ofNodes(List.of(new NodeSpec(
                        NodeId.of("1"), List.of(Endpoint.of(Plane.DATA, "kafka", "broker-1:9092"))))),
                CredentialSource.none(),
                ConnectOptions.defaults());

        try (BrokerDrivers drivers = BrokerDrivers.load()) {
            for (ConnectRequest request : List.of(rabbit, kafka)) {
                try (ClusterConnection cluster = drivers.connect(request)) {
                    printBacklogs(cluster);
                }
            }
        }
    }

    static void printBacklogs(ClusterConnection cluster) {
        var page = cluster.resources().read(ResourceQuery.of(ResourceClass.SUBSCRIPTION)).orThrow();
        for (Resource r : page.items()) {
            String backlog = r.attributes()
                    .get(MetricKeys.BACKLOG)
                    .map(v -> (v.precision() == Precision.EXACT ? "" : "~") + v.asLong())
                    .orElse("unavailable");
            System.out.printf("%-50s %s%n", r.id(), backlog);
        }
    }
}
~~~

这个循环里有三点正是这个库的意义所在：

- **`ResourceClass.SUBSCRIPTION`** 表示“consumer 从中读取的东西”。在 RabbitMQ 上是 classic 队列、quorum queue 或 stream；在 Kafka 上是读取某个 topic 的 consumer group；在 Artemis 上是队列。每行的 ID 保留原生类型，例如 `kafka.group-topic`。
- **`MetricKeys.BACKLOG`** 在所有系统上都是同一个键，它的值带有 `Precision`。Artemis 的队列深度是精确值。Kafka 由 offset 加总得到的 lag，或 RabbitMQ 来自采样管理统计的计数，都是估算，上面的代码会在前面加 `~`。系统报告不了的积压就不存在，代码会打印 unavailable 而不是 0。
- **`orThrow()`** 用于展开 `Partial`。面向整个集群的读取会返回每个节点的结果，想显示“三个节点中两个有响应”的工具可以做到，不在乎的工具可以直接抛异常。

## 变更先预览，再凭 etag 执行 {#changes-are-previewed-then-run-against-an-etag}

OpenBroker 中的破坏性操作分两步。`preview` 询问 broker 这个操作会做什么，不做任何改动；`execute` 在某个前提条件下执行它。下面是删除一个 Kafka topic：

~~~java
import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.operation.Operation;
import io.github.sudoitir.openbroker.operation.Precondition;
import io.github.sudoitir.openbroker.operation.Preview;

public class DeleteTopic {

    static void delete(ClusterConnection cluster, String name) {
        ResourceId topic = ResourceId.of("kafka.topic", name);

        // 1. Ask what the delete would do. Nothing changes yet.
        Preview preview = cluster.operations().preview(topic, Operation.delete(), Scope.whole());
        String records = switch (preview.estimate().count()) {
            case Count.Exact e -> String.valueOf(e.value());
            case Count.Estimate e -> "about " + e.value();
            case Count.Unavailable u -> "unknown (" + u.reason() + ")";
        };
        System.out.println("Deleting " + name + " removes " + records + " " + preview.estimate().unit());

        // 2. Run it only if the topic is still the one we previewed.
        try {
            cluster.operations()
                    .execute(topic, Operation.delete(), Scope.whole(), Precondition.ifMatch(preview.etag()))
                    .orThrow();
        } catch (BrokerException e) {
            // A recreated topic, or new partitions, changes the etag: FAILED_PRECONDITION, nothing deleted.
            System.out.println(e.status() + " " + e.reason() + ", safe to retry: " + e.safeToRetry());
        }
    }
}
~~~

预览中的估算是一个 `Count`，这是一个 sealed 类型，所以编译器会逼你像处理“大约 400 万”一样处理“未知”。Kafka topic 的 etag 是 topic ID 加分区数：如果在预览和删除之间，同名 topic 被删除后重建，或增加了分区，`execute` 会以 `FAILED_PRECONDITION` 失败，什么都不会删除。`BrokerException` 带有状态、原因以及是否可以安全重试，调用方无需解析错误消息。

Rahdar 中“先预览，再长按确认”的页面背后就是这套 API。运维层面的内容见[如何安全删除 Kafka topic](/zh/blog/2026-12-delete-kafka-topic-safely)。

## 在 Spring Boot 应用中 {#in-a-spring-boot-application}

加入 `openbroker-spring-boot-starter` 和一个驱动，然后在 `application.yml` 中声明连接。如果 class path 上有 Kafka 或 Artemis 驱动，且已经设置了 `spring.kafka.*` 或 `spring.artemis.*`，starter 会自动派生出名为 `kafka` 或 `artemis` 的连接。其他情况就给它起个名字：

~~~yaml
openbroker:
  connections:
    orders:
      system: kafka
      cluster:
        cluster-endpoints:
          - { plane: data, protocol: kafka, address: "broker-1:9093" }
          - { plane: data, protocol: kafka, address: "broker-2:9093" }
        options:
          security.protocol: SASL_SSL
          sasl.mechanism: SCRAM-SHA-512
      credentials:
        form: username-password
        username: orders-app
        password: ${ORDERS_PASSWORD}
      options:
        ssl-bundle: kafka
~~~

每个连接都会成为一个 `ClusterConnection` bean（以及用于消息收发的 `Transport` bean），并以连接名作为限定符：

~~~java
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

@Service
public class OrdersBacklog {

    private final ClusterConnection orders;

    public OrdersBacklog(@Qualifier("orders") ClusterConnection orders) {
        this.orders = orders;
    }

    /** The biggest backlog on the orders cluster, whatever system it runs. */
    public long worst() {
        return orders.resources().read(ResourceQuery.of(ResourceClass.SUBSCRIPTION)).orThrow().items().stream()
                .flatMap(r -> r.attributes().get(MetricKeys.BACKLOG).stream())
                .mapToLong(v -> v.asLong())
                .max()
                .orElse(0);
    }
}
~~~

把 `system: kafka` 换成 `rabbitmq`，这个类一行都不用改。拼错的选项会让启动失败，并指出连接名和键名，绝不打印值。class path 上有 Actuator 时，每个连接都有一个健康指示器；存在 Micrometer 时指标发往 Micrometer，存在 OpenTelemetry 时 span 发往 OpenTelemetry。

## 声明了保证的消息收发 {#messaging-with-stated-guarantees}

OpenBroker 不只用于管理。`cluster.transport()` 是一个消息客户端，每条链路都声明自己的保证（至多一次、至少一次、事务），驱动做不到的就直接拒绝，而不是悄悄降级。发送有上限，`offer` 会返回 `Full` 而不是无限阻塞；处理在虚拟线程上按 lane 运行，按 key 保序，托管重试最终进入死信目的地。[README](https://github.com/sudoitir/openbroker#messaging) 里有一张表，列出每种保证在各种故障（链路断开、broker 重启、故障转移、客户端崩溃、应答丢失）下会丢失或重复什么。

## 驱动靠证明，而不是承诺 {#drivers-are-proved-not-promised}

`openbroker-tck` 是一组抽象的 JUnit 契约测试，每个驱动都要针对真实 broker 继承并运行。CI 在 Kafka 2.1、3.9 和 4.4，RabbitMQ 3.13 和 4.4，Artemis 2.33 和 2.57，以及 ActiveMQ Classic 5.18 和 6.4 上运行它，发布之前还会加上 Kafka 3.0 和 4.0。TCK 为一个系统检查的行为，会为所有系统检查，“缺失的数字绝不为 0”正是这样在四个差异很大的 broker 上保持成立的。如果你需要其他系统，从[编写驱动](https://github.com/sudoitir/openbroker/blob/main/docs/writing-a-driver.md)开始。

## 什么时候不该用它 {#when-not-to-use-it}

- **一个系统，一件事。** 如果你的服务只往 Kafka 写，`kafka-clients` 或 Spring for Apache Kafka 是更短的路。OpenBroker 的价值在于同一段代码要面对多个系统，或者你需要预览、诚实的计数和逐节点的结果。
- **稳定压倒一切。** 它还是 `0.x`：1.0 之前 minor 版本之间 API 可能变化，不兼容的变更会在发布说明中标出。
- **某个系统独有的功能。** 通过 `cluster.unwrap(…)` 获取（Kafka 的 `Admin`、Artemis 管理接口），并接受这部分代码不可移植。

## 接下来 {#where-to-go-next}

![每个集群占一行，涵盖 Artemis、Kafka、RabbitMQ 与 ActiveMQ Classic：流入多少、在同一刻度上等待多少、流出多少、有几个节点应答，其中“6 个中的 5 个”以红色标出。下方是图表、其他积压以及发生过的事情。](/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis/dashboard-clusters-light.webp)

阅读 [OpenBroker README](https://github.com/sudoitir/openbroker) 和它的决策记录，或者看看在它之上构建的完整产品：Rahdar 把 Kafka、RabbitMQ 和 Artemis 集群放进同一个全局视图，[构建一个与 broker 无关的控制台的经验](/zh/blog/2026-12-lessons-building-a-broker-neutral-console)解释了它的术语为何如此。它的[快速开始](/zh/guide/quickstart)只需几分钟。

如果 OpenBroker 让你不必把同一个工具写三遍，在 [GitHub](https://github.com/sudoitir/openbroker) 上点个 Star 是最好的表达方式。

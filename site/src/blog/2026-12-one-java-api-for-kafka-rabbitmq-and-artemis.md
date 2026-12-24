---
title: "One Java API for Kafka, RabbitMQ and Artemis: OpenBroker"
description: "OpenBroker is JDBC-style drivers for message brokers: one Java API to inspect, operate and move messages on Kafka, RabbitMQ and Artemis, with Spring Boot."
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

# One Java API for Kafka, RabbitMQ and Artemis: OpenBroker

Write a tool that lists every queue's backlog, and you will write it three times. Kafka wants the `Admin` client and offset arithmetic. RabbitMQ wants its management HTTP API and a JSON parser. ActiveMQ Artemis wants Jolokia or JMX and a list of MBean names. Each answer comes back in its own vocabulary, with its own idea of what "a queue" is, and none of them tells you whether the number is exact.

Java solved this problem for databases in the 1990s. JDBC gave every database one API and pushed the differences into drivers you add to the class path. [OpenBroker](https://github.com/sudoitir/openbroker) does the same for message brokers. It is the SDK Rahdar is built on, Apache-2.0, and published on Maven Central. This post shows what it looks like from an application, with code compiled against the published `0.27.0` artifacts.

**TL;DR**

- `openbroker-api` is one framework-free Java API (it depends on JSpecify only). Drivers for Kafka, RabbitMQ and Artemis plug in through `ServiceLoader`, like JDBC drivers.
- Every resource has a broker-neutral class (destination, subscription, consumer, ...) and keeps its native kind, so a RabbitMQ quorum queue is still a quorum queue.
- Numbers say how sure they are: exact, estimate or unavailable, never a silent zero. Cluster-wide calls return each node's outcome.
- Changes are previewed and executed against an etag, so "delete the topic I just looked at" is something the API can express.
- A Spring Boot 4 starter turns `application.yml` into `ClusterConnection` beans, with health, metrics and tracing. It is pre-1.0, and the API can still change between minor versions.

## Add it {#add-it}

Import the BOM and add the API plus the drivers you need. The drivers are runtime dependencies, because your code never touches their classes:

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

Java 25 is required. `0.27.0` was the latest release on Maven Central when this was written; check the [README badge](https://github.com/sudoitir/openbroker) for the current one.

## Every backlog, from two different systems {#every-backlog-from-two-different-systems}

Here is the tool from the first paragraph, once, for a RabbitMQ cluster and a Kafka cluster. Only the `ConnectRequest` differs: RabbitMQ is reached through its management plane and AMQP, Kafka through its bootstrap address.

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

Three things in that loop are the point of the library:

- **`ResourceClass.SUBSCRIPTION`** means "the thing a consumer reads from". On RabbitMQ that is a classic queue, quorum queue or stream; on Kafka, a consumer group reading a topic; on Artemis, a queue. The row's id keeps the native kind, such as `kafka.group-topic`.
- **`MetricKeys.BACKLOG`** is the same key everywhere, and its value carries a `Precision`. An Artemis queue depth is exact. A Kafka lag summed from offsets, or a RabbitMQ count from sampled management statistics, is an estimate, and the code above prints it with a `~`. A backlog the system cannot report is absent, and the code prints "unavailable" instead of 0.
- **`orThrow()`** unwraps a `Partial`. A cluster-wide read returns each node's outcome, so a tool that wants to show "two of three nodes answered" can, and one that does not care can throw.

## Changes are previewed, then run against an etag {#changes-are-previewed-then-run-against-an-etag}

Destructive operations in OpenBroker have two steps. `preview` asks the broker what an operation would do and changes nothing; `execute` runs it under a precondition. Here is a Kafka topic delete:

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

The preview's estimate is a `Count`, a sealed type, so the compiler makes you handle "unknown" as well as "about 4 million". The etag for a Kafka topic is its topic id plus its partition count: if the topic was deleted and recreated under the same name, or gained partitions, between the preview and the delete, `execute` fails with `FAILED_PRECONDITION` and nothing is deleted. A `BrokerException` carries a status, a reason and whether it is safe to retry, so callers do not parse messages.

That is the API behind Rahdar's "preview, then press and hold" screens. We wrote up the operational side in [how to delete a Kafka topic safely](/blog/2026-12-delete-kafka-topic-safely).

## In a Spring Boot application {#in-a-spring-boot-application}

Add `openbroker-spring-boot-starter` and a driver, and declare connections in `application.yml`. With a Kafka or Artemis driver on the class path and `spring.kafka.*` or `spring.artemis.*` already set, the starter derives a connection named `kafka` or `artemis` by itself. For anything else, name it:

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

Each connection becomes a `ClusterConnection` bean (and a `Transport` bean for messaging) qualified by its name:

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

Swap `system: kafka` for `rabbitmq` and the class does not change. A misspelt option fails the start naming the connection and the key, never the value. With Actuator on the class path, each connection gets a health indicator; metrics go to Micrometer and spans to OpenTelemetry when those are present.

## Messaging with stated guarantees {#messaging-with-stated-guarantees}

OpenBroker is not only for management. `cluster.transport()` is a messaging client where every link declares its guarantee (at most once, at least once, transacted) and the driver refuses what it cannot keep instead of quietly downgrading. Sending is bounded, with `offer` returning `Full` rather than blocking forever; processing runs in lanes on virtual threads, with per-key ordering and managed retries that end in a dead-letter destination. The [README](https://github.com/sudoitir/openbroker#messaging) has a table of what is lost or duplicated in each failure (link lost, broker restart, failover, client crash, answer lost) for each guarantee.
## Drivers are proved, not promised {#drivers-are-proved-not-promised}

`openbroker-tck` is a set of abstract JUnit contract tests that every driver extends against a real broker. CI runs it for Kafka 2.1, 3.9 and 4.4, RabbitMQ 3.13 and 4.4, Artemis 2.33 and 2.57, and ActiveMQ Classic 5.18 and 6.4, and adds Kafka 3.0 and 4.0 before a release. A behaviour the TCK checks for one system is checked for all of them, which is how "a missing number is never zero" stays true across four very different brokers. If you need another system, [writing a driver](https://github.com/sudoitir/openbroker/blob/main/docs/writing-a-driver.md) starts there.

## When not to use it {#when-not-to-use-it}

- **One system, one job.** If your service only produces to Kafka, `kafka-clients` or Spring for Apache Kafka is the shorter path. OpenBroker earns its keep when the same code meets more than one system, or when you want previews, honest counts and per-node outcomes.
- **Stability over everything.** It is `0.x`: the API can change between minor versions until 1.0, and breaking changes are marked in the release notes.
- **Something a system alone has.** Reach it through `cluster.unwrap(…)` (the Kafka `Admin`, Artemis management), and accept that this part of your code is not portable.

## Where to go next {#where-to-go-next}

![Every cluster on one line, on Artemis, Kafka, RabbitMQ and ActiveMQ Classic: what arrives, what waits on one scale, what leaves and how many nodes answer, with 5 of 6 in red. Below, the charts, the other backlogs and what happened.](/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis/dashboard-clusters-light.webp)

Read the [OpenBroker README](https://github.com/sudoitir/openbroker) and its decision records, or see what a whole product looks like on top of it: Rahdar puts Kafka, RabbitMQ and Artemis clusters in one estate, and its [lessons from building a broker-neutral console](/blog/2026-12-lessons-building-a-broker-neutral-console) explain why the vocabulary looks the way it does. Its [quickstart](/guide/quickstart) runs in a few minutes.

If OpenBroker saves you from writing the same tool three times, a star on [GitHub](https://github.com/sudoitir/openbroker) is the best way to say so.

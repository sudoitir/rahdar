---
title: "کار با کافکا، RabbitMQ و Artemis در جاوا با یک API: OpenBroker"
description: "OpenBroker برای message brokerها همان کاری را می‌کند که JDBC برای پایگاه داده کرد: یک API جاوا برای کافکا، RabbitMQ و Artemis، با درایور جدا و Spring Boot."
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

# کار با کافکا، RabbitMQ و Artemis در جاوا با یک API: OpenBroker {#one-java-api-for-kafka-rabbitmq-and-artemis-openbroker}

یک ابزار ساده می‌خواهید که backlog همهٔ صف‌ها را چاپ کند. برای کافکا باید با `Admin` آفست‌ها را بگیرید و از هم کم کنید. برای RabbitMQ سراغ HTTP API مدیریتش می‌روید و JSON می‌خوانید. Artemis هم Jolokia یا JMX می‌خواهد با یک فهرست اسم MBean. عملاً سه ابزار نوشته‌اید. هر کدام هم چیز دیگری را «صف» می‌داند و هیچ‌کدام نمی‌گوید عددی که داده دقیق است یا نه.

این مشکل را جاوا در دههٔ ۱۹۹۰ برای پایگاه داده حل کرد. JDBC یک API شد و تفاوت‌ها رفتند داخل درایوری که به classpath اضافه می‌کنید. [OpenBroker](https://github.com/sudoitir/openbroker) همین کار را برای message brokerها می‌کند. Rahdar روی آن ساخته شده، مجوزش Apache-2.0 است و در Maven Central هست. اینجا چند نمونه کد می‌بینید که نشان می‌دهد کار با آن در یک برنامه چه شکلی است. کدها با نسخهٔ منتشرشدهٔ `0.27.0` کامپایل شده‌اند.

**خلاصه**

- `openbroker-api` یک API جاواست که به هیچ framework وابسته نیست (فقط JSpecify را لازم دارد). درایورهای کافکا، RabbitMQ و Artemis مثل درایور JDBC با `ServiceLoader` پیدا می‌شوند.
- هر منبع یک class مشترک بین همهٔ بروکرها دارد (destination، subscription، consumer و ...) و نوع اصلی‌اش هم حفظ می‌شود. quorum queue در RabbitMQ همچنان quorum queue است.
- کنار هر عدد معلوم است دقیق است، تخمینی یا ناموجود، و عددی که خوانده نشده هیچ‌وقت صفر نشان داده نمی‌شود. درخواستی که به کل کلاستر می‌رود نتیجهٔ هر نود را جدا برمی‌گرداند.
- هر تغییر پیش‌نمایش دارد و با etag اجرا می‌شود. پس می‌شود به API گفت «همان تاپیکی را حذف کن که الان دیدم».
- starter مخصوص Spring Boot 4 از روی `application.yml` برایتان bean از نوع `ClusterConnection` می‌سازد، با health، متریک و tracing. هنوز به 1.0 نرسیده و API ممکن است بین نسخه‌های minor عوض شود.

## اضافه کردن به پروژه {#add-it}

BOM را import کنید و بعد خود API و درایورهایی را که لازم دارید بیاورید. scope درایورها runtime است، چون کد شما مستقیم با کلاس‌هایشان کاری ندارد:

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

جاوا 25 لازم است. موقع نوشتن این متن آخرین نسخه در Maven Central `0.27.0` بود. نسخهٔ فعلی را از [badge داخل README](https://github.com/sudoitir/openbroker) ببینید.

## backlog کافکا و RabbitMQ با یک کد {#every-backlog-from-two-different-systems}

همان ابزاری که اول نوشته گفتیم اینجا یک برنامه است، برای یک کلاستر RabbitMQ و یک کلاستر کافکا. فقط `ConnectRequest` آن‌ها فرق دارد. به RabbitMQ از طریق management و AMQP وصل می‌شویم و به کافکا با آدرس bootstrap.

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

به سه چیز در این حلقه دقت کنید:

- **`ResourceClass.SUBSCRIPTION`** یعنی جایی که consumer از آن می‌خواند. در RabbitMQ می‌شود classic queue، quorum queue یا stream، در کافکا یک consumer group روی یک تاپیک، و در Artemis یک صف. نوع اصلی در id هر ردیف می‌ماند، مثل `kafka.group-topic`.
- **`MetricKeys.BACKLOG`** برای همهٔ بروکرها همین کلید است و مقدارش یک `Precision` هم دارد. عمق صف در Artemis دقیق است. lag کافکا که از آفست‌ها حساب شده، یا تعدادی که از آمار نمونه‌برداری‌شدهٔ RabbitMQ می‌آید، تخمینی است و کد بالا جلویش `~` می‌گذارد. اگر سیستم نتواند backlog را گزارش کند اصلاً مقداری نیست و به جای 0 می‌نویسیم unavailable.
- **`orThrow()`** نتیجه را از داخل `Partial` بیرون می‌آورد. خواندن از کل کلاستر نتیجهٔ هر نود را جدا دارد، پس اگر بخواهید می‌توانید نشان بدهید «دو نود از سه تا جواب دادند». اگر هم برایتان مهم نیست، exception بگیرید.

## پیش‌نمایش، بعد اجرا با etag {#changes-are-previewed-then-run-against-an-etag}

عملیاتی که چیزی را پاک یا عوض می‌کنند در OpenBroker دو مرحله دارند. با `preview` از بروکر می‌پرسید چه اتفاقی می‌افتد و چیزی عوض نمی‌شود. با `execute` کار را انجام می‌دهید، به شرطی که وضعیت هنوز همان باشد. حذف یک تاپیک کافکا این‌طور می‌شود:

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

تخمینی که پیش‌نمایش می‌دهد از نوع `Count` است که sealed است. پس کامپایلر نمی‌گذارد حالت «نامعلوم» را جا بیندازید و فقط برای «حدود ۴ میلیون» کد بنویسید.

etag یک تاپیک از شناسهٔ تاپیک و تعداد پارتیشن‌هایش ساخته می‌شود. اگر بین پیش‌نمایش و حذف، تاپیک را پاک کرده و با همان اسم دوباره ساخته باشند، یا پارتیشن به آن اضافه شده باشد، `execute` با `FAILED_PRECONDITION` خطا می‌دهد و چیزی حذف نمی‌شود. `BrokerException` هم status و دلیل دارد و می‌گوید تلاش دوباره امن است یا نه، پس لازم نیست متن خطا را parse کنید.

صفحه‌هایی از Rahdar که اول پیش‌نمایش نشان می‌دهند و بعد باید دکمه را نگه داشت از همین API استفاده می‌کنند. اینکه در عمل قبل از حذف چه چیزهایی را باید دید در [حذف تاپیک کافکا](/fa/blog/2026-12-delete-kafka-topic-safely) آمده است.

## استفاده در Spring Boot {#in-a-spring-boot-application}

`openbroker-spring-boot-starter` و یک درایور را اضافه کنید و اتصال‌ها را در `application.yml` بنویسید. اگر درایور کافکا یا Artemis روی classpath باشد و `spring.kafka.*` یا `spring.artemis.*` را از قبل تنظیم کرده باشید، starter خودش اتصالی به اسم `kafka` یا `artemis` می‌سازد. بقیه را خودتان تعریف می‌کنید:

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

برای هر اتصال یک bean از نوع `ClusterConnection` ساخته می‌شود (و یکی از نوع `Transport` برای پیام‌رسانی) که با اسمش آن را می‌گیرید:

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

اگر به جای `system: kafka` بنویسید `rabbitmq`، این کلاس تغییری لازم ندارد. اگر اسم یک option را اشتباه نوشته باشید برنامه بالا نمی‌آید و در خطا اسم اتصال و کلید هست، ولی مقدارش هیچ‌وقت چاپ نمی‌شود. با Actuator روی classpath هر اتصال یک health indicator دارد. متریک‌ها هم اگر Micrometer باشد به آن می‌روند و spanها به OpenTelemetry.

## فرستادن و گرفتن پیام {#messaging-with-stated-guarantees}

با OpenBroker پیام هم می‌شود فرستاد و گرفت. `cluster.transport()` یک کلاینت پیام‌رسانی است که در آن برای هر link می‌گویید چه تضمینی می‌خواهید: at most once، at least once یا transacted. اگر درایور نتواند آن را رعایت کند قبول نمی‌کند، و بی‌خبر تضمین ضعیف‌تری به شما نمی‌دهد.

ارسال هم سقف دارد و وقتی پر باشد `offer` به جای اینکه تا ابد منتظر بماند `Full` برمی‌گرداند. پردازش در چند lane روی virtual threadها انجام می‌شود، ترتیب پیام‌های هر key حفظ می‌شود و retry را خود کتابخانه انجام می‌دهد و پیامی که باز هم پردازش نشود به یک dead letter destination می‌رود. در [README](https://github.com/sudoitir/openbroker#messaging) جدولی هست که برای هر تضمین می‌گوید با قطع شدن link، restart بروکر، failover، crash کلاینت یا گم شدن جواب، چه پیامی از دست می‌رود یا تکراری می‌شود.

## درایورها چطور تست می‌شوند {#drivers-are-proved-not-promised}

`openbroker-tck` مجموعه‌ای از تست‌های abstract در JUnit است که هر درایور باید روی بروکر واقعی از آن‌ها رد شود. در CI روی Kafka 2.1، 3.9 و 4.4، RabbitMQ 3.13 و 4.4، Artemis 2.33 و 2.57 و ActiveMQ Classic 5.18 و 6.4 اجرا می‌شود و قبل از هر انتشار Kafka 3.0 و 4.0 هم اضافه می‌شوند.

چیزی که برای یک سیستم تست شود برای همه تست می‌شود. مثلاً اینکه عدد ناموجود هیچ‌وقت صفر نشود روی هر چهار بروکر چک می‌شود. اگر سیستم دیگری لازم دارید از [راهنمای نوشتن درایور](https://github.com/sudoitir/openbroker/blob/main/docs/writing-a-driver.md) شروع کنید.

## کجا به OpenBroker نیاز ندارید {#when-not-to-use-it}

- **یک سیستم و یک کار دارید.** اگر سرویستان فقط در کافکا پیام می‌نویسد، `kafka-clients` یا Spring for Apache Kafka ساده‌تر است. OpenBroker وقتی می‌ارزد که همان کد با بیش از یک سیستم کار کند، یا پیش‌نمایش و دقت عددها و نتیجهٔ هر نود را بخواهید.
- **به API کاملاً پایدار نیاز دارید.** نسخه‌اش هنوز `0.x` است و تا 1.0 ممکن است API بین نسخه‌های minor عوض شود. تغییرهای ناسازگار در release notes علامت دارند.
- **چیزی می‌خواهید که فقط یک بروکر دارد.** با `cluster.unwrap(…)` به آن می‌رسید (`Admin` در کافکا، management در Artemis)، ولی این بخش از کدتان دیگر روی بروکر دیگری کار نمی‌کند.

## از کجا ادامه بدهید {#where-to-go-next}

![هر کلاستر در یک خط، برای Artemis، کافکا، RabbitMQ و ActiveMQ Classic: چقدر پیام می‌آید، چقدر مانده، چقدر می‌رود و چند نود جواب می‌دهند، که ۵ از ۶ قرمز است. پایین‌تر نمودارها، بقیهٔ backlogها و رویدادها آمده‌اند.](/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis/dashboard-clusters-light.webp)

[README خود OpenBroker](https://github.com/sudoitir/openbroker) و تصمیم‌های ثبت‌شده‌اش را بخوانید. برای دیدن محصولی که روی آن ساخته شده هم Rahdar هست که کلاسترهای کافکا، RabbitMQ و Artemis را یک جا نشان می‌دهد و با [شروع سریع](/fa/guide/quickstart) چند دقیقه‌ای بالا می‌آید. در [هفت درس از ساختن یک کنسول برای message broker](/fa/blog/2026-12-lessons-building-a-broker-neutral-console) هم نوشته‌ایم این اصطلاح‌های مشترک از کجا آمده‌اند.

اگر OpenBroker شما را از نوشتن همان ابزار برای بار سوم خلاص کرد، در [GitHub](https://github.com/sudoitir/openbroker) به آن استار بدهید.

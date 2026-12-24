---
title: "یک API جاوا برای Kafka، RabbitMQ و Artemis: OpenBroker"
description: "OpenBroker درایورهایی به سبک JDBC برای message brokerهاست: یک API جاوا برای بررسی، گرداندن و جابه‌جایی پیام در Kafka، RabbitMQ و ActiveMQ Artemis، همراه با Spring Boot."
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

# یک API جاوا برای Kafka، RabbitMQ و Artemis: OpenBroker {#one-java-api-for-kafka-rabbitmq-and-artemis-openbroker}

ابزاری بنویسید که backlog همهٔ صف‌ها را فهرست کند، و آن را سه بار خواهید نوشت. Kafka کلاینت `Admin` و حساب offset می‌خواهد. RabbitMQ، HTTP API مدیریتش و یک parser برای JSON. ActiveMQ Artemis هم Jolokia یا JMX و فهرستی از نام MBeanها. هر جواب با واژگان خودش برمی‌گردد، با تصور خودش از اینکه «صف» چیست، و هیچ‌کدام نمی‌گوید عدد دقیق است یا نه.

جاوا این مسئله را برای پایگاه‌های داده در دههٔ ۱۹۹۰ حل کرد. JDBC به همهٔ پایگاه‌های داده یک API داد و تفاوت‌ها را به درایورهایی سپرد که به class path اضافه می‌کنید. [OpenBroker](https://github.com/sudoitir/openbroker) همین کار را برای message brokerها می‌کند. SDKی است که Rahdar روی آن ساخته شده، مجوز Apache-2.0 دارد و در Maven Central منتشر شده است. این نوشته نشان می‌دهد از دید یک برنامه چه شکلی دارد، با کدی که روی artifactهای منتشرشدهٔ `0.27.0` کامپایل شده است.

**خلاصه**

- `openbroker-api` یک API جاوای مستقل از framework است (فقط به JSpecify وابسته است). درایورهای Kafka، RabbitMQ و Artemis مثل درایورهای JDBC از راه `ServiceLoader` وصل می‌شوند.
- هر منبع یک کلاس مستقل از broker دارد (destination، subscription، consumer و ...) و نوع بومی خودش را هم نگه می‌دارد؛ پس quorum queue در RabbitMQ همچنان quorum queue است.
- عددها می‌گویند چقدر مطمئن‌اند: دقیق، تخمینی یا ناموجود، و هرگز صفری بی‌صدا. فراخوانی‌هایی که کل کلاستر را می‌گیرند نتیجهٔ هر node را برمی‌گردانند.
- تغییرها پیش‌نمایش می‌شوند و با یک etag اجرا می‌شوند، پس «همان topicی را حذف کن که الان دیدم» چیزی است که API می‌تواند بیانش کند.
- یک starter برای Spring Boot 4 فایل `application.yml` را به beanهای `ClusterConnection` تبدیل می‌کند، با health، metric و tracing. هنوز پیش از 1.0 است و API ممکن است بین نسخه‌های minor تغییر کند.

## اضافه کردنش {#add-it}

BOM را import کنید و API را به‌علاوهٔ درایورهایی که لازم دارید اضافه کنید. درایورها وابستگی runtime هستند، چون کد شما هیچ‌وقت به کلاس‌هایشان دست نمی‌زند:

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

جاوا 25 لازم است. `0.27.0` هنگام نوشتن این مطلب آخرین نسخه در Maven Central بود؛ نسخهٔ فعلی را از [نشان README](https://github.com/sudoitir/openbroker) ببینید.

## همهٔ backlogها، از دو سیستم متفاوت {#every-backlog-from-two-different-systems}

این همان ابزار پاراگراف اول است، یک بار، برای یک کلاستر RabbitMQ و یک کلاستر Kafka. فقط `ConnectRequest` فرق می‌کند: RabbitMQ از راه management plane و AMQP در دسترس است و Kafka از راه آدرس bootstrap.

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

سه چیز در این حلقه نکتهٔ اصلی کتابخانه‌اند:

- **`ResourceClass.SUBSCRIPTION`** یعنی «چیزی که یک consumer از آن می‌خواند». در RabbitMQ صف classic، quorum queue یا stream است؛ در Kafka یک consumer group که یک topic را می‌خواند؛ در Artemis یک صف. شناسهٔ هر ردیف نوع بومی را نگه می‌دارد، مثل `kafka.group-topic`.
- **`MetricKeys.BACKLOG`** همه‌جا همان کلید است و مقدارش یک `Precision` دارد. عمق صف در Artemis دقیق است. lagی که از offsetها جمع زده شده در Kafka، یا شمارشی که از آمار نمونه‌برداری‌شدهٔ مدیریت RabbitMQ می‌آید، تخمین است و کد بالا آن را با `~` چاپ می‌کند. backlogی که سیستم نمی‌تواند گزارش کند وجود ندارد، و کد به جای 0 می‌نویسد unavailable.
- **`orThrow()`** یک `Partial` را باز می‌کند. خواندنی که کل کلاستر را می‌گیرد نتیجهٔ هر node را برمی‌گرداند؛ پس ابزاری که می‌خواهد بگوید «دو node از سه جواب دادند» می‌تواند، و ابزاری که اهمیتی نمی‌دهد می‌تواند استثنا پرتاب کند.

## تغییرها اول پیش‌نمایش و بعد با یک etag اجرا می‌شوند {#changes-are-previewed-then-run-against-an-etag}

عملیات مخرب در OpenBroker دو گام دارد. `preview` از broker می‌پرسد عملیات چه خواهد کرد و چیزی را تغییر نمی‌دهد؛ `execute` آن را با یک پیش‌شرط اجرا می‌کند. این حذف یک topic در Kafka است:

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

تخمین پیش‌نمایش یک `Count` است، یک نوع sealed، پس کامپایلر وادارتان می‌کند «نامعلوم» را هم مثل «حدود ۴ میلیون» مدیریت کنید. etag یک topic در Kafka، شناسهٔ topic به‌علاوهٔ تعداد partitionهای آن است: اگر topic بین پیش‌نمایش و حذف با همان نام حذف و دوباره ساخته شده باشد، یا partition اضافه گرفته باشد، `execute` با `FAILED_PRECONDITION` شکست می‌خورد و چیزی حذف نمی‌شود. `BrokerException` یک وضعیت، یک دلیل و اینکه تلاش دوباره امن است یا نه را دارد، پس فراخواننده‌ها لازم نیست پیام‌ها را parse کنند.

این همان APIای است که پشت صفحه‌های «پیش‌نمایش، بعد فشار بده و نگه دار» در Rahdar است. جنبهٔ عملیاتی‌اش را در [حذف ایمن topic در Kafka](/fa/blog/2026-12-delete-kafka-topic-safely) نوشته‌ایم.

## در یک برنامهٔ Spring Boot {#in-a-spring-boot-application}

`openbroker-spring-boot-starter` و یک درایور اضافه کنید و اتصال‌ها را در `application.yml` تعریف کنید. اگر یک درایور Kafka یا Artemis روی class path باشد و `spring.kafka.*` یا `spring.artemis.*` از قبل تنظیم شده باشند، starter خودش اتصالی به نام `kafka` یا `artemis` می‌سازد. برای هر چیز دیگر، نامش را بدهید:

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

هر اتصال یک bean از نوع `ClusterConnection` می‌شود (و برای پیام‌رسانی یک bean از نوع `Transport`) که با نامش qualify شده است:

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

`system: kafka` را با `rabbitmq` عوض کنید و کلاس تغییری نمی‌کند. گزینه‌ای که غلط تایپ شده، راه‌اندازی را با نام اتصال و کلید متوقف می‌کند، و هرگز مقدار را چاپ نمی‌کند. اگر Actuator روی class path باشد، هر اتصال یک health indicator می‌گیرد؛ metricها به Micrometer و spanها به OpenTelemetry می‌روند، هر جا که حاضر باشند.

## پیام‌رسانی با تضمین‌های اعلام‌شده {#messaging-with-stated-guarantees}

OpenBroker فقط برای مدیریت نیست. `cluster.transport()` یک کلاینت پیام‌رسانی است که در آن هر link تضمینش را اعلام می‌کند (at most once، at least once، تراکنشی) و درایور آنچه را نمی‌تواند نگه دارد رد می‌کند، به جای اینکه بی‌صدا تنزلش دهد. ارسال محدود است و `offer` به جای انتظار بی‌پایان `Full` برمی‌گرداند؛ پردازش در laneهایی روی virtual threadها اجرا می‌شود، با ترتیب برای هر key و retry مدیریت‌شده که به یک dead-letter destination ختم می‌شود. [README](https://github.com/sudoitir/openbroker#messaging) جدولی دارد از اینکه در هر خرابی (قطع link، راه‌اندازی دوبارهٔ broker، failover، از کار افتادن کلاینت، گم شدن پاسخ) برای هر تضمین چه چیزی گم یا تکراری می‌شود.

## درایورها اثبات می‌شوند، نه وعده داده {#drivers-are-proved-not-promised}

`openbroker-tck` مجموعه‌ای از تست‌های قراردادی انتزاعی JUnit است که هر درایور روی یک broker واقعی گسترشش می‌دهد. CI آن را برای Kafka 2.1، 3.9 و 4.4، RabbitMQ 3.13 و 4.4، Artemis 2.33 و 2.57، و ActiveMQ Classic 5.18 و 6.4 اجرا می‌کند و پیش از هر انتشار Kafka 3.0 و 4.0 را هم اضافه می‌کند. رفتاری که TCK برای یک سیستم بررسی می‌کند برای همه بررسی می‌شود، و همین است که «عدد گم‌شده هرگز صفر نیست» را در چهار broker بسیار متفاوت درست نگه می‌دارد. اگر به سیستم دیگری نیاز دارید، [نوشتن یک درایور](https://github.com/sudoitir/openbroker/blob/main/docs/writing-a-driver.md) از همین‌جا شروع می‌شود.

## کی از آن استفاده نکنید {#when-not-to-use-it}

- **یک سیستم، یک کار.** اگر سرویستان فقط در Kafka تولید می‌کند، `kafka-clients` یا Spring for Apache Kafka مسیر کوتاه‌تری است. OpenBroker وقتی ارزشش را نشان می‌دهد که همان کد با بیش از یک سیستم روبه‌رو شود، یا پیش‌نمایش، شمارش صادقانه و نتیجهٔ هر node را بخواهید.
- **پایداری بالاتر از همه چیز.** نسخه‌اش `0.x` است: API تا 1.0 ممکن است بین نسخه‌های minor تغییر کند، و تغییرهای ناسازگار در یادداشت‌های انتشار علامت می‌خورند.
- **چیزی که فقط یک سیستم دارد.** از راه `cluster.unwrap(…)` به آن برسید (`Admin` در Kafka، مدیریت Artemis) و بپذیرید که این بخش از کدتان قابل‌حمل نیست.

## قدم بعدی {#where-to-go-next}

![هر کلاستر در یک خط، روی Artemis، Kafka، RabbitMQ و ActiveMQ Classic: چه می‌رسد، چه روی یک مقیاس مشترک منتظر است، چه می‌رود و چند نود پاسخ می‌دهد، با ۵ از ۶ به رنگ قرمز. زیر آن‌ها نمودارها، backlogهای دیگر و رویدادها.](/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis/dashboard-clusters-light.webp)

[README در OpenBroker](https://github.com/sudoitir/openbroker) و سوابق تصمیم‌هایش را بخوانید، یا ببینید یک محصول کامل روی آن چه شکلی دارد: Rahdar کلاسترهای Kafka، RabbitMQ و Artemis را در یک estate می‌گذارد، و [درس‌هایی از ساختن یک کنسول مستقل از broker](/fa/blog/2026-12-lessons-building-a-broker-neutral-console) توضیح می‌دهد چرا واژگانش این شکلی است. [شروع سریع](/fa/guide/quickstart) آن چند دقیقه طول می‌کشد.

اگر OpenBroker شما را از نوشتن یک ابزار برای بار سوم نجات داد، یک ستاره در [GitHub](https://github.com/sudoitir/openbroker) بهترین راه گفتنش است.

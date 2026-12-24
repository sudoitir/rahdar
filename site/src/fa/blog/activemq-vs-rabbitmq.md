---
title: "مقایسه ActiveMQ و RabbitMQ: تفاوت Classic و Artemis در عمل"
description: "مقایسهٔ ActiveMQ Classic و Artemis با RabbitMQ: یک پیام خراب روی هر سه بروکر چند بار تحویل داده می‌شود، آخرش کجا می‌رود و کدام بروکر به کار شما می‌آید."
date: 2027-01-12
author: Mahdi Amirabdollahi
tags:
  - activemq
  - artemis
  - rabbitmq
  - dead-letter-queue
  - comparison
image: /blog/activemq-vs-rabbitmq/same-poison-message.webp
---

# مقایسهٔ ActiveMQ و RabbitMQ، با Classic و Artemis جدا از هم {#activemq-vs-rabbitmq}

وقتی کسی می‌گوید ActiveMQ، اول باید پرسید کدامش. Classic و Artemis دو بروکر با کد جدا هستند و تفاوتشان با هم کمتر از تفاوتشان با RabbitMQ نیست. اگر برنامه‌هایتان JMS دارند یا چند پروتکل را روی یک بروکر می‌خواهید، Artemis را بردارید. RabbitMQ برای وقتی است که مسیریابی انعطاف‌پذیر، کلاینت برای زبان‌های مختلف و صفی می‌خواهید که روی چند نود کپی شود. Classic هم اگر الان دارید و کارتان را راه می‌اندازد بماند، ولی من پروژهٔ تازه‌ای را با آن شروع نمی‌کنم.

در بیشتر مقایسه‌ها یک چیز جا افتاده: پیامی که consumer هیچ‌وقت از پسش برنمی‌آید چه می‌شود؟ یک پیام این‌طوری را به هر سه دادم. با تنظیمات پیش‌فرض، یکی ۷ بار تحویلش داد، یکی ۱۰ بار، یکی ۲۱ بار و در چند حالت هم اصلاً تمام نشد. در یکی از این حالت‌ها پیام آخرش پاک شد.

آزمایش را ۲۴ دسامبر ۲۰۲۶ روی بروکرهای تکی با ایمیج‌های `apache/activemq:6.4.0`، `apache/artemis:2.57.0` و `rabbitmq:4.4.0-management` انجام دادم.

## یک پیام خراب روی هر سه بروکر {#the-same-poison-message}

پیام یک سفارش است که مبلغش را با حروف نوشته‌اند: «twelve». روی هر دو ActiveMQ همین حلقهٔ JMS پیام را می‌خواند و فقط کتابخانهٔ کلاینت عوض می‌شد:

```java
Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
MessageConsumer consumer = session.createConsumer(session.createQueue("orders"));
while (consumer.receive(8000) != null) {
    session.rollback();
}
```

برای RabbitMQ کلاینت جاوای خودش را به کار بردم که پیام را با `basic.reject` یا `basic.nack` و `requeue=true` پس می‌داد.

![تعداد تحویل یک پیام خراب. ActiveMQ Classic با کلاینت OpenWire بعد از 7 تحویل آن را به ActiveMQ.DLQ برد و با کلاینت AMQP 1.0 در 10 ثانیه 170 بار تحویل داد و ادامه داشت. Artemis با هر دو کلاینت بعد از 10 تحویل آن را به DLQ برد. RabbitMQ روی quorum queue با basic.reject بعد از 21 تحویل پیام را دور انداخت، با basic.nack در 20 ثانیه 1,978 بار و روی صف classic در 10 ثانیه 4,264 بار تحویل داد و هر دو ادامه داشت](/blog/activemq-vs-rabbitmq/same-poison-message.webp)

آن‌هایی را که تمام نمی‌شد خودم متوقف کردم. پس عددشان فقط می‌گوید سقفی در کار نیست و نباید سرعت بروکرها را از رویش مقایسه کرد.

به فاصلهٔ بین تلاش‌ها هم نگاه کنید. کلاینت Classic هر بار یک ثانیه صبر می‌کند و هفت تلاشش حدود شش ثانیه طول کشید. Artemis و RabbitMQ به‌صورت پیش‌فرض صبر نمی‌کنند؛ ده تلاش Artemis در حدود ۰٫۳ ثانیه تمام شد و ۲۱ تلاش quorum queue در حدود ۰٫۲ ثانیه. یعنی اگر دیتابیس پنج ثانیه در دسترس نباشد، پیام‌های سالم هم آنجا dead letter می‌شوند.

## چه کسی تلاش‌ها را می‌شمارد {#who-counts}

**در ActiveMQ Classic، خود کلاینت.** [سیاست تحویل دوباره](https://activemq.apache.org/components/classic/documentation/message-redelivery-and-dlq-handling) داخل کلاینت OpenWire است. شش بار دوباره امتحان می‌کند و بعد به بروکر خبر می‌دهد که این پیام خراب است. وقتی در URL کلاینت `maximumRedeliveries=-1` گذاشتم، همان حلقه در ده ثانیه به ۲٬۶۳۹ تحویل رسید و بروکر هم کاری نکرد. کلاینت AMQP 1.0 به‌صورت پیش‌فرض چنین سیاستی ندارد و ۱۷۰ تحویل تصویر بالا از همین‌جا آمده. در Qpid JMS با اضافه کردن `jms.redeliveryPolicy.maxRedeliveries=6` به URL اتصال، دوباره هفت تحویل شد و پیام به `ActiveMQ.DLQ` رفت.

**در Artemis، بروکر.** `max-delivery-attempts` به‌صورت پیش‌فرض ۱۰ است و کلاینت Core و کلاینت AMQP یک نتیجه گرفتند.

**در RabbitMQ بستگی به نوع صف دارد.** quorum queue تا ۲۰ تحویل ناموفق را تحمل می‌کند. صف classic سقفی ندارد، فقط روی پیام علامت می‌زند که قبلاً تحویل شده و دوباره می‌فرستدش.

## basic.nack دیگر در quorum queue شمرده نمی‌شود {#nack-does-not-count}

اگر RabbitMQ را به 4.3 یا بالاتر برده‌اید این یکی را حتماً نگاه کنید. شمارنده‌هایی که consumer می‌دید این‌ها بود:

```text
basic.reject, requeue=true    delivery 21     x-acquired-count=20   x-delivery-count=20
basic.nack,   requeue=true    delivery 1000   x-acquired-count=999
```

از نسخهٔ 4.3 پیامی که با `basic.nack` برگردد [در سقف تحویل حساب نمی‌شود](https://www.rabbitmq.com/docs/quorum-queues#when-is-delivery-count-incremented). قبلاً حساب می‌شد. حالا اگر consumer شما `basic.nack` می‌زند و خیالش از بابت آن سقف راحت است، بی‌هیچ خطایی تا ابد دور خودش می‌چرخد. مستندات می‌گوید به جایش `basic.reject` بگذارید.

## اگر consumer کرش کند {#when-the-consumer-crashes}

یک بار هم به جای پس دادن پیام، پروسهٔ consumer را وقتی پیام دستش بود kill کردم و این کار را پشت سر هم تکرار کردم:

| بروکر | بعد از کرش‌های پیاپی |
| --- | --- |
| Classic، session تراکنشی | بعد از ۷ بار به dead letter queue رفت |
| Classic، `CLIENT_ACKNOWLEDGE` | بعد از ۲۵ بار هنوز تحویل می‌شد و متوقفش کردم |
| Artemis، `CLIENT_ACKNOWLEDGE` | بعد از ۱۰ بار به dead letter queue رفت |
| RabbitMQ، quorum queue | بعد از ۲۱ بار دور انداخته شد |
| RabbitMQ، صف classic | بعد از ۴ بار هنوز بود، بدون هیچ شمارنده‌ای |

پس در Classic پیامی که consumer را می‌اندازد ممکن است همین‌طور بچرخد و هیچ‌وقت کنار نرود. بستگی دارد session را چطور باز کرده باشید.

## listener با AMQP که روی هر سه تمام نمی‌شود {#amqp-listener}

یک حالت روی هیچ‌کدام سقف نداشت. با کلاینت Qpid JMS یک `MessageListener` در حالت `AUTO_ACKNOWLEDGE` گذاشتم که exception می‌اندازد. شمارندهٔ تحویل هر بار همان ۱ بود. در اجراهای ۸ تا ۱۵ ثانیه‌ای، Classic به ۶٬۲۹۲ تحویل رسید، Artemis به ۴٬۳۶۷ و quorum queue در RabbitMQ به ۱٬۱۹۶، و هر بار خودم متوقفش کردم. این رفتار با نتیجهٔ `released` در AMQP جور درمی‌آید، یعنی consumer می‌گوید «من در پردازشش شکست نخوردم، بدهیدش به یکی دیگر». گزینهٔ `maxRedeliveries` هم اینجا روی Classic اثری نداشت.

همین listener با کلاینت JMS خود بروکرها روی Classic بعد از ۷ تحویل و روی Artemis بعد از ۱۰ تحویل تمام شد. اگر با AMQP 1.0 کار می‌کنید نگذارید exception از listener بیرون بیاید. روی Artemis، session تراکنشی با rollback درست شمرده شد.

## در dead letter چه چیزی می‌ماند {#what-the-dead-letter-tells-you}

RabbitMQ تا وقتی dead letter exchange تعریف نکرده باشید چیزی نگه نمی‌دارد، برای همین اینجا یکی اضافه کردم. خروجی کوتاه شده است:

```text
ActiveMQ Classic   original destination queue://orders (an OpenWire field)
                   dlqDeliveryFailureCause=java.lang.Throwable: Delivery[7] exceeds redelivery policy limit:
                   RedeliveryPolicy {..., maximumRedeliveries = 6, ...},
                   cause:java.lang.IllegalArgumentException: cannot parse amount: twelve

Artemis            _AMQ_ORIG_ADDRESS=orders  _AMQ_ORIG_QUEUE=orders  _AMQ_ORIG_MESSAGE_ID=117

RabbitMQ           x-death=[{reason=delivery_limit, count=1, queue=q.quorum, routing-keys=[q.quorum], time=...}]
                   x-delivery-count=21
```

فقط Classic متن exception را نگه داشته بود. این را کلاینت به بروکر می‌گوید و فقط هم برای listener؛ بعد از rollback آخر همان متن نوشته بود `cause:null`. از Artemis می‌فهمید پیام از کجا آمده ولی نمی‌فهمید چرا رد شده. RabbitMQ دلیل می‌نویسد، منتها `delivery_limit` دلیل بروکر است و از خطای برنامهٔ شما چیزی نمی‌گوید.

Classic یک دام دیگر هم دارد. پیام non-persistent بعد از هفت بار شکست غیبش زد و در `ActiveMQ.DLQ` هم چیزی نبود. این [پیش‌فرض مستند](https://activemq.apache.org/components/classic/documentation/message-redelivery-and-dlq-handling) آن است. Artemis همان پیام را به `DLQ` برد.

## تنظیم‌هایی که اول عوض می‌کنم {#settings}

**Classic:** به جای یک dead letter queue برای همه، هر صف مال خودش را داشته باشد و پیام‌های non-persistent هم به آن بروند. سقف را هم در URL کلاینت بگذارید. با این دو تغییر پیام من بعد از سه تحویل به `DLQ.orders` رفت.

```xml
<policyEntry queue=">">
  <deadLetterStrategy>
    <individualDeadLetterStrategy queuePrefix="DLQ." processNonPersistent="true"/>
  </deadLetterStrategy>
</policyEntry>
```

```text
tcp://localhost:61616?jms.redeliveryPolicy.maximumRedeliveries=2
```

**Artemis:** بین تلاش‌ها فاصله بگذارید. با این تکه در `broker.xml`، تلاش پنجم هشت ثانیه بعد از اولی بود و بعد پیام به `DLQ` رفت:

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>2000</redelivery-delay>
</address-setting>
```

**RabbitMQ:** هر صفی که برایتان مهم است dead letter exchange لازم دارد. خود exchange و صفی که به آن وصل است باید از قبل ساخته شده باشند. برای فاصله انداختن بین تلاش‌ها، quorum queue از 4.3 به بعد [delayed retry](https://www.rabbitmq.com/docs/quorum-queues#delayed-retry) دارد که به‌صورت پیش‌فرض خاموش است و من امتحانش نکرده‌ام.

```bash
rabbitmqctl set_policy orders-dlx '^q\.' '{"dead-letter-exchange":"dlx"}' --apply-to queues
```

## پروتکل‌ها، HA و مدیریت {#protocols-ha-management}

این جدول را از مستندات و فایل‌های تنظیمات پیش‌فرض درآورده‌ام و آزمایشش نکرده‌ام.

| | ActiveMQ Classic | Artemis | RabbitMQ |
| --- | --- | --- | --- |
| پروتکل | [OpenWire، AMQP 1.0، MQTT، STOMP](https://activemq.apache.org/components/classic/documentation/protocols)؛ در فایل پیش‌فرض 6.4.0 فقط OpenWire باز است | Core، AMQP 1.0، MQTT، STOMP و OpenWire، همه روی پورت 61616 | [AMQP 1.0 و 0-9-1](https://www.rabbitmq.com/docs/protocols)؛ MQTT، STOMP و stream با پلاگین |
| JMS | کلاینت خودش | کلاینت خودش | یک [کلاینت JMS جدا](https://www.rabbitmq.com/client-libraries/jms-client) |
| HA | [فایل‌سیستم یا دیتابیس مشترک](https://activemq.apache.org/components/classic/documentation/masterslave) با یک بروکر فعال | primary و backup، با [shared store یا replication](https://artemis.apache.org/components/artemis/documentation/latest/ha.html) | quorum queue روی نودهای کلاستر کپی می‌شود؛ [صف classic کپی نمی‌شود](https://www.rabbitmq.com/docs/classic-queues) |
| مدیریت | کنسول وب، Jolokia روی HTTP | کنسول وب، Jolokia روی HTTP | Management UI، HTTP API، `rabbitmqctl` |

در هر دو ActiveMQ وقتی بروکر می‌افتد یک بروکر دیگر کل کار را دست می‌گیرد. در RabbitMQ هر quorum queue برای خودش leader دارد. اینکه یک جفت Artemis کجا به مشکل می‌خورد در [HA و split brain در Artemis](/fa/blog/2026-12-artemis-high-availability-live-backup-split-brain) آمده است.

## کدام را انتخاب کنیم {#which-one-to-choose}

- **Artemis** برای برنامه‌های JMS، برای چند پروتکل روی یک بروکر، و وقتی می‌خواهید سقف تلاش‌ها دست کسی باشد که بروکر را اداره می‌کند.
- **RabbitMQ** وقتی پیام‌ها باید بر اساس key یا الگو بین صف‌های زیادی پخش شوند، تیم‌ها با زبان‌های مختلف کار می‌کنند، یا صف باید بدون storage مشترک از افتادن یک نود جان به در ببرد. دادهٔ مهم را در quorum queue بگذارید.
- **ActiveMQ Classic** اگر همین الان دارید و کارتان را راه می‌اندازد.

برای رفتن از Classic به Artemis لازم نیست از روز اول کلاینت را عوض کنید. کلاینت Classic 6.4.0 در آزمایش من با Artemis کار کرد، فقط سیاست خودش را هم با خودش آورد و پیام بعد از ۷ تحویل dead letter شد، نه ۱۰ تا.

اگر باید پیام‌های قدیمی را دوباره بخوانید سراغ کافکا یا streamهای RabbitMQ بروید. دربارهٔ آن در [مقایسهٔ کافکا، RabbitMQ و ActiveMQ Artemis](/fa/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate) نوشته‌ایم.

همهٔ این‌ها با یک پیام کوچک و بروکر تکی بود. throughput را اندازه نگرفتم، failover را امتحان نکردم و بیشتر حالت‌ها را فقط یک بار اجرا کردم.

## وضعیت در Rahdar {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) یک کنسول متن‌باز برای ActiveMQ Classic، Artemis، RabbitMQ و کافکا است. dead letterهای تازه را روی هر دو ActiveMQ نشان می‌دهد و در بررسی تنظیمات، آدرس‌های Artemis را که dead letter address ندارند یا تلاش دوباره‌شان سقف ندارد پیدا می‌کند. برگرداندن dead letterهای RabbitMQ را هنوز ندارد و برای آن [shovel](/fa/blog/rabbitmq-replay-dead-letter-queue-shovel) هست. جزئیات در راهنمای [Classic](/fa/guide/activemq)، [Artemis](/fa/guide/artemis) و [RabbitMQ](/fa/guide/rabbitmq) آمده است.

<small>Apache ActiveMQ، Apache ActiveMQ Artemis، Apache Kafka و RabbitMQ علامت‌های تجاری صاحبانشان هستند. Rahdar به آن‌ها وابسته نیست و مورد تأیید آن‌ها هم نیست.</small>

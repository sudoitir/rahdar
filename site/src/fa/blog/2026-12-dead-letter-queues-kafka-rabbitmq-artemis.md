---
title: "Dead letter queue در Kafka، RabbitMQ و Artemis چه فرقی دارد"
description: "dead letter queue چیست، در Kafka، RabbitMQ و Artemis چه کسی پیام را مرده حساب می‌کند، بدون تنظیم چه پیش می‌آید و چطور امن پیام‌ها را برگردانیم."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - dead-letter-queue
  - kafka
  - rabbitmq
  - artemis
  - operations
image: /blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp
---

# Dead letter queue در Kafka، RabbitMQ و Artemis چه فرقی دارد {#dead-letter-queue-how-kafka-rabbitmq-and-artemis-differ}

پیام‌هایی که پردازش یا تحویلشان ممکن نشده به dead letter queue (یا DLQ) می‌روند تا جلوی پیام‌های بعدی را نگیرند و کسی بتواند بررسی‌شان کند. اصل ماجرا همه‌جا یکی است. فرق در این است که چه کسی پیام را مرده حساب می‌کند و اگر کسی جایی برایش تعیین نکرده باشد چه می‌شود.

| | consumer group در Kafka | share group در Kafka (4.4) | RabbitMQ | ActiveMQ Artemis |
| --- | --- | --- | --- | --- |
| چه کسی تصمیم می‌گیرد | برنامه یا فریم‌ورک شما | broker | broker | broker |
| تعداد تلاش پیش‌فرض | هرچه کد شما بگوید | ۵ | quorum queue از نسخهٔ 4.0: بیست بار تحویل دوباره. classic queue: بدون سقف | ۱۰ |
| اگر DLQ تنظیم نشده باشد | کد شما از رکورد رد می‌شود یا می‌ایستد | رکورد archive می‌شود و دیگر تحویل داده نمی‌شود | پیام دور ریخته می‌شود | پیام دور ریخته می‌شود |
| مبدأ کجا نوشته می‌شود | در headerهای فریم‌ورکی که آن را نوشته | headerهای `__dlq.errors.*` | headerهای `x-death` و `x-first-death-*` | `_AMQ_ORIG_ADDRESS` و `_AMQ_ORIG_QUEUE` |
| بازفرستادن | نوشتن یک کپی در topic اصلی | نوشتن یک کپی در topic اصلی | Shovel، یا خواندن و دوباره publish کردن | `retryMessages` و `moveMessages` |

در سه ستون از این چهار ستون، جا افتادن یک تنظیم یعنی از دست رفتن پیام، بدون اینکه برنامه خطایی ببیند. بهتر است قبل از حادثه بررسی‌اش کنید.

ActiveMQ Classic یک broker جداست و قاعدهٔ خودش را دارد: پیام ماندگار (persistent) بعد از شش بار تحویل دوباره، بدون هیچ تنظیمی به صف مشترک `ActiveMQ.DLQ` می‌رود. این کار هم [هزینهٔ خودش](/fa/blog/2026-12-activemq-classic-dashboard) را دارد.

## آیا Kafka dead letter queue دارد؟ {#does-kafka-have-a-dead-letter-queue}

برای consumer group نه. برای share group از Kafka 4.4 به بعد بله. Connect و Streams هم هرکدام راه خودشان را دارند.

### consumer group {#consumer-groups}

broker فقط لاگ و offset هر گروه را نگه می‌دارد و خبر ندارد که کد شما روی یک رکورد خطا داده است. پس dead letter topic را سمت خودتان می‌نویسد. `DeadLetterPublishingRecoverer` در Spring Kafka رکورد ناموفق را به‌صورت پیش‌فرض به `<topic>-dlt` می‌فرستد (در نسخه‌های قدیمی‌تر `<topic>.DLT`) و topic، partition، offset اصلی و exception را در headerها می‌گذارد. بدون فریم‌ورک، همان بلوک catch است که در `orders-dlq` می‌نویسد.

نام‌گذاری اجباری نیست، پس ممکن است `orders.DLT`، `orders-dlq` و `dlq.orders` همگی روی یک کلاستر باشند.

### Connect و Streams {#connect-and-streams}

sink connector در Kafka Connect با `errors.tolerance=all` و `errors.deadletterqueue.topic.name` رکوردهایی را که از پسشان برنمی‌آید در آن topic می‌نویسد. `errors.deadletterqueue.context.headers.enable=true` را هم بگذارید، وگرنه رکوردها بدون `__connect.errors.topic` و بقیهٔ headerهایی می‌رسند که مبدأ را نشان می‌دهند.

Kafka Streams از نسخهٔ 4.2 در [exception handlerهایش از dead letter پشتیبانی می‌کند](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/) و تنظیمش `errors.dead.letter.queue.topic.name` است.

### share group {#share-groups}

share group رکوردها را یکی‌یکی تأیید می‌کند، پس broker می‌داند هر رکورد چند بار تحویل داده شده است. از [Kafka 4.4](https://kafka.apache.org/blog/2026/10/22/apache-kafka-4.4.0-release-announcement/)، رکوردی که consumer آن را reject کند یا از `share.delivery.count.limit` (پیش‌فرض ۵) بگذرد می‌تواند به دست خود broker در یک dead letter topic نوشته شود:

~~~bash
kafka-features.sh --bootstrap-server localhost:9092 upgrade --feature share.version=2

kafka-topics.sh --bootstrap-server localhost:9092 --create \
  --topic dlq.shipping --partitions 1 \
  --config errors.deadletterqueue.group.enable=true

kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name shipping \
  --add-config errors.deadletterqueue.topic.name=dlq.shipping
~~~

topic باید این کار را اجازه بدهد و نامش با `dlq.` شروع شود، مگر اینکه تنظیم `errors.deadletterqueue.topic.name.prefix` در کلاستر چیز دیگری بگوید.

ما با همین تنظیمات روی `apache/kafka:4.4.0` پنج رکورد را reject کردیم. consumer خط فرمان اول headerها، بعد key و بعد value را چاپ کرد:

~~~text
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:0,__dlq.errors.group:shipping,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.  null  null
~~~

key و value هر دو `null` هستند. broker به‌صورت پیش‌فرض فقط می‌نویسد رکورد کجا بوده، نه خود رکورد را. اگر retention زودتر رکورد اصلی را پاک کند، محتوا از دست رفته است. برای کپی شدن خود رکورد، `errors.deadletterqueue.copy.record.enable=true` را روی گروه بگذارید و از این topic مثل topic اصلی محافظت کنید، چون حالا همان داده را دارد.

[KIP-1191](https://cwiki.apache.org/confluence/display/KAFKA/KIP-1191%3A+Dead-letter+queues+for+share+groups) یک محدودیت را هم می‌گوید: اگر broker نتواند در dead letter topic بنویسد و تلاش دوباره هم مشکل را حل نکند، خطا را لاگ می‌کند و رکورد را در هر حال archive می‌کند.

هر کسی که آن را بنویسد، dead letter topic یک topic معمولی است و retention رکوردهایش را پاک می‌کند. با `retention.ms` هفت‌روزه، هفت روز برای تصمیم گرفتن وقت دارید.

## dead letter در RabbitMQ چطور کار می‌کند؟ {#how-do-dead-letters-work-in-rabbitmq}

صف با policy (`dead-letter-exchange`، راهی که RabbitMQ توصیه می‌کند) یا با آرگومان `x-dead-letter-exchange` یک dead letter exchange معرفی می‌کند. پیام به یکی از این چهار دلیل به آنجا می‌رود:

| دلیل | چه وقت |
| --- | --- |
| `rejected` | consumer با requeue برابر false، `basic.reject` یا `basic.nack` بزند |
| `expired` | TTL پیام تمام شود |
| `maxlen` | صف به سقف طولش برسد |
| `delivery_limit` | quorum queue آن را بیش از حد تحویل داده باشد |

exchange پیام را مثل هر publish دیگری مسیریابی می‌کند، پس dead letter queue فقط صفی است که به آن exchange وصل (bind) شده است. اگر exchange وجود نداشته باشد یا هیچ bindingی جور نباشد، پیام از دست می‌رود. تاریخچه در `x-death` است: برای هر صف و هر دلیل یک مورد، تازه‌ترین در ابتدا. `x-first-death-queue` و `x-first-death-reason` اولین بار را نگه می‌دارند.

**سقف تحویل، حتی اگر تنظیمش نکرده باشید، اعمال می‌شود.** از RabbitMQ 4.0 [سقف quorum queue بیست است](https://www.rabbitmq.com/docs/quorum-queues). روی 4.4.0 یک پیام در quorum queue بدون dead letter exchange گذاشتیم و پشت سر هم با requeue آن را reject کردیم. پیام ۲۱ بار آمد، بعد صف خالی شد و هیچ‌جا ردی از آن نماند.

**`basic.nack` دیگر شمرده نمی‌شود.** از نسخهٔ 4.3 پیامی که با `basic.nack` به صف برگردد به سقف نزدیک نمی‌شود، ولی با `basic.reject` می‌شود. consumerی که پیام خراب را nack می‌کند ممکن است تا ابد آن را بگیرد.

**خود dead-letter کردن هم می‌تواند پیام را گم کند.** broker به‌صورت پیش‌فرض بدون confirm دوباره publish می‌کند، پس اگر dead letter queue در آن لحظه در دسترس نباشد پیام به آن نمی‌رسد. quorum queue برای این کار [روش at-least-once](https://www.rabbitmq.com/docs/quorum-queues#dead-lettering) دارد.

## dead letter در ActiveMQ Artemis چطور کار می‌کند؟ {#how-do-dead-letters-work-in-activemq-artemis}

قاعده در address settingهای `broker.xml` است و با نام address یا wildcard تطبیق داده می‌شود:

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>10000</redelivery-delay>
  <expiry-address>ExpiryQueue</expiry-address>
</address-setting>
```

بعد از `max-delivery-attempts` تحویل ناموفق (پیش‌فرض ۱۰، و `-1` یعنی بدون سقف) پیام به dead letter address می‌رود. پیام منقضی به expiry address می‌رود، پس این دو نوع خطا قاطی نمی‌شوند. بدنه و propertyهای پیام حفظ می‌شود و `_AMQ_ORIG_ADDRESS` و `_AMQ_ORIG_QUEUE` به آن اضافه می‌شود.

addressی که `dead-letter-address` ندارد، پیام را بعد از آخرین تلاش دور می‌ریزد. اگر dead letter address تعیین شده باشد ولی صفی به آن وصل نباشد، باز جایی برای نگه داشتن پیام نیست. `auto-create-dead-letter-resources` ساختن این صف را به broker می‌سپارد و به‌صورت پیش‌فرض خاموش است.

## پیش از جابه‌جا کردن چه چیزی را بررسی کنید {#what-to-check-before-you-move-anything}

مشکلی که پیام‌ها را کشته معمولاً هنوز سر جایش است. اگر پیام‌ها را به همان consumer خراب برگردانید، همان‌ها با شمارندهٔ بالاتر برمی‌گردند.

1. **علت را پیدا کنید.** راه‌حل `expired` با `rejected` فرق دارد.
2. **اول consumer را درست کنید**، یا مطمئن شوید ورودی خراب دیگر نمی‌آید.
3. **چند پیام واقعی را بخوانید**، هم بدنه و هم headerها. از روی تعداد نمی‌شود علت را فهمید.
4. **مقصد را از headerها بردارید.** اگر مبدأ آنجا نیست، دست نگه دارید و پیدایش کنید.
5. **منتظر به‌هم‌خوردن ترتیب و پیام تکراری باشید.** پیام بازفرستاده بعد از پیام‌های تازه‌تر می‌رسد، و اگر وسط کار crash شود بعضی‌ها دو بار می‌روند. consumer باید با هر دو کنار بیاید.
6. **در Kafka زمان retention را ببینید.** ممکن است تا تصمیم بگیرید شواهد پاک شده باشد.
7. **ده پیام را جابه‌جا کنید، نتیجه را ببینید، بعد بقیه را.**
8. **بنویسید چه کسی چه چیزی را از کجا به کجا برد.**

![پیام‌های یک topic در Kafka از offset 5: گروه‌هایی که آن را می‌خوانند با lag هرکدام، یک ردیف برای هر رکورد با کلید، partition، offset و فیلدهای بدنهٔ JSON آن، و کنار فهرست بدنهٔ کامل رکورد بازشده.](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/messages-light.webp)

## پیام‌های مرده را چطور امن دوباره پردازش کنید {#how-to-reprocess-dead-letters-safely}

### RabbitMQ: یک دستهٔ محدود با Shovel {#rabbitmq-shovel-a-bounded-batch}

پلاگین Shovel پیام‌ها را از یک صف به صف دیگر می‌برد. وقتی `ack-mode` برابر `on-confirm` باشد، پیام را فقط بعد از تأیید مقصد ack می‌کند؛ پس crash ممکن است پیام تکراری بسازد ولی چیزی گم نمی‌شود. `src-delete-after` بعد از تعداد مشخصی پیام آن را متوقف می‌کند:

~~~bash
rabbitmq-plugins enable rabbitmq_shovel

rabbitmqctl set_parameter shovel replay-orders '{
  "src-protocol": "amqp091", "src-uri": "amqp://",
  "src-queue": "orders.dlq", "src-predeclared": true,
  "src-delete-after": 10,
  "dest-protocol": "amqp091", "dest-uri": "amqp://",
  "dest-queue": "orders", "dest-predeclared": true,
  "ack-mode": "on-confirm"
}'
~~~

این دستور را روی RabbitMQ 4.4.0 با ۲۵ پیام در `orders.dlq` اجرا کردیم. ده پیام رفت، ۱۵ پیام ماند و shovel خودش حذف شد. برای بقیه از `"src-delete-after": "queue-length"` استفاده کنید که پیام‌های موجود در لحظهٔ شروع را می‌برد. بدون `src-delete-after` کار shovel تمام نمی‌شود و هر پیام مردهٔ تازه را به همان consumerی برمی‌گرداند که ردش کرده بود.

### Artemis: تلاش دوباره یا انتقال {#artemis-retry-or-move}

`retryMessages` روی dead letter queue همهٔ پیام‌ها را به جای اولشان برمی‌گرداند. `moveMessages` یک filter و یک مقصد می‌گیرد. filter خالی همهٔ پیام‌ها را شامل می‌شود، پس اول بشمارید.

### Kafka: نوشتن یک کپی {#kafka-produce-a-copy}

dead letter topic را بخوانید و هر رکورد را در topicی بنویسید که headerهایش می‌گویند. خود رکورد مرده سر جایش می‌ماند، چون از لاگ نمی‌شود یک رکورد را برداشت. اگر همین کار را دو بار انجام دهید رکوردها دو بار می‌روند، پس offsetهای انجام‌شده را یادداشت کنید.

## Rahdar پیام‌های مرده را چطور نشان می‌دهد و جابه‌جا می‌کند {#how-rahdar-shows-and-moves-dead-letters}

[Rahdar](https://github.com/sudoitir/rahdar) را ما می‌سازیم: یک کنسول متن‌باز برای Kafka، RabbitMQ، ActiveMQ Classic و Artemis.

**Kafka.** صفحهٔ Dead letters سه دسته topic را نشان می‌دهد: آن‌هایی که یک share group نام برده، آن‌هایی که خودتان نگاشت کرده‌اید، و آن‌هایی که نامشان از یک قاعدهٔ رایج پیروی می‌کند، مثل `orders.dlq` یا `orders-dlt`. topicی که فقط از روی نام پیدا شده تا وقتی header رکوردهایش آن را تأیید نکند **Matched by name** می‌ماند. پیش‌نمایش re-drive می‌گوید چند رکورد به کدام topic می‌رود و چند رکورد به خاطر نامعلوم بودن مبدأ می‌ماند. اگر مبدأ فقط از نام topic به دست آمده باشد، پیش از ارسال باید تأییدش کنید.

![پیش‌نمایش re-drive برای topic به نام orders.dlt: ۹ رکورد به orders می‌روند، ۳ رکورد فرستاده نمی‌شوند چون مبدأشان پیدا نشد، partitionها حفظ می‌شوند، یک هشدار برای تأیید و یک دکمهٔ نگه‌داشتنی](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp)

اینجا ۹ رکورد به `orders` برمی‌گردد و ۳ رکورد می‌ماند. بخشی از این بازه قبلاً فرستاده شده، پس آن هشدار را هم باید تیک بزنید. re-drive یک کپی با تحویل at-least-once است: بعد از crash حداکثر وضعیت یک دسته (۵۰۰ رکورد یا ۸ MiB) نامشخص می‌ماند و نتیجهٔ اجرا تعدادش را می‌گوید.

Rahdar headerهای Spring Kafka و Kafka Connect را می‌خواند، ولی هنوز `__dlq.errors.topic` را که share group می‌نویسد نمی‌خواند. پس اول چنین topicی را به مبدأش نگاشت کنید و فقط وقتی re-drive کنید که گروه خود رکورد را هم کپی می‌کند.

**Artemis و ActiveMQ Classic.** Dead letters صف‌های dead letter خود broker را فهرست می‌کند. بعد از پیش‌نمایش می‌شود پیام‌ها را به صفی دیگر یا [به کلاستری دیگر](/fa/guide/message-transfer) برد.

**RabbitMQ.** صفحهٔ Dead letters ندارد، چون در RabbitMQ یک exchange تنظیم می‌شود و نه یک صف. از shovel بالا استفاده کنید. [ضبط پیام](/fa/guide/message-search#capture-per-system) می‌تواند پیام‌های ورودی یک صف را بدون مصرف کردنشان ثبت کند.

هر جابه‌جایی با بازه و تعداد در audit ثبت می‌شود، نه با محتوای پیام. [شروع سریع](/fa/guide/quickstart) Rahdar را همراه brokerهای نمونه اجرا می‌کند.

## پرسش‌های پرتکرار {#faq}

### dead letter queue با retry queue چه فرقی دارد؟ {#what-is-the-difference-between-a-dead-letter-queue-and-a-retry-queue}

پیام‌های retry queue بعد از مدتی دوباره امتحان می‌شوند. پیام‌های dead letter queue تا وقتی آدمی تصمیم نگیرد امتحان نمی‌شوند. Artemis هر دو را با `redelivery-delay` و dead letter address انجام می‌دهد. در RabbitMQ، quorum queue تلاش دوبارهٔ تأخیردار را در خودش دارد؛ الگوی قدیمی‌تر صفی با TTL است که پیام را به exchange اول برمی‌گرداند.

### dead letterهای Kafka کجا می‌روند؟ {#where-do-kafka-dead-letters-go}

به یک topic معمولی. برای consumer group برنامه یا فریم‌ورک شما آن را می‌نویسد، برای Connect و Streams به topic تنظیم‌شده می‌رود، و برای share group در Kafka 4.4 خود broker آن را در topicی می‌نویسد که در تنظیمات گروه آمده است.

### پیش از dead-letter شدن چند بار تحویل را مجاز کنم؟ {#how-many-delivery-attempts-should-i-allow-before-dead-lettering}

آن‌قدر که قطعی کوتاه سرویسی را که consumer به آن وابسته است رد کند. تلاش‌های بدون تأخیر در چند میلی‌ثانیه تمام می‌شوند، پس تأخیر از تعداد مهم‌تر است: ۳ تا ۵ تلاش با چند ثانیه فاصله شروع رایجی است.

### بعد از جابه‌جا کردن پیام می‌توانم آن را از dead letter queue حذف کنم؟ {#can-i-delete-a-message-from-a-dead-letter-queue-after-i-move-it}

در RabbitMQ و Artemis خود انتقال پیام را از آنجا برمی‌دارد. در Kafka نمی‌شود یک رکورد را حذف کرد. می‌ماند تا retention پاکش کند، یا تا وقتی که همهٔ رکوردهای پیش از یک offset را حذف کنید.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

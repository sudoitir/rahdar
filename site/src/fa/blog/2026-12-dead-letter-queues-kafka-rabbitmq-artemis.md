---
title: "dead letter queue چیست؟ تفاوت آن در کافکا، RabbitMQ و Artemis"
description: "در کافکا، RabbitMQ و Artemis چه کسی پیام را به dead letter queue می‌فرستد، اگر تنظیمش نکرده باشید چه می‌شود و چطور پیام‌ها را دوباره پردازش کنید."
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

# dead letter queue چیست؟ تفاوت آن در کافکا، RabbitMQ و Artemis {#dead-letter-queue-how-kafka-rabbitmq-and-artemis-differ}

یک پیام خراب وارد صف می‌شود، consumer هر بار روی آن خطا می‌دهد و پیام‌های پشت سرش معطل می‌مانند. dead letter queue یا DLQ برای همین است: پیامی که پردازش یا تحویلش ممکن نشده کنار می‌رود تا بعداً کسی نگاهش کند. این تعریف در همهٔ بروکرها یکی است، ولی اینکه چه کسی پیام را کنار می‌گذارد و اگر DLQ تنظیم نکرده باشید چه بلایی سر پیام می‌آید فرق می‌کند.

| | consumer group در کافکا | share group در کافکا (4.4) | RabbitMQ | ActiveMQ Artemis |
| --- | --- | --- | --- | --- |
| تصمیم با کیست | برنامه یا فریم‌ورک شما | بروکر | بروکر | بروکر |
| تعداد تلاش پیش‌فرض | هر چه در کدتان نوشته باشید | ۵ | quorum queue: از نسخهٔ 4.0، ۲۰ بار تحویل دوباره. classic queue: بدون سقف | ۱۰ |
| بدون DLQ چه می‌شود | کد شما از رکورد می‌گذرد یا متوقف می‌شود | رکورد archive می‌شود و دیگر تحویل داده نمی‌شود | پیام دور ریخته می‌شود | پیام دور ریخته می‌شود |
| مبدأ پیام کجا ثبت می‌شود | در headerهای فریم‌ورکی که آن را نوشته | headerهای `__dlq.errors.*` | headerهای `x-death` و `x-first-death-*` | `_AMQ_ORIG_ADDRESS` و `_AMQ_ORIG_QUEUE` |
| پردازش دوباره | نوشتن یک کپی در تاپیک اصلی | نوشتن یک کپی در تاپیک اصلی | Shovel، یا خواندن و publish دوباره | `retryMessages` و `moveMessages` |

به ردیف سوم دقت کنید. در سه ستون از چهار ستون، اگر یک تنظیم جا افتاده باشد پیام از دست می‌رود و برنامه هم خطایی نمی‌گیرد. بهتر است همین امروز نگاهی به تنظیمات خودتان بیندازید.

ActiveMQ Classic در جدول نیست چون بروکر جدایی است و رفتار خودش را دارد. پیام persistent بعد از شش بار تحویل دوباره، بدون هیچ تنظیمی به صف مشترک `ActiveMQ.DLQ` می‌رود. این هم [دردسر خودش را دارد](/fa/blog/2026-12-activemq-classic-dashboard).

## کافکا dead letter queue دارد؟ {#does-kafka-have-a-dead-letter-queue}

برای share group از نسخهٔ 4.4 دارد. برای consumer group ندارد. Connect و Streams هم هر کدام سازوکار خودشان را دارند.

### consumer group {#consumer-groups}

بروکر کافکا لاگ را نگه می‌دارد و آفست هر گروه را. اینکه کد شما روی یک رکورد exception داده به گوش بروکر نمی‌رسد، پس نوشتن در تاپیک dead letter با خودتان است. در Spring Kafka، کلاس `DeadLetterPublishingRecoverer` رکورد ناموفق را به صورت پیش‌فرض در `<topic>-dlt` می‌نویسد (در نسخه‌های قدیمی‌تر `<topic>.DLT`) و تاپیک، پارتیشن و آفست اصلی را همراه exception در headerها می‌گذارد. اگر فریم‌ورک ندارید، کل ماجرا یک بلوک catch است که در `orders-dlq` می‌نویسد.

کسی هم شما را به نام خاصی مجبور نمی‌کند. ممکن است روی یک کلاستر هم `orders.DLT` داشته باشید، هم `orders-dlq` و هم `dlq.orders`.

### Connect و Streams {#connect-and-streams}

در Kafka Connect، یک sink با `errors.tolerance=all` و `errors.deadletterqueue.topic.name` رکوردهایی را که نتوانسته پردازش کند در آن تاپیک می‌نویسد. `errors.deadletterqueue.context.headers.enable=true` را هم حتماً بگذارید. بدون آن، `__connect.errors.topic` و بقیهٔ headerهایی که مبدأ را مشخص می‌کنند نوشته نمی‌شوند.

Kafka Streams هم از نسخهٔ 4.2 [در exception handlerهایش از dead letter پشتیبانی می‌کند](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/). تنظیمش `errors.dead.letter.queue.topic.name` است.

### share group {#share-groups}

share group رکوردها را دانه‌دانه تأیید می‌کند و بروکر حساب دارد که هر رکورد چند بار تحویل داده شده. به همین خاطر از [Kafka 4.4](https://kafka.apache.org/blog/2026/10/22/apache-kafka-4.4.0-release-announcement/) خود بروکر می‌تواند رکورد را در تاپیک dead letter بنویسد، چه consumer آن را reject کرده باشد و چه از `share.delivery.count.limit` (پیش‌فرض ۵) گذشته باشد:

~~~bash
kafka-features.sh --bootstrap-server localhost:9092 upgrade --feature share.version=2

kafka-topics.sh --bootstrap-server localhost:9092 --create \
  --topic dlq.shipping --partitions 1 \
  --config errors.deadletterqueue.group.enable=true

kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name shipping \
  --add-config errors.deadletterqueue.topic.name=dlq.shipping
~~~

اجازهٔ این کار را باید روی خود تاپیک داده باشید. نام تاپیک هم باید با `dlq.` شروع شود، مگر اینکه `errors.deadletterqueue.topic.name.prefix` را در کلاستر عوض کرده باشید.

ما همین تنظیمات را روی `apache/kafka:4.4.0` گذاشتیم و پنج رکورد را reject کردیم. console consumer اول headerها را چاپ می‌کند، بعد key و value را:

~~~text
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:0,__dlq.errors.group:shipping,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.  null  null
~~~

key و value هر دو `null` هستند. بروکر در حالت پیش‌فرض فقط آدرس رکورد را می‌نویسد و اگر retention زودتر سراغ رکورد اصلی برود، محتوایش دیگر جایی نیست. با `errors.deadletterqueue.copy.record.enable=true` روی گروه، خود رکورد هم کپی می‌شود. در این حالت دسترسی تاپیک dead letter را به اندازهٔ تاپیک اصلی محدود کنید، چون همان داده‌ها را دارد.

یک محدودیت هم در [KIP-1191](https://cwiki.apache.org/confluence/display/KAFKA/KIP-1191%3A+Dead-letter+queues+for+share+groups) آمده: اگر بروکر نتواند در تاپیک dead letter بنویسد و مشکل با تلاش دوباره حل نشود، یک خطا در لاگ می‌نویسد و رکورد را به هر حال archive می‌کند.

فرقی نمی‌کند چه کسی در تاپیک dead letter می‌نویسد. از نظر کافکا این هم یک تاپیک معمولی است و retention رکوردهای آن را هم پاک می‌کند. اگر `retention.ms` هفت روز باشد، هفت روز وقت دارید تکلیف رکوردها را معلوم کنید.

## dead letter در RabbitMQ {#how-do-dead-letters-work-in-rabbitmq}

در RabbitMQ برای صف یک dead letter exchange تعیین می‌کنید. می‌شود با policy این کار را کرد (`dead-letter-exchange`، که خود RabbitMQ توصیه می‌کند) یا با آرگومان `x-dead-letter-exchange`. پیام در یکی از این چهار حالت به آنجا می‌رود:

| دلیل | چه وقت پیش می‌آید |
| --- | --- |
| `rejected` | consumer با requeue برابر false، `basic.reject` یا `basic.nack` زده |
| `expired` | TTL پیام تمام شده |
| `maxlen` | صف به سقف طولش رسیده |
| `delivery_limit` | quorum queue پیام را بیش از حد مجاز تحویل داده |

از اینجا به بعد exchange با پیام مثل هر publish دیگری رفتار می‌کند و DLQ هم یک صف معمولی است که به آن bind شده. اگر exchange وجود نداشته باشد یا هیچ bindingی به پیام نخورد، پیام از دست می‌رود. سابقهٔ پیام در `x-death` است که برای هر صف و دلیل یک مورد دارد و جدیدترین مورد اول می‌آید. اولین صف و اولین دلیل هم در `x-first-death-queue` و `x-first-death-reason` می‌ماند.

**سقف تحویل بدون تنظیم شما هم فعال است.** از RabbitMQ 4.0 [سقف پیش‌فرض quorum queue عدد ۲۰ است](https://www.rabbitmq.com/docs/quorum-queues). روی نسخهٔ 4.4.0 یک پیام در quorum queue بدون dead letter exchange گذاشتیم و مدام با requeue آن را reject کردیم. ۲۱ بار برگشت. بعد صف خالی شد و هیچ‌جا هم چیزی دربارهٔ آن نوشته نشده بود.

**`basic.nack` دیگر حساب نمی‌شود.** از نسخهٔ 4.3 اگر پیام را با `basic.nack` به صف برگردانید، به سقف نزدیک نمی‌شود، ولی با `basic.reject` می‌شود. پس consumerی که پیام خراب را nack می‌کند ممکن است تا ابد همان پیام را بگیرد.

**در راه DLQ هم ممکن است پیام گم شود.** بروکر در حالت پیش‌فرض پیام را بدون confirm دوباره publish می‌کند و اگر DLQ همان لحظه در دسترس نباشد، پیام به آن نمی‌رسد. quorum queue برای این مشکل [حالت at-least-once](https://www.rabbitmq.com/docs/quorum-queues#dead-lettering) را دارد.

## dead letter در ActiveMQ Artemis {#how-do-dead-letters-work-in-activemq-artemis}

در Artemis این رفتار را در بخش address setting فایل `broker.xml` تعریف می‌کنید، برای یک address مشخص یا با wildcard:

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>10000</redelivery-delay>
  <expiry-address>ExpiryQueue</expiry-address>
</address-setting>
```

پیامی که `max-delivery-attempts` بار ناموفق تحویل داده شود به dead letter address می‌رود. پیش‌فرض ۱۰ بار است و `-1` یعنی بدون سقف. پیام منقضی‌شده جای جدایی دارد، یعنی expiry address، و با پیام‌های خطادار قاطی نمی‌شود. متن و propertyهای پیام دست نمی‌خورد و فقط `_AMQ_ORIG_ADDRESS` و `_AMQ_ORIG_QUEUE` به آن اضافه می‌شود.

اگر برای یک address چیزی در `dead-letter-address` ننوشته باشید، پیام بعد از آخرین تلاش دور ریخته می‌شود. اگر نوشته باشید ولی صفی به آن وصل نباشد هم پیام جایی برای ماندن ندارد. با `auto-create-dead-letter-resources` خود بروکر این صف را می‌سازد، ولی پیش‌فرضش خاموش است.

## قبل از برگرداندن پیام‌ها چه چیزهایی را چک کنیم {#what-to-check-before-you-move-anything}

چیزی که باعث شده پیام‌ها به DLQ بروند معمولاً هنوز سر جایش است. اگر consumer درست نشده باشد، همان پیام‌ها دوباره برمی‌گردند و فقط شمارنده‌شان بالاتر رفته است.

1. **علت را پیدا کنید.** راه‌حل `expired` با `rejected` یکی نیست.
2. **اول consumer را درست کنید**، یا مطمئن شوید که ورودی خراب دیگر نمی‌آید.
3. **چند پیام واقعی را باز کنید** و متن و headerها را بخوانید. تعداد پیام‌ها چیزی دربارهٔ علت نمی‌گوید.
4. **مقصد را از headerها بردارید.** اگر مبدأ در آن‌ها نیست، تا پیدایش نکرده‌اید ادامه ندهید.
5. **ترتیب به هم می‌خورد و پیام تکراری هم خواهید داشت.** پیام برگشتی بعد از پیام‌های جدیدتر می‌رسد و اگر وسط کار crash پیش بیاید بعضی پیام‌ها دو بار می‌روند. consumer باید هر دو را تحمل کند.
6. **در کافکا retention را چک کنید.** شاید تا تصمیم بگیرید رکوردها پاک شده باشند.
7. **اول ده پیام را ببرید**، نتیجه را ببینید و بعد سراغ بقیه بروید.
8. **یادداشت کنید** چه کسی چه چیزی را از کجا به کجا برده است.

![پیام‌های یک تاپیک کافکا از آفست ۵: گروه‌هایی که آن را می‌خوانند با lag هر کدام، برای هر رکورد یک ردیف با کلید، پارتیشن، آفست و فیلدهای JSON، و کنار فهرست متن کامل رکوردی که باز شده.](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/messages-light.webp)

## پردازش دوبارهٔ پیام‌های dead letter queue {#how-to-reprocess-dead-letters-safely}

### RabbitMQ: انتقال محدود با Shovel {#rabbitmq-shovel-a-bounded-batch}

پلاگین Shovel پیام را از یک صف برمی‌دارد و در صف دیگر می‌گذارد. با `ack-mode` برابر `on-confirm` تا مقصد پیام را confirm نکند، در مبدأ ack نمی‌شود. بنابراین اگر وسط کار crash کند شاید پیام تکراری داشته باشید، ولی پیامی گم نمی‌شود. با `src-delete-after` هم می‌گویید بعد از چند پیام بایستد:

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

این را روی RabbitMQ 4.4.0 با ۲۵ پیام در `orders.dlq` اجرا کردیم. ۱۰ پیام منتقل شد، ۱۵ تا ماند و shovel خودش را حذف کرد. برای بقیه `"src-delete-after": "queue-length"` بگذارید تا پیام‌هایی را ببرد که موقع شروع در صف هستند. اگر `src-delete-after` را ننویسید، shovel روشن می‌ماند و هر پیام تازهٔ DLQ را برای همان consumerی می‌فرستد که ردش کرده بود.

### Artemis: تلاش دوباره یا انتقال {#artemis-retry-or-move}

`retryMessages` روی DLQ همهٔ پیام‌ها را به همان‌جایی برمی‌گرداند که از آن آمده‌اند. `moveMessages` یک filter می‌گیرد و یک مقصد. حواستان باشد که filter خالی یعنی همهٔ پیام‌ها، پس قبلش تعداد را بگیرید.

### کافکا: نوشتن یک کپی {#kafka-produce-a-copy}

تاپیک dead letter را می‌خوانید و هر رکورد را در تاپیکی می‌نویسید که headerهایش می‌گویند. رکورد در تاپیک dead letter هم می‌ماند، چون از وسط لاگ نمی‌شود یک رکورد را برداشت. اگر همین کار را دوباره اجرا کنید رکوردها دوباره فرستاده می‌شوند. برای همین آفست‌هایی را که انجام داده‌اید جایی بنویسید.

## dead letterها در Rahdar {#how-rahdar-shows-and-moves-dead-letters}

[Rahdar](https://github.com/sudoitir/rahdar) کنسول متن‌بازی است که ما برای کافکا، RabbitMQ، ActiveMQ Classic و Artemis می‌سازیم.

**کافکا.** در صفحهٔ Dead letters تاپیک‌هایی را می‌بینید که در تنظیمات یک share group آمده‌اند، آن‌هایی که خودتان معرفی کرده‌اید، و آن‌هایی که اسمشان به الگوهای رایج مثل `orders.dlq` یا `orders-dlt` می‌خورد. تاپیکی که فقط از روی اسم پیدا شده، تا وقتی headerهای رکوردهایش آن را تأیید نکنند برچسب **Matched by name** دارد. قبل از re-drive پیش‌نمایش می‌گوید چند رکورد به کدام تاپیک می‌رود و چند رکورد چون مبدأشان معلوم نیست می‌ماند. اگر مبدأ را فقط از اسم تاپیک حدس زده باشد، قبل از ارسال باید این را تأیید کنید.

![پیش‌نمایش re-drive برای تاپیک orders.dlt: ۹ رکورد به orders می‌رود، ۳ رکورد چون مبدأشان پیدا نشده فرستاده نمی‌شود، پارتیشن‌ها حفظ می‌شوند، یک هشدار که باید تأیید شود و دکمه‌ای که باید نگه داشت](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp)

در این تصویر ۹ رکورد به `orders` برمی‌گردد و ۳ تا می‌ماند. چون بخشی از این بازه قبلاً یک بار فرستاده شده، هشدار آن را هم باید تیک بزنید. re-drive رکوردها را کپی می‌کند و تحویلش at-least-once است. اگر وسط کار crash کند، وضعیت حداکثر یک دسته (۵۰۰ رکورد یا ۸ MiB) نامعلوم می‌ماند و در نتیجهٔ اجرا نوشته می‌شود چند رکورد بوده.

Rahdar مبدأ را از headerهای Spring Kafka و Kafka Connect می‌خواند و از نسخهٔ 2026.12.34 از `__dlq.errors.topic` هم، که share group می‌نویسد. اگر گروه خود رکورد را کپی نکند، dead letter فقط header دارد. چنین رکوردی در پیش‌نمایش شمرده می‌شود ولی هیچ‌وقت فرستاده نمی‌شود.

**Artemis و ActiveMQ Classic.** صفحهٔ Dead letters صف‌های DLQ خود بروکر را نشان می‌دهد. بعد از دیدن پیش‌نمایش می‌توانید پیام‌ها را به یک صف دیگر یا حتی [به یک کلاستر دیگر](/fa/guide/message-transfer) ببرید.

**RabbitMQ.** اینجا صفحهٔ Dead letters نداریم، چون در RabbitMQ به جای صف، یک exchange تنظیم می‌شود. از همان shovel بالا استفاده کنید. با [capture](/fa/guide/message-search#capture-per-system) هم می‌شود پیام‌هایی را که وارد یک صف می‌شوند ثبت کرد، بدون اینکه از صف مصرف شوند.

برای هر انتقال، بازه و تعداد در audit ثبت می‌شود و محتوای پیام‌ها هیچ‌وقت آنجا نمی‌رود. اگر می‌خواهید Rahdar را با چند بروکر نمونه بالا بیاورید، [شروع سریع](/fa/guide/quickstart) را ببینید.

## پرسش‌های پرتکرار {#faq}

### فرق dead letter queue با retry queue چیست؟ {#what-is-the-difference-between-a-dead-letter-queue-and-a-retry-queue}

پیام‌های retry queue بعد از یک تأخیر دوباره امتحان می‌شوند. پیام‌های dead letter queue همان‌جا می‌مانند تا کسی درباره‌شان تصمیم بگیرد. در Artemis هر دو را با `redelivery-delay` و dead letter address دارید. در RabbitMQ، تلاش دوباره با تأخیر در خود quorum queue هست؛ روش قدیمی‌تر یک صف با TTL است که پیام‌های منقضی را از راه dead letter به exchange اول برمی‌گرداند.

### dead letterهای کافکا کجا می‌روند؟ {#where-do-kafka-dead-letters-go}

در یک تاپیک معمولی. برای consumer group، برنامه یا فریم‌ورک شما در آن می‌نویسد. برای Connect و Streams همان تاپیکی است که تنظیم کرده‌اید، و برای share group در Kafka 4.4 خود بروکر در تاپیکی می‌نویسد که در تنظیمات گروه آمده.

### چند بار تلاش قبل از dead letter مناسب است؟ {#how-many-delivery-attempts-should-i-allow-before-dead-lettering}

آن‌قدر که اگر سرویسی که consumer به آن وابسته است مدت کوتاهی قطع شد، پیام هنوز فرصت داشته باشد. تلاش‌های بدون تأخیر در چند میلی‌ثانیه تمام می‌شوند، برای همین مقدار تأخیر از تعداد مهم‌تر است. معمولاً با ۳ تا ۵ تلاش با فاصلهٔ چند ثانیه شروع می‌کنند.

### بعد از انتقال، پیام را از dead letter queue پاک کنم؟ {#can-i-delete-a-message-from-a-dead-letter-queue-after-i-move-it}

در RabbitMQ و Artemis لازم نیست، انتقال خودش پیام را از آنجا برمی‌دارد. در کافکا پاک کردن یک رکورد تنها ممکن نیست. رکورد می‌ماند تا retention پاکش کند، یا خودتان همهٔ رکوردهای قبل از یک آفست را حذف کنید.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

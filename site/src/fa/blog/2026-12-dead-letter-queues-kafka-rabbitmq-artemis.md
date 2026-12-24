---
title: "Dead Letter Queue در Kafka، RabbitMQ و Artemis"
description: "dead letter queue در Kafka، RabbitMQ و ActiveMQ Artemis چطور کار می‌کند و پیام‌های مرده را چطور امن برگردانید: اول پیش‌نمایش، بعد دسته‌های کوچک، با ردپای audit."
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

# Dead Letter Queue در Kafka، RabbitMQ و ActiveMQ Artemis {#dead-letter-queues-in-kafka-rabbitmq-and-activemq-artemis}

dead letter queue جایی است که پیام‌هایی در آن جمع می‌شوند که consumer نتوانسته پردازششان کند یا broker نتوانسته تحویلشان بدهد. در RabbitMQ و ActiveMQ Artemis این صف جزو خود broker است: یک قاعده تعیین می‌کند پیام کی «مرده» حساب شود و به کجا برود. Kafka چنین قاعده‌ای ندارد؛ dead letter queue در Kafka یک topic است که برنامه یا یک connector طبق قرارداد در آن می‌نویسد. بقیهٔ این نوشته می‌گوید هر سیستم چطور تصمیم می‌گیرد، پیش از دست‌زدن به چیزی باید چه چیزی را ببینید، و پیام‌های مرده را چطور برگردانید که بحران بزرگ‌تر نشود.

اگر این brokerها را در production اجرا می‌کنید، احتمالاً یک بار صفی با ۴۰٬۰۰۰ پیام جلویتان گذاشته‌اند و گفته‌اند «همه را دوباره بفرست». بازفرستادن نیمهٔ خطرناک کار است. نیمهٔ اول، یعنی فهمیدن اینکه پیام‌ها چرا آنجا هستند، تعیین می‌کند بازفرستادن جواب بدهد یا نه.

## آیا Kafka dead letter queue دارد؟ {#does-kafka-have-a-dead-letter-queue}

به‌عنوان قابلیت broker، نه. topic در Kafka یک لاگ فقط‌افزودنی است و broker هرگز تصمیم نمی‌گیرد که رکوردی شکست خورده، چون نمی‌داند consumer شما با آن چه می‌کند. پس «dead letter topic» چیزی است که سمت شما می‌نویسد:

- **فریم‌ورک‌های برنامه.** `DeadLetterPublishingRecoverer` در Spring Kafka رکورد ناموفق را در یک topic منتشر می‌کند، به‌صورت پیش‌فرض با نام `<original>.DLT`، همراه headerهایی که topic، partition، offset اصلی و exception را نشان می‌دهند.
- **Kafka Connect.** یک sink connector که `errors.tolerance=all` و `errors.deadletterqueue.topic.name` برایش تنظیم شده باشد، رکوردهای ناموفق را در آن topic می‌نویسد. با `errors.deadletterqueue.context.headers.enable=true` headerهای `__connect.errors.*` هم اضافه می‌شود، از جمله `__connect.errors.topic`.
- **کد خودتان.** یک بلوک catch که در `orders-dlq` produce می‌کند.

این وضع سه پیامد دارد. هیچ‌کس نام را اجباری نمی‌کند، پس `orders.DLT`، `orders-dlq` و `dlq.orders` همگی معتبرند. رکورد یک رکورد عادی است، پس retention مثل هر رکورد دیگری پاکش می‌کند: dead letter topic با `retention.ms` هفت‌روزه بعد از هفت روز همه‌چیز را فراموش می‌کند. و رکورد را نمی‌شود یکی‌یکی پس داد یا حذف کرد، پس «برگرداندن» همیشه یعنی ساختن یک کپی در topic اصلی.

## dead letter در RabbitMQ چطور کار می‌کند؟ {#how-do-dead-letters-work-in-rabbitmq}

یک صف می‌تواند یک dead letter exchange معرفی کند، یا با policy (`dead-letter-exchange`، راه توصیه‌شده) یا با آرگومان صف `x-dead-letter-exchange`، و اختیاری `x-dead-letter-routing-key`. پیام به یکی از این دلیل‌ها dead-letter می‌شود:

| دلیل | وقتی رخ می‌دهد که |
| --- | --- |
| `rejected` | consumer با requeue برابر false، `basic.reject` یا `basic.nack` بزند |
| `expired` | TTL پیام پیش از تحویل تمام شده باشد |
| `maxlen` | صفی که طولش محدود است برای جا باز کردن، قدیمی‌ترین پیامش را دور بریزد |
| `delivery_limit` | سقف تحویل در quorum queue پر شده باشد |

exchange پیام را مثل هر publish دیگری مسیریابی می‌کند، پس dead letter queue فقط صفی است که به آن exchange bind شده. broker تاریخچه را در header به نام `x-death` نگه می‌دارد: برای هر صف و هر دلیل یک ورودی، با `count`، `reason`، `queue`، `exchange`، `routing-keys` و `time`. headerهای `x-first-death-queue`، `x-first-death-reason` و `x-first-death-exchange` اولین مرگ را نشان می‌دهند و ثابت می‌مانند.

دو نکته اذیت می‌کنند. پیامی که در یک چرخه بمیرد و هیچ‌وقت reject نشود، دور انداخته می‌شود و حلقه نمی‌زند. و صفی که dead letter exchange ندارد، پیام‌های مرده‌اش را بی‌صدا دور می‌ریزد، که همان پیش‌فرض است.

## dead letter در ActiveMQ Artemis چطور کار می‌کند؟ {#how-do-dead-letters-work-in-activemq-artemis}

Artemis قاعده را در address settingهای `broker.xml` می‌گذارد که با نام address یا wildcard match می‌شوند:

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>10000</redelivery-delay>
  <expiry-address>ExpiryQueue</expiry-address>
</address-setting>
```

وقتی تعداد تلاش‌های تحویل یک پیام از `max-delivery-attempts` بگذرد، پیام به dead letter address می‌رود (پیش‌فرض ۱۰ است و `-1` یعنی هرگز). پیامی که زمان انقضایش بگذرد به expiry address می‌رود، پس این دو نوع شکست در دو جای مختلف می‌نشینند. اگر `auto-create-dead-letter-resources` روشن باشد، خود broker dead letter queue را می‌سازد. پیام منتقل‌شده بدنه و propertyهایش را نگه می‌دارد و `_AMQ_ORIG_ADDRESS` و `_AMQ_ORIG_QUEUE` هم می‌گیرد که می‌گویند از کجا آمده است.

اگر یک address setting هیچ dead letter address نداشته باشد، پیام poison بعد از آخرین تلاش دور ریخته می‌شود. به همین دلیل [setup review](/fa/guide/setup-review) در Rahdar «no dead-letter address (poison messages are dropped)» را به‌عنوان یک یافته فهرست می‌کند.

## پیش از جابه‌جا کردن چه چیزی را بررسی کنید {#what-to-check-before-you-move-anything}

خرابی‌ای که پیام‌ها را کشته معمولاً هنوز سر جایش است. بازفرستادن به consumerِ خراب دوباره همان پیام‌های مرده را می‌سازد، این بار با شمارندهٔ `x-death` بزرگ‌تر یا با باری دوبرابر. اول این فهرست را مرور کنید:

1. **علت را پیدا کنید.** دلیل مرگ را بخوانید (`x-first-death-reason`، headerهای exception، `_AMQ_ORIG_QUEUE`). `expired` و `rejected` راه‌حل‌های متفاوتی می‌خواهند.
2. **consumer را درست کنید یا مطمئن شوید.** اصلاح را deploy کنید، یا بدانید ورودی خراب دیگر وجود ندارد.
3. **پیام‌های واقعی را ببینید.** یک نمونه را مرور کنید و بدنه و headerها را بخوانید. فقط به تعداد اعتماد نکنید.
4. **مقصد را مشخص کنید.** صف یا topic اصلی، نه حدس. اگر مبدأ در headerها نیست، همین‌جا بایستید.
5. **ترتیب و idempotency را بسنجید.** پیام بازفرستاده‌شده بعد از پیام‌های تازه‌تر می‌رسد. بازفرستادن می‌تواند کار را هم دوبار انجام دهد، پس consumer باید این را تحمل کند.
6. **retention را ببینید.** در Kafka رکوردها با زمان پاک می‌شوند، پس تصمیم کند شواهد را از بین می‌برد.
7. **اول یک دستهٔ کوچک ببرید.** ده پیام، بعد صد پیام، بعد بقیه.
8. **ثبت کنید چه کسی این کار را کرد.** یک رکورد audit از اینکه چه چیزی، از کجا، به کجا رفت.

![پیام‌های یک topic در Kafka از offset 5: گروه‌هایی که آن را می‌خوانند با lag هرکدام، یک ردیف برای هر رکورد با کلید، partition، offset و فیلدهای بدنهٔ JSON آن، و کنار فهرست بدنهٔ کامل رکورد بازشده.](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/messages-light.webp)

این صفحه برای همین مرور پیش از جابه‌جایی ساخته شده است. رکوردها را بر اساس partition و offset نشان می‌دهد و می‌شود روی key، headerها و بدنهٔ رکوردها فیلتر کرد. توجه کنید که هر صفحه از رکوردها پنجرهٔ بعدیِ هر partition است و یک ترتیب سراسری نیست، چون offset در Kafka مال همان partition است.

## پیام‌های مرده را چطور امن دوباره پردازش کنید {#how-to-reprocess-dead-letters-safely}

هر سیستم راه بومی خودش را برای جابه‌جایی پیام دارد و هر راه یک لبهٔ تیز دارد.

**RabbitMQ.** Shovel یا اسکریپتی که از dead letter queue مصرف می‌کند و در exchange اصلی publish می‌کند. لبهٔ تیز: اگر consumer پیش از تأیید publish، ack بزند، یک crash پیام را از بین می‌برد. با confirm منتشر کنید و بعد ack بزنید.

**Artemis.** عملیات مدیریتی صف `moveMessages` پیام‌هایی را که یک filter انتخاب می‌کند به address دیگری می‌برد، و `retryMessages` همهٔ پیام‌های یک dead letter queue را به address اصلی‌شان برمی‌گرداند. لبهٔ تیز: filter خالی در `moveMessages` با همه‌چیز match می‌شود. اول تعداد را پیش‌نمایش کنید و با `moveMessages` دسته‌دسته جابه‌جا کنید.

**Kafka.** dead letter topic را بخوانید و هر رکورد را با استفاده از header مبدأ در topic اصلی‌اش produce کنید. لبهٔ تیز: رکوردهای مبدأ می‌مانند، چون لاگ نمی‌تواند آن‌ها را پاک کند. همین بازفرستادن را دو بار اجرا کنید، رکوردها دو بار می‌روند.

با هر ابزاری، همین چهار قاعده برقرار است: تعداد و مقصد را پیش‌نمایش کنید، یک دستهٔ محدود ببرید، به یاد داشته باشید تحویل at-least-once است و consumer را idempotent کنید، و ردپای audit نگه دارید.

## Rahdar پیام‌های مرده را چطور نشان می‌دهد و جابه‌جا می‌کند {#how-rahdar-shows-and-moves-dead-letters}

[Rahdar](https://github.com/sudoitir/rahdar) کنسول متن‌باز (Apache-2.0) برای Kafka، RabbitMQ، ActiveMQ Classic و Artemis است. صفحهٔ **Dead letters** آن روی همین قواعد ساخته شده و دربارهٔ تفاوت سه سیستم صادق است.

**Artemis.** این صفحه مقصدهای dead letter و expiry را فهرست می‌کند که address settingهای broker اعلام کرده‌اند. Rahdar آن‌ها را از cacheای می‌خواند که discovery پر می‌کند، پس باز کردن صفحه هیچ خواندنی از broker نمی‌خواهد. جابه‌جایی پیام همان [message transfer](/fa/guide/message-transfer) است: انتقال یا کپی به صفی روی node دیگر یا کلاستر ثبت‌شدهٔ دیگر. تا تأیید نکنید به هیچ brokerی دست زده نمی‌شود، و پیش‌نمایش آنچه پیدا کرده را در سه دسته می‌گوید: ردشده، نیازمند تأیید شما، یا بررسی‌نشدنی. جابه‌جایی روی broker مبدأ در یک صف durable مرحله‌بندی می‌شود، پس Rahdar هرگز تنها نسخهٔ پیام را در دست ندارد. اجرایی که نیمه‌کاره بماند به‌صورت **Interrupted** برمی‌گردد و پیام‌ها هنوز روی broker مبدأ هستند، و **Resume** یا **Return to source** را پیشنهاد می‌دهد.

**Kafka.** این صفحه dead letter topicها را فهرست می‌کند. broker فقط وقتی یکی را می‌شناسد که یک share group نامش را آورده باشد، پس اپراتور می‌تواند یک dead letter topic را به topicهایی که برایشان جمع می‌کند نگاشت هم کند. نام‌ها هرگز حدس زده نمی‌شوند: topicهایی که با `*.dlt`، `*.DLT`، `*-dlq` یا `dlq.*` match شوند فقط به‌عنوان پیشنهاد می‌آیند، چون حدس غلط رکوردها را به topic اشتباه re-drive می‌کند. re-drive مبدأ هر رکورد را به این ترتیب از این‌ها می‌خواند: header به نام `openbroker.origin.topic`، بعد `kafka_dlt-original-topic`، بعد `__connect.errors.topic`، و نگاشت وقتی دقیقاً یک مبدأ دارد. رکوردی که مبدأش پیدا نشود شمرده می‌شود و فرستاده نمی‌شود.

![پیش‌نمایش re-drive برای topic به نام orders.dlt: ۹ رکورد به orders می‌روند، ۳ رکورد فرستاده نمی‌شوند چون مبدأشان پیدا نشد، partitionها حفظ می‌شوند، یک هشدار برای تأیید و یک دکمهٔ نگه‌داشتنی](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp)

پیش‌نمایش این تصویر همان dry run است. می‌گوید ۹ رکورد (۳٫۶ کیلوبایت) به topicهایی برمی‌گردند که از آن‌ها آمده‌اند، topic مبدأ تغییر نمی‌کند و چیزی حذف نمی‌شود، ۳ رکورد می‌مانند چون topic مبدأشان پیدا نشد، و partitionها حفظ می‌شوند چون هر دو topic سه partition دارند. بخشی از این بازه قبلاً re-drive شده، پس باید آن تأییدیه را تیک بزنید و بعد دکمه را نگه دارید تا تأیید شود. اجرا یک کپی است: برای هر partition یک cursor فقط وقتی جلو می‌رود که مقصد یک دسته را تأیید کرده باشد، دسته‌ها با ۵۰۰ رکورد یا ۸ MiB بسته می‌شوند، و تحویل at-least-once است. crash حداکثر یک دسته را در ابهام می‌گذارد و اجرا آن را «up to N possibly duplicated» گزارش می‌کند. همان بازه را دو بار re-drive کنید، رکوردهایش دو بار می‌روند، پس برای topicی که اپراتور نگاشت کرده، Rahdar به خاطر می‌سپارد هر partition تا کجا re-drive شده و اگر بازه با آن هم‌پوشانی داشته باشد، پیش‌نمایش هشدار می‌دهد.

خلاصهٔ یک‌خطی: **پیام مرده را باید همان‌طور جابه‌جا کرد که با دست انجامش می‌دادید، ولی فقط بعد از اینکه کنسول تعداد، مقصد و رکوردهایی را که جا می‌گذارد نشانتان داده باشد.** Rahdar این کار را برای Kafka و Artemis روی یک صفحه انجام می‌دهد. متن‌باز است، و اگر به کارتان آمد، یک ستاره در [GitHub](https://github.com/sudoitir/rahdar) به اپراتورهای دیگر کمک می‌کند آن را پیدا کنند.

**RabbitMQ.** Rahdar هنوز برای RabbitMQ صفحهٔ Dead letters یا Transfers ندارد. یک نما فقط جایی فهرست می‌شود که سیستم آن را اعلام کرده باشد، و داشبورد هم همین را می‌گوید: کاشی Dead letters آن می‌نویسد «Excludes N clusters whose system keeps no default dead-letter destinations». برای RabbitMQ هنوز باید از ابزارهای مدیریتی بالا استفاده کنید. Rahdar این را صریح می‌گوید، به جای اینکه صفحه‌ای خالی نشان دهد که وانمود کند چیزی برای پیدا کردن نیست.

هر جابه‌جایی audit می‌شود. اجرای بین‌کلاستری برای هر کلاستر یک رویداد می‌نویسد، و رکورد audit بازه‌ها و offsetها را دارد، نه keyها، valueها یا مقدار headerها را.

برای امتحانش، [شروع سریع](/fa/guide/quickstart) Rahdar را با یک فایل compose اجرا می‌کند. راهنماهای [message transfer](/fa/guide/message-transfer)، [Kafka](/fa/guide/kafka)، [RabbitMQ](/fa/guide/rabbitmq) و [Artemis](/fa/guide/artemis) هر سیستم را با جزئیات می‌گویند.

## پرسش‌های پرتکرار {#faq}

### dead letter queue با retry queue چه فرقی دارد؟ {#what-is-the-difference-between-a-dead-letter-queue-and-a-retry-queue}

retry queue پیام‌هایی را نگه می‌دارد که می‌خواهید بعد از یک تأخیر دوباره امتحان شوند، و dead letter queue پیام‌هایی را که به‌طور خودکار از آن‌ها گذشته‌اید. در Artemis `redelivery-delay` کار تلاش مجدد را می‌کند و dead letter address بعد از `max-delivery-attempts` تحویل می‌گیرد. در RabbitMQ همین الگو یک صف با TTL است که پیام را به exchange اصلی dead-letter می‌کند.

### dead letterهای Kafka کجا می‌روند؟ {#where-do-kafka-dead-letters-go}

طبق قرارداد در یک topic، که فریم‌ورک برنامه، Kafka Connect یا کد خودتان می‌نویسد. retention مثل هر topic دیگری روی آن اعمال می‌شود.

### پیش از dead-letter شدن چند بار تحویل را مجاز کنم؟ {#how-many-delivery-attempts-should-i-allow-before-dead-lettering}

آن‌قدر که خرابی گذرا را تحمل کند و آن‌قدر کم که پیام poison صف را نبندد. عددی کوچک مثل ۳ تا ۵ با تأخیر بین تلاش‌ها رایج است. تنظیم نامحدود (`-1` در Artemis) یعنی پیام poison هرگز از صف بیرون نمی‌رود.

### بعد از جابه‌جا کردن پیام می‌توانم آن را از dead letter queue حذف کنم؟ {#can-i-delete-a-message-from-a-dead-letter-queue-after-i-move-it}

در RabbitMQ و Artemis جابه‌جایی پیام را از مبدأ برمی‌دارد. در Kafka یک رکورد را نمی‌شود حذف کرد، پس re-drive کپی می‌کند و اصل را می‌گذارد. Rahdar برای dead letter topicی که نگاشت شده، برای هر partition یک watermark نگه می‌دارد تا پیش از فرستادن دوبارهٔ یک بازه به شما هشدار دهد.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

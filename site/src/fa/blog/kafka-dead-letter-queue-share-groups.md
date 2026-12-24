---
title: "Dead Letter Queue در کافکا 4.4 برای share group: نتیجهٔ آزمایش"
description: "بروکر در کافکا 4.4 برای share groupها خودش dead letter می‌نویسد. راه‌اندازی، رکوردی که نوشته می‌شود، چهار اشتباهی که آن را گم می‌کند و آنچه بعد از retention می‌ماند."
date: 2026-12-29
author: Mahdi Amirabdollahi
tags:
  - dead-letter-queue
  - kafka
  - share-groups
  - operations
image: /blog/kafka-dead-letter-queue-share-groups/dead-letter-after-retention.webp
---

# Dead Letter Queue در کافکا 4.4 برای share groupها، با آزمایش واقعی {#kafka-4-4-dead-letter-queue-for-share-groups-tested}

از کافکا 4.4 به بعد بروکر می‌تواند خودش dead letter بنویسد. اگر consumer در یک share group رکوردی را reject کند، یا سقف تحویل آن رکورد پر شود، بروکر یک رکورد در تاپیکی که شما تعیین کرده‌اید می‌گذارد. حواستان باشد که این رکورد به‌صورت پیش‌فرض نه key دارد و نه value؛ فقط چند header دارد که نشانی رکورد اصلی را می‌دهند. حالا اگر retention رکورد اصلی را پاک کرده باشد، از آن پیام فقط همین نشانی برایتان مانده است.

این‌ها را ۲۴ دسامبر ۲۰۲۶ روی یک بروکر با ایمیج `apache/kafka:4.4.0` امتحان کردم. دستورها همان‌هایی است که اجرا شده و خروجی‌ها فقط کوتاه شده‌اند.

## شامل چه گروه‌هایی می‌شود {#what-the-feature-covers}

فقط share groupها. در این گروه‌ها کار شبیه صف پیش می‌رود: بروکر رکوردها را یکی‌یکی به consumerها می‌دهد و برای هرکدام منتظر ack می‌ماند. consumer group معمولی هنوز چنین چیزی ندارد و رکورد ناموفقش همان جایی می‌رود که فریم‌ورک، connector یا کد خودتان می‌فرستد. دربارهٔ آن‌ها در [راهنمای dead letter در کافکا، RabbitMQ و Artemis](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis) نوشته‌ایم.

طرح این قابلیت در [KIP-1191](https://cwiki.apache.org/confluence/display/KAFKA/KIP-1191%3A+Dead-letter+queues+for+share+groups) آمده و تنظیماتش در [یادداشت‌های ارتقا به 4.4](https://kafka.apache.org/44/getting-started/upgrade/) هست.

## راه‌اندازی {#how-to-turn-it-on}

`share.version` باید ۲ باشد. روی کلاستری که از اول با 4.4.0 ساخته بودم همین بود:

```bash
kafka-features.sh --bootstrap-server localhost:9092 describe | grep share.version
```

```text
Feature: share.version  SupportedMinVersion: 0  SupportedMaxVersion: 2  FinalizedVersionLevel: 2  Epoch: 33
```

ولی اگر کلاستر را از نسخهٔ قدیمی‌تری ارتقا داده‌اید، ممکن است هنوز روی ۱ مانده باشد، چون با عوض کردن نسخهٔ برنامه سطح featureها خودبه‌خود بالا نمی‌رود. با این دستور بالا می‌رود:

```bash
kafka-features.sh --bootstrap-server localhost:9092 upgrade --feature share.version=2
```

بعد یک تاپیک لازم دارید که اجازه داشته باشد مقصد dead letter باشد، و باید اسمش را به گروه بدهید:

```bash
kafka-topics.sh --bootstrap-server localhost:9092 --create --topic dlq.billing \
  --config errors.deadletterqueue.group.enable=true

kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name billing \
  --add-config share.auto.offset.reset=earliest,errors.deadletterqueue.topic.name=dlq.billing
```

اسم تاپیک باید با `dlq.` شروع شود، مگر اینکه `errors.deadletterqueue.topic.name.prefix` را در سطح کلاستر عوض کرده باشید. `share.auto.offset.reset` را هم فقط برای این گذاشته‌ام که گروه آزمایشی از ابتدای تاپیک بخواند؛ پیش‌فرضش `latest` است.

ساختن تاپیک را می‌شود به خود بروکر هم سپرد. برای این کار `errors.deadletterqueue.auto.create.topics.enable=true` را روی کلاستر بگذارید. پیش‌فرضش خاموش است و ربطی به `auto.create.topics.enable` ندارد. وقتی روشنش کردم، تاپیک با همان تنظیم لازم ساخته شد.

## چهار اشتباهی که dead letter را گم می‌کند {#four-mistakes-that-lose-the-dead-letter}

هر تنظیم غلطی که به `kafka-configs.sh` دادم قبول کرد و جوابش همان «Completed updating config for group billing» بود. اشتباه وقتی معلوم می‌شود که رکوردی reject شده و در تاپیک مقصد خبری از آن نیست.

| اشتباه | بعد از reject چه شد |
| --- | --- |
| تاپیک وجود ندارد | dead letter نوشته نشد، خطا در لاگ بروکر |
| تاپیک تنظیم `errors.deadletterqueue.group.enable=true` را ندارد | dead letter نوشته نشد، خطا در لاگ بروکر |
| اسم تاپیک با پیشوند شروع نمی‌شود | dead letter نوشته نشد، خطا در لاگ بروکر |
| `share.version` برابر ۱ است | dead letter نوشته نشد و خطایی هم در کار نبود |

در سه حالت اول، لاگ بروکر علت را می‌گوید:

```text
ERROR Failed to write to DLQ, proceeding to ARCHIVED regardless. (kafka.server.share.SharePartition)
org.apache.kafka.common.config.ConfigException: DLQ topic does not exist and auto create is disabled on cluster for share group: billing, topic: dlq.missing.
```

کلمهٔ مهم این پیام regardless است. گروه از رکورد رد می‌شود و دیگر آن را به کسی تحویل نمی‌دهد. console consumer هم هیچ خطایی نشان نداد. خود رکورد تا وقتی retention پاکش نکند در تاپیک مبدأ هست، ولی جایی نوشته نشده که باید دنبال کدام آفست بگردید.

از روی متریک‌ها هم نمی‌شد فهمید. بعد از reject با تاپیکی که وجود نداشت، در JMX هیچ متریک `DeadLetterQueue` برای این گروه نبود، حتی `DeadLetterQueueFailedProduceRequestsPerSec`. بعد از دو نوشتن موفق، `DeadLetterQueueRecordCount` شد ۲. پس هشدار را روی همان خط لاگ بگذارید و هر بار که این تنظیمات را عوض می‌کنید یک رکورد آزمایشی را reject کنید و ببینید می‌رسد یا نه.

## بروکر چه رکوردی می‌نویسد {#what-the-broker-writes}

یک رکورد را با تنظیمات پیش‌فرض reject کردم، بعد کپی را روشن کردم و یکی دیگر را reject کردم:

```bash
kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name billing \
  --add-config errors.deadletterqueue.copy.record.enable=true
```

```bash
kafka-console-share-consumer.sh --bootstrap-server localhost:9092 \
  --topic orders --group billing --reject --timeout-ms 8000

kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic dlq.billing \
  --from-beginning --timeout-ms 5000 --formatter-property print.headers=true \
  --formatter-property print.key=true --formatter-property null.literal=NULL
```

این دو dead letter است. اول headerها آمده، بعد key و value:

```text
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:1,__dlq.errors.group:billing,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.	NULL	NULL
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:2,__dlq.errors.group:billing,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.	A-3	{"order":"A-3"}
```

اولی فقط نشانی است: تاپیک، پارتیشن، آفست، گروه، تعداد تحویل و دلیل. جملهٔ دلیل را هم خود بروکر نوشته و exception شما در آن نیست، پس consumer هنوز باید خودش لاگ کند که چرا رکورد را reject کرده است.

دومی key و value را دارد، ولی یک چیز کم است. هر دو رکورد اصلی یک header به اسم `source:web` داشتند که در هیچ‌کدام از dead letterها نیست. طبق KIP، کپی باید headerهای اصلی را هم داشته باشد، اما نسخهٔ 4.4.0 آن‌ها را جا می‌اندازد. یعنی اگر trace ID یا schema ID را در header می‌گذارید، در کپی پیدایش نمی‌کنید. این باگ با شمارهٔ [KAFKA-21197](https://issues.apache.org/jira/browse/KAFKA-21197) برای 4.4.1 درست شده، ولی موقع این آزمایش 4.4.1 هنوز منتشر نشده بود.

دو نکتهٔ ریزتر هم هست:

- timestamp رکورد، زمان نوشته شدن dead letter است و زمان رکورد اصلی را نشان نمی‌دهد.
- شمارهٔ پارتیشن مقصد، باقی‌ماندهٔ تقسیم پارتیشن مبدأ بر تعداد پارتیشن‌های تاپیک مقصد است. این را از کد 4.4.0 درآوردم. در آزمایش هم مبدأ دو پارتیشن داشت و مقصد یکی، و نتیجه با آن می‌خواند.

## reject، release و consumerی که از کار می‌افتد {#reject-release-and-a-crashed-consumer}

reject همان بار اول تمام است. رکورد یک بار تحویل شده بود و در header هم `delivery.count:1` آمد.

release رکورد را پس می‌دهد تا دوباره تحویل شود، به‌صورت پیش‌فرض تا ۵ بار. برای گروه `share.delivery.count.limit=3` گذاشتم و هر بار release کردم:

```text
Offset:6	Delivery:1	A-7	{"order":"A-7","amount":"twelve"}
Offset:6	Delivery:2	A-7	{"order":"A-7","amount":"twelve"}
Offset:6	Delivery:3	A-7	{"order":"A-7","amount":"twelve"}
```

بعد از بار سوم dead letter رسید، با `delivery.count:3` و پیام `Offset delivery count exceeded the threshold.`

از کار افتادن consumer هم یک تحویل حساب می‌شود. سه بار consumer را وقتی رکورد دستش بود kill کردم و هر بار صبر کردم قفل ۱۵ ثانیه‌ای رکورد تمام شود. بار سوم همان dead letter با همان پیام نوشته شد. بنابراین از روی header نمی‌شود فهمید رکورد مشکل داشته یا consumer مدام می‌افتاده. سرویسی که بعد از deploy پشت سر هم ری‌استارت می‌شود می‌تواند رکوردهای سالم را هم به این تاپیک بفرستد.

## بعد از retention مبدأ چه می‌ماند {#what-is-left-after-source-retention}

یک تاپیک به اسم `payments` با `retention.ms=60000` ساختم و دو share group که هر دو همان سه رکورد را reject کردند. `ledger` با تنظیم پیش‌فرض کار می‌کرد و `mailer` رکورد را کپی می‌کرد. بعد صبر کردم بروکر سگمنت‌های مبدأ را پاک کند. حدود پنج دقیقه طول کشید، چون بروکر هر پنج دقیقه یک بار این را بررسی می‌کند.

![آفست‌های تاپیک به نام payments بعد از retention که در هر دو پارتیشن اول و آخرشان برابر است، و زیر آن جدول دو dead letter برای یک رکورد: بدون کپی key و value برابر NULL است و با کپی k1 و پرداخت P-1](/blog/kafka-dead-letter-queue-share-groups/dead-letter-after-retention.webp)

هر شش dead letter سر جایشان بودند، چون تاپیک‌های مقصد retention هفت‌روزهٔ خودشان را داشتند. ولی سه‌تای `ledger` به آفست‌هایی اشاره می‌کنند که دیگر نیست و از آن پرداخت‌ها چیزی نمانده است.

خواندن آفست پاک‌شده خطای روشنی هم نمی‌دهد. چند رکورد تازه در `payments` نوشتم و با console consumer دوباره آفست 0 را خواستم. تا آخر timeout چیزی چاپ نکرد و نگفت که این آفست پاک شده است.

روشن بودن کپی هم همیشه کافی نیست. بروکر رکورد اصلی را همان لحظه‌ای می‌خواند که می‌خواهد dead letter را بنویسد. رکوردی را که هنوز دست consumer بود با `kafka-delete-records.sh` پاک کردم و بعد reject کردم. کپی روشن بود، ولی key و value در dead letter باز هم `NULL` شد.

## برگرداندن dead letter به تاپیک اصلی {#how-to-replay-a-dead-letter}

کافکا دستوری برای این کار ندارد. تا وقتی رکورد اصلی هست، آن را با پارتیشن و آفستی که در headerها آمده بخوانید و دوباره produce کنید:

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic orders --partition 0 --offset 1 --max-messages 1 \
  --formatter-property print.headers=true --formatter-property print.key=true \
| kafka-console-producer.sh --bootstrap-server localhost:9092 --topic orders \
  --reader-property parse.headers=true --reader-property parse.key=true
```

بعد از اجرا، تاپیک این شکلی شد:

```text
Offset:1	source:web	A-2	{"order":"A-2"}
Offset:2	source:web	A-3	{"order":"A-3"}
Offset:3	source:web	A-2	{"order":"A-2"}
```

آفست 3 همان رکورد برگشته است و headerش را هم دارد. در 4.4.0 حتی اگر کپی دارید، تا رکورد اصلی هست از همین راه بروید، چون کپی headerها را ندارد. اگر رکورد اصلی پاک شده، key و value را از تاپیک dead letter بردارید و produce کنید. این را هم امتحان کردم و همان‌طور که انتظار می‌رفت رکورد بدون header برگشت.

قبل از اینکه برایش اسکریپت بنویسید این‌ها را در نظر بگیرید:

- رکورد تازه به ته تاپیک اضافه می‌شود، پس ترتیب حفظ نمی‌شود. هر گروهی هم که `orders` را می‌خواند آن را می‌گیرد، نه فقط `billing`.
- dead letter سر جایش می‌ماند. اگر اسکریپت را دو بار اجرا کنید رکورد هم دو بار می‌رود.
- ابزارهای console داده را متن می‌بینند و با tab و ویرگول جدا می‌کنند. برای Avro، Protobuf یا هر دادهٔ باینری، یک consumer و producer کوچک بنویسید که byteها را دست‌نخورده رد کند.
- طبق KIP، گاهی ممکن است برای یک رکورد بیشتر از یک dead letter نوشته شود. تکراری‌ها را از روی تاپیک، پارتیشن، آفست و گروه پیدا کنید.

## پیشنهاد من برای تنظیمات {#what-i-would-set}

- `errors.deadletterqueue.copy.record.enable` را روشن کنید، مگر اینکه نباید دو نسخه از دادهٔ پیام داشته باشید. بعد دسترسی‌های تاپیک dead letter را مثل تاپیک اصلی ببندید، چون حالا همان داده در آن هست.
- اگر فقط نشانی را نگه می‌دارید، retention مبدأ باید از زمانی که تیم برای دیدن و رسیدگی لازم دارد بیشتر باشد.
- برای تاپیک dead letter خودتان `retention.ms` بگذارید. وگرنه پیش‌فرض بروکر اعمال می‌شود که در آزمایش من هفت روز بود.
- روی `Failed to write to DLQ` در لاگ بروکرها و روی زیاد شدن رکوردهای تاپیک dead letter هشدار بگذارید.
- در consumer، exception را همراه تاپیک، پارتیشن و آفست لاگ کنید.

این آزمایش با یک بروکر و رکوردهای متنی کوچک بود. failover وسط نوشتن dead letter، tiered storage، batchهای بزرگ و throughput را امتحان نکرده‌ام.

## وضعیت در Rahdar {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) یک کنسول متن‌باز برای کافکا، RabbitMQ، ActiveMQ Classic و Artemis است. صفحهٔ Dead letters آن، تاپیکی را که share group معرفی کرده نشان می‌دهد و می‌توانید رکوردها را با headerهایشان همان‌جا بخوانید. از نسخهٔ 2026.12.34 مبدأ را هم از `__dlq.errors.topic` می‌خواند. رکوردی که key و value دارد بعد از پیش‌نمایش با re-drive به همان تاپیک برمی‌گردد، ولی رکوردی که فقط header دارد هیچ‌وقت فرستاده نمی‌شود. برای این‌ها همان دستورهای بالا را به کار ببرید. بقیهٔ کارهایی که با تاپیک‌ها و گروه‌ها می‌شود کرد در [راهنمای کافکا](/fa/guide/kafka) هست.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت‌های تجاری صاحبانشان هستند. Rahdar به آن‌ها وابسته نیست و مورد تأیید آن‌ها هم نیست.</small>

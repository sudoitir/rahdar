---
title: "acks=all و min.insync.replicas در Kafka: زنجیرهٔ پایداری داده"
description: "acks=all به‌تنهایی از داده محافظت نمی‌کند. زنجیرهٔ کامل از replication.factor تا idempotence را ببینید، به‌همراه چک‌لیست مقادیر."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - kafka
  - durability
  - replication
  - operations
image: /blog/2026-12-kafka-durability-acks-min-insync-replicas/transactions-light.webp
---

# acks=all و min.insync.replicas در Kafka: چه چیزی داده را نگه می‌دارد {#kafka-acks-all-and-min-insync-replicas-what-protects-data}

`acks=all` به‌تنهایی از داده‌های شما محافظت نمی‌کند. معنایش این است که leader منتظر همهٔ replicaهایی می‌ماند که همین حالا in-sync هستند، و این مجموعه می‌تواند تا خودِ leader کوچک شود. چیزی که واقعاً نوشتهٔ تأییدشده را حفظ می‌کند این زنجیره است: `replication.factor=3`، `min.insync.replicas=2`، `acks=all`، `unclean.leader.election.enable=false` و یک producer با idempotence. اگر یک حلقه بشکند، بقیه دیگر همان معنایی را ندارند که فکر می‌کنید. این نوشته زنجیره را مرحله‌به‌مرحله می‌رود، نشان می‌دهد هر خرابی در لاگ‌ها و متریک‌ها چه شکلی دارد، و با چک‌لیستی از مقادیر تمام می‌شود.

## زنجیره: پنج تنظیمی که مثل یکی کار می‌کنند {#the-chain-five-settings-that-work-as-one}

| تنظیم | کجا | چه چیزی را کنترل می‌کند |
| --- | --- | --- |
| `replication.factor` | topic | چند broker از هر partition یک نسخه نگه می‌دارند |
| `min.insync.replicas` | topic یا broker | کمترین تعداد replica هم‌گام (با احتساب leader) که اجازه دارند نوشتن producerِ `acks=all` را بپذیرند |
| `acks` | producer | producer منتظر چند تأیید می‌ماند: `0`، `1` یا `all` |
| `unclean.leader.election.enable` | topic یا broker | آیا replicaی که هم‌گام نیست می‌تواند leader شود |
| `enable.idempotence` | producer | آیا retry می‌تواند رکورد تکراری بسازد یا ترتیب را به هم بزند |

replication نسخه‌ها را می‌سازد. `min.insync.replicas` می‌گوید پیش از قبول یک نوشتن، چند نسخه باید وجود داشته باشد. `acks` باعث می‌شود producer همین را صبر کند. قواعد election تعیین می‌کنند یک نسخهٔ عقب‌مانده اجازهٔ جانشینی دارد یا نه. و idempotence جلوی تکرار داده‌ای را می‌گیرد که از retryها پیدا می‌شود.

## acks=all واقعاً منتظر چه می‌ماند {#what-acks-all-really-waits-for}

با `acks=all`، leader وقتی رکورد را تأیید می‌کند که همهٔ replicaهای مجموعهٔ in-sync (یعنی ISR) آن را داشته باشند. کلمهٔ کلیدی «in-sync» است. تا وقتی follower عقب نیفتاده در ISR می‌ماند، و معیار عقب‌افتادن `replica.lag.time.max.ms` است (پیش‌فرض ۳۰ ثانیه). followerی که عقب بیفتد، یا broker آن از کار بیفتد، از ISR بیرون می‌رود. از آن لحظه leader منتظر replicaهای کمتری می‌ماند.

پس با replication factor برابر ۳ و دو follower خاموش، ISR فقط خودِ leader است. حالا `acks=all` منتظر یک replica می‌شود، یعنی خودش. نوشتن تأیید می‌شود و فقط روی یک دیسک هست. این همان تضمین `acks=1` است، با نامی که قوی‌تر به گوش می‌رسد.

مقدارهای دیگر ساده‌ترند. `acks=0` اصلاً صبر نمی‌کند، پس ارسالِ ناموفق دیده نمی‌شود. `acks=1` منتظر append خودِ leader می‌ماند، پس اگر leader پیش از آنکه followerی رکورد را بگیرد بمیرد، رکورد از بین می‌رود. Kafka به‌طور پیش‌فرض بعد از هر نوشتن fsync هم نمی‌زند. بنابراین پایداری از این می‌آید که چند replica رکورد را دارند، نه از flush شدن یک دیسک.

## min.insync.replicas نگهبان واقعی است {#min-insync-replicas-is-the-actual-guard}

`min.insync.replicas` همین سوراخ را می‌بندد. اگر ISR از این مقدار کوچک‌تر باشد، leader نوشتنِ producerهای `acks=all` را رد می‌کند و آن را روی تعداد کمی نسخه نمی‌پذیرد.

برای replication factor برابر ۳، مقدار معمول ۲ است. یک broker می‌تواند برای restart یا خرابی خاموش باشد و نوشتن ادامه پیدا می‌کند، چون دو replica هم‌گام می‌مانند. با از دست رفتن broker دوم، نوشتن عمداً متوقف می‌شود. شما دسترس‌پذیری را با این قول عوض می‌کنید که نوشتهٔ تأییدشده دست‌کم روی دو broker زنده است.

اگر replication factor برابر `N` و `min.insync.replicas=M` باشد، نوشتن از `N - M` خرابی broker جان سالم به در می‌برد و نوشتهٔ تأییدشده `M - 1` خرابی را تحمل می‌کند، به شرط اینکه unclean election خاموش باشد. برای ۳ و ۲ در هر دو حالت یک خرابی است. `min.insync.replicas=1` همراه `acks=all` ویژگی دوم را کاملاً کنار می‌گذارد. و اگر آن را برابر replication factor بگذارید، restart یک broker نوشتن روی همهٔ partitionهای آن را می‌بندد.

دو نکته معمولاً آدم را غافلگیر می‌کند. این تنظیم فقط برای producerهای `acks=all` اعمال می‌شود، و producer با `acks=1` آن را نادیده می‌گیرد. دوم اینکه می‌شود آن را به‌عنوان پیش‌فرض روی broker گذاشت و روی هر topic بازنویسی کرد. پس خودِ topic را بررسی کنید، نه فقط `server.properties` را.

## هر خرابی چه شکلی دارد {#what-each-failure-looks-like}

به‌ندرت پیامی می‌بینید که بگوید «پایداری از بین رفته». یکی از این‌ها را می‌بینید.

**`NotEnoughReplicasException`.** ISR کمتر از `min.insync.replicas` است و leader نوشتن را پیش از append رد کرده است. producer خطا می‌گیرد و دوباره تلاش می‌کند. این یعنی سیستم درست کار می‌کند: به‌جای ریسک کردن رکورد، آن را رد کرده است. اگر ادامه‌دار باشد، یعنی یک broker خاموش است یا یک follower نمی‌رسد.

**`NotEnoughReplicasAfterAppendException`.** leader رکورد را append کرد و بعد، پیش از تأیید followerها، ISR کوچک شد. ممکن است رکورد بماند و ممکن است نماند. producer این خطا را retriable می‌داند، و دقیقاً به همین دلیل idempotence لازم است (پایین‌تر): retry می‌تواند از رکوردی که سالم مانده بود یک نسخهٔ تکراری بسازد.

**Under-replicated partitions.** partitionی که ISR آن از فهرست replicaهایش کوچک‌تر است. brokerها آن را با متریک `UnderReplicatedPartitions` نشان می‌دهند، و در خروجی describe یک topic ستون ISR عقب‌تر از ستون Replicas است. این زنگ هشدار اول است. چند ثانیه در حین rolling restart عادی است. عددی که بالای صفر می‌ماند یعنی redundancy از بین رفته و فقط یک خرابی تا رد شدن نوشتن‌ها فاصله دارید.

**leader با ISR=1.** partition هنوز برای producerهای `acks=1` و، وقتی `min.insync.replicas=1` است، برای producerهای `acks=all` کار می‌کند. هیچ خطایی نمی‌آید. هر نوشتهٔ تأییدشده روی یک دیسک است. اگر فقط روی خطا هشدار تنظیم کرده باشید، این وضعیت را اصلاً نمی‌بینید.

**بدون leader.** اگر همهٔ replicaهای ISR از بین بروند، partition آفلاین است. ادامهٔ ماجرا به تنظیم election بستگی دارد.

## unclean leader election: انتخاب بین از دست رفتن داده و از کار افتادن {#unclean-leader-election-choosing-between-loss-and-downtime}

وقتی کل ISR از دست رفته ولی replicaی خارج از ISR زنده است، controller دو راه دارد: منتظر برگشت یکی از اعضای ISR بماند، یا replica عقب‌مانده را leader کند.

`unclean.leader.election.enable=false` (که سال‌هاست پیش‌فرض است) صبر می‌کند. partition در دسترس نیست، ولی هیچ دادهٔ تأییدشده‌ای گم نمی‌شود. با `true` همان replica عقب‌مانده leader می‌شود. partition فوراً برمی‌گردد، و هر رکوردی که leader قبلی تأیید کرده بود و replica عقب‌مانده هرگز نگرفته بود از بین رفته است. producerها برای آن‌ها پیام موفقیت گرفته بودند.

برای داده‌ای که برایتان مهم است، آن را `false` بگذارید. فقط جایی روشنش کنید که دسترس‌پذیری از کامل بودن مهم‌تر است.

## idempotence و تراکنش‌ها: retryهایی که تازه فعال کردید {#idempotence-and-transactions-the-retries-you-just-enabled}

همهٔ تنظیم‌های بالا باعث می‌شوند نوشتن زیر فشار بیشتر شکست بخورد و retry شود. retry دو مشکل می‌آورد: یک رکورد ممکن است دو بار نوشته شود، یا دو batch به ترتیب اشتباه بنشینند.

**producer با idempotence** هر دو را حل می‌کند. broker به‌ازای هر partition یک producer id و یک شمارهٔ ترتیب نگه می‌دارد و batchی را که قبلاً دیده کنار می‌گذارد. شرطش `acks=all`، `retries` بالاتر از صفر و حداکثر ۵ درخواست در حال پرواز روی هر اتصال است. کلاینت Java از Kafka 3.0 آن را به‌طور پیش‌فرض روشن می‌کند، ولی کلاینت‌های نسخه‌های قدیمی‌تر و بعضی کلاینت‌های غیر Java این کار را نمی‌کنند. پس `enable.idempotence=true` را صریحاً بگذارید.

**تراکنش‌ها** یک قدم جلوتر می‌روند: نوشتن اتمی روی چند partition، و offsetهای consumer هم در همان واحد. producer یک `transactional.id` می‌گذارد و consumerها `isolation.level=read_committed` را تنظیم می‌کنند تا رکوردهای تراکنش‌های abort شده یا هنوز باز را رد کنند.

دقیق باشیم که «exactly-once» اینجا یعنی چه. داخل Kafka برقرار است: خواندن از topicها، پردازش، نوشتن در topicها و commit کردن offsetها در یک تراکنش. اثر جانبی بیرون از Kafka، مثل نوشتن در پایگاه داده یا یک فراخوانی HTTP، را پوشش نمی‌دهد و آن هنوز می‌تواند دو بار رخ دهد. وضعیت تراکنش در یک topic داخلیِ جدا نگه داشته می‌شود و پایداری آن از `transaction.state.log.replication.factor` و `transaction.state.log.min.isr` پیروی می‌کند. brokerها این دو را به‌طور پیش‌فرض ۳ و ۲ می‌گذارند، و کلاستر توسعهٔ تک‌brokerی باید آن‌ها را کم کند.

یک هزینهٔ عملیاتی را بدانید: تراکنش باز، consumerهای `read_committed` را در last stable offset نگه می‌دارد. producerی که وسط تراکنش گیر کند، خوانندگان آن partitionها را معطل می‌کند تا coordinator بعد از `transaction.timeout.ms` آن را abort کند.

## چک‌لیست {#the-checklist}

برای topicی که نباید نوشتهٔ تأییدشده را از دست بدهد، روی کلاستر با دست‌کم سه broker:

| کجا | تنظیم | مقدار |
| --- | --- | --- |
| Topic | `replication.factor` | `3` |
| Topic یا broker | `min.insync.replicas` | `2` |
| Topic یا broker | `unclean.leader.election.enable` | `false` |
| Broker | `broker.rack` | تنظیم‌شده، تا replicaها بین rackها یا zoneها پخش شوند |
| Broker | `offsets.topic.replication.factor` | `3` |
| Broker | `transaction.state.log.replication.factor` و `transaction.state.log.min.isr` | `3` و `2` |
| Producer | `acks` | `all` |
| Producer | `enable.idempotence` | `true` |
| Producer | `delivery.timeout.ms` | آن‌قدر بلند که از یک leader election رد شود (پیش‌فرض ۱۲۰۰۰۰ است) |
| Consumer داده‌های تراکنشی | `isolation.level` | `read_committed` |
| هشدار | under-replicated partitions | وقتی بیشتر از زمان یک restart بالای صفر ماند، page بزنید |

`min.insync.replicas` را حتماً کمتر از `replication.factor` نگه دارید، وگرنه یک restart نوشتن را می‌خواباند. هر topic را جدا بررسی کنید: topicی که پیش از تغییر پیش‌فرض broker ساخته شده، مقدار قدیمی خود را نگه می‌دارد.

## پایداری عددی است که باید زیر نظر داشت {#durability-is-a-number-you-must-watch}

دوباره به زنجیره نگاه کنید. هر حلقه یک تنظیم است، و هر حلقه را یک واقعیت زمان اجرا می‌تواند بی‌صدا بی‌اثر کند: اندازهٔ ISR. `acks=all` با `min.insync.replicas=1` و ISR تک‌عضوی همان `acks=1` است، و هیچ‌جای لاگ producer این را نمی‌گوید.

Rahdar همین را برای هر partition در یک صفحه نشان می‌دهد: replicaها به ترتیب broker، اینکه کدام‌ها in-sync هستند، و کدام partitionها under-replicated‌اند. پروژه متن‌باز است و اگر به کارتان آمد، یک Star در [GitHub](https://github.com/sudoitir/rahdar) به اپراتورهای دیگر کمک می‌کند آن را پیدا کنند.

## Rahdar برای این موضوع روی کلاستر Kafka چه نشان می‌دهد {#what-rahdar-shows-for-this-on-a-kafka-cluster}

Rahdar یک کنسول عملیاتی متن‌باز برای Kafka، RabbitMQ، ActiveMQ Classic و ActiveMQ Artemis است. برای Kafka، کلاستر را فقط از طریق Admin API می‌خواند. طبق [راهنمای Kafka](/fa/guide/kafka)، این‌ها صفحه‌هایی هستند که به زنجیرهٔ بالا مربوط می‌شوند.

**جایگذاری partitionها و replication.** ردیف هر topic یک بخش **Partitions** دارد. جدول، replicaهای هر partition را به ترتیب broker نگه می‌دارد و اولین replica، leader ترجیحی است. برای هر replica مشخص است که in-sync است یا نه، چند بایت روی آن broker دارد و offset lagش چقدر است، همان‌طور که broker گزارش می‌کند. **Observe → Replication** فقط partitionهایی را فهرست می‌کند که under-replicated هستند، replica آفلاین دارند، یا روی leader ترجیحی خود نیستند. کلاستر سالم همین را می‌گوید و جدولی نشان نمی‌دهد.

**نوار سلامت topology.** تعداد partitionهای under-replicated و partitionهای بدون leader را می‌گوید، و صفحهٔ هر broker leaderهایش، replicaهایی که نگه می‌دارد و replicaهای ناهم‌گام را نشان می‌دهد. partitionی که توجه می‌خواهد زیر **Needs attention** فهرست می‌شود و به **Observe → Replication** لینک دارد.

**تنظیمات topic.** فرم **New topic** تعداد partition، replication factor و تنظیم‌هایی را می‌پرسد که نوع topic اعلام می‌کند، از جمله `min.insync.replicas`. وقتی partitionی را reassign می‌کنید، replication factorِ کمتر از `min.insync.replicas` همان topic، دکمهٔ تأیید را غیرفعال می‌کند و هر دو عدد را نام می‌برد. راهنما این را هم صریح می‌گوید که Rahdar unclean election ندارد: فقط leaderهای ترجیحی را انتخاب می‌کند.

**تراکنش‌ها.** **Activity → Transactions** producerهای تراکنشی را با وضعیت، timeout و partitionهایی که تراکنش نگه داشته نشان می‌دهد. تراکنشی که از timeout گذشته بالای فهرست علامت می‌خورد، چون تا وقتی coordinator آن را abort نکند، آن partitionها را بسته نگه می‌دارد.

![صفحهٔ Transactions در Rahdar برای کلاستر Kafka: producerهای تراکنشی با وضعیت، timeout و partitionهایی که هر تراکنش باز نگه داشته است](/blog/2026-12-kafka-durability-acks-min-insync-replicas/transactions-light.webp)

**Hanging transactions** هم در همین صفحه است. فقط وقتی بخواهید جست‌وجو می‌کند و تراکنش بازی را پیدا می‌کند که coordinator از آن خبر ندارد. هیچ timeoutی آن را تمام نمی‌کند، پس همهٔ consumerهای `read_committed` را معطل نگه می‌دارد.

صفحهٔ هر consumer group، topic به topic، offset ثبت‌شده، انتهای هر partition و lag بین آن دو را نشان می‌دهد.

![صفحهٔ یک consumer group در Kafka: نوع، وضعیت، اعضا و هر partition با lag، offset ثبت‌شده و end offset، کندترین در ابتدا](/blog/2026-12-kafka-durability-acks-min-insync-replicas/kafka-group-light.webp)

دربارهٔ اینکه چرا عدد lag تخمین نامیده می‌شود، [Kafka consumer lag فقط یک تخمین است](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) را ببینید.

محدودیت‌ها را صریح بگوییم: هیچ‌چیز در صفحهٔ Replication خودش چیزی نمی‌نویسد، و جای متریک‌های broker را در هشدارهای شما نمی‌گیرد. بازهٔ پشتیبانی‌شده در [نسخه‌های پشتیبانی‌شدهٔ broker](/fa/guide/supported-versions) آمده است: Rahdar از Kafka 2.1 به بعد را پشتیبانی می‌کند، هم در حالت KRaft و هم ZooKeeper. کلاستر قدیمی‌تر از 3.0 نمی‌تواند تراکنش‌ها را فهرست کند، چون این امکان در Kafka 3.0 اضافه شده است.

برای امتحان، یک فایل compose و چند دقیقه کافی است: [شروع سریع](/fa/guide/quickstart).

## پرسش‌های پرتکرار {#faq}

### آیا acks=all برای جلوگیری از گم‌شدن داده در Kafka کافی است؟ {#is-acks-all-enough-to-prevent-data-loss-in-kafka}

نه. `acks=all` فقط منتظر replicaهایی می‌ماند که همین حالا در ISR هستند، و ISR می‌تواند فقط leader باشد. آن را با `min.insync.replicas=2`، replication factor برابر ۳ و `unclean.leader.election.enable=false` ترکیب کنید.

### وقتی ISR از min.insync.replicas کمتر شود چه می‌شود؟ {#what-happens-when-the-isr-falls-below-min-insync-replicas}

leader نوشتن producerهای `acks=all` را با `NotEnoughReplicasException` رد می‌کند. خواندن ادامه دارد. وقتی followerهای کافی برسند و به ISR برگردند، نوشتن دوباره شروع می‌شود.

### آیا producer با idempotence تحویل exactly-once می‌دهد؟ {#does-the-idempotent-producer-give-exactly-once-delivery}

برای یک نشست producer روی هر partition بله: retry رکورد را تکرار نمی‌کند و ترتیب را به هم نمی‌زند. نوشتن اتمی روی چند partition، با commit شدن offsetها در همان واحد، به تراکنش و consumerهای `read_committed` نیاز دارد. هیچ‌کدام اثر جانبی بیرون از Kafka را پوشش نمی‌دهند.

### آیا unclean.leader.election.enable را هرگز باید true کرد؟ {#should-unclean-leader-election-enable-ever-be-true}

فقط برای topicهایی که در دسترس ماندن از نگه داشتن همهٔ رکوردها مهم‌تر است، مثل telemetry که از دست دادنش ارزان است. انتخاب replica ناهم‌گام رکوردهایی را دور می‌ریزد که leader قبلی تأیید کرده بود. برای هر چیز دیگر آن را `false` نگه دارید.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

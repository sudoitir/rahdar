---
title: "acks=all و min.insync.replicas در کافکا: جلوگیری از گم شدن پیام"
description: "چرا acks=all در کافکا به‌تنهایی جلوی از دست رفتن داده را نمی‌گیرد، min.insync.replicas چه می‌کند، و چک‌لیست مقدارها از replication.factor تا idempotence."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - kafka
  - durability
  - replication
  - operations
image: /blog/2026-12-kafka-durability-acks-min-insync-replicas/transactions-light.webp
---

# acks=all و min.insync.replicas در کافکا: جلوگیری از گم شدن پیام {#kafka-acks-all-and-min-insync-replicas-what-protects-data}

producer را روی `acks=all` گذاشته‌اید و خیالتان راحت است که پیامی گم نمی‌شود. ولی `acks=all` یعنی leader منتظر replicaهایی می‌ماند که همین الان in-sync هستند، و ممکن است از آن‌ها فقط خود leader مانده باشد. برای اینکه نوشتهٔ تأییدشده واقعاً بماند پنج چیز را با هم لازم دارید: `replication.factor=3`، `min.insync.replicas=2`، `acks=all`، `unclean.leader.election.enable=false` و producer با idempotence. یکی که نباشد، روی بقیه هم نمی‌شود حساب کرد. در ادامه تک‌تکشان را می‌بینیم، با خطاها و متریک‌هایی که موقع خرابی سر و کله‌شان پیدا می‌شود. چک‌لیست مقدارها هم پایین‌تر هست.

## پنج تنظیمی که به هم وابسته‌اند {#the-chain-five-settings-that-work-as-one}

| تنظیم | کجا | چه کار می‌کند |
| --- | --- | --- |
| `replication.factor` | تاپیک | از هر پارتیشن روی چند بروکر نسخه نگه داشته شود |
| `min.insync.replicas` | تاپیک یا بروکر | حداقل چند replica (خود leader هم حساب است) باید in-sync باشند تا نوشتهٔ producer با `acks=all` پذیرفته شود |
| `acks` | producer | producer منتظر چند تأیید بماند: `0`، `1` یا `all` |
| `unclean.leader.election.enable` | تاپیک یا بروکر | replica بیرون از ISR اجازه دارد leader شود یا نه |
| `enable.idempotence` | producer | retry می‌تواند رکورد تکراری بسازد یا ترتیب را به هم بزند یا نه |

تعداد نسخه‌ها را replication تعیین می‌کند و `min.insync.replicas` می‌گوید چند تا از آن‌ها باید به‌روز باشند تا نوشتن قبول شود. producer با `acks` منتظر همین می‌ماند. تنظیم election هم مشخص می‌کند نسخهٔ عقب‌مانده می‌تواند جای leader را بگیرد یا نه. آخر سر retryهایی می‌ماند که از این سخت‌گیری‌ها پیش می‌آید، و idempotence نمی‌گذارد دادهٔ تکراری بسازند.

## acks=all منتظر چه چیزی می‌ماند {#what-acks-all-really-waits-for}

با `acks=all` وقتی همهٔ replicaهای داخل ISR (مجموعهٔ in-sync replicaها) رکورد را گرفتند، leader تأیید می‌فرستد. follower تا وقتی به leader می‌رسد در ISR می‌ماند. معیارش `replica.lag.time.max.ms` است که پیش‌فرض ۳۰ ثانیه است. اگر follower عقب بیفتد یا بروکرش خاموش شود از ISR بیرون می‌رود و leader از آن به بعد منتظر تعداد کمتری می‌ماند.

حالا replication factor را ۳ بگیرید و فرض کنید دو follower خاموش‌اند. در ISR فقط leader مانده، پس `acks=all` منتظر یک replica است که خودش باشد. نوشتن تأیید می‌شود و رکورد روی یک دیسک است. عملاً همان `acks=1` را دارید، با اسمی که محکم‌تر به نظر می‌رسد.

دو مقدار دیگر ساده‌ترند. `acks=0` اصلاً منتظر نمی‌ماند و اگر ارسال شکست بخورد خبردار نمی‌شوید. `acks=1` فقط منتظر نوشتن خود leader است، پس اگر leader قبل از رسیدن رکورد به یک follower از کار بیفتد رکورد رفته است. کافکا در حالت پیش‌فرض بعد از هر نوشتن fsync هم نمی‌کند. چیزی که رکورد را حفظ می‌کند بودنش روی چند replica است و نباید روی flush یک دیسک حساب کرد.

## min.insync.replicas چه کار می‌کند {#min-insync-replicas-is-the-actual-guard}

مشکل بالا را `min.insync.replicas` حل می‌کند. وقتی ISR از این عدد کوچک‌تر شود، leader نوشته‌های `acks=all` را رد می‌کند تا رکورد با نسخه‌های کمتر از حد تأیید نشود.

با replication factor برابر ۳ معمولاً آن را ۲ می‌گذارند. یک بروکر را می‌شود restart کرد یا از دست داد و نوشتن ادامه دارد، چون دو replica هنوز in-sync هستند. بروکر دوم که برود، نوشتن عمداً متوقف می‌شود. از دسترس‌پذیری می‌گذرید و در عوض مطمئنید نوشتهٔ تأییدشده دست‌کم روی دو بروکر هست.

حالت کلی‌اش این است: با replication factor برابر `N` و `min.insync.replicas=M`، نوشتن تا `N - M` خرابی بروکر ادامه پیدا می‌کند و نوشتهٔ تأییدشده از `M - 1` خرابی جان سالم به در می‌برد، به شرطی که unclean election خاموش باشد. برای ۳ و ۲ هر دو می‌شود یک خرابی. با `min.insync.replicas=1` و `acks=all` تضمین دوم را کلاً از دست می‌دهید. اگر هم آن را مساوی replication factor بگذارید، restart یک بروکر نوشتن روی همهٔ پارتیشن‌هایش را می‌بندد.

اینجا دو اشتباه زیاد پیش می‌آید. یکی اینکه تنظیم فقط برای producerهای `acks=all` اعمال می‌شود و producer با `acks=1` کاری به آن ندارد. دیگر اینکه می‌شود مقدار پیش‌فرض را روی بروکر گذاشت و روی هر تاپیک عوضش کرد. پس دیدن `server.properties` کافی نیست و باید خود تاپیک را هم نگاه کنید.

## موقع خرابی چه می‌بینید {#what-each-failure-looks-like}

هیچ لاگی نمی‌نویسد «داده‌هایتان دیگر امن نیست». چیزی که می‌بینید یکی از این‌هاست.

**`NotEnoughReplicasException`.** ISR از `min.insync.replicas` کمتر شده و leader نوشتن را قبل از append رد کرده است. producer خطا را می‌گیرد و retry می‌کند. اینجا همه چیز دارد درست کار می‌کند، چون رکورد رد شده و به خطر نیفتاده. اگر خطا ادامه پیدا کند یا بروکری خاموش است یا followerی نمی‌رسد.

**`NotEnoughReplicasAfterAppendException`.** leader رکورد را append کرده و بعد، قبل از تأیید followerها، ISR کوچک شده. رکورد شاید بماند، شاید هم نه. producer این خطا را قابل retry می‌داند، و اگر رکورد اول مانده باشد retry یک نسخهٔ تکراری می‌سازد. idempotence که پایین‌تر آمده برای همین لازم است.

**پارتیشن under-replicated.** ISR پارتیشن از فهرست replicaهایش کوچک‌تر است. روی بروکر متریک `UnderReplicatedPartitions` را دارید و در خروجی describe تاپیک هم ستون ISR از ستون Replicas کمتر است. زودتر از همه همین خبرتان می‌کند. چند ثانیه موقع rolling restart طبیعی است. اگر عدد بالای صفر ماند، نسخهٔ اضافه‌ای ندارید و با یک خرابی دیگر نوشتن‌ها رد می‌شوند.

**leader با ISR=1.** پارتیشن برای producerهای `acks=1` کار می‌کند، و اگر `min.insync.replicas=1` باشد برای `acks=all` هم. خطایی نمی‌آید، ولی هر چه تأیید می‌شود فقط روی یک دیسک است. اگر هشدارهایتان فقط روی خطا باشد، از این وضعیت باخبر نمی‌شوید.

**پارتیشن بدون leader.** همهٔ replicaهای ISR رفته‌اند و پارتیشن آفلاین است. بقیه‌اش به تنظیم election بستگی دارد.

## unclean leader election: داده را از دست بدهیم یا سرویس را؟ {#unclean-leader-election-choosing-between-loss-and-downtime}

فرض کنید همهٔ ISR از دست رفته ولی یک replica عقب‌مانده هنوز روشن است. کنترلر یا باید منتظر بماند یکی از اعضای ISR برگردد، یا همان replica عقب‌مانده را leader کند.

با `unclean.leader.election.enable=false` که سال‌هاست پیش‌فرض است، منتظر می‌ماند. پارتیشن در دسترس نیست، ولی دادهٔ تأییدشده‌ای هم گم نمی‌شود. با `true` پارتیشن فوراً برمی‌گردد و در عوض هر رکوردی که leader قبلی تأیید کرده بود و به این replica نرسیده بود، از بین می‌رود. producer برای همان رکوردها جواب موفق گرفته بود.

اگر داده برایتان مهم است `false` بماند. فقط جایی روشنش کنید که در دسترس بودن از کامل بودن داده مهم‌تر است.

## retryها، idempotence و تراکنش‌ها {#idempotence-and-transactions-the-retries-you-just-enabled}

با تنظیم‌های بالا، زیر فشار خطا و retry بیشتری خواهید داشت. در retry ممکن است یک رکورد دو بار نوشته شود یا دو batch جابه‌جا بنشینند.

**producer با idempotence** هر دو مشکل را حل می‌کند. بروکر برای هر پارتیشن شناسهٔ producer و شمارهٔ ترتیب را نگه می‌دارد و batch تکراری را کنار می‌گذارد. لازمه‌اش `acks=all`، `retries` بالای صفر و حداکثر ۵ درخواست در جریان روی هر اتصال است. کلاینت جاوا از Kafka 3.0 آن را خودش روشن می‌کند. کلاینت‌های قدیمی‌تر و بعضی کلاینت‌های زبان‌های دیگر این کار را نمی‌کنند، پس `enable.idempotence=true` را خودتان بنویسید.

**تراکنش‌ها** برای وقتی هستند که می‌خواهید روی چند پارتیشن یک‌جا بنویسید و آفست consumer هم در همان تراکنش commit شود. producer یک `transactional.id` می‌گیرد و consumerها با `isolation.level=read_committed` رکوردهای تراکنش‌های abort شده یا هنوز باز را نمی‌بینند.

exactly-once هم فقط داخل خود کافکا معنی دارد، یعنی وقتی از تاپیک می‌خوانید، پردازش می‌کنید، در تاپیک می‌نویسید و آفست را در همان تراکنش commit می‌کنید. اگر وسطش در دیتابیس بنویسید یا یک درخواست HTTP بفرستید، آن کار ممکن است دو بار انجام شود. وضعیت تراکنش‌ها در یک تاپیک داخلی جدا ذخیره می‌شود که حفظ شدنش به `transaction.state.log.replication.factor` و `transaction.state.log.min.isr` بستگی دارد. پیش‌فرض این دو ۳ و ۲ است و روی کلاستر تک‌بروکری توسعه باید کمترشان کنید.

تراکنش باز یک هزینه هم دارد: consumerهای `read_committed` از last stable offset جلوتر نمی‌روند. اگر producer وسط تراکنش گیر کند، خواندن آن پارتیشن‌ها متوقف می‌شود تا coordinator بعد از `transaction.timeout.ms` تراکنش را abort کند.

## چک‌لیست {#the-checklist}

برای تاپیکی که نباید نوشتهٔ تأییدشده‌اش گم شود، روی کلاستری با حداقل سه بروکر:

| کجا | تنظیم | مقدار |
| --- | --- | --- |
| تاپیک | `replication.factor` | `3` |
| تاپیک یا بروکر | `min.insync.replicas` | `2` |
| تاپیک یا بروکر | `unclean.leader.election.enable` | `false` |
| بروکر | `broker.rack` | مقدار داشته باشد تا replicaها بین rackها یا zoneها پخش شوند |
| بروکر | `offsets.topic.replication.factor` | `3` |
| بروکر | `transaction.state.log.replication.factor` و `transaction.state.log.min.isr` | `3` و `2` |
| producer | `acks` | `all` |
| producer | `enable.idempotence` | `true` |
| producer | `delivery.timeout.ms` | آن‌قدر که یک leader election در آن جا شود (پیش‌فرض ۱۲۰۰۰۰) |
| consumer دادهٔ تراکنشی | `isolation.level` | `read_committed` |
| هشدار | پارتیشن‌های under-replicated | اگر بیشتر از زمان یک restart بالای صفر ماند، کسی را خبر کند |

`min.insync.replicas` همیشه باید از `replication.factor` کمتر باشد، وگرنه با یک restart نوشتن می‌خوابد. تاپیک‌ها را هم یکی‌یکی ببینید. تاپیکی که قبل از عوض شدن پیش‌فرض بروکر ساخته شده هنوز مقدار قبلی را دارد.

## اندازهٔ ISR را زیر نظر بگیرید {#durability-is-a-number-you-must-watch}

همهٔ این تنظیم‌ها ممکن است درست باشند و باز هم با کوچک شدن ISR بی‌اثر شوند. `acks=all` با `min.insync.replicas=1` و یک ISR تک‌عضوی همان `acks=1` است و در لاگ producer هم چیزی دربارهٔ آن نوشته نمی‌شود.

در Rahdar برای هر پارتیشن روی یک صفحه می‌بینید replicaها به ترتیب بروکر کدام‌اند، کدام in-sync است و کدام پارتیشن‌ها under-replicated شده‌اند. پروژه متن‌باز است و اگر به کارتان آمد، استار دادن در [GitHub](https://github.com/sudoitir/rahdar) کمک می‌کند بقیه هم راحت‌تر پیدایش کنند.

## کجای Rahdar این‌ها را می‌بینید {#what-rahdar-shows-for-this-on-a-kafka-cluster}

Rahdar یک کنسول متن‌باز برای کافکا، RabbitMQ، ActiveMQ Classic و ActiveMQ Artemis است و کلاستر کافکا را فقط با Admin API می‌خواند. صفحه‌هایی که به بحث بالا مربوط‌اند این‌ها هستند و شرح کاملشان در [راهنمای کافکا](/fa/guide/kafka) است.

**پارتیشن‌ها و replicaها.** در ردیف هر تاپیک گزینهٔ **Partitions** را دارید. replicaهای هر پارتیشن به همان ترتیب بروکر آمده‌اند و اولی preferred leader است. برای هر replica نوشته شده in-sync هست یا نه، چند بایت روی آن بروکر دارد و طبق گزارش بروکر چند آفست عقب است. **Observe → Replication** فقط پارتیشن‌هایی را می‌آورد که under-replicated هستند، replica آفلاین دارند یا leader فعلی‌شان preferred leader نیست. اگر کلاستر سالم باشد همین را می‌نویسد و جدولی نیست.

**نوار سلامت در topology.** تعداد پارتیشن‌های under-replicated و بدون leader را نشان می‌دهد. در صفحهٔ هر بروکر هم تعداد leaderها، replicaهایی که نگه می‌دارد و replicaهای عقب‌مانده هست. پارتیشنی که باید به آن رسیدگی شود زیر **Needs attention** می‌آید و به **Observe → Replication** لینک دارد.

**تنظیمات تاپیک.** در فرم **New topic** تعداد پارتیشن، replication factor و تنظیم‌های مربوط به آن نوع تاپیک را وارد می‌کنید که `min.insync.replicas` هم جزوشان است. اگر موقع reassign کردن یک پارتیشن، replication factor را کمتر از `min.insync.replicas` تاپیک بگذارید دکمهٔ تأیید غیرفعال می‌ماند و هر دو عدد نوشته می‌شود. Rahdar امکان unclean election هم ندارد و فقط preferred leader را انتخاب می‌کند.

**تراکنش‌ها.** در **Activity → Transactions** فهرست producerهای تراکنشی را با وضعیت، timeout و پارتیشن‌هایی که تراکنش نگه داشته می‌بینید. تراکنشی که از timeout گذشته بالای صفحه علامت می‌خورد، چون تا coordinator آن را abort نکند خواندن آن پارتیشن‌ها جلو نمی‌رود.

![صفحهٔ Transactions در Rahdar برای یک کلاستر کافکا: producerهای تراکنشی با وضعیت، timeout و پارتیشن‌هایی که هر تراکنش باز نگه داشته است](/blog/2026-12-kafka-durability-acks-min-insync-replicas/transactions-light.webp)

**Hanging transactions** هم در همین صفحه است و فقط وقتی خودتان بخواهید جستجو می‌کند. دنبال تراکنش بازی می‌گردد که coordinator از آن خبر ندارد. چنین تراکنشی با هیچ timeoutی تمام نمی‌شود و همهٔ consumerهای `read_committed` را معطل می‌کند.

در صفحهٔ هر consumer group هم برای هر تاپیک، آفست commit شده، آخرین آفست هر پارتیشن و lag بین آن‌ها را دارید.

![صفحهٔ یک consumer group کافکا: نوع، وضعیت، اعضا، و همهٔ پارتیشن‌ها با lag، آفست commit شده و آخرین آفست، از کندترین به بعد](/blog/2026-12-kafka-durability-acks-min-insync-replicas/kafka-group-light.webp)

اینکه چرا کنار lag نوشته‌ایم تخمینی، در [consumer lag در کافکا چیست](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) آمده است.

صفحهٔ Replication خودش هیچ تغییری روی کلاستر نمی‌دهد و جای متریک‌های بروکر را در هشدارهایتان هم نمی‌گیرد. Rahdar از Kafka 2.1 به بعد را در هر دو حالت KRaft و ZooKeeper پشتیبانی می‌کند و جزئیاتش در [نسخه‌های پشتیبانی‌شده](/fa/guide/supported-versions) هست. روی کلاستر قدیمی‌تر از 3.0 فهرست تراکنش‌ها را ندارید، چون کافکا این امکان را در 3.0 اضافه کرد.

اگر خواستید امتحانش کنید، [شروع سریع](/fa/guide/quickstart) یک فایل compose است و چند دقیقه وقت می‌گیرد.

## پرسش‌های پرتکرار {#faq}

### برای جلوگیری از گم شدن داده در کافکا acks=all کافی است؟ {#is-acks-all-enough-to-prevent-data-loss-in-kafka}

نه. `acks=all` فقط منتظر replicaهایی است که الان در ISR هستند و ممکن است فقط leader مانده باشد. کنارش `min.insync.replicas=2`، replication factor برابر ۳ و `unclean.leader.election.enable=false` را هم بگذارید.

### اگر ISR از min.insync.replicas کمتر شود چه اتفاقی می‌افتد؟ {#what-happens-when-the-isr-falls-below-min-insync-replicas}

leader نوشته‌های producerهای `acks=all` را با `NotEnoughReplicasException` رد می‌کند. خواندن ادامه دارد. وقتی followerها خودشان را برسانند و تعداد کافی به ISR برگردد، نوشتن هم از سر گرفته می‌شود.

### با idempotence تحویل exactly-once داریم؟ {#does-the-idempotent-producer-give-exactly-once-delivery}

روی هر پارتیشن و تا وقتی session producer همان است، بله. retry رکورد تکراری نمی‌سازد و ترتیب را هم به هم نمی‌زند. اگر می‌خواهید روی چند پارتیشن یک‌جا بنویسید و آفست هم همراهش commit شود، تراکنش و consumer با `read_committed` لازم دارید. کارهای بیرون از کافکا را هیچ‌کدام پوشش نمی‌دهد.

### جایی هست که unclean.leader.election.enable را true کنیم؟ {#should-unclean-leader-election-enable-ever-be-true}

فقط برای تاپیکی که در دسترس بودنش از ماندن همهٔ رکوردها مهم‌تر است، مثلاً داده‌های telemetry که از دست رفتنشان ضرر زیادی ندارد. وقتی replica عقب‌مانده leader شود، رکوردهایی که leader قبلی تأیید کرده بود دور ریخته می‌شوند. بقیهٔ جاها `false` بماند.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

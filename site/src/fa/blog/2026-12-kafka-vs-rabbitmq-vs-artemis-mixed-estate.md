---
title: "مقایسه کافکا، RabbitMQ و ActiveMQ: کدام را انتخاب کنیم؟"
description: "جدول انتخاب بروکر، تفاوت کافکا با RabbitMQ و ActiveMQ، فرق Classic و Artemis، کاری که share group می‌کند، و دردسرهای داشتن چند بروکر کنار هم."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - kafka
  - rabbitmq
  - artemis
  - comparison
  - operations
image: /blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp
---

# مقایسه کافکا، RabbitMQ و ActiveMQ: کدام را انتخاب کنیم؟ {#kafka-vs-rabbitmq-vs-activemq-which-to-use-and-when}

کافکا رکورد را بعد از خوانده شدن نگه می‌دارد. صف‌های RabbitMQ و ActiveMQ پیام را بعد از ack حذف می‌کنند. خیلی وقت‌ها همین یک تفاوت برای انتخاب کافی است.

اگر چند برنامه رویدادهای یکسانی را می‌خوانند، یا قرار است بعداً دوباره بخوانند، کافکا را بردارید. وقتی هر پیام کاری برای یک worker است یا باید مسیریابی شود، RabbitMQ مناسب‌تر است. ActiveMQ Artemis هم برای برنامه‌هایی است که با JMS کار می‌کنند، یا جایی که یک بروکر باید چند پروتکل را جواب بدهد.

| چه لازم دارید | از این شروع کنید |
| --- | --- |
| خواندن دوباره، چند خوانندهٔ مستقل، رویداد با حجم زیاد | کافکا |
| صف کار، مسیریابی با کلید یا الگو، TTL یا اولویت برای هر پیام | RabbitMQ یا Artemis |
| برنامه‌های Jakarta Messaging (JMS) | Artemis |
| کلاینت‌های AMQP 1.0، MQTT، STOMP و OpenWire روی addressهای مشترک | Artemis |
| لاگی که بشود دوباره خواند، داخل یک بروکر صف | stream در RabbitMQ |
| تاپیک کافکا، با workerهایی که رکوردها را دانه‌دانه تأیید می‌کنند | share group در کافکا (4.2 به بعد) |
| نگه داشتن ActiveMQ Classic فعلی | Classic روی نسخه‌ای که هنوز پشتیبانی می‌شود؛ قبل از هر تغییر بزرگ Artemis را هم بررسی کنید |

شاید دو ردیف این جدول به کار شما بخورد. داشتن دو بروکر چیز عجیبی نیست و آخر نوشته بیشتر دربارهٔ آن می‌گوییم.

## تفاوت کافکا و RabbitMQ {#kafka-vs-rabbitmq}

ببینید بعد از خوانده شدن پیام چه اتفاقی برایش می‌افتد. بیشتر تفاوت‌های دیگر هم از همین‌جا می‌آید.

| | کافکا | RabbitMQ |
| --- | --- | --- |
| پیام کجا نگه داشته می‌شود | تاپیک، که به پارتیشن تقسیم شده | صف، که از exchange پر می‌شود |
| بعد از خواندن | رکورد می‌ماند تا retention یا compaction پاکش کند | با ack حذف می‌شود |
| اضافه شدن یک برنامهٔ دیگر | با گروه خودش همان تاپیک را می‌خواند | صف خودش را می‌خواهد، که باید قبل از رسیدن پیام‌ها bind شده باشد |
| خواندن دوباره | آفست گروه را عقب می‌برید | فقط از stream |
| ترتیب | داخل پارتیشن | داخل صف، تا وقتی پیامی دوباره تحویل نشده یا consumer دومی نیامده |
| مسیریابی | producer تاپیک و کلید را انتخاب می‌کند | binding از نوع direct، topic، fanout یا headers |
| پردازش موازی بیشتر | پارتیشن بیشتر، یا share group | consumer بیشتر روی همان صف |

**کافکا** رکوردها را پشت سر هم در یک لاگ می‌نویسد و به هر کدام یک آفست می‌دهد. جای هر consumer group جدا ذخیره می‌شود، پس ده گروه می‌توانند یک تاپیک را بخوانند و مزاحم هم نشوند.

**RabbitMQ** جای نوشتن و جای خواندن را از هم جدا کرده است. producer پیام را به exchange می‌فرستد و bindingها مشخص می‌کنند به کدام صف‌ها برود. صف می‌تواند classic باشد، یا quorum که با Raft تکثیر می‌شود، یا stream که پیام‌ها را مثل لاگ نگه می‌دارد.

در مانیتورینگ هم سراغ عددهای متفاوتی می‌روید. در کافکا [consumer lag](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) را نگاه می‌کنید و در RabbitMQ عمق صف، پیام‌های ack نشده و تعداد consumerها را.

## با share group می‌شود از کافکا به جای صف استفاده کرد؟ {#does-a-kafka-share-group-make-kafka-a-queue}

اگر منظورتان تقسیم کار بین چند worker است، تقریباً بله. در consumer group هر پارتیشن یک خواننده دارد و با شش پارتیشن حداکثر شش عضو کار می‌کنند. در share group چند consumer هم‌زمان از یک پارتیشن می‌خوانند و رکوردها را دانه‌دانه تأیید می‌کنند. این قابلیت [از Kafka 4.2](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/) آمادهٔ production است و در 4.4 [خود بروکر هم می‌تواند dead letter بنویسد](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis#share-groups).

با این حال رکورد بعد از تأیید پاک نمی‌شود و ترتیب تحویل هم دقیق نیست. برای یک پیام تکی هم نمی‌شود مسیر، اولویت یا TTL گذاشت.

## تفاوت ActiveMQ و کافکا {#activemq-vs-kafka}

وقتی کسی می‌گوید ActiveMQ، اول بپرسید کدام یکی. Classic و Artemis دو بروکر جدا هستند، با کد و فایل تنظیمات جدا.

| | ActiveMQ Classic | ActiveMQ Artemis | کافکا |
| --- | --- | --- | --- |
| مدل | صف و topic در JMS | address با صف‌های anycast یا multicast | لاگ پارتیشن‌بندی‌شده |
| بعد از خواندن | حذف می‌شود | حذف می‌شود | می‌ماند |
| JMS | 1.1 و بخشی از Jakarta Messaging 3.1 | JMS 2.0 و Jakarta Messaging | ندارد |
| پروتکل‌ها | OpenWire، AMQP 1.0، MQTT، STOMP | Core، OpenWire، AMQP 1.0، MQTT، STOMP | پروتکل خود کافکا |
| high availability | دو بروکر روی یک store مشترک؛ هر کدام قفل را بگیرد سرویس می‌دهد | یک primary و یک backup، با shared store یا replication | چند replica برای هر پارتیشن |

اگر برنامه‌هایتان همین حالا JMS دارند، selector یا تراکنش روی چند صف می‌خواهند و هیچ‌کس قرار نیست پیامی را دو بار بخواند، ActiveMQ را انتخاب کنید. اگر خواندن دوباره لازم است، کافکا.

برای نصب تازه بین این دو ActiveMQ، معمولاً Artemis را انتخاب می‌کنند. برای Classic هنوز نسخهٔ جدید منتشر می‌شود. Artemis کلاینت‌های OpenWire را هم قبول می‌کند، پس لازم نیست همهٔ برنامه‌ها را یک‌جا منتقل کنید.

## high availability در هر کدام {#high-availability}

| | کافکا | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| چه چیزی تکثیر می‌شود | پارتیشن: یک leader و چند follower | quorum queue یا stream: اعضای Raft | ژورنال: با replication، یا روی یک store مشترک |
| برای اینکه پیام نوشته‌شده گم نشود | `acks=all` همراه [min.insync.replicas](/fa/blog/2026-12-kafka-durability-acks-min-insync-replicas) | quorum queue و publisher confirm | پیام durable با ارسال blocking |
| مراقب چه باشید | کم شدن in-sync replicaها | آلارم حافظه یا دیسک، از دست رفتن اکثریت | [live شدن هر دو بروکر یک جفت](/fa/blog/2026-12-artemis-high-availability-live-backup-split-brain) |

آلارم RabbitMQ را دست‌کم نگیرید. اگر فقط یک نود آلارم حافظه یا دیسک بدهد، publisherهای کل کلاستر متوقف می‌شوند.

## مدیریت هر بروکر {#how-you-manage-each-one}

| | کافکا | RabbitMQ | Artemis و Classic |
| --- | --- | --- | --- |
| با چه چیزی | Admin API روی پروتکل کافکا | Management HTTP API | Jolokia روی HTTP |
| اصطلاح‌ها | تاپیک، پارتیشن، consumer group، آفست | exchange، binding، queue، virtual host | address و queue؛ queue، topic و subscription |
| پردازش دوباره | جابه‌جا کردن آفست گروه | انتقال از dead letter queue | retry یا انتقال پیام‌ها |
| تنظیمات | تنظیمات تاپیک، ACL | policy، مجوز برای هر virtual host | `broker.xml`؛ `activemq.xml` |

## وقتی دو یا سه تا از این‌ها را با هم دارید {#running-two-or-three-of-them}

معمولاً کسی از اول تصمیم نمی‌گیرد سه بروکر داشته باشد. تیم داده با کافکا کار می‌کند، یکی از محصول‌ها از قبل یک بروکر برای JMS دارد و یک پیمانکار هم RabbitMQ می‌خواهد. دردسرش وقتی معلوم می‌شود که on-call هستید:

- می‌گویند «صف عقب افتاده» و شما باید بپرسید کدام سیستم، چون در یکی منظور lag است و در دیگری عمق صف.
- اگر مشکل بین دو سیستم باشد، اول باید کنسول درست و رمزش را پیدا کنید.
- کوچک شدن ISR، آلارم حافظه و split brain شدن یک جفت به یک اندازه فوری‌اند و هر کدام را در یک جای دیگر می‌بینید.

یک راه ساده این است که از قبل بنویسید جواب این سؤال‌ها در هر سیستم کجاست: کدام کلاستر مشکل دارد، backlog کجا جمع شده و آخرین تغییر چه بوده است.

## یک کنسول برای هر چهار بروکر {#one-console-for-all-of-them}

ما [Rahdar](/fa/guide/) را برای همین شرایط می‌سازیم. متن‌باز است و با کافکا، RabbitMQ، ActiveMQ Classic و Artemis کار می‌کند. در داشبوردش هر کلاستر یک خط دارد و در آن می‌بینید چقدر پیام می‌آید، چقدر مانده و چقدر می‌رود.

![داشبورد Rahdar: نود artemis-b2 هفت دقیقه است جواب نداده، ۶۱٬۲۱۸ پیام در ledger.postings مانده و هر ثانیه ۱۴۳ تا بیشتر می‌شود، و برای چهار کلاستر Artemis، کافکا، RabbitMQ و ActiveMQ Classic ورودی، مانده و خروجی پیام‌ها آمده است.](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp)

عددی که دقیق نباشد علامت دارد: ≥ یعنی حداقل و ≈ یعنی تخمینی. اگر عددی را نتواند بخواند، همین را می‌نویسد و هیچ‌وقت به جایش ۰ نمی‌گذارد.

subscriptionها، destinationها، متریک‌ها، هشدارها و [setup review](/fa/guide/setup-review) برای هر چهار بروکر هست. بقیه‌اش به این بستگی دارد که خود بروکر چه امکانی بدهد:

| | کافکا | RabbitMQ | Artemis | Classic |
| --- | --- | --- | --- | --- |
| دیدن پیام‌ها | تاپیک‌ها | streamها | صف‌ها | صف‌ها، فقط بخشی از صف |
| [جستجوی پیام](/fa/guide/message-search) | تاپیک‌ها | streamها، و صف‌هایی که capture دارند | صف‌ها | صف‌ها |
| capture پیام | خیر | بله | بله | بله، اگر queue mirroring روشن باشد |
| [انتقال پیام](/fa/guide/message-transfer) | خیر | خیر | بله | بله، از Classic به بیرون |
| ریست آفست، تراکنش‌ها | بله | خیر | خیر | خیر |
| تنظیمات بروکر | خیر | خیر | بله | خیر |

شرط هر کدام در [نسخه‌های پشتیبانی‌شده](/fa/guide/supported-versions) آمده است. پیام‌های classic queue و quorum queue در RabbitMQ را نمی‌شود مرور کرد، چون RabbitMQ آن‌ها را فقط به consumer می‌دهد.

![توپولوژی یک کلاستر RabbitMQ در Rahdar: نودها با آلارم‌ها و network partitionهایشان، و shovelها و لینک‌های federation به بروکرهای دیگر](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/rabbitmq-topology-light.webp)

Rahdar بروکر نصب نمی‌کند و به همان‌هایی وصل می‌شود که خودتان دارید. PostgreSQL هم لازم دارد. کافکا را از نسخهٔ 2.1، RabbitMQ را از 3.13، Classic را از 5.18 و Artemis را از 2.33.0 پشتیبانی می‌کند. اگر فقط یکی از این‌ها را دارید، [شاید کنسول دیگری بیشتر به دردتان بخورد](/fa/guide/compare). برای امتحان کردنش با چند بروکر نمونه، [شروع سریع](/fa/guide/quickstart) را ببینید.

## پرسش‌های پرتکرار {#faq}

### کافکا message queue است؟ {#is-kafka-a-message-queue}

نه، کافکا یک لاگ است. با consumer group پارتیشن‌ها بین اعضا تقسیم می‌شوند و با share group خود رکوردها، برای همین می‌شود کار یک صف را از آن گرفت. ولی رکورد تا وقتی retention پاکش کند در تاپیک می‌ماند.

### کافکا می‌تواند جای RabbitMQ یا Artemis را بگیرد؟ {#can-kafka-replace-rabbitmq-or-artemis}

برای رویدادها و تقسیم کار ساده، خیلی وقت‌ها بله. اگر به مسیریابی، اولویت، selector یا TTL هر پیام وابسته‌اید، باید این‌ها را خودتان بنویسید.

### فرق RabbitMQ با ActiveMQ Artemis چیست؟ {#what-is-the-difference-between-rabbitmq-and-activemq-artemis}

هر دو پیام را بعد از ack حذف می‌کنند. در RabbitMQ مسیر پیام را exchange و binding مشخص می‌کنند. در Artemis پیام از یک address تحویل می‌شود؛ با anycast به یک consumer می‌رسد و با multicast به همهٔ subscriberها. Artemis پیاده‌سازی JMS هم دارد.

### ActiveMQ و Artemis یکی هستند؟ {#is-activemq-the-same-as-artemis}

نه. وقتی فقط می‌گویند «ActiveMQ» معمولاً منظور Classic است که قدیمی‌تر است. Artemis کد جدا و فایل تنظیمات خودش را دارد و `activemq.xml` در آن کار نمی‌کند.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

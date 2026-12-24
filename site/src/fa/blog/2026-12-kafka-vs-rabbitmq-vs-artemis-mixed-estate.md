---
title: "مقایسهٔ Kafka، RabbitMQ و ActiveMQ: کدام و چه وقت"
description: "جدول انتخاب، تفاوت Kafka با RabbitMQ و با ActiveMQ، فرق Classic و Artemis، نقش share group در Kafka، و هزینهٔ اجرای چند broker کنار هم."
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

# مقایسهٔ Kafka، RabbitMQ و ActiveMQ: کدام و چه وقت {#kafka-vs-rabbitmq-vs-activemq-which-to-use-and-when}

اگر چند برنامه همان رویدادها را می‌خوانند یا بعداً دوباره لازمشان دارند، Kafka را بردارید. اگر هر پیام کاری برای یک worker است یا باید مسیریابی شود، RabbitMQ. اگر برنامه‌هایتان با JMS کار می‌کنند یا یک broker باید چند پروتکل را پشتیبانی کند، ActiveMQ Artemis.

| نیاز شما | از اینجا شروع کنید |
| --- | --- |
| خواندن دوباره، چند خوانندهٔ مستقل، رویداد با حجم بالا | Kafka |
| صف کار، مسیریابی با کلید یا الگو، TTL یا اولویت برای هر پیام | RabbitMQ یا Artemis |
| برنامه‌های Jakarta Messaging (JMS) | Artemis |
| کلاینت‌های AMQP 1.0، MQTT، STOMP و OpenWire روی همان addressها | Artemis |
| لاگی که بشود دوباره خواند، داخل یک broker صف | streamهای RabbitMQ |
| داده در Kafka است ولی workerها باید رکوردها را یکی‌یکی تأیید کنند | share group در Kafka (4.2 به بعد) |
| نگه داشتن ActiveMQ Classic فعلی | نسخه‌ای از Classic که هنوز پشتیبانی می‌شود؛ پیش از هر تغییر بزرگ با Artemis مقایسه کنید |

اگر دو ردیف به وضع شما می‌خورد، داشتن دو broker جواب عادی است. بخش آخر این نوشته دربارهٔ همین است.

## Kafka در برابر RabbitMQ {#kafka-vs-rabbitmq}

چیزی که معمولاً تکلیف را روشن می‌کند این است که بعد از خوانده شدن پیام چه می‌شود.

| | Kafka | RabbitMQ |
| --- | --- | --- |
| پیام کجا می‌ماند | topic، تقسیم‌شده به partition | صف، که از exchange پر می‌شود |
| بعد از خواندن | رکورد می‌ماند تا retention یا compaction پاکش کند | با ack حذف می‌شود |
| یک برنامهٔ دیگر | همان topic را با گروه خودش می‌خواند | صف خودش را می‌خواهد که پیش از رسیدن پیام‌ها وصل شده باشد |
| خواندن دوباره | offset گروه را عقب ببرید | فقط از stream |
| ترتیب | داخل هر partition | داخل صف، تا وقتی تحویل دوباره یا consumer دومی در کار نباشد |
| مسیریابی | تولیدکننده topic و کلید را انتخاب می‌کند | binding: direct، topic، fanout، headers |
| کار موازی بیشتر | partition بیشتر، یا share group | consumer بیشتر روی همان صف |

**Kafka** در یک لاگ فقط‌افزودنی به هر رکورد یک offset می‌دهد. هر consumer group یادش می‌ماند تا کجا خوانده، پس ده گروه می‌توانند یک topic را بخوانند بدون اینکه کاری به هم داشته باشند.

**RabbitMQ** جای نوشتن را از جای خواندن جدا می‌کند. تولیدکننده به exchange می‌فرستد و bindingها تعیین می‌کنند پیام به کدام صف‌ها برود. صف یا classic است، یا quorum (با تکثیر Raft)، یا stream که پیام‌ها را مثل لاگ نگه می‌دارد.

عددهایی که باید ببینید هم فرق دارد. در Kafka [consumer lag](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) است و در RabbitMQ عمق صف، پیام‌های تأییدنشده و تعداد consumerها.

## آیا share group از Kafka صف می‌سازد؟ {#does-a-kafka-share-group-make-kafka-a-queue}

برای پخش کردن کار، تقریباً بله. در consumer group هر partition یک خواننده دارد، پس با شش partition حداکثر شش عضو مشغول‌اند. در share group چند consumer یک partition را با هم می‌خوانند و رکوردها را یکی‌یکی تأیید می‌کنند. share group [از Kafka 4.2](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/) برای production آماده است و نسخهٔ 4.4 [dead letterی را که خود broker می‌نویسد](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis#share-groups) اضافه کرده است.

چیزهایی که عوض نمی‌شود: ترتیب دقیق تضمین نمی‌شود، رکورد با تأیید شدن پاک نمی‌شود، و مسیریابی، اولویت یا TTL برای تک‌پیام وجود ندارد.

## ActiveMQ در برابر Kafka {#activemq-vs-kafka}

اول بگویید کدام ActiveMQ. این نام روی دو broker است که کد و تنظیمات جدا دارند.

| | ActiveMQ Classic | ActiveMQ Artemis | Kafka |
| --- | --- | --- | --- |
| مدل | صف و topic در JMS | address با صف‌های anycast یا multicast | لاگ partitionبندی‌شده |
| بعد از خواندن | حذف می‌شود | حذف می‌شود | می‌ماند |
| JMS | نسخهٔ 1.1 و بخشی از Jakarta Messaging 3.1 | JMS 2.0 و Jakarta Messaging | ندارد |
| پروتکل‌ها | OpenWire، AMQP 1.0، MQTT، STOMP | Core، OpenWire، AMQP 1.0، MQTT، STOMP | پروتکل خود Kafka |
| دسترس‌پذیری بالا | دو broker روی یک store مشترک؛ هرکه قفل را دارد سرویس می‌دهد | یک primary و یک backup، با store مشترک یا تکثیر | چند replica برای هر partition |

اگر برنامه‌ها از قبل با JMS کار می‌کنند، selector یا تراکنش روی چند صف لازم دارند و کسی نمی‌خواهد پیامی را دو بار بخواند، ActiveMQ مناسب است. اگر می‌خواهد، Kafka.

بین این دو ActiveMQ، نصب‌های تازه معمولاً از Artemis شروع می‌کنند. Classic هنوز نسخهٔ جدید می‌دهد، و چون Artemis کلاینت‌های OpenWire را می‌پذیرد، می‌شود برنامه‌ها را یکی‌یکی منتقل کرد.

## دسترس‌پذیری بالا {#high-availability}

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| چه چیزی تکثیر می‌شود | partition: یک leader و چند follower | quorum queue یا stream: اعضای Raft | ژورنال: با تکثیر یا روی store مشترک |
| تنظیمی که از نوشتن محافظت می‌کند | `acks=all` با [`min.insync.replicas`](/fa/blog/2026-12-kafka-durability-acks-min-insync-replicas) | quorum queue و publisher confirm | پیام durable با ارسال blocking |
| خرابی‌ای که باید دید | کم شدن replicaهای همگام | هشدار حافظه یا دیسک، از دست رفتن اکثریت | [live بودن هم‌زمان هر دو broker یک جفت](/fa/blog/2026-12-artemis-high-availability-live-backup-split-brain) |

یکی از این‌ها خیلی‌ها را غافلگیر می‌کند: هشدار حافظه یا دیسک روی یک نود RabbitMQ، تولیدکننده‌های کل کلاستر را متوقف می‌کند.

## هرکدام را چطور مدیریت می‌کنید {#how-you-manage-each-one}

| | Kafka | RabbitMQ | Artemis و Classic |
| --- | --- | --- | --- |
| رابط | Admin API روی پروتکل Kafka | Management HTTP API | Jolokia روی HTTP |
| واژه‌ها | topic، partition، consumer group، offset | exchange، binding، queue، virtual host | address و queue؛ queue، topic و subscription |
| پردازش دوباره | جابه‌جا کردن offset گروه | برگرداندن از dead letter queue | retry یا انتقال پیام‌ها |
| تنظیمات | تنظیمات topic، ACL | policy، مجوزهای هر virtual host | `broker.xml`؛ `activemq.xml` |

## اجرای دو یا سه تای آن‌ها {#running-two-or-three-of-them}

کم پیش می‌آید که این یک تصمیم واحد باشد. تیم داده Kafka می‌آورد، پشت یک محصول از قبل brokerی برای JMS هست، و یک پیمانکار RabbitMQ می‌خواهد. هزینه‌اش موقع on-call معلوم می‌شود:

- «صف عقب افتاده» در یک سیستم یعنی lag و در دیگری یعنی عمق صف.
- حادثه‌ای که چند سیستم را درگیر کرده با پیدا کردن کنسول و حساب درست شروع می‌شود.
- کوچک شدن ISR، هشدار حافظه و دوپاره شدن یک جفت به یک اندازه فوری‌اند و هرکدام جای دیگری دیده می‌شوند.

کاری که کمک می‌کند این است که سه سؤال مشترک را بنویسید و مشخص کنید جواب هرکدام کجاست: کدام کلاستر ناسالم است، کار کجا جمع شده، و آخرین تغییر چه بوده.

## یک کنسول برای همه {#one-console-for-all-of-them}

[Rahdar](/fa/guide/) را برای همین وضعیت می‌سازیم: کنسولی متن‌باز برای Kafka، RabbitMQ، ActiveMQ Classic و Artemis. داشبوردش به هر کلاستر یک خط می‌دهد: چه می‌رسد، چه منتظر است و چه می‌رود.

![داشبورد: نود artemis-b2 هفت دقیقه است که پاسخ نداده، ۶۱٬۲۱۸ پیام در ledger.postings منتظر است و هر ثانیه ۱۴۳ پیام بیشتر می‌شود، و چهار کلاستر روی Artemis، Kafka، RabbitMQ و ActiveMQ Classic هرکدام نشان می‌دهند چه می‌رسد، چه منتظر است و چه می‌رود.](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp)

عددی که دقیق نیست علامت دارد: ≥ یعنی دست‌کم و ≈ یعنی تخمین. عددی که خوانده نشده همین را می‌گوید و هیچ‌وقت ۰ نشان داده نمی‌شود.

subscriptionها، destinationها، متریک‌ها، هشدارها و [setup review](/fa/guide/setup-review) روی هر چهار سیستم کار می‌کنند. بقیه به توان خود broker بستگی دارد:

| | Kafka | RabbitMQ | Artemis | Classic |
| --- | --- | --- | --- | --- |
| دیدن پیام‌ها | topicها | streamها | صف‌ها | صف‌ها، به‌صورت یک پنجره |
| [Message search](/fa/guide/message-search) | topicها | streamها، و صف‌هایی که ضبط دارند | صف‌ها | صف‌ها |
| ضبط پیام | خیر | بله | بله | بله، با روشن بودن queue mirroring |
| [انتقال پیام](/fa/guide/message-transfer) | خیر | خیر | بله | بله، از Classic به بیرون |
| ریست offset و transactionها | بله | خیر | خیر | خیر |
| پیکربندی broker | خیر | خیر | بله | خیر |

شرط‌ها در [نسخه‌های پشتیبانی‌شده](/fa/guide/supported-versions) آمده است. پیام‌های classic queue و quorum queue در RabbitMQ را نمی‌شود مرور کرد، چون RabbitMQ آن‌ها را فقط به یک consumer می‌دهد.

![توپولوژی Rahdar برای یک کلاستر RabbitMQ: نودها با هشدارها و partitionهایشان، و shovelها و federation linkها به brokerهای دیگر](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/rabbitmq-topology-light.webp)

Rahdar brokerهایی را مدیریت می‌کند که از قبل دارید و آن‌ها را نصب نمی‌کند. به PostgreSQL نیاز دارد و از Kafka 2.1، RabbitMQ 3.13، Classic 5.18 و Artemis 2.33.0 به بعد پشتیبانی می‌کند. اگر فقط یک سیستم دارید، [شاید کنسول دیگری مناسب‌تر باشد](/fa/guide/compare). برای امتحان کردن با brokerهای نمونه [شروع سریع](/fa/guide/quickstart) را ببینید.

## پرسش‌های متداول {#faq}

### آیا Kafka یک message queue است؟ {#is-kafka-a-message-queue}

نه، یک لاگ است. consumer group partitionها را تقسیم می‌کند و share group رکوردها را، پس هر دو از پس کار صف برمی‌آیند، ولی رکورد تا وقتی retention پاکش کند در topic می‌ماند.

### آیا Kafka می‌تواند جای RabbitMQ یا Artemis را بگیرد؟ {#can-kafka-replace-rabbitmq-or-artemis}

برای رویدادها و پخش سادهٔ کار، اغلب بله. اگر به مسیریابی، اولویت، selector یا TTL هر پیام تکیه دارید، باید آن‌ها را خودتان بسازید.

### تفاوت RabbitMQ و ActiveMQ Artemis چیست؟ {#what-is-the-difference-between-rabbitmq-and-activemq-artemis}

هر دو پیام را بعد از تأیید حذف می‌کنند. RabbitMQ با exchange و binding مسیریابی می‌کند. Artemis از یک address تحویل می‌دهد: anycast یعنی یک consumer و multicast یعنی همهٔ مشترک‌ها. JMS را هم پیاده‌سازی کرده است.

### آیا ActiveMQ همان Artemis است؟ {#is-activemq-the-same-as-artemis}

نه. «ActiveMQ» به‌تنهایی معمولاً یعنی Classic، همان broker قدیمی‌تر. Artemis کد و فایل تنظیمات خودش را دارد و `activemq.xml` در آن کار نمی‌کند.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

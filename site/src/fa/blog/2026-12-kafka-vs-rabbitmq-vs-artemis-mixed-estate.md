---
title: "مقایسه Kafka، RabbitMQ و ActiveMQ Artemis: کدام را انتخاب کنیم؟"
description: "تفاوت Kafka، RabbitMQ و ActiveMQ Artemis در مدل داده، تحویل، نگهداری پیام، HA و مدیریت، زمان انتخاب هر کدام و راه ادارهٔ چند سیستم کنار هم."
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

# مقایسه Kafka، RabbitMQ و ActiveMQ Artemis: کدام را انتخاب کنیم؟ {#kafka-vs-rabbitmq-vs-activemq-artemis-when-to-use-which}

Kafka یک لاگ مرتب نگه می‌دارد که چند خواننده می‌توانند آن را دوباره پخش کنند. RabbitMQ هر پیام را از راه exchangeها به صف‌ها می‌رساند و تأیید مصرف‌کننده پیام را حذف می‌کند. ActiveMQ Artemis پیام‌ها را روی addressها می‌گذارد و نوع مسیریابی address مشخص می‌کند که فقط یک مصرف‌کننده پیام را بگیرد یا هر مشترک یک نسخه. اگر روی یک stream به replay و توان عملیاتی بالا نیاز دارید، Kafka را بردارید. برای صف کار و مسیریابی انعطاف‌پذیر سراغ RabbitMQ یا Artemis بروید، و انتظار داشته باشید با بزرگ‌تر شدن سازمان بیش از یکی از آن‌ها را اجرا کنید. این نوشته تفاوت‌ها را از دید کسی که این سیستم‌ها را اداره می‌کند مقایسه می‌کند، و بعد هزینهٔ اجرای هم‌زمان دو یا سه تای آن‌ها را بررسی می‌کند.

هیچ‌کدام از این سه در مطلق بهتر نیست. هرکدام برای پاسخ به سؤال متفاوتی ساخته شده و تفاوت‌های زیر از همان‌جا می‌آید.

## مدل داده چه فرقی دارد {#how-the-data-models-differ}

**Kafka** رکوردها را در topicها نگه می‌دارد. هر topic به partitionها تقسیم می‌شود و هر partition یک لاگ append-only است. هر رکورد یک offset می‌گیرد و ترتیب فقط داخل یک partition تضمین می‌شود. خواننده‌ها رکورد را برنمی‌دارند: consumer group برای هر partition یک offset ثبت‌شده نگه می‌دارد و آن را جلو می‌برد.

**RabbitMQ** جایی را که تولیدکننده منتشر می‌کند از جایی که مصرف‌کننده می‌خواند جدا می‌کند. تولیدکننده به یک exchange منتشر می‌کند (از نوع direct، fanout، topic یا headers). bindingها پیام را به یک یا چند صف می‌فرستند و مصرف‌کننده‌ها از صف‌ها می‌خوانند. صف‌ها سه نوع‌اند: classic، quorum (که با Raft تکثیر می‌شود) و stream (لاگ append-only که می‌توان از یک offset خواند).

**Artemis** به یک address منتشر می‌کند. صف‌ها به address وصل می‌شوند و address یک نوع مسیریابی دارد. با `anycast` پیام به یک صف می‌رود و فقط یک مصرف‌کننده آن را می‌گیرد: همان صف کار. با `multicast` هر صف متصل یک نسخه می‌گیرد: همان publish و subscribe. یک broker چند پروتکل (Core، AMQP، MQTT، STOMP و OpenWire) را روی همان addressها پشتیبانی می‌کند.

## تحویل، ترتیب و نگهداری پیام {#delivery-ordering-and-retention}

بزرگ‌ترین تفاوت روزمره این است که بعد از تمام شدن کار مصرف‌کننده با پیام چه اتفاقی می‌افتد.

- **Kafka بر اساس سیاست نگه می‌دارد.** رکوردها می‌مانند تا `retention.ms` یا `retention.bytes` segmentهای قدیمی را پاک کند، یا تا compaction فقط آخرین رکورد هر کلید را نگه دارد. یک consumer group تازه می‌تواند topic را از ابتدا بخواند و اپراتور می‌تواند offset یک گروه را عقب ببرد تا دوباره پردازش شود.
- **RabbitMQ و Artemis پس از تأیید پیام را حذف می‌کنند.** پیام بعد از ack مصرف‌کننده از صف می‌رود. پیامی که تأیید نشود دوباره تحویل داده می‌شود، پس هر دو به‌صورت پیش‌فرض تحویل at-least-once دارند. پیامی که بارها شکست بخورد به یک مقصد dead-letter می‌رود. streamهای RabbitMQ در سمت RabbitMQ استثنا هستند: مثل لاگ نگه می‌دارند.

ترتیب از مدل نتیجه می‌شود. Kafka در هر partition ترتیب را حفظ می‌کند، پس کلیدی که تولیدکننده انتخاب می‌کند تعیین می‌کند چه چیزی مرتب می‌ماند. در صف، ترتیب برای هر صف است، اما تحویل دوباره و چند مصرف‌کنندهٔ رقیب می‌توانند ترتیبی را که برنامه می‌بیند به هم بزنند. Artemis message group دارد تا پیام‌های مرتبط به یک مصرف‌کننده بچسبند.

توان عملیاتی هم همین‌طور است. لاگ ترتیبی با افزودن partition و مصرف‌کننده مقیاس‌پذیر می‌شود. broker صف انرژی‌اش را صرف وضعیت هر پیام می‌کند: مسیریابی، تأیید، تحویل دوباره، اولویت و selector.

## مدل مصرف‌کننده {#the-consumer-model}

مصرف‌کننده‌های Kafka پیام را pull می‌کنند. در یک گروه هر partition را یک عضو می‌خواند، پس موازی‌سازی به تعداد partitionها محدود است و تغییر اعضا rebalance راه می‌اندازد. سیگنالی که باید ببینید lag مصرف‌کننده است، که تفاضل دو offset است (دربارهٔ اینکه چرا [lag مصرف‌کننده یک تخمین است](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) پیش‌تر نوشته‌ایم).

RabbitMQ و Artemis پیام را تا یک حد prefetch یا window به مصرف‌کننده push می‌کنند و مصرف‌کننده‌های رقیب روی یک صف کار را بدون سقف partition بین خود تقسیم می‌کنند. سیگنال‌هایی که باید ببینید عمق صف، پیام‌های تأییدنشده و تعداد مصرف‌کننده‌ها هستند.

## دسترس‌پذیری بالا {#high-availability}

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| واحد تکثیر | partition، با یک leader و replicaهای follower | صف quorum یا stream، با اعضای Raft | یک جفت live و backup |
| تنظیم دوام | `acks=all` با `min.insync.replicas` | اکثریت صف quorum، publisher confirm | ژورنال روی دیسک، store تکثیرشده یا مشترک |
| خطایی که باید زیر نظر داشت | partitionهای under-replicated، کوچک شدن ISR | هشدار حافظه یا دیسک، network partition، از دست رفتن اکثریت | هر دو نود یک جفت هم‌زمان live (split brain) |
| هماهنگی کلاستر | quorum کنترلر KRaft (پیش از 4.0 ZooKeeper) | کلاستر Erlang از چند نود | جفت‌ها، در صورت نیاز در کلاستر |

در Kafka، نوشتنی که با `acks=all` تأیید شده فقط تا وقتی امن است که مجموعهٔ in-sync replica دست‌کم `min.insync.replicas` باشد. در RabbitMQ، نودی که زیر هشدار حافظه یا دیسک است همهٔ تولیدکننده‌های کلاستر را مسدود می‌کند. در Artemis، پرسشی که در حادثه اهمیت دارد این است که الان کدام نود جفت live است.

## سطح مدیریت {#the-management-surface}

هرکدام را از دری متفاوت اداره می‌کنید.

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| رابط مدیریت | Admin API (روی پروتکل Kafka) | Management HTTP API | Jolokia روی HTTP |
| واژگان | topic، partition، consumer group، offset | exchange، binding، queue، vhost | address، queue، routing type |
| بازنشانی یا replay | جابه‌جا کردن offset گروه | انتشار دوباره از صف dead-letter، یا خواندن stream از یک offset | جابه‌جا کردن یا تلاش دوبارهٔ پیام‌ها بین صف‌ها |
| سطح پیکربندی | configهای topic، ACLها | policyها، دسترسی‌ها برای هر vhost | `broker.xml`، تنظیمات امنیتی |

## کدام را انتخاب کنیم {#which-one-to-use}

| به چه نیاز دارید | از کجا شروع کنید |
| --- | --- |
| replay، چند خوانندهٔ مستقل، stream رویداد با حجم بالا | Kafka |
| صف کار، مسیریابی غنی، request-reply، TTL و اولویت برای هر پیام | RabbitMQ یا Artemis |
| برنامه‌های Jakarta Messaging (JMS) و چند پروتکل روی یک broker | Artemis |
| لاگی که بتوان دوباره خواند، داخل یک broker با AMQP | streamهای RabbitMQ |

این جدول نقطهٔ شروع است، نه حکم نهایی. تیم‌هایی که برای رویدادها Kafka اجرا می‌کنند معمولاً برای فرمان‌ها و کارهای پس‌زمینه یک broker صف هم دارند، چون این دو به دو سؤال متفاوت جواب می‌دهند.

## چرا سازمان‌ها آخر سر دو یا سه سیستم دارند {#why-companies-end-up-running-two-or-three}

معمولاً این وضع با یک تصمیم شروع نمی‌شود. تیم پلتفرم داده برای stream رویداد Kafka می‌آورد. تیم محصول از قبل یک broker Artemis پشت یک برنامهٔ JMS دارد. یک یکپارچه‌سازی با فروشنده می‌رسد که RabbitMQ می‌خواهد. هر انتخاب به‌تنهایی درست است، و یک‌دفعه سه سیستم داریم.

هزینه‌اش را وقتی on-call هستید می‌پردازید:

- **سه واژگان.** جملهٔ «صف عقب افتاده» در یک سیستم یعنی lag یک consumer group و در دیگری یعنی عمق یک صف.
- **سه کنسول و سه دسته اعتبارنامه.** حادثه‌ای که از چند سیستم رد می‌شود با پیدا کردن این شروع می‌شود که کدام ابزار و کدام ورود جواب می‌دهد.
- **سیگنال‌های سلامت متفاوت.** کوچک شدن ISR، هشدار حافظه و live شدن هر دو نود یک جفت (split brain) هر سه اضطراری‌اند، و هرکدام جای دیگری دیده می‌شود.
- **عدد backlog واحد وجود ندارد.** جمع lag، عمق صف و عمق address فقط وقتی معنا دارد که کسی بگوید هر جزء چه معنایی دارد.

کسانی که این وضع را خوب اداره می‌کنند سؤال‌های مشترک را می‌نویسند: کدام کلاستر ناسالم است، backlog کجاست و اخیراً چه چیزی عوض شده. و دیگر وانمود نمی‌کنند که این سیستم‌ها شبیه هم‌اند.

## یک estate برای همهٔ سیستم‌ها {#one-estate-across-systems}

[Rahdar](/fa/guide/) را برای همین وضعیت ساخته‌ایم. یک کنسول عملیاتی متن‌باز (Apache-2.0) برای Apache Kafka، RabbitMQ و Apache ActiveMQ Artemis است. یک نمونه می‌تواند چندین کلاستر از هر سه سیستم را نگه دارد: یک estate، یک واژگان، و جمع‌هایی که هرکدام می‌گویند چقدر دقیق‌اند.

در زبان Rahdar، **destination** یعنی topic، exchange یا address، و **subscription** یعنی consumer groupای که یک topic یا یک صف را می‌خواند. با این حال هر ردیف نام بومی خودش را دارد، یعنی «Topic» یا «Quorum queue» می‌بینید، نه یک واژهٔ خنثی.

Dashboard صفحهٔ اول است. با آنچه خراب است شروع می‌شود، بعد backlogهایی را می‌آورد که به کسی نیاز دارند، و به هر کلاستری که اجازهٔ دیدنش را دارید یک خط می‌دهد با آنچه می‌رسد، منتظر است و می‌رود. عددی که دقیق نیست نشانی دارد، ≥ یعنی دست‌کم و ≈ یعنی تخمین، و عددی که خوانده نشود همین را می‌گوید، نه ۰.

![داشبورد: نود artemis-b2 هفت دقیقه است که پاسخ نداده، ۶۱٬۲۱۸ پیام در ledger.postings منتظر است و هر ثانیه ۱۴۳ پیام بیشتر می‌شود، و چهار کلاستر روی Artemis، Kafka، RabbitMQ و ActiveMQ Classic هرکدام نشان می‌دهند چه می‌رسد، چه منتظر است و چه می‌رود.](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp)

Dashboard از چیزی خوانده می‌شود که Rahdar از قبل ذخیره کرده، پس باز کردنش هیچ درخواستی به broker نمی‌فرستد. خواندن‌ها هم برای هر نود دسته‌ای انجام می‌شوند و بر اساس سرعت تغییر هر چیز لایه‌بندی شده‌اند: در Artemis یعنی یک POST به Jolokia برای هر نود، نه یکی برای هر صف.

## صفحه‌های مشترک و صفحه‌های مخصوص یک سیستم {#shared-screens-system-only-screens}

قاعدهٔ طراحی‌ای که یک estate ترکیبی را صادق نگه می‌دارد این است: صفحهٔ مشترک فقط وقتی هست که هر سه سیستم بتوانند آن کار را انجام دهند، و صفحهٔ مخصوص یک سیستم فقط برای همان سیستم دیده می‌شود.

Subscriptions، Destinations، Consumers، Metrics و Alerts روی هر سه کار می‌کنند. صفحه‌ای برای چیزی که فقط یک سیستم دارد فقط روی کلاسترهای همان سیستم نمایش داده می‌شود:

- **Kafka:** consumer groupها با بازنشانی offset، transactionها، partitionها و replication، ACLها.
- **RabbitMQ:** bindingها، policyها، shovelها و federation linkها.
- **Artemis:** پیکربندی broker با drift در هر نود، بازبینی راه‌اندازی، ضبط و انتقال پیام، و نقش‌های live و backup.

Rahdar یک ماتریس ویژگی‌ها به تفکیک سیستم در [Supported versions and features](/fa/guide/supported-versions) نگه می‌دارد. ضبط پیام، انتقال پیام، پیکربندی broker و بازبینی راه‌اندازی فقط برای Artemis هستند. بازنشانی offset و transactionها فقط برای Kafka. مرور پیام‌ها و SQL Console topicهای Kafka، streamهای RabbitMQ و صف‌های Artemis را پوشش می‌دهند، اما صف‌های classic و quorum در RabbitMQ را نمی‌شود مرور کرد، چون RabbitMQ پیام‌های آن‌ها را فقط به یک مصرف‌کننده می‌دهد.

همین نکتهٔ آخر اصل ماجراست. Rahdar روی کاری که یک کلاستر نمی‌تواند انجام دهد سرپوش نمی‌گذارد:

> صفحه‌ای که یک سیستم نمی‌تواند ارائه دهد برای آن سیستم نشان داده نمی‌شود و دلیلش فهرست می‌شود. دسترسی‌ای که ندارید کنترل را قابل‌دیدن اما غیرفعال می‌گذارد و دلیلش را کنارش می‌نویسد. قابلیتی که هنوز تأیید نشده کنترل را فعال می‌گذارد و عدم قطعیت را بیان می‌کند.

Rahdar برای هر سیستم توپولوژی خودش را روی همان صفحه می‌کشد. Kafka rackها، quorum کنترلر و اینکه کدام brokerها replica مشترک دارند را نشان می‌دهد. RabbitMQ نودهای کلاستر، هشدارها و partitionهایشان، و shovelها و federation linkها به brokerهای دیگر را. Artemis جفت‌های live و backup را، و نقش HA را در هر دور از همهٔ نودها poll می‌کند، نه اینکه از روی پیکربندی بخواند.

![توپولوژی Rahdar برای یک کلاستر RabbitMQ: نودها با هشدارها و partitionهایشان، و shovelها و federation linkها به brokerهای دیگر](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/rabbitmq-topology-light.webp)

Dashboard هر سه را روی یک صفحه می‌گذارد و سلامت هر سیستم با یک مقیاس سنجیده می‌شود. Rahdar متن‌باز است. اگر این نوشته به کارتان آمد، ستاره‌ای در [GitHub](https://github.com/sudoitir/rahdar) کمک می‌کند اپراتورهای دیگر هم به آن برسند. با یک فایل compose در چند دقیقه بالا می‌آید: [شروع سریع](/fa/guide/quickstart).

## چه کارهایی را نمی‌کند {#what-it-will-not-do}

در یک مقایسه، گفتن محدودیت‌ها از تعریف مهم‌تر است:

- brokerهایی را مدیریت می‌کند که خودتان از قبل اجرا می‌کنید. آن‌ها را از صفر نصب یا پیکربندی نمی‌کند.
- از Kafka 2.1، RabbitMQ 3.13، ActiveMQ Classic 5.18 و Artemis 2.33.0 به بعد پشتیبانی می‌کند. کلاسترهای قدیمی‌تر رد می‌شوند و بازهٔ پشتیبانی‌شده در پیام ذکر می‌شود.
- کلاینت message queue نیست. SQL Console فقط‌خواندنی است.

جزئیات هر سیستم در راهنماهای [Kafka](/fa/guide/kafka)، [RabbitMQ](/fa/guide/rabbitmq) و [Artemis](/fa/guide/artemis) آمده است. اگر هنوز ActiveMQ Classic هم دارید، [داشبورد ActiveMQ Classic](/fa/blog/2026-12-activemq-classic-dashboard) را ببینید.

## پرسش‌های متداول {#faq}

### آیا Kafka یک message queue است؟ {#is-kafka-a-message-queue}

Kafka یک لاگ توزیع‌شده است که می‌تواند بارهای شبیه صف را هم پوشش دهد. مصرف‌کننده‌های یک گروه partitionها را بین خود تقسیم می‌کنند، پس هر رکورد در یک partition به یک عضو گروه می‌رسد. Kafka رکورد را با مصرف شدنش پاک نمی‌کند و مدت ماندنش را سیاست نگهداری تعیین می‌کند.

### آیا Kafka می‌تواند جای RabbitMQ یا Artemis را بگیرد؟ {#can-kafka-replace-rabbitmq-or-artemis}

گاهی، برای بارهای streaming و رویداد. تأیید برای هر پیام، اولویت، selector، TTL برای هر پیام و مسیریابی بر اساس کلید یا الگو در brokerهای صف ذاتی‌اند و روی یک لاگ طراحی اضافه می‌خواهند. بسیاری از تیم‌ها هر دو را نگه می‌دارند.

### تفاوت RabbitMQ و ActiveMQ Artemis چیست؟ {#what-is-the-difference-between-rabbitmq-and-activemq-artemis}

هر دو broker صف‌اند و پس از تأیید حذف می‌کنند. RabbitMQ از راه exchange و binding مسیریابی می‌کند و AMQP 0-9-1 را بومی دارد. Artemis به addressها با نوع مسیریابی anycast یا multicast منتشر می‌کند و یک broker پروتکل‌های Core، AMQP، MQTT، STOMP و OpenWire را با هم پشتیبانی می‌کند.

### چطور Kafka، RabbitMQ و Artemis را یک‌جا مانیتور کنم؟ {#how-do-i-monitor-kafka-rabbitmq-and-artemis-in-one-place}

از کنسولی استفاده کنید که هر سه را پوشش دهد، تا یک صفحه جواب بدهد کدام کلاستر ناسالم است و backlog کجاست. [Rahdar](/fa/guide/) این کار را برای Kafka، RabbitMQ و Artemis انجام می‌دهد. هر ابزاری که انتخاب کنید، بررسی کنید که هر جمع بگوید چقدر دقیق است.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علائم تجاری صاحبان مربوط به خود هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

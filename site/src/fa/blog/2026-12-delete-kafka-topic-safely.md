---
title: "حذف ایمن topic در Kafka، و آنچه خراب می‌کند"
description: "یک topic را در Kafka بدون غافلگیری نیمه‌شب حذف کنید: ببینید چه کسی هنوز آن را می‌خواند، حجم از دست‌رفته را تخمین بزنید، جلوی ساخت دوباره را بگیرید و اول پیش‌نمایش ببینید."
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-delete-kafka-topic-safely/kafka-group-light.webp
tags:
  - kafka
  - topics
  - operations
  - safety
---

# حذف ایمن topic در Kafka، و آنچه خراب می‌کند {#how-to-delete-a-kafka-topic-safely-and-what-it-breaks}

حذف یک topic در Kafka فقط یک فرمان است، و دقیقاً به همین دلیل در این همه گزارش حادثه پیدایش می‌شود. `kafka-topics.sh --delete` نمی‌پرسد کسی هنوز topic را می‌خواند یا نه، چقدر داده در آن هست، یا اینکه شاید منظورتان `orders-v2` بوده و `orders` تایپ کرده‌اید. تقریباً بی‌درنگ برمی‌گردد، حذف در پس‌زمینه تمام می‌شود، و راه برگشتی نیست.

این نوشته چک‌لیستی است که کاش هر تیمی پیش از زدن این فرمان داشت، و بعد نشان می‌دهد Rahdar، کنسول متن‌باز برای Kafka، RabbitMQ و ActiveMQ Artemis، همین بررسی‌ها را به پیش‌نمایشی تبدیل می‌کند که نمی‌شود از رویش پرید.

**خلاصه**

- پیش از حذف، هر consumer group که روی topic offset دارد و هر producer که هنوز در آن می‌نویسد را پیدا کنید. topicی که بی‌استفاده به نظر می‌رسد اغلب این‌طور نیست.
- آنچه از دست می‌رود را تخمین بزنید: برای هر partition، end offset منهای log start offset. روی topicهای compacted یا تراکنشی این عدد بیشتر از واقع است، پس اسمش را تخمین بگذارید.
- Kafka offsetهای commit‌شدهٔ groupها را برای topic حذف‌شده پاک می‌کند. اگر producerی به نوشتن ادامه دهد و `auto.create.topics.enable` روشن باشد (پیش‌فرض همین است)، topic خالی برمی‌گردد و آن consumerها از سیاست reset خود از نو شروع می‌کنند.
- حذف را مشروط به همان چیزی کنید که بررسی کرده‌اید. در Rahdar حذف فقط با `etag` پیش‌نمایش اجرا می‌شود، پس topicی که در این فاصله دوباره ساخته شده یا partition اضافه گرفته رد می‌شود.

## این فرمان چه می‌کند {#what-the-command-does}

راه مستند این است:

~~~bash
bin/kafka-topics.sh --bootstrap-server localhost:9092 --delete --topic my_topic_name
~~~

broker وقتی `delete.topic.enable` برابر `true` باشد آن را می‌پذیرد، که سال‌هاست پیش‌فرض است، و وقتی `false` باشد صریحاً ردش می‌کند. این تنظیم تنها ترمز داخلی شماست، و در بیشتر کلاسترها آزاد است. بعد از درخواست، controller partitionها را از همهٔ brokerها برمی‌دارد و segmentهای log هم با آن‌ها می‌روند. رکوردها از بین رفته‌اند. سطل بازیافتی در کار نیست.

دو اثر جانبی به‌سادگی از چشم می‌افتند، و هر دو در مستندات broker خود Kafka آمده‌اند:

- **offsetهای commit‌شده هم می‌روند.** توضیح `offsets.retention.minutes` می‌گوید وقتی topicی حذف شود، offsetهای commit‌شدهٔ هر group برای آن topic، پس از انتشار به‌روزرسانی metadata، بدون انتظار برای retention پاک می‌شوند. این جمله در مستندات فعلی آمده، ولی رفتارش قدیمی‌تر است: در یک کلاستر 2.8 در حالت ZooKeeper، broker partitionهای حذف‌شده را از به‌روزرسانی metadata به group coordinator می‌دهد و او offsetهایشان را از همهٔ groupها پاک می‌کند (`GroupCoordinator.handleDeletedPartitions` در کد Kafka)، و Kafka 3.9 همین کار را با `onPartitionsDeleted` انجام می‌دهد. لحظه‌ای پس از حذف، تا وقتی همهٔ brokerها به‌روزرسانی را بگیرند، یک group ممکن است هنوز offsetهای قدیمی‌اش را نشان دهد.
- **ساخت خودکار می‌تواند نیت شما را خنثی کند.** `auto.create.topics.enable` به‌طور پیش‌فرض `true` است. producer یا consumerی که هنوز سراغ topic را می‌گیرد می‌تواند آن را با تعداد partition و تنظیمات پیش‌فرض broker برگرداند، که به ندرت همان تنظیمات قبلی است.

کنار هم که بگذاریدشان، نسخهٔ ساعت سه صبح این‌طور است: یک topic «مرده» حذف می‌شود، سرویسی فراموش‌شده هنوز در آن می‌نویسد، topic با تنظیمات پیش‌فرض دوباره پیدا می‌شود، و consumerی که offsetهایش را از دست داده از `auto.offset.reset` از نو شروع می‌کند؛ بسته به اینکه سال‌ها پیش چطور تنظیم شده، یا هیچ چیز را دوباره پردازش نمی‌کند یا همه چیز را.

## چک‌لیست پیش از حذف {#a-checklist-before-you-delete}

### ۱. پیدا کنید چه کسی هنوز آن را می‌خواند {#1-find-who-still-reads-it}

groupها را فهرست کنید، هر کدام را describe کنید و خطوط مربوط به topic را نگه دارید:

~~~bash
for g in $(bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --list); do
  bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group "$g"
done | grep -w my_topic_name
~~~

![صفحهٔ یک consumer group در Kafka: نوع، وضعیت، اعضا و هر partition با lag، offset ثبت‌شده و end offset، کندترین در ابتدا](/blog/2026-12-delete-kafka-topic-safely/kafka-group-light.webp)

هر خط یعنی groupی که روی یکی از partitionهای topic یک offset commit‌شده دارد. groupی که عضو فعال ندارد ممکن است یک job دسته‌ای باشد که هفته‌ای یک بار اجرا می‌شود. پیش از فرض کردن، بپرسید.

### ۲. پیدا کنید چه کسی هنوز در آن می‌نویسد {#2-find-who-still-writes-to-it}

Kafka فرمانی ندارد که در همهٔ حالت‌ها «producerهای یک topic» را فهرست کند. ببینید end offsetها هنوز حرکت می‌کنند یا نه، اگر metricهای broker را جمع می‌کنید نرخ ورود پیام هر topic را نگاه کنید، و فهرست سرویس‌هایتان را هم. اگر end offsetها در یک ساعت گذشته جابه‌جا شده‌اند، کسی دارد می‌نویسد.

### ۳. آنچه از دست می‌رود را تخمین بزنید {#3-estimate-what-you-lose}

برای هر partition، رکوردهای باقی‌مانده تقریباً برابر end offset منهای log start offset است. جمعشان کنید. روی topic compacted، یا topicی که نشانگر تراکنش دارد، offset همان رکورد نیست، پس این جمع یک حد بالاست. با این حال یادداشتش کنید: «حدود ۴٫۲ میلیون رکورد» در یک درخواست تغییر، گفت‌وگوی کاملاً متفاوتی است با «یک topic».

### ۴. جلوی برگشتنش را بگیرید {#4-stop-it-coming-back}

اول producerها را متوقف کنید. اگر مطمئن نیستید همه را پیدا کرده‌اید، پیش از حذف نوشتن را با یک ACL ممنوع کنید تا یک جامانده با صدای بلند شکست بخورد و topic را از نو نسازد. اگر کلاسترهایتان هنوز ساخت خودکار را اجازه می‌دهند، این هفته وقت خوبی است تا تصمیم بگیرید که باید بدهند یا نه.

### ۵. همان topicی را حذف کنید که بررسی کردید، نه جانشینش را {#5-delete-the-topic-you-checked-not-its-successor}

بین بررسی‌ها و حذف، دنیا می‌تواند عوض شود: کسی topic را برای یک آزمایش دوباره می‌سازد، یا partition اضافه می‌کند. حذف ساده اهمیتی نمی‌دهد. راه درست این است که حذف را مشروط به آنچه دیده‌اید کنید؛ کاری که CLI نمی‌تواند و یک API می‌تواند.

## همین چک‌لیست، به شکل پیش‌نمایش {#the-same-checklist-as-a-preview}

در Rahdar، **Delete topic** در منوی ردیف هر topic است و مجوز `destination:delete` می‌خواهد. بدون آن، گزینه دیده می‌شود ولی غیرفعال است و دلیلش را می‌گوید. با انتخاب آن، پیش از اینکه بتوان دکمه‌ای را زد، یک پیش‌نمایش باز می‌شود. پیش‌نمایش از خود broker می‌آید، از راه درایور Kafka در [OpenBroker](/fa/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis)، و سه چیز را با کلمات می‌گوید:

- groupهایی که هنوز روی topic offset دارند، با نام (یا اینکه هیچ‌کدام ندارند)، و اینکه Kafka این offsetها را همراه topic پاک می‌کند، پس اگر topic برگردد هر group از سیاست reset خود شروع می‌کند؛
- تقریباً چند رکورد در topic هست، که برای هر partition به صورت end offset منهای log start حساب و با برچسب تخمین نشان داده می‌شود؛
- کاری که عملیات قرار است انجام دهد.

topic داخلی، یعنی topicی که نامش با `__` شروع می‌شود یا کلاستر آن را داخلی علامت زده، پیش از فرستادن هر چیزی رد می‌شود.

دکمهٔ تأیید وزن تصمیم را می‌گوید، مثلاً **Delete orders, about 4,180,000 records**، و باید آن را فشار داد و نگه داشت، نه اینکه فقط کلیک کرد. دکمه‌ای که باید نگه داشته شود با رفلکسی که دیالوگ‌ها را می‌بندد زده نمی‌شود.

وقتی تأیید می‌کنید، سه بررسی به ترتیب روی سرور اجرا می‌شود:

1. **etag.** etag پیش‌نمایش، شناسهٔ topic به‌علاوهٔ تعداد partitionهای آن است. topicی که با همان نام حذف و دوباره ساخته شده، یا partition اضافه گرفته، دیگر جور نیست و حذف به عنوان کهنه رد می‌شود. commit یک group آن را عوض نمی‌کند، پس یک topic پرترافیک همهٔ حذف‌ها را کهنه نمی‌کند.
2. **fingerprint.** اگر فهرست groupها یا تخمین رکوردها از زمان پیش‌نمایش تغییر کرده باشد، حذف با این پیام رد می‌شود: «The groups or the record estimate changed since the preview. Preview again.»
3. **سقف ایمنی.** تخمینی بالاتر از سقف bulk نصب رد می‌شود، مگر اینکه اپراتور آگاهانه آن را override کند، و دکمه هم همین را می‌گوید. audit این override را ثبت می‌کند.

هر جا دروازهٔ تأیید روشن باشد، حذف تا تأیید نفر دوم نگه داشته می‌شود و بررسی‌ها هنگام آزاد شدنش دوباره اجرا می‌شوند.

### ردیف audit {#the-audit-row}

هر حذف یک رویداد audit از نوع `DELETE_TOPIC` پیش از فراخوانی broker می‌نویسد و آن را با نتیجه کامل می‌کند. groupهایی که offset داشتند، تخمین و دقتش، تعداد partitionها و اینکه سقف override شده یا نه، همه در آن هست. شش ماه بعد، پرسش «چه کسی `orders` را حذف کرد و آیا می‌دانست billing هنوز آن را می‌خواند» جواب دارد.

### از داخل یک اسکریپت {#from-a-script}

رابط کاربری روی همان HTTP API ساخته شده که شما هم می‌توانید صدا بزنید، پس اسکریپتی که سرویسی را بازنشسته می‌کند همان حفاظت را می‌گیرد:

~~~bash
# 1. Preview: groups, estimate, etag and fingerprint. Changes nothing.
curl -s -X POST -H "Authorization: Bearer $RAHDAR_TOKEN" \
  "https://rahdar.example.com/api/v1/clusters/$CLUSTER/kafka/topics/orders:delete-preview"

# 2. Delete, but only the topic that was previewed.
curl -s -X POST -H "Authorization: Bearer $RAHDAR_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"etag":"<etag>","fingerprint":"<fingerprint>"}' \
  "https://rahdar.example.com/api/v1/clusters/$CLUSTER/kafka/topics/orders:delete"
~~~

API کامل در [راهنمای API](/fa/guide/api) آمده است. دستیار هوش مصنوعی‌ای که از راه [سرور MCP در Rahdar](/fa/blog/2026-12-kafka-mcp-server-for-claude-and-cursor) وصل شده هم به همین پیش‌نمایش و دروازه پایبند است.

## وقتی CLI هنوز ابزار درست است {#when-the-cli-is-still-the-right-tool}

روی کلاستر لپ‌تاپ، در CI، یا در محیط آزمایشی‌ای که هر شب از نو می‌سازید، همهٔ این‌ها تشریفات است و `kafka-topics.sh --delete` کافی است. چک‌لیست روی کلاسترهای مشترک ارزش خودش را نشان می‌دهد، جایی که کسی که حذف می‌کند به ندرت همهٔ خوانندگان را می‌شناسد.

این را هم خوب است بدانید که هیچ ابزاری چه کاری برایتان نمی‌کند. پیش‌نمایش groupهایی را نام می‌برد که offset commit‌شده دارند؛ consumerی را که بدون commit می‌خواند یا producerی که امروز هنوز ننوشته نمی‌تواند نام ببرد. با صاحبانشان حرف بزنید.

## بیشتر بخوانید {#related-reading}

- [ریست ایمن offset در consumer group](/fa/blog/2026-12-reset-kafka-consumer-group-offsets-safely)، همان پیش‌نمایش و نگه داشتن دکمه برای جابه‌جا کردن یک group.
- [چرا lag در Kafka یک تخمین است](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate)، حسابی که پشت شمارش رکوردهاست.
- [acks=all و min.insync.replicas](/fa/blog/2026-12-kafka-durability-acks-min-insync-replicas)، آنچه از رکوردهای topicهایی که نگه می‌دارید محافظت می‌کند.
- [راهنمای Kafka](/fa/guide/kafka) برای topicها، groupها، ACLها و تراکنش‌ها در Rahdar.

Rahdar متن‌باز (Apache-2.0) است و با یک فایل compose بالا می‌آید: [شروع سریع](/fa/guide/quickstart) چند دقیقه طول می‌کشد. اگر این چک‌لیست شما را از یک شب بد نجات داد، یک ستاره در [GitHub](https://github.com/sudoitir/rahdar) به اپراتورهای دیگر کمک می‌کند پیدایش کنند.

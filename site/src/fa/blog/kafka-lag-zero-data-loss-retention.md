---
title: "lag کافکا صفر است ولی پیام‌ها نیستند: پاک شدن با retention"
description: "retention می‌تواند پیام‌ها را قبل از خوانده شدن پاک کند و lag باز هم صفر شود. آزمایش روی کافکا 4.4: رفتار earliest، latest و none و راه پیدا کردن پیام‌های ازدست‌رفته."
date: 2027-01-05
author: Mahdi Amirabdollahi
tags:
  - kafka
  - consumer-lag
  - retention
  - operations
image: /blog/kafka-lag-zero-data-loss-retention/lag-returns-to-zero.webp
---

# lag در کافکا صفر است ولی پیام‌ها نیستند: وقتی retention از consumer جلو می‌زند {#kafka-lag-is-zero-and-messages-are-gone-retention-passing-a-consumer}

یک consumer چند روز خوابیده بوده، دوباره بالا آمده و حالا lag صفر است. این صفر ثابت نمی‌کند که پیام‌ها خوانده شده‌اند. lag فقط فاصلهٔ آفست commit شده تا آخرین آفست است. اگر retention پیام‌های نخوانده را پاک کرده باشد، consumer از رویشان می‌پرد، جای جدیدش را commit می‌کند و lag پایین می‌آید، درست مثل وقتی که همه را خوانده باشد. در اولین آزمایشم ۱٬۳۰۰ پیام منتظر بود، گروه حتی یکی از آن‌ها را هم نخواند و lag از ۱٬۳۰۰ به صفر رسید.

این‌ها را ۲۴ دسامبر ۲۰۲۶ روی یک بروکر با ایمیج `apache/kafka:4.4.0` اجرا کردم. برای اینکه اتفاق یک هفته در چند دقیقه جا شود، retention را یکی دو دقیقه گذاشتم و بروکر هم به جای هر پنج دقیقه (پیش‌فرض) هر ۱۰ ثانیه آن را بررسی می‌کرد. خروجی‌ها کوتاه شده‌اند.

## lag قبل از پاک شدن، بعد از آن و بعد از راه‌اندازی دوباره {#what-lag-says-before-during-and-after}

یک تاپیک با دو دقیقه retention ساختم و با console consumer از آن خواندم:

```bash
kafka-topics.sh --bootstrap-server localhost:9092 --create --topic invoices \
  --partitions 1 --config retention.ms=120000 --config segment.ms=20000

kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic invoices --group mailer --timeout-ms 8000
```

گروه ۲۰۰ پیام خوانده بود (بار اول با `--from-beginning`) که متوقفش کردم. بعد ۱٬۰۰۰ پیام نوشتم و حدود یک دقیقه بعد ۳۰۰ تای دیگر. کمی که گذشت، retention هر چه را زیر آفست ۱۲۰۰ بود پاک کرد.

| زمان | آفست commit شده | ابتدای لاگ | انتهای لاگ | LAG در خروجی | نخوانده و هنوز موجود |
| --- | --- | --- | --- | --- | --- |
| قبل از پاک شدن | 200 | 0 | 1500 | 1300 | 1300 |
| بعد از پاک شدن، consumer هنوز خاموش | 200 | 1200 | 1500 | 1300 | 300 |
| بعد از روشن شدن consumer | 1500 | 1200 | 1500 | 0 | 300 |

ردیف دوم را ببینید. خط `kafka-consumer-groups.sh --describe` قبل و بعد از پاک شدن مو به مو یکی بود. این دستور ستونی برای ابتدای لاگ ندارد و ۱٬۰۰۰ پیامی را که دیگر وجود نداشت هنوز lag حساب می‌کرد.

بعد consumer را با همان دستور دوباره روشن کردم:

```text
Processed a total of 0 messages

GROUP   TOPIC     PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
mailer  invoices  0          1500            1500            0
```

console consumer اگر چیزی به آن نگویید با `auto.offset.reset=latest` کار می‌کند. پیش‌فرض کلاینت جاوا هم همین است. برای همین فقط آن ۱٬۰۰۰ پیام پاک‌شده از دست نرفت و گروه از ۳۰۰ پیامی که هنوز در تاپیک بود هم رد شد. در کنسول هم هیچ هشداری در این باره ندیدم.

## auto.offset.reset اینجا چه کار می‌کند {#what-auto-offset-reset-does-with-the-gap}

معمولاً این تنظیم را برای گروه تازه می‌شناسیم: از اول بخواند یا از آخر. ولی وقتی آفست commit شده پاک شده باشد هم همین تنظیم تصمیم می‌گیرد. چهار گروه را روی آفست ۵۰۰ یک تاپیک دیگر نگه داشتم تا retention ابتدای لاگ را به ۱۵۰۰ برساند. انتهای لاگ ۱۸۰۰ بود. بعد هر گروه را با یک مقدار متفاوت روشن کردم.

| `auto.offset.reset` | خوانده شد | هرگز خوانده نشد | lag بعد از آن |
| --- | --- | --- | --- |
| `earliest` | 300 | 1000 | 0 |
| `latest` | 0 | 1300 | 0 |
| `by_duration:PT1H` | 300 | 1000 | 0 |
| `none` | 0، با exception متوقف می‌شود | هنوز از چیزی رد نشده | 1300 |

با `earliest` دست‌کم هر چه مانده خوانده می‌شود، ولی پیام پاک‌شده برنمی‌گردد و lag آخرش همان صفر است. `by_duration` از کافکا 4.0 آمده و اینجا فقط چون همهٔ پیام‌های باقی‌مانده کمتر از یک ساعت عمر داشتند مثل `earliest` شد.

بین این‌ها فقط `none` خبر داد. آفست روی ۵۰۰ می‌ماند تا یک نفر تصمیم بگیرد. دردسرش این است که گروه کاملاً تازه هم با `NoOffsetForPartitionException` بالا نمی‌آید و باید آفست اولش را خودتان تعیین کنید.

## در لاگ consumer چه می‌آید {#what-the-consumer-logs}

دو خط، هر دو در سطح `INFO`:

```text
09:43:41 INFO [Consumer clientId=g-latest, groupId=g-latest] Fetch position FetchPosition{offset=500, ...} is out of range for partition orders-0, resetting offset
09:43:41 INFO [Consumer clientId=g-latest, groupId=g-latest] Resetting offset for partition orders-0 to position FetchPosition{offset=1800, ...}.
```

اندازهٔ پرش از همین دو عدد درمی‌آید: ۱۸۰۰ منهای ۵۰۰. اگر برای خلوت شدن لاگ، `org.apache.kafka` را روی `WARN` گذاشته باشید این دو خط را نمی‌بینید. یکی از consumerهای من ۱۱ بار پشت سر هم پرید و در لاگش یک خط `WARN` یا `ERROR` هم نبود. با `group.protocol=classic` و `group.protocol=consumer` پیام‌ها یکی بود.

با `none` خود poll خطا می‌دهد:

```text
org.apache.kafka.clients.consumer.OffsetOutOfRangeException: Fetch position FetchPosition{offset=500, ...} is out of range for partition orders-0
```

## consumer روشن هم پیام از دست می‌دهد {#a-running-consumer-loses-messages-too}

لازم نیست consumer خوابیده باشد، کافی است کند باشد. در تاپیکی با یک دقیقه retention ثانیه‌ای ۲۰۰ پیام نوشتم. consumer هر گروه برای هر پیام ۲۰ میلی‌ثانیه وقت می‌گذاشت و به حدود ۴۹ پیام در ثانیه می‌رسید. بعد از چهار دقیقه producer را متوقف کردم.

![دو نمودار در نزدیک به شش دقیقه. lag گروه earliest تا حدود ۱۶ هزار بالا می‌رود، بین ۱۴ و ۱۷ هزار می‌ماند و بعد از توقف producer صفر می‌شود. lag گروه latest تا همان‌جا بالا می‌رود، تقریباً صفر می‌شود، دوباره بالا می‌رود و باز می‌افتد. نمودار پایین پیام‌های خوانده‌نشده را نشان می‌دهد که پله‌پله به 32,675 برای earliest و 33,158 برای latest می‌رسد](/blog/kafka-lag-zero-data-loss-retention/lag-returns-to-zero.webp)

آخر کار lag هر دو گروه صفر بود. از ۴۸٬۰۱۰ پیام، `earliest` تعداد ۱۵٬۳۳۵ و `latest` تعداد ۱۴٬۸۵۲ پیام خوانده بود.

lag این دو گروه هیچ شباهتی به هم نداشت:

- **`earliest`: lag دیگر زیاد نمی‌شود.** دو دقیقه بین حدود ۱۴٬۴۰۰ و ۱۶٬۸۰۰ بالا و پایین رفت. هر کس ببیند فکر می‌کند consumer کند است ولی خودش را نگه داشته. در همین مدت هر ۲۰ ثانیه حدود ۳٬۰۰۰ پیام از دست می‌رفت، چون retention با همان سرعتی پاک می‌کرد که پیام نخوانده جمع می‌شد.
- **`latest`: lag یک‌باره می‌افتد.** بین دو نمونه با فاصلهٔ پنج ثانیه از ۱۶٬۶۰۳ به ۸۱۴ رسید. روی داشبورد انگار مشکل consumer حل شده است.

هشدار lag بالا هم برای گروه `latest` درست همان لحظه‌ای خاموش می‌شد که گروه از روی ۱۶٬۵۸۰ پیام پریده بود.

## قبل از پاک شدن چطور بفهمیم {#how-to-see-it-coming}

جای گروه را با زمان بسنجید. فاصله تا انتهای لاگ اینجا کمکی نمی‌کند. `kafka-get-offsets.sh` یک timestamp می‌گیرد و اولین آفستی را می‌دهد که زمانش همان یا بعد از آن است. پس می‌شود پرسید retention تا یک دقیقهٔ دیگر به کجا می‌رسد:

```bash
retention=120000   # retention.ms of the topic
notice=60000       # warn this long before deletion
cutoff=$(( $(date +%s) * 1000 - retention + notice ))

kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic invoices --time $cutoff
kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group mailer
```

```text
invoices:0:1200

GROUP   TOPIC     PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
mailer  invoices  0          200             1500            1300
```

هر چه زیر آفست ۱۲۰۰ بود تا یک دقیقهٔ دیگر وقتش تمام می‌شد و گروه هنوز روی ۲۰۰ بود، یعنی ۱٬۰۰۰ پیام در آستانهٔ پاک شدن بود. در محیط واقعی `notice` را چند ساعت یا یک روز بگذارید و همهٔ پارتیشن‌ها را نگاه کنید. چند نکته هم دارد:

- اگر دستور اول برای یک پارتیشن خطی چاپ نکرد، یعنی هیچ رکوردی تازه‌تر از `cutoff` نیست و وقت همهٔ پیام‌های نخوانده رو به پایان است.
- کافکا سگمنت را یکجا پاک می‌کند، آن هم وقتی تازه‌ترین رکوردش قدیمی شده باشد. پس پاک شدن واقعی دیرتر از این عدد اتفاق می‌افتد. سگمنت فعال هم در امان نیست. در یک تاپیک کم‌رفت‌وآمد که فقط یک سگمنت داشت، کافکا سگمنت تازه‌ای باز کرد و قبلی را با هر ۱۰۰ رکوردش پاک کرد.
- این روش از `retention.bytes` خبر ندارد. با سقف حجم، ممکن است پیام‌های خیلی تازه‌تر هم پاک شوند.

consumer جاوا وقتی روشن است متریکی برای همین دارد: `records-lead`، یعنی فاصله تا ابتدای لاگ، و `records-lead-min` که کمترین مقدارش است. ولی تنها به آن تکیه نکنید. کلاینت فقط موقع fetch می‌فهمد ابتدای لاگ کجاست و تا fetch بعدی، هر چه consumer جلوتر برود این عدد بیشتر می‌شود. در آزمایش consumer کند، ۱۷ ثانیه قبل از اولین پرش از ۴٬۱۷۳ به ۱۵۰ افتاد. یک بار دیگر با ۳۰ ثانیه retention امتحان کردم و یک ثانیه قبل از پرش هنوز ۱٬۹۵۰ را نشان می‌داد، در حالی که ابتدای لاگ از consumer گذشته بود.

## بعد از پاک شدن چطور بفهمیم {#how-to-find-it-afterwards}

**consumer هنوز روشن نشده است.** آفست commit شده از ابتدای لاگ عقب‌تر است و اختلافشان همان تعداد ازدست‌رفته است. فقط زیاد صبر نکنید: گروهی که بیشتر از `offsets.retention.minutes` (پیش‌فرض هفت روز) خالی بماند آفست commit شده‌اش هم پاک می‌شود و دیگر چیزی برای مقایسه ندارید.

```bash
b="--bootstrap-server localhost:9092"
kafka-get-offsets.sh $b --topic invoices --time earliest > /tmp/start
kafka-consumer-groups.sh $b --describe --group mailer 2>/dev/null |
awk 'NR==FNR { split($0, s, ":"); start[s[1] ":" s[2]] = s[3]; next }
  ($2 ":" $3) in start && $4 ~ /^[0-9]+$/ {
    gone = start[$2 ":" $3] - $4
    print $1, $2 ":" $3, "committed", $4, "log start", start[$2 ":" $3], "deleted unread", (gone > 0 ? gone : 0)
  }' /tmp/start -
```

```text
mailer invoices:0 committed 200 log start 1200 deleted unread 1000
```

در این وضعیت consumer را روشن نکنید. اول retention را زیاد کنید که باقی پیام‌ها بمانند، بعد گروه را روی اولین پیام موجود ببرید:

```bash
kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type topics --entity-name invoices --add-config retention.ms=604800000

kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --group mailer --topic invoices:0 --reset-offsets --to-earliest --execute
```

همین وضعیت را یک بار دیگر ساختم و همین دو دستور را زدم. همان consumer با `latest` این بار ۳۰۰ پیام باقی‌مانده را خواند. فقط پارتیشنی را بنویسید که پیام از دست داده، مثل `invoices:0` در اینجا. در یک dry run روی تاپیکی با دو پارتیشن، اسم تاپیک بدون شماره هر دو را به اول برمی‌گرداند و پارتیشن سالم هم دوباره خوانده می‌شد. کارتان که تمام شد retention را به مقدار قبلی برگردانید. برای گروهی که مهم است، اول [ریست امن آفست](/fa/blog/2026-12-reset-kafka-consumer-group-offsets-safely) را بخوانید.

اگر consumer روشن باشد، عدد این اسکریپت حداکثر ازدست‌رفته را نشان می‌دهد. ممکن است کلاینت هنوز چند رکورد پاک‌شده را در بافرش داشته باشد. consumer من بعد از آنکه ابتدای لاگ از آفست commit شده‌اش گذشت، چند ثانیه‌ای به خواندن ادامه داد.

**consumer روشن شده و از پیام‌ها رد شده است.** دیگر از lag و آفست‌های فعلی چیزی معلوم نمی‌شود. این سه جا را بگردید:

- همان دو خط `INFO` در لاگ consumer، اگر نگهش داشته باشید.
- تاریخچهٔ commitها در `__consumer_offsets`، تا وقتی compaction پاکش نکرده است.
- لاگ بروکر که هر پاک شدن در آن ثبت می‌شود.

تاریخچهٔ commitها را با حسابی که اجازهٔ خواندن آن تاپیک را دارد این‌طور می‌بینید:

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic __consumer_offsets --from-beginning --timeout-ms 8000 \
  --formatter org.apache.kafka.tools.consumer.OffsetsMessageFormatter 2>/dev/null \
| sed 's/}{"key"/}\n{"key"/g' | grep '"group":"mailer","topic":"invoices"'
```

```text
... "offset":200, ... "commitTimestamp":1798105966391 ...
... "offset":1500, ... "commitTimestamp":1798106130807 ...
```

یک‌باره از ۲۰۰ به ۱۵۰۰، با ۱۶۴ ثانیه فاصله بین دو commit. یک consumer سریع هم می‌تواند واقعاً این‌قدر جلو برود، پس آن را کنار لاگ بروکر بگذارید. این خط‌ها از یک تاپیک آزمایشی دیگر است:

```text
[2026-12-24 09:56:37,186] INFO [UnifiedLog partition=orders-0, dir=/tmp/kafka-logs] Incremented log start offset to 1000 due to segment deletion
[2026-12-24 09:56:37,195] INFO [UnifiedLog partition=orders-0, dir=/tmp/kafka-logs] Deleting segment LogSegment(baseOffset=0, ...) due to log retention time 20000ms breach based on the largest record timestamp in the segment
```

اگر ابتدای لاگ قبل از commit جدید از آفست commit قبلی گذشته باشد، این گروه آن رکوردها را هیچ‌وقت نخوانده است. شاید بخواهید در کد خودتان دنبال آفست‌های جاافتاده بگردید. به این هم زیاد تکیه نکنید. کد من ۲۹٬۹۷۰ پیام گم‌شده شمرد، ولی ۲٬۷۰۵ پیام دیگر هم درست در انتها پاک شده بود و چون بعدش پیامی نیامد، متوجهشان نشد. compaction و نشانه‌های تراکنش هم بین آفست‌ها فاصله می‌اندازند، بدون اینکه چیزی گم شده باشد.

## پیشنهاد من برای تنظیمات {#what-i-would-set}

- اگر رد شدن از یک پیام خرج روی دستتان می‌گذارد، `auto.offset.reset=none` بگذارید و بنویسید موقع آن exception چه کسی چه کار کند. در غیر این صورت `earliest`، به شرط اینکه consumer با پیام تکراری مشکلی نداشته باشد. `latest` برای جایی است که پیام قدیمی ارزشی ندارد.
- retention باید از طولانی‌ترین قطعی محتمل به‌اضافهٔ زمان جبران عقب‌ماندگی بیشتر باشد. تعطیلات چندروزه را حساب کنید.
- `org.apache.kafka.clients.consumer.internals` را روی `INFO` نگه دارید و روی `is out of range` هشدار بگذارید.
- کنار هشدار lag، برای زمان باقی‌مانده تا پاک شدن هم هشدار داشته باشید.

غیر از آن dry run و تاپیک کم‌رفت‌وآمد، همهٔ این‌ها با یک بروکر، یک پارتیشن و retention کوتاه بود. tiered storage، تاپیک‌های compact شده، share group و کلاینت‌های غیر جاوا را امتحان نکرده‌ام.

## وضعیت در Rahdar {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) یک کنسول متن‌باز برای کافکا، RabbitMQ، ActiveMQ Classic و Artemis است. از نسخهٔ 2026.12.29 صفحه‌ای به اسم Outlook دارد که گروه‌هایی را نشان می‌دهد که retention پیام‌های نخوانده‌شان را پاک کرده، و گروه‌هایی را که تا یک روز دیگر (یا اگر retention کوتاه باشد، تا یک‌چهارم آن) پیام از دست می‌دهند. گروه‌هایی را که عقب‌اند یا پیام از دست می‌دهند ساعتی یک بار بررسی می‌کند، هر بار حداکثر ۲۰۰ گروه در هر کلاستر، و بقیه را روزی یک بار. گروه‌های Kafka Streams بررسی نمی‌شوند. گروهی هم که بین دو بررسی پیام از دست داده و جلو رفته باشد در این فهرست نمی‌آید. دربارهٔ خود این عدد در [چرا lag فقط یک تخمین است](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) نوشته‌ایم و بقیهٔ امکانات در [راهنمای کافکا](/fa/guide/kafka) هست.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت‌های تجاری صاحبانشان هستند. Rahdar به آن‌ها وابسته نیست و مورد تأیید آن‌ها هم نیست.</small>

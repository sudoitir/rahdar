---
title: "Kafka consumer lag یک تخمین است، نه عدد دقیق"
description: "lag تفاضل دو عددِ خوانده‌شده در دو لحظه است. Rahdar آن را تخمین نشان می‌دهد، دلیلش را می‌گوید و partition نامعلوم را هرگز صفر حساب نمی‌کند."
date: 2026-12-05
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp
tags:
  - kafka
  - consumer-lag
  - openbroker
  - operations
---

# Kafka consumer lag فقط یک تخمین است و Rahdar همین را صادقانه می‌گوید {#your-kafka-consumer-lag-is-an-estimate-ours-says-so}

بیشتر کنسول‌های Kafka مقدار lag را یک عدد صحیح ساده نشان می‌دهند. Rahdar، کنسول عملیاتی متن‌باز برای Apache Kafka، RabbitMQ و Apache ActiveMQ Artemis، آن را به شکل `≈ 13,200` و همراه با دلیل نشان می‌دهد. این نوشته می‌گوید چرا، تا سطح نوعی که این رفتار را اجباری می‌کند.

## lag یک تفریق است و هیچ‌یک از دو طرفش ثابت نمی‌ماند {#lag-is-a-subtraction-and-neither-operand-holds-still}

برای یک partition، lag برابر است با end offset منهای offset ثبت‌شده (committed) گروه. برای یک گروه روی یک topic، همین تفاضل است که روی partitionها جمع می‌شود. سه چیز باعث می‌شود نتیجه تعداد دقیق رکوردها نباشد.

**end offset همزمان با خواندنش جلو می‌رود.** offsetهای ثبت‌شده و end offsetها با درخواست‌های جداگانه می‌آیند. روی topicِ پرترافیک این دو عدد مربوط به دو لحظهٔ متفاوتند.

**هر offset یک رکورد ندارد.** producer تراکنشی در لاگ یک نشانگر commit یا abort می‌نویسد و این نشانگر هم یک offset می‌گیرد. compaction رکوردها را پاک می‌کند ولی offsetشان می‌ماند. پس فاصلهٔ دو offset تعداد جایگاه‌ها را می‌شمارد و ممکن است رکوردها را بیشتر از واقع نشان دهد.

**ابتدای لاگ هم جابه‌جا می‌شود.** اگر retention رکوردهای بعد از offset ثبت‌شدهٔ گروه را پاک کرده باشد، گروه نمی‌تواند به اندازهٔ رکوردهایی که دیگر وجود ندارند عقب باشد.

محاسبهٔ کامل هر partition در درایور Kafka در [OpenBroker](https://github.com/sudoitir/openbroker) این است. OpenBroker همان SDK بازی است که Rahdar همهٔ brokerها را از طریق آن می‌خواند:

```java
long lag = at.lag().orElse(Math.max(0, last - Math.max(at.offset(), first)));
```

`at.lag()` همان lagی است که خود کلاستر برای آن partition گزارش می‌کند، اگر گزارش کرده باشد. وگرنه مقدار برابر است با end offset (یعنی `last`) منهای جایگاه گروه، که جایگاه به ابتدای لاگ (`first`) محدود شده و نتیجه هم از پایین به صفر.

درایور می‌داند این عدد چقدر ارزش دارد. این جمله را به هر گروهی که برمی‌گرداند می‌چسباند:

```java
/** Why a lag is only an estimate. */
static final String ESTIMATE_REASON =
        "The end offset moves while it is read, and transaction markers and compaction leave offsets that"
                + " hold no record, so the lag can overcount.";
```

## partition بدون پاسخ، partition با lag صفر نیست {#a-partition-with-no-answer-is-not-a-partition-with-zero-lag}

مشکل دوم بدتر است، چون عددی می‌سازد که غلط است و خیال شما را هم راحت می‌کند.

جمع‌زدن روی partitionها فرض می‌کند همه‌شان lag دارند، ولی بعضی ندارند. ممکن است گروه روی یک partition هیچ offset ثبت‌شده‌ای نداشته باشد. ممکن است end offset برنگردد. ساده‌ترین کد `getOrDefault(tp, 0L)` است که این partitionها را کاملاً به‌روز گزارش می‌کند.

درایور این کار را نمی‌کند. partition بی‌پاسخ با دلیلش در یک map جدا می‌رود و از جمع بیرون می‌ماند:

```java
if (at == null) {
    unavailable.put(tp.partition(), "The group has no " + offsetsName() + " offset on this partition.");
} else if (last == null || first == null) {
    unavailable.put(tp.partition(), "The partition's end offset could not be read.");
} else {
    // ... lag computed, added to the breakdown and the total
}
```

جمع کل هم می‌گوید چه چیزی را کنار گذاشته است. دلیلِ گروه یک جملهٔ دوم پیدا می‌کند: «N partitions are left out of the total because their lag is unknown.»

جمع ۱۲٬۴۰۰ روی پنج partition از شش partition با جمع ۱۲٬۴۰۰ روی هر شش partition دو واقعیت متفاوت است. کسی که شب پیجر دستش است باید بداند کدام را می‌خواند.

## نوع داده: دقیق، تخمینی، یا نامعلوم با دلیل {#the-type-exact-estimate-or-unavailable-with-a-reason}

OpenBroker این تفاوت را در خود API نگه می‌دارد تا مصرف‌کنندهٔ SDK نتواند سهواً آن را گم کند. شمارش‌هایی که کاربر بر اساسشان تصمیم می‌گیرد، مثل تعداد تأثیرپذیرفته در پیش‌نمایش یا جمع کل در مرور پیام‌ها، از این نوع استفاده می‌کنند. کد آن [اینجا کامل آمده است](https://github.com/sudoitir/openbroker/blob/main/openbroker-api/src/main/java/io/github/sudoitir/openbroker/messaging/Count.java)، فقط بدون سه factory ایستا:

```java
/** A number that says how much it can be trusted. */
public sealed interface Count {

    record Exact(long value) implements Count {}

    /** Derived, such as a backlog computed from offset distances. Never shown as exact. */
    record Estimate(long value) implements Count {}

    /** The system cannot say, and why. An unavailable count is never zero. */
    record Unavailable(String reason) implements Count {
        public Unavailable {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
```

دو جزء کار اصلی را انجام می‌دهند:

- **`Unavailable` فیلد `value` ندارد.** چیزی نیست که بشود صفر خواندش. دلیل اجباری است، پس «نامعلوم» همیشه با توضیح می‌آید.
- **interface از نوع sealed است.** `switch` روی `Count` باید هر سه حالت را پوشش دهد، وگرنه کامپایلر خطا می‌دهد. به همین دلیل کد خود Rahdar پر از شاخه‌هایی مثل `case Count.Unavailable(var reason) ->` است.

متریک backlog همین قاعده را با شکلی دیگر دارد. یک `MetricValue` است با `Precision` برابر `EXACT` یا `ESTIMATE` و یک تفکیک به‌ازای هر partition. درایور Kafka backlog هر گروه را همیشه با `Precision.ESTIMATE` می‌سازد. هیچ مسیری در کد نیست که lag در Kafka را دقیق گزارش کند.

این معاوضه واقعی است. هر مصرف‌کنندهٔ SDK به جای یک `long` که یک خط بود، باید سه شاخه بنویسد. ما فکر می‌کنیم قیمت درستی است.

## اپراتور چه می‌بیند {#what-the-operator-sees}

قاعدهٔ نمایش روی صفحه یک خط TypeScript است:

```ts
return backlog.accuracy === 'ESTIMATE' ? `≈ ${figure}` : figure;
```

عدد دقیق ساده نمایش داده می‌شود. عدد تخمینی علامت تقریباً‌برابر دارد و در نام دسترس‌پذیرش (accessible name) کلمهٔ «estimate» هست، پس screen reader هم آن را می‌خواند. عدد نامعلوم **Unavailable** نوشته می‌شود، هرگز 0.

خود عدد یک دکمه است. با کلیک روی آن دلیلی که درایور داده باز می‌شود، و در سیستم‌هایی که تفکیک دارند **Show partitions** هم هست.

![backlog یک consumer group روی یک topic به تفکیک partition: lag، offset ثبت‌شده و end offset، با کندترین partition در بالا و سن نمونه](/blog/2026-12-kafka-consumer-lag-is-an-estimate/subscriptions-light.webp)

کشوی کناری partitionها را از کندترین شروع می‌کند و خط اولش سن نمونه را می‌گوید: «Sampled 0s ago. The slowest partitions come first.» در این تصویر، گروه `analytics` روی topicِ `orders` شش partition دارد. چهار تای آن‌ها offset ثبت‌شدهٔ 0 دارند و مجموع شش lag برابر ۱۳٬۲۰۰ است.

در ستون Lag، partitionی که lagش خوانده نشده **Unavailable** نشان می‌دهد و دلیلش زیر آن می‌آید. برای offset ثبت‌شده یا end offset که نیست، **None** یا **Unknown** نوشته می‌شود.

یک نکتهٔ صادقانه: partitionهای با lag نامعلوم فعلاً در انتهای این فهرست، زیر partitionهای به‌روز، مرتب می‌شوند. دلیل موجهی هم هست که باید بالای فهرست باشند.

صفحهٔ خود گروه همین جدول را به‌ازای هر topic نشان می‌دهد:

![صفحهٔ یک consumer group در Kafka: نوع، وضعیت، اعضا و هر partition با lag، offset ثبت‌شده و end offset، کندترین در ابتدا](/blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp)

داشبورد estate همین قاعده را یک سطح بالاتر اجرا می‌کند. کاشی Backlog جمع همهٔ کلاستر‌هایی است که کاربر اجازهٔ خواندنشان را دارد، در هر سه سیستم. در تصویر فعلی `≈ 297.5K` است و زیرش:

> Estimate: events: 6 subscriptions report an estimated backlog; rabbit: 1 subscription reports no backlog, 5 subscriptions report an estimated backlog.

هر جمع فقط به اندازهٔ کم‌دقت‌ترین جزئش دقیق است، و کاشی می‌گوید آن جزءها کدامند، به تفکیک cluster.

همهٔ این‌ها را Rahdar به تفکیک partition در یک صفحه نشان می‌دهد، و متن‌باز است. اگر به کارتان آمد، ستاره‌ای در [GitHub](https://github.com/sudoitir/rahdar) کمک می‌کند اپراتورهای دیگر هم به آن برسند. Rahdar با یک فایل compose در چند دقیقه بالا می‌آید ([شروع سریع](/fa/guide/quickstart)).

## همین قاعده برای پیش‌نمایش‌ها {#the-same-rule-on-previews}

هر عملیات مخرب در Rahdar یک dry run دارد که بدون اجرا تعداد تأثیرپذیرفته را برمی‌گرداند. این عدد همان مشکل lag را دارد: بین پیش‌نمایش و اجرا، صف یا لاگ جلو می‌رود.

[ADR-0022](https://github.com/sudoitir/rahdar/blob/main/docs/adr/0022-dry-run-estimate-and-server-enforced-bulk-cap.md) این را همان اوایل، وقتی Rahdar فقط با Artemis کار می‌کرد، روشن کرد. عدد dry run تخمینی از سمت broker است و در API و رابط کاربری «تخمین در یک لحظه» نامیده می‌شود. ردیف audit عملیاتِ اجراشده تعدادی را ثبت می‌کند که broker واقعاً تغییر داده است. به تعبیر خود ADR، این عدد دوم «the number of record»، یعنی عدد رسمی و مبنا، است. اگر این دو با هم نخواندند، audit هر دو را نگه می‌دارد.

Kafka پیچیدگی تازه‌ای آورد که در [ADR-0221](https://github.com/sudoitir/rahdar/blob/main/docs/adr/0221-a-log-purge-preview-asks-the-driver.md) ثبت شده است. پاک‌کردن backlog یک گروه یعنی بردن گروه به آخرین offsetی که می‌تواند بخواند. پیش‌نمایش گروهی Rahdar قبلاً از lagِ scrape‌شده تخمین می‌زد، و آن lag رکوردهایی را هم می‌شمرد که یک تراکنش باز هنوز نگه داشته است. در نتیجه پنجرهٔ تأیید جابه‌جایی‌ای را اعلام می‌کرد که broker انجام نمی‌داد.

حالا پیش‌نمایش برای هر گروه انتخاب‌شده یک بار از درایور می‌پرسد و عددی که در پنجرهٔ تأیید می‌بینید همان پاسخ است. تصمیم ADR این است:

> A count the driver does not report is unavailable, never zero, and the purge is not offered.

هزینه‌اش یک فراخوانی درایور برای هر گروه در زمان پیش‌نمایش است، که سقف فعلی انتخاب گروهی آن را محدود می‌کند. ADR پیش‌نمایش دسته‌ای را به‌عنوان جایگزین فهرست کرده و فعلاً رد کرده است، چون به شکل تازه‌ای از SDK نیاز دارد.

## عدد غایب مثل صفر خوانده می‌شود {#an-absent-number-reads-as-zero}

قواعد frontend در Rahdar جمله‌ای دارند که همهٔ این‌ها از آن می‌آید: عدد غایب مثل صفر خوانده می‌شود، و این خطرناک‌ترین سوءبرداشت ممکن است.

کسی که ساعت ۳ شب پیج شده نگاهی به ستون lag می‌اندازد. خانهٔ خالی، خط تیره و `0` هر سه یک چیز می‌گویند: این consumer مشکلی ندارد، جای دیگر را ببین. اگر حقیقت این باشد که «نتوانستیم این partition را بخوانیم»، کنسول او را از مشکل دور کرده است.

پس عدد باید بگوید چیست. عدد دقیق ساده است، تخمین علامت و توضیح دارد، و نامعلوم **Unavailable** است با دلیلش.

برای دیدنش روی کلاستر خودتان:

- [شروع سریع](/fa/guide/quickstart) برای اجرای Rahdar و ثبت یک cluster.
- [راهنمای Kafka](/fa/guide/kafka) برای consumer groupها، lag و ریست offset.
- [داشبورد Kafka](/fa/blog/2026-12-kafka-dashboard) برای عددهای دیگری که کنار lag ارزش دیدن دارند.
- [راهنمای داشبورد](/fa/guide/dashboard) برای جمع‌های estate و اینکه هر کدام دقتش را چطور اعلام می‌کند.

Rahdar و OpenBroker هر دو Apache-2.0 هستند. کد lag که بالا آمد در [`Subscriptions.java`](https://github.com/sudoitir/openbroker/blob/main/openbroker-kafka/src/main/java/io/github/sudoitir/openbroker/kafka/admin/Subscriptions.java) درایور Kafka است.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

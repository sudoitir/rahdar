---
title: "Kafka consumer lag چه چیزی را می‌سنجد و چرا تخمین است"
description: "چطور consumer lag را در Kafka ببینید، رشد، ثابت ماندن و نامتوازن بودنش یعنی چه، و چرا تخمین است: در آزمایش ما lag برای ۱٬۰۰۰ رکورد ۱٬۰۱۰ بود."
date: 2026-12-05
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp
tags:
  - kafka
  - consumer-lag
  - openbroker
  - operations
---

# Kafka consumer lag چه چیزی را می‌سنجد و چرا تخمین است {#kafka-consumer-lag-what-it-measures-and-why-it-is-an-estimate}

consumer lag می‌گوید یک consumer group چقدر از انتهای topic عقب است. برای یک partition برابر است با end offset منهای offset ثبت‌شده (committed) گروه. برای کل گروه، جمع همین عدد روی partitionهاست.

lag تعداد offsetها را می‌شمارد، نه پیام‌ها را، و برای همین تخمین است. اول ببینیم چطور خوانده می‌شود.

## چطور consumer lag را ببینید {#how-to-check-consumer-lag}

~~~bash
kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --describe --group billing
~~~

~~~text
GROUP    TOPIC   PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders  0          98              98              0
billing  orders  1          96              96              0
billing  orders  2          6               106             100
~~~

این خروجی یک آزمایش روی Kafka 4.4.0 است که ستون‌های خالی کلاینت از آن حذف شده. روی partition شمارهٔ 2، عدد 6 رکورد بعدی‌ای است که `billing` می‌خواند و 106 رکورد بعدی‌ای که producer می‌نویسد. اگر به جای عدد `-` دیدید، گروه روی آن partition هنوز offsetی ثبت نکرده است. معنی‌اش 0 نیست.

## در حال رشد، ثابت یا نامتوازن {#growing-flat-or-skewed}

یک بار خواندن چیز زیادی نمی‌گوید. چند بار با فاصلهٔ یک دقیقه بخوانید و هر partition را جدا ببینید.

| چه می‌بینید | معمولاً یعنی چه | کجا را ببینید |
| --- | --- | --- |
| روی همهٔ partitionها رشد می‌کند | رکوردها سریع‌تر از توان گروه می‌رسند | زمان پردازش هر رکورد، فراخوانی‌های کند به سیستم‌های دیگر، تعداد اعضا |
| رشد می‌کند و offset ثبت‌شده تکان نمی‌خورد | گروه گیر کرده یا مدام rebalance می‌شود | وضعیت گروه، `max.poll.interval.ms`، رکوردی که هر بار خطا می‌دهد |
| بالا ولی ثابت است | گروه به دادهٔ تازه می‌رسد ولی از عقب‌افتادگی قدیمی جلو نمی‌زند | اینکه این تأخیر پذیرفتنی است یا نه؛ ظرفیت بیشتر برای مدتی |
| فقط روی یک partition بالاست | بیشتر رکوردها یک کلید دارند یا یک عضو کند است | کلید producer و عضوی که آن partition را دارد |
| منظم بالا و پایین می‌رود | producer دسته‌ای می‌نویسد یا فاصلهٔ commit زیاد است | اگر به نزدیک 0 برمی‌گردد، هیچ‌جا |

خروجی بالا همان حالت نامتوازن است: جمع 100 و همه‌اش روی partition شمارهٔ 2. اضافه کردن عضو کمکی نمی‌کند، چون همین حالا هم یک عضو فقط همان partition را دارد. از روی جمع کل این دیده نمی‌شود.

در consumer group، اعضای بیشتر از تعداد partitionها بیکار می‌مانند. اگر کار یک partition باید تقسیم شود، [share group](/fa/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate#does-a-kafka-share-group-make-kafka-a-queue) برای همین است.

اگر دادهٔ عقب‌مانده دیگر ارزش پردازش ندارد، می‌توانید [offset گروه را جابه‌جا کنید](/fa/blog/2026-12-reset-kafka-consumer-group-offsets-safely). رکوردهایی که رد می‌شوند دیگر پردازش نخواهند شد.

## چرا این عدد تخمین است {#why-the-number-is-an-estimate}

**بعضی offsetها رکوردی ندارند.** هر تراکنش با یک نشانگر در لاگ تمام می‌شود و نشانگر هم یک offset می‌گیرد. ما ۱٬۰۰۰ رکورد را با ۱۰ تراکنش در یک partition نوشتیم. end offset شد ۱٬۰۱۰ و lag گروهی که روی offset 0 بود هم ۱٬۰۱۰. consumer با `read_committed` دقیقاً ۱٬۰۰۰ رکورد خواند. compaction هم وقتی رکوردها را پاک می‌کند همین جای خالی را می‌گذارد.

**دو offset در یک لحظه خوانده نمی‌شوند.** با درخواست‌های جداگانه می‌آیند و topic پرترافیک در این فاصله جلو می‌رود.

**ابتدای لاگ هم جابه‌جا می‌شود.** وقتی retention رکوردهای خوانده‌نشده را پاک کند، گروه دیگر نمی‌تواند به اندازهٔ آن‌ها عقب باشد، ولی تفریق ساده هنوز آن‌ها را می‌شمارد.

برای هشدار یا تصمیم دربارهٔ ظرفیت، این‌ها مهم نیست. وقتی مهم می‌شود که کسی منتظر lag دقیقاً 0 باشد، یا آن را تعداد سفارش‌های گم‌شده بخواند.

## partition بدون پاسخ، partition با lag صفر نیست {#a-partition-with-no-answer-is-not-a-partition-with-zero-lag}

بعضی partitionها lagی ندارند که جمع شود: گروه آنجا چیزی ثبت نکرده یا end offset خوانده نشده است. ساده‌ترین کد `getOrDefault(partition, 0L)` است که این partitionها را کاملاً به‌روز گزارش می‌کند.

جمع ۱۲٬۴۰۰ روی پنج partition از شش partition با جمع ۱۲٬۴۰۰ روی هر شش partition دو واقعیت متفاوت است. کسی که on-call است باید بداند کدام را می‌خواند. ساعت سه شب، خانهٔ خالی، خط تیره و 0 همگی یعنی «جای دیگری را ببین».

## کد چطور این تفاوت را نگه می‌دارد {#how-the-code-keeps-the-difference}

[OpenBroker](https://github.com/sudoitir/openbroker) یک SDK متن‌باز جاوا است که خودمان برای خواندن brokerها نوشته‌ایم. درایور Kafka آن lag هر partition را در یک خط حساب می‌کند:

```java
long lag = at.lag().orElse(Math.max(0, last - Math.max(at.offset(), first)));
```

اگر خود کلاستر lag را گزارش کرده باشد همان را برمی‌دارد. وگرنه end offset (یعنی `last`) منهای جایگاه گروه است، که جایگاه هیچ‌وقت عقب‌تر از ابتدای لاگ (`first`) گرفته نمی‌شود و نتیجه هم کمتر از 0 نمی‌شود.

partition بی‌پاسخ با دلیلش در یک map جدا می‌رود و از جمع بیرون می‌ماند:

```java
if (at == null) {
    unavailable.put(tp.partition(), "The group has no " + offsetsName() + " offset on this partition.");
} else if (last == null || first == null) {
    unavailable.put(tp.partition(), "The partition's end offset could not be read.");
} else {
    // ... lag computed, added to the breakdown and the total
}
```

شمارش‌هایی که کسی بر اساسشان کاری می‌کند، مثل تعداد پیام‌هایی که یک purge حذف می‌کند، [نوعی دارند که این تفاوت را پنهان نمی‌کند](https://github.com/sudoitir/openbroker/blob/main/openbroker-api/src/main/java/io/github/sudoitir/openbroker/messaging/Count.java):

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

`Unavailable` فیلد `value` ندارد، پس چیزی نیست که 0 خوانده شود. interface از نوع sealed است، پس `switch`ی که یک حالت را جا بیندازد کامپایل نمی‌شود. هزینه‌اش سه شاخه است، جایی که یک `long` یک خط می‌شد.

## Rahdar چه نشان می‌دهد {#what-rahdar-shows}

[Rahdar](/fa/guide/)، کنسولی که روی OpenBroker می‌سازیم، lag در Kafka را با `≈` نشان می‌دهد. با کلیک روی عدد، دلیل و partitionها باز می‌شوند، کندترین در ابتدا.

![backlog یک consumer group روی یک topic به تفکیک partition: lag، offset ثبت‌شده و end offset، با کندترین partition در بالا و سن نمونه](/blog/2026-12-kafka-consumer-lag-is-an-estimate/subscriptions-light.webp)

اینجا `analytics` روی `orders` ۱۳٬۲۰۰ عقب است و چهار تا از شش partition هنوز offset ثبت‌شدهٔ 0 دارند. partitionی که خوانده نشده **Unavailable** و دلیلش را نشان می‌دهد و جمع کل می‌گوید چند تا را کنار گذاشته است.

صفحهٔ خود گروه همین جدول را همراه وضعیت و اعضا دارد، یعنی همان چیزی که برای تشخیص بالا لازم است:

![صفحهٔ یک consumer group در Kafka: نوع، وضعیت، اعضا و هر partition با lag، offset ثبت‌شده و end offset، کندترین در ابتدا](/blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp)

## همین قاعده برای پیش‌نمایش‌ها {#the-same-rule-on-previews}

پیش‌نمایش هم همین مشکل را دارد: بین پیش‌نمایش و اجرا لاگ جلو می‌رود. پاک کردن backlog یک گروه یعنی بردن گروه به آخرین offsetی که می‌تواند بخواند. پیش‌نمایش قبلاً برای این عدد از lag استفاده می‌کرد، و lag رکوردهایی را هم می‌شمارد که یک تراکنش باز نگه داشته است. در نتیجه پنجرهٔ تأیید جابه‌جایی‌ای را اعلام می‌کرد که broker انجام نمی‌داد.

حالا [پیش‌نمایش برای هر گروه انتخاب‌شده از درایور می‌پرسد](https://github.com/sudoitir/rahdar/blob/main/docs/adr/0221-a-log-purge-preview-asks-the-driver.md). اگر درایور نتواند جواب بدهد، تعداد نامعلوم است و purge پیشنهاد نمی‌شود. audit تعدادی را ثبت می‌کند که واقعاً تغییر کرده است.

عددهای دیگری که کنار lag ارزش دیدن دارند در [داشبورد Kafka](/fa/blog/2026-12-kafka-dashboard) آمده‌اند و [شروع سریع](/fa/guide/quickstart) Rahdar را با یک کلاستر نمونه اجرا می‌کند. کد lag در [`Subscriptions.java`](https://github.com/sudoitir/openbroker/blob/main/openbroker-kafka/src/main/java/io/github/sudoitir/openbroker/kafka/admin/Subscriptions.java) است.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

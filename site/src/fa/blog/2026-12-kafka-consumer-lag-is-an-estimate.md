---
title: "consumer lag در کافکا چیست و چرا یک عدد تخمینی است"
description: "دیدن consumer lag در کافکا، فرق lag رو به رشد با lag ثابت، و اینکه چرا در آزمایش ما برای ۱٬۰۰۰ رکورد عدد ۱٬۰۱۰ را نشان داد."
date: 2026-12-05
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp
tags:
  - kafka
  - consumer-lag
  - openbroker
  - operations
---

# consumer lag در کافکا چیست و چرا یک عدد تخمینی است {#kafka-consumer-lag-what-it-measures-and-why-it-is-an-estimate}

وقتی lag یک consumer group را نگاه می‌کنید و می‌بینید ۱۳٬۲۰۰، احتمالاً فکر می‌کنید ۱۳٬۲۰۰ پیام نخوانده مانده. معمولاً به همین نزدیک است، ولی خود کافکا چنین چیزی را نمی‌شمارد. کافکا برای هر پارتیشن دو عدد دارد: آخرین آفست، و آفستی که گروه commit کرده.

تفاضل این دو می‌شود lag آن پارتیشن. lag گروه هم جمع همین عدد روی پارتیشن‌هاست. چون آفست‌ها شمرده می‌شوند و هر آفستی الزاماً پیام نیست، نتیجه تخمینی است. دلیلش را پایین‌تر با یک آزمایش نشان می‌دهیم، ولی اول ببینیم lag را چطور می‌شود دید.

## دیدن lag با خط فرمان {#how-to-check-consumer-lag}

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

این خروجی را روی Kafka 4.4.0 گرفته‌ایم و فقط ستون‌های خالی مربوط به کلاینت را از آن برداشته‌ایم. در پارتیشن ۲، گروه `billing` دفعهٔ بعد آفست ۶ را می‌خواند و producer دفعهٔ بعد روی آفست ۱۰۶ می‌نویسد. گاهی به جای عدد یک `-` می‌بینید. یعنی گروه روی آن پارتیشن هنوز چیزی commit نکرده، و نباید آن را ۰ خواند.

## lag زیاد می‌شود، ثابت مانده یا روی یک پارتیشن جمع شده؟ {#growing-flat-or-skewed}

با یک بار نگاه کردن چیز زیادی دستگیرتان نمی‌شود. چند بار با فاصلهٔ یک دقیقه بگیرید و پارتیشن‌ها را تک‌تک مقایسه کنید.

| وضعیت lag | معمولاً یعنی | کجا را بگردید |
| --- | --- | --- |
| روی همهٔ پارتیشن‌ها زیاد می‌شود | رکوردها سریع‌تر از آن می‌آیند که گروه به آن‌ها برسد | زمان پردازش هر رکورد، کندی سرویس‌هایی که صدا می‌زنید، تعداد اعضای گروه |
| زیاد می‌شود و آفست commit شده تکان نمی‌خورد | گروه گیر کرده یا پشت سر هم rebalance می‌شود | وضعیت گروه، `max.poll.interval.ms`، رکوردی که هر بار خطا می‌دهد |
| بالاست ولی ثابت مانده | گروه به رکوردهای جدید می‌رسد ولی عقب‌ماندگی قبلی را جبران نمی‌کند | این تأخیر قابل قبول است یا نه؛ اگر نیست، مدتی ظرفیت بیشتر |
| فقط روی یک پارتیشن بالاست | بیشتر رکوردها یک کلید دارند، یا یکی از اعضا کند است | کلیدی که producer می‌گذارد، عضوی که آن پارتیشن دست اوست |
| مرتب بالا و پایین می‌رود | producer دسته‌ای می‌نویسد، یا فاصلهٔ commitها زیاد است | اگر هر بار تا نزدیک ۰ پایین می‌آید، کاری لازم نیست |

خروجی بالا از نوع چهارم است. جمع lag برابر ۱۰۰ است و همهٔ آن روی پارتیشن ۲ مانده. اگر فقط جمع را ببینید شاید بخواهید یک عضو به گروه اضافه کنید، که اینجا فایده ندارد؛ آن پارتیشن همین الان هم یک عضو را کامل در اختیار دارد.

در consumer group، اعضایی که از تعداد پارتیشن‌ها بیشترند بیکار می‌نشینند. برای اینکه چند عضو روی یک پارتیشن کار کنند [share group](/fa/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate#does-a-kafka-share-group-make-kafka-a-queue) را ساخته‌اند.

اگر هم رکوردهای عقب‌مانده دیگر به درد کسی نمی‌خورند، می‌شود [آفست گروه را جلو برد](/fa/blog/2026-12-reset-kafka-consumer-group-offsets-safely). این گروه دیگر سراغ آن رکوردها نمی‌رود.

## چرا lag با تعداد پیام‌ها یکی نیست {#why-the-number-is-an-estimate}

**بعضی آفست‌ها رکورد ندارند.** کافکا آخر هر تراکنش یک نشانگر در لاگ می‌نویسد که خودش یک آفست می‌گیرد. ما ۱٬۰۰۰ رکورد را در ۱۰ تراکنش روی یک پارتیشن نوشتیم. آخرین آفست شد ۱٬۰۱۰ و گروهی که روی آفست ۰ بود lag ۱٬۰۱۰ داشت، در حالی که consumer با `read_committed` دقیقاً ۱٬۰۰۰ رکورد خواند. compaction هم با پاک کردن رکوردها همین جاهای خالی را درست می‌کند.

**دو آفست هم‌زمان خوانده نمی‌شوند.** هر کدام با یک درخواست جدا می‌آید و روی تاپیک شلوغ، تا دومی برسد لاگ جلو رفته است.

**اول لاگ هم جابه‌جا می‌شود.** فرض کنید retention رکوردهایی را پاک کند که گروه هنوز نخوانده است. گروه دیگر نمی‌تواند از آن‌ها عقب باشد، ولی تفریق ساده همچنان حسابشان می‌کند.

برای هشدار گذاشتن یا تصمیم گرفتن دربارهٔ تعداد consumerها این اختلاف‌ها اهمیت زیادی ندارد. دردسر از جایی شروع می‌شود که کسی منتظر است lag دقیقاً ۰ شود، یا آن را تعداد سفارش‌های گم‌شده حساب می‌کند.

## پارتیشنی که جواب نداده، lag صفر ندارد {#a-partition-with-no-answer-is-not-a-partition-with-zero-lag}

برای بعضی پارتیشن‌ها اصلاً عددی در کار نیست. یا گروه آنجا commit نکرده، یا آخرین آفست را نتوانسته‌ایم بخوانیم. راحت‌ترین کد `getOrDefault(partition, 0L)` است و نتیجه‌اش این می‌شود که همین پارتیشن‌ها کاملاً به‌روز گزارش می‌شوند.

جمع ۱۲٬۴۰۰ روی پنج پارتیشن از شش تا، با ۱۲٬۴۰۰ روی هر شش تا فرق دارد و کسی که on-call است باید بداند کدام را می‌بیند. ساعت سه صبح، خانهٔ خالی و خط تیره و ۰ همگی به او می‌گویند مشکل جای دیگری است.

## این تفاوت در کد چطور حفظ می‌شود {#how-the-code-keeps-the-difference}

[OpenBroker](https://github.com/sudoitir/openbroker) یک SDK متن‌باز جاواست که خودمان برای خواندن از بروکرها نوشته‌ایم. درایور کافکای آن lag هر پارتیشن را در یک خط حساب می‌کند:

```java
long lag = at.lag().orElse(Math.max(0, last - Math.max(at.offset(), first)));
```

اگر خود کلاستر lag را اعلام کرده باشد، همان عدد استفاده می‌شود. در غیر این صورت جای گروه از آخرین آفست (`last`) کم می‌شود. جای گروه هیچ‌وقت عقب‌تر از اول لاگ (`first`) حساب نمی‌شود و حاصل هم زیر ۰ نمی‌رود.

پارتیشنی که جواب ندارد، همراه دلیلش در یک map جدا می‌رود و در جمع نمی‌آید:

```java
if (at == null) {
    unavailable.put(tp.partition(), "The group has no " + offsetsName() + " offset on this partition.");
} else if (last == null || first == null) {
    unavailable.put(tp.partition(), "The partition's end offset could not be read.");
} else {
    // ... lag computed, added to the breakdown and the total
}
```

گاهی کسی از روی همین عدد کاری انجام می‌دهد، مثلاً تعداد پیام‌هایی را می‌بیند که purge حذف می‌کند و تأییدش می‌کند. برای این عددها [یک type جدا داریم](https://github.com/sudoitir/openbroker/blob/main/openbroker-api/src/main/java/io/github/sudoitir/openbroker/messaging/Count.java) که دقیق یا تخمینی بودن عدد را هم با خودش می‌برد:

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

`Unavailable` اصلاً `value` ندارد که کسی آن را ۰ بخواند. interface هم sealed است و اگر در `switch` یکی از حالت‌ها را جا بیندازید کد کامپایل نمی‌شود. در عوض جایی که با یک `long` یک خط می‌نوشتیم، حالا سه شاخه داریم.

## lag در Rahdar {#what-rahdar-shows}

[Rahdar](/fa/guide/) کنسولی است که روی OpenBroker می‌سازیم. lag کافکا را با علامت `≈` نشان می‌دهد و با کلیک روی عدد، دلیل تخمینی بودن و فهرست پارتیشن‌ها باز می‌شود. کندترین پارتیشن اول فهرست است.

![backlog یک consumer group روی یک تاپیک به تفکیک پارتیشن: lag، آفست commit شده و آخرین آفست، از کندترین پارتیشن به بعد، همراه با سن نمونه](/blog/2026-12-kafka-consumer-lag-is-an-estimate/subscriptions-light.webp)

همان ۱۳٬۲۰۰ اول نوشته از اینجا آمده: `analytics` روی `orders` این‌قدر عقب است و آفست commit شده‌اش در چهار پارتیشن از شش تا هنوز ۰ است. اگر پارتیشنی خوانده نشود، جلویش **Unavailable** و دلیلش می‌آید و کنار جمع هم نوشته می‌شود چند پارتیشن حساب نشده‌اند.

همین جدول در صفحهٔ خود گروه هم هست، کنار وضعیت و اعضا که برای عیب‌یابی بالا لازمشان دارید:

![صفحهٔ یک consumer group کافکا: نوع، وضعیت، اعضا، و همهٔ پارتیشن‌ها با lag، آفست commit شده و آخرین آفست، از کندترین به بعد](/blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp)

## همین اشتباه در پیش‌نمایش purge {#the-same-rule-on-previews}

خود ما هم یک بار از lag جایی استفاده کردیم که نباید. Rahdar برای پاک کردن backlog یک گروه، آن را به آخرین آفستی می‌برد که گروه می‌تواند بخواند. پیش‌نمایش این کار عددش را از lag می‌گرفت، و lag رکوردهایی را هم می‌شمارد که یک تراکنش باز نگهشان داشته. در نتیجه عددی که در پنجرهٔ تأیید می‌آمد با کاری که بروکر می‌کرد یکی نبود. تازه لاگ هم بین پیش‌نمایش و اجرا جلو می‌رود.

الان [پیش‌نمایش برای هر گروه از درایور می‌پرسد](https://github.com/sudoitir/rahdar/blob/main/docs/adr/0221-a-log-purge-preview-asks-the-driver.md). اگر درایور جوابی نداشته باشد تعداد نامعلوم اعلام می‌شود و امکان purge هم نیست. در audit هم تعدادی ثبت می‌شود که واقعاً تغییر کرده.

عددهای دیگری را که کنار lag باید دید در [نوشتهٔ داشبورد کافکا](/fa/blog/2026-12-kafka-dashboard) آورده‌ایم. برای امتحان کردن Rahdar با یک کلاستر نمونه، [شروع سریع](/fa/guide/quickstart) را ببینید. کد محاسبهٔ lag هم در [`Subscriptions.java`](https://github.com/sudoitir/openbroker/blob/main/openbroker-kafka/src/main/java/io/github/sudoitir/openbroker/kafka/admin/Subscriptions.java) است.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت تجاری صاحبان خودشان هستند. Rahdar وابسته به آن‌ها نیست و از طرف آن‌ها تأیید نشده است.</small>

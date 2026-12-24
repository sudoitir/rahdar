---
title: "داشبورد ActiveMQ Classic: store پر شده ولی صف‌ها خالی‌اند"
description: "در آزمایش ما ۱۲ پیام در DLQ، store یک ActiveMQ Classic را پر کرد و همهٔ producerها متوقف شدند. علتش، راه خالی کردن store و عددهایی که زودتر خبر می‌دهند."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-activemq-classic-dashboard/overview-light.webp
tags:
  - activemq
  - dashboard
  - monitoring
  - operations
---

# داشبورد ActiveMQ Classic: store پر شده ولی صف‌ها خالی‌اند {#activemq-classic-dashboard-a-full-store-with-empty-queues}

روی یک ActiveMQ Classic همهٔ producerها گیر کرده‌اند. consumerها سالم‌اند و صف‌ها خالی. در کنسول وب هم فقط چند پیام در `ActiveMQ.DLQ` مانده که راحت از چشم می‌افتد. مشکل از همان چند پیام است.

ما این وضعیت را روی ActiveMQ Classic 6.4.0 ساختیم، پس آنچه می‌خوانید نتیجهٔ یک آزمایش است و حادثهٔ یک مشتری نیست. سقف store در تنظیمات پیش‌فرض ۱۰۰ گیگابایت است. ما آن را ۲۵۶ مگابایت گذاشتیم که چند دقیقه‌ای به نتیجه برسیم و بقیهٔ تنظیمات ذخیره‌سازی را دست نزدیم.

## در آزمایش چه اتفاقی افتاد {#what-happened-in-the-test}

یک producer پیام‌های persistent ده کیلوبایتی به `INVOICES` می‌فرستاد و یک consumer آن‌ها را می‌خواند. از هر ۲٬۰۰۰ پیام یکی همیشه خطا می‌داد و بعد از شش بار تحویل دوباره به `ActiveMQ.DLQ` می‌رفت. ۱۷۰ ثانیه که گذشت، ارسال متوقف شد.

| لحظهٔ توقف ارسال | مقدار |
| --- | --- |
| ارسال‌شده به `INVOICES` و خوانده‌شده از آن | ۲۴٬۰۱۴ و ۲۴٬۰۱۴ |
| مانده در `INVOICES` | ۰ |
| مانده در `ActiveMQ.DLQ` | ۱۲ پیام، ۱۳۲ کیلوبایت |
| مصرف store | ۱۰۱٪ از ۲۵۶ مگابایت |
| مصرف حافظه | ۰٪ |

صف `ORDERS` هیچ ربطی به این ماجرا نداشت، ولی به آن هم نمی‌شد پیام فرستاد. بروکر دلیل توقف را در لاگ می‌نویسد. فقط حواستان باشد اسمی که در لاگ می‌آید اسم صف متوقف‌شده است و از صفی که store را پر کرده حرفی نمی‌زند:

~~~text
WARN | Usage(default:store:queue://ORDERS:store) percentUsage=0%, usage=268443237, limit=268435456, ...
Persistent store is Full, 100% of 268435456. Stopping producer (ID:...) to prevent flooding queue://ORDERS.
See http://activemq.apache.org/producer-flow-control.html for more info (blocking for: 1s)
~~~

## چرا ۱۳۲ کیلوبایت پیام، ۲۵۶ مگابایت جا می‌گیرد {#why-132-kb-fill-256-mb}

store پیش‌فرض KahaDB است. پیام‌ها را پشت سر هم در فایل‌های ژورنال ۳۲ مگابایتی می‌نویسد و یک فایل را فقط وقتی پاک می‌کند که دیگر چیزی از داخل آن لازم نباشد. بنابراین [یک پیام خوانده‌نشده کل فایل را نگه می‌دارد](https://activemq.apache.org/components/classic/documentation/why-do-kahadb-log-files-remain-after-cleanup).

این ۱۲ پیام در طول آزمایش پخش شده بودند و تقریباً در هر فایل دست‌کم یکی‌شان بود. اندازهٔ صف‌ها را که جمع می‌زدیم ۱۳۲ کیلوبایت می‌شد، ولی store جا نداشت.

همین اتفاق با یک durable subscriber که چند هفته قطع بوده هم می‌افتد، یا با صفی که کسی آن را نمی‌خواند.

وقتی store به سقف برسد، [producer flow control](https://activemq.apache.org/components/classic/documentation/producer-flow-control) جلوی producer را می‌گیرد. در حالت پیش‌فرض ارسال منتظر می‌ماند و خطایی نمی‌دهد. از بیرون به نظر می‌رسد برنامه هنگ کرده و در لاگش هم چیزی نیست.

## خالی کردن store {#clear-it}

1. اول پیام‌های DLQ را بخوانید و هر چه لازم دارید نگه دارید. دلیل خطای هر پیام در property آن به نام `dlqDeliveryFailureCause` است.
2. پیام‌ها را به جای دیگری ببرید یا حذف کنید.
3. تا پاک‌سازی بعدی صبر کنید. هر ۳۰ ثانیه یک بار اجرا می‌شود.

در آزمایش ما، ظرف ۴۵ ثانیه بعد از خواندن آن ۱۲ پیام، store به ۲۶٪ رسید و ارسال به `ORDERS` در ۲۰ میلی‌ثانیه انجام شد. یکی از فایل‌های قدیمی ماند، چون تنها پیام `ORDERS` هنوز داخلش بود.

بعد از این کار شاید پیام تکراری ببینید. یکی از ارسال‌ها در کلاینت timeout شده بود، ولی بروکر وقتی جا باز شد همان را قبول کرد.

## چه کار کنیم که دوباره پیش نیاید {#prevent-it}

**برای هر صف dead letter queue جدا بگذارید** تا معلوم باشد پیام‌های کدام صف خطا می‌دهند. با این تنظیم `ActiveMQ.DLQ.Queue.INVOICES` ساخته می‌شود:

~~~xml
<policyEntry queue=">">
  <deadLetterStrategy>
    <individualDeadLetterStrategy useQueueForQueueMessages="true"/>
  </deadLetterStrategy>
</policyEntry>
~~~

**کاری کنید ارسال به جای گیر کردن خطا بدهد.** اینجا کلاینت بعد از سه ثانیه exception می‌گیرد:

~~~xml
<systemUsage>
  <systemUsage sendFailIfNoSpaceAfterTimeout="3000">
    ...
  </systemUsage>
</systemUsage>
~~~

**store صف‌های کند را جدا کنید.** با [Multi KahaDB](https://activemq.apache.org/components/classic/documentation/kahadb) می‌شود برای صف‌هایی که انتخاب می‌کنید ژورنال جدا گذاشت و از نسخهٔ 5.15 سقف جدا هم. آن وقت صفی که کسی سراغش نمی‌رود فایل‌های بقیه را نگه نمی‌دارد.

**مرتب به DLQ سر بزنید.** پیام‌هایش در حالت پیش‌فرض منقضی نمی‌شوند.

## چه عددهایی را در داشبورد بگذاریم {#the-numbers-a-dashboard-needs}

- **درصد مصرف store، حافظه و temp store.** از روی اندازهٔ صف‌ها نمی‌شود فهمید store پر است.
- **پیام‌هایی که تازه به DLQ رسیده‌اند.** عدد ۱۲ به‌تنهایی راحت از چشم می‌افتد، ولی «۱۲ پیام جدید از دیروز» را آدم می‌بیند.
- **durable subscriberهای قطع‌شده** و پیام‌هایی که برایشان مانده.
- **نودی که الان سرویس می‌دهد**، اگر دو بروکر با store مشترک دارید. از هر دو بپرسید؛ در فایل تنظیمات فقط نوشته قرار بوده کدام باشد.

مصرف store، حافظه و temp store را می‌شود از Jolokia روی خود بروکر گرفت:

~~~bash
curl -s -u admin:admin -H 'Origin: http://localhost:8161' \
  -H 'Content-Type: application/json' http://localhost:8161/api/jolokia/ -d '{
    "type": "read",
    "mbean": "org.apache.activemq:type=Broker,brokerName=localhost",
    "attribute": ["StorePercentUsage", "MemoryPercentUsage", "TempPercentUsage"]
  }'
~~~

`Origin` را برای این گذاشته‌ایم که 6.4.0 با تنظیمات خودش درخواستی را که Origin مجاز نداشته باشد رد می‌کند. با همین تنظیمات فقط خواندن مجاز است.

## همین وضعیت در Rahdar {#the-same-signs-in-rahdar}

[Rahdar](https://github.com/sudoitir/rahdar) کنسول متن‌بازی است که برای ActiveMQ Classic، Artemis، کافکا و RabbitMQ می‌سازیم. در این آزمایش آن را به بروکر وصل نکرده بودیم. از روی قاعده‌های خودش، این‌ها را نشان می‌داد:

- **Store near limit** وقتی هشدار می‌دهد که store پنج دقیقه بالای ۸۰٪ مانده باشد. حافظه و temp store هم قاعدهٔ جدا دارند. نودی که سقفش را اعلام نمی‌کند unavailable نشان داده می‌شود و سالم حساب نمی‌شود. در آزمایش ما از ۸۰٪ تا پر شدن کمتر از یک دقیقه طول کشید و این هشدار دیر می‌رسید. با همان سرعت، پر شدن ۱۰۰ گیگابایت بخش زیادی از یک روز طول می‌کشد.
- **New dead letters** روی [داشبورد](/fa/guide/dashboard) می‌آید اگر در ۲۴ ساعت گذشته چیزی به DLQ رسیده باشد، حتی یک پیام.
- **Dead letters** صف `ActiveMQ.DLQ` و صف‌های جداگانهٔ `ActiveMQ.DLQ.Queue.*` را نشان می‌دهد. پیام‌ها را همان‌جا می‌خوانید و بعد از پیش‌نمایش منتقل یا حذف می‌کنید. اگر پیشوند صف را عوض کرده باشید، آن را به عنوان DLQ نمی‌شناسد.
- **Split-brain** وقتی می‌آید که هر دو بروکر یک جفت در حال سرویس دادن باشند.

![صفحهٔ Overview یک کلاستر Artemis که یک نودش از کار افتاده: حداقل ۷۹٬۸۹۶ پیام مانده که از ۵ نود از ۶ نود خوانده شده، backlog هر نود live، نود standby که جواب نمی‌دهد، و سه صفی که باید به آن‌ها رسیدگی شود.](/blog/2026-12-activemq-classic-dashboard/overview-light.webp)

این تصویر از یک کلاستر Artemis است. کلاستر Classic هم با همین صفحه باز می‌شود.

Rahdar از Classic 5.18 به بعد کار می‌کند، Jolokia را روی همهٔ نودها لازم دارد و برای خودش PostgreSQL می‌خواهد. اگر یک بروکر دارید که گاهی سری به آن می‌زنید، کنسول وب خود ActiveMQ کافی است. در [راهنمای ActiveMQ Classic](/fa/guide/activemq) نوشته‌ایم چه چیزهایی کار می‌کند و چه چیزهایی نه. برای بردن یک صف به Artemis هم [راهنمای انتقال پیام](/fa/guide/message-transfer) را ببینید.

رفتار بقیهٔ بروکرها با پیامی که مدام خطا می‌دهد در [نوشتهٔ dead letter queue](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis) آمده است.

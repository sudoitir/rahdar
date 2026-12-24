---
title: "داشبورد ActiveMQ Classic: صف‌ها خالی، store پر"
description: "در آزمایش ما ۱۲ پیام مرده store یک ActiveMQ Classic را پر کرد و همهٔ producerها ایستادند. کدام عددها زودتر خبر می‌دهند، چطور رفعش کنید و چطور پیش نیاید."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-activemq-classic-dashboard/overview-light.webp
tags:
  - activemq
  - dashboard
  - monitoring
  - operations
---

# داشبورد ActiveMQ Classic: صف‌ها خالی، store پر {#activemq-classic-dashboard-a-full-store-with-empty-queues}

producerهای همهٔ صف‌های یک broker از نوع ActiveMQ Classic گیر کرده‌اند. consumerها سالم‌اند، صف‌ها خالی‌اند و کنسول وب جز چند پیام در `ActiveMQ.DLQ` چیزی در انتظار نشان نمی‌دهد. علت همان چند پیام است.

ما این وضعیت را روی ActiveMQ Classic 6.4.0 بازسازی کردیم. این یک آزمایش است، نه حادثهٔ یک مشتری. برای اینکه در چند دقیقه به نتیجه برسیم، سقف store را از ۱۰۰ گیگابایتِ تنظیمات پیش‌فرض به ۲۵۶ مگابایت کم کردیم. بقیهٔ تنظیمات ذخیره‌سازی پیش‌فرض بود.

## در آزمایش چه شد {#what-happened-in-the-test}

یک producer پیام‌های ماندگار ۱۰ کیلوبایتی به `INVOICES` می‌فرستاد و یک consumer آن‌ها را می‌خواند. از هر ۲٬۰۰۰ پیام یکی همیشه خطا می‌داد و بعد از شش بار تحویل دوباره به `ActiveMQ.DLQ` می‌رفت. بعد از ۱۷۰ ثانیه ارسال‌ها ایستاد.

| وقتی ارسال ایستاد | مقدار |
| --- | --- |
| پیام‌های فرستاده و خوانده‌شده در `INVOICES` | ۲۴٬۰۱۴ و ۲۴٬۰۱۴ |
| در انتظار در `INVOICES` | ۰ |
| در انتظار در `ActiveMQ.DLQ` | ۱۲ پیام، ۱۳۲ کیلوبایت |
| store مصرف‌شده | ۱۰۱٪ از ۲۵۶ مگابایت |
| حافظهٔ مصرف‌شده | ۰٪ |

به صف `ORDERS` هم که ربطی به ماجرا نداشت نمی‌شد پیام فرستاد. لاگ broker می‌گوید چرا متوقف کرده، ولی نام صفی را می‌آورد که متوقف شده، نه صفی که store را پر کرده است:

~~~text
WARN | Usage(default:store:queue://ORDERS:store) percentUsage=0%, usage=268443237, limit=268435456, ...
Persistent store is Full, 100% of 268435456. Stopping producer (ID:...) to prevent flooding queue://ORDERS.
See http://activemq.apache.org/producer-flow-control.html for more info (blocking for: 1s)
~~~

## چطور ۱۳۲ کیلوبایت ۲۵۶ مگابایت را پر می‌کند {#why-132-kb-fill-256-mb}

KahaDB، یعنی store پیش‌فرض، پیام‌ها را پشت سر هم در فایل‌های ژورنال ۳۲ مگابایتی می‌نویسد. هر فایل را فقط وقتی پاک می‌کند که دیگر به هیچ چیز داخلش نیازی نباشد. [یک پیام نخوانده کل فایل را نگه می‌دارد](https://activemq.apache.org/components/classic/documentation/why-do-kahadb-log-files-remain-after-cleanup).

این ۱۲ پیام مرده در طول آزمایش پخش شده بودند، پس تقریباً در هر فایل دست‌کم یکی از آن‌ها بود. جمع اندازهٔ صف‌ها ۱۳۲ کیلوبایت بود و store پر.

یک durable subscriber که هفته‌ها قطع بوده یا صفی که کسی نمی‌خواند هم همین کار را می‌کند.

وقتی سقف پر شود، [producer flow control](https://activemq.apache.org/components/classic/documentation/producer-flow-control) جلوی producer را می‌گیرد. در حالت پیش‌فرض ارسال بدون خطا منتظر می‌ماند، پس برنامه یخ‌زده به نظر می‌رسد و چیزی هم لاگ نمی‌کند.

## چطور رفعش کنید {#clear-it}

1. اول پیام‌های مرده را بخوانید و هرچه لازم دارید نگه دارید. property به نام `dlqDeliveryFailureCause` دلیل شکست هرکدام را می‌گوید.
2. آن‌ها را منتقل یا حذف کنید.
3. منتظر پاک‌سازی بعدی بمانید که هر ۳۰ ثانیه اجرا می‌شود.

در آزمایش، ۴۵ ثانیه بعد از خواندن آن ۱۲ پیام، store روی ۲۶٪ بود و ارسال به `ORDERS` فقط ۲۰ میلی‌ثانیه طول کشید. یک فایل قدیمی ماند، چون تنها پیام `ORDERS` هنوز داخل آن بود.

بعد از آن منتظر پیام تکراری باشید. یکی از ارسال‌ها در کلاینت timeout شده بود، ولی broker وقتی جا باز شد آن را پذیرفت.

## چطور پیش نیاید {#prevent-it}

**به هر صف dead letter queue خودش را بدهید.** آن وقت معلوم است پیام‌های چه کسی خطا می‌دهند. این تنظیم `ActiveMQ.DLQ.Queue.INVOICES` را می‌سازد:

~~~xml
<policyEntry queue=">">
  <deadLetterStrategy>
    <individualDeadLetterStrategy useQueueForQueueMessages="true"/>
  </deadLetterStrategy>
</policyEntry>
~~~

**بگذارید ارسال خطا بدهد، نه اینکه گیر کند.** با این تنظیم کلاینت بعد از سه ثانیه exception می‌گیرد:

~~~xml
<systemUsage>
  <systemUsage sendFailIfNoSpaceAfterTimeout="3000">
    ...
  </systemUsage>
</systemUsage>
~~~

**صف‌های کند را در store جدا بگذارید.** [Multi KahaDB](https://activemq.apache.org/components/classic/documentation/kahadb) به صف‌هایی که انتخاب می‌کنید ژورنال جدا می‌دهد، و از 5.15 سقف جدا هم. این‌طور یک صف رهاشده فایل‌های بقیه را نگه نمی‌دارد.

**مرتب به پیام‌های مرده سر بزنید.** به‌صورت پیش‌فرض هیچ‌وقت منقضی نمی‌شوند.

## داشبورد چه عددهایی لازم دارد {#the-numbers-a-dashboard-needs}

- **درصد مصرف store، حافظه و temp store.** پر شدن store را از روی اندازهٔ هیچ صفی نمی‌شود فهمید.
- **پیام‌های مردهٔ تازه.** عدد کل ۱۲ راحت از چشم می‌افتد، «تازه از دیروز» نه.
- **durable subscriberهای قطع‌شده** و پیام‌هایی که منتظرشان مانده است.
- **اینکه در یک جفت با store مشترک کدام نود سرویس می‌دهد.** از هر دو broker بپرسید، چون تنظیمات فقط می‌گوید قرار بود کدام باشد.

سه درصد اول را می‌شود از Jolokia روی خود broker خواند:

~~~bash
curl -s -u admin:admin -H 'Origin: http://localhost:8161' \
  -H 'Content-Type: application/json' http://localhost:8161/api/jolokia/ -d '{
    "type": "read",
    "mbean": "org.apache.activemq:type=Broker,brokerName=localhost",
    "attribute": ["StorePercentUsage", "MemoryPercentUsage", "TempPercentUsage"]
  }'
~~~

header به نام `Origin` لازم است چون تنظیمات 6.4.0 درخواست بدون مبدأ مجاز را رد می‌کند. همین تنظیمات فقط اجازهٔ خواندن می‌دهد.

## همین نشانه‌ها در Rahdar {#the-same-signs-in-rahdar}

[Rahdar](https://github.com/sudoitir/rahdar) کنسول متن‌بازی است که برای ActiveMQ Classic، Artemis، Kafka و RabbitMQ می‌سازیم. در این آزمایش آن را به broker وصل نکردیم. طبق قاعده‌هایش این‌ها را نشان می‌داد:

- **Store near limit** وقتی store پنج دقیقه بالای ۸۰٪ بماند هشدار می‌دهد، و حافظه و temp store هم هرکدام قاعدهٔ خودشان را دارند. نودی که سقفی گزارش نمی‌کند نامعلوم نشان داده می‌شود، نه سالم. با سرعت آزمایش ما فاصلهٔ ۸۰٪ تا پر شدن کمتر از یک دقیقه بود، پس این هشدار دیر می‌رسید. با همان سرعت، پر شدن ۱۰۰ گیگابایت بیشتر یک روز طول می‌کشد.
- **New dead letters** وقتی در ۲۴ ساعت گذشته چیزی به dead letter queue رسیده باشد، هرچند کم، روی [داشبورد](/fa/guide/dashboard) می‌آید.
- **Dead letters** صف `ActiveMQ.DLQ` و صف‌های جدای `ActiveMQ.DLQ.Queue.*` را فهرست می‌کند. آنجا می‌شود پیام‌ها را خواند و بعد از پیش‌نمایش منتقل یا حذف کرد. صفی که پیشوند دیگری دارد به‌عنوان dead letter queue شناخته نمی‌شود.
- **Split-brain** وقتی هر دو broker یک جفت سرویس بدهند.

![نمای کلی یک کلاستر Artemis با یک نود از کار افتاده: دست‌کم ۷۹٬۸۹۶ پیام منتظر، خوانده‌شده از ۵ نود از ۶، backlog هر نود live، نود standby که پاسخ نمی‌دهد، و سه صفی که به کسی نیاز دارند.](/blog/2026-12-activemq-classic-dashboard/overview-light.webp)

تصویر یک کلاستر Artemis را نشان می‌دهد. کلاستر Classic هم روی همین صفحه باز می‌شود.

Rahdar از Classic 5.18 به بعد پشتیبانی می‌کند، روی هر نود Jolokia می‌خواهد و برای خودش PostgreSQL. برای یک broker که گاهی نگاهش می‌کنید، کنسول وب خود ActiveMQ کافی است. [راهنمای ActiveMQ Classic](/fa/guide/activemq) می‌گوید چه چیزی کار می‌کند و چه چیزی نه، و چطور [یک صف را به Artemis ببرید](/fa/guide/message-transfer).

اینکه brokerهای دیگر با پیامی که مدام خطا می‌دهد چه می‌کنند در [تفاوت dead letter queueها](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis) آمده است.

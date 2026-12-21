---
title: "داشبورد ActiveMQ Classic برای brokerها و جفت‌های shared-store"
description: "داشبوردی برای ActiveMQ Classic: چه کسی قفل store را دارد، split brain، هشدار store و حافظه، destinationها، dead letterها و جست‌وجو، کنار brokerهای دیگرتان."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-activemq-classic-dashboard/overview-light.webp
tags:
  - activemq
  - dashboard
  - monitoring
  - operations
---

# داشبورد ActiveMQ Classic برای brokerها و جفت‌های shared-store {#activemq-classic-dashboard-for-brokers-and-shared-store-pairs}

ActiveMQ Classic روی هر broker یک کنسول وب همراه دارد، در `http://host:8161/admin` ([مستندات Apache ActiveMQ](https://activemq.apache.org/components/classic/documentation/web-console)). برای نگاه کردن به درون یک broker کافی است. وقتی دیگر کافی نیست که یک جفت shared-store اجرا می‌کنید و اولین پرسش پس از بیدار شدن این است که کدام یک قفل را دارد، یا وقتی Classic کنار Artemis، Kafka یا RabbitMQ است و یک جا برای دیدن همه می‌خواهید.

ما Rahdar را می‌سازیم، کنسول متن‌باز برای ActiveMQ Classic، Artemis، Kafka و RabbitMQ، پس این نوشته پشتیبانی آن از Classic را مثال می‌زند. هر رفتاری که شرح داده می‌شود در [راهنمای ActiveMQ Classic](/fa/guide/activemq) آمده است.

**خلاصه**

- داشبورد Classic باید بگوید کدام node سرو می‌کند، کدام در آماده‌باش است، و آیا دو node هم‌زمان سرو می‌کنند، با پرسیدن از هر node، نه با اعتماد به پیکربندی.
- پیش از آنکه producerها مسدود شوند روی حدّ store، حافظه و temp store هشدار بدهید، و وقتی node حدّی گزارش نمی‌کند همین را بگویید.
- آنچه Classic نمی‌تواند را غایب، با دلیل، نشان دهید، نه دکمه‌ای خراب.

## چه کسی قفل را دارد {#who-holds-the-lock}

در یک جفت shared-store، nodeای که قفل store را دارد سرو می‌کند و دیگری منتظر می‌ماند. پیکربندی می‌گوید کدام را قرار بود زنده باشد؛ فقط brokerها می‌دانند کدام است. Rahdar در هر scrape از هر node می‌پرسد قفل را دارد یا نه، پس پس از failover topology آماده‌باش را در حال سرو نشان می‌دهد. دو node که هر دو سرو می‌کنند هشدار بحرانی **Split-brain** را می‌دهند، و ثبت جفتی که هر دو سرو می‌کنند رد می‌شود، چون آن یک split brain روی یک store است.

برای همین ثبت‌نام روی هر node یک URL Jolokia می‌خواهد، نه فقط یکی: از هر node دربارهٔ قفل پرسیده می‌شود. هر node یک URL OpenWire هم می‌گیرد (`tcp://host:61616` یا `ssl://host:61617`). URLهای failover و discovery رد می‌شوند، چون Rahdar خودش به nodeها وصل می‌شود. **Check connection** فهرست می‌کند کدام node سرو می‌کند و کدام در آماده‌باش است، و کدام امکانات در دسترس خواهند بود، کدام نه با دلیل، و کدام هنوز معلوم نیستند. تا ثبت نکنید چیزی ذخیره نمی‌شود.

## هشدارهایی که روی Classic مهم‌اند {#the-alerts-that-matter-on-classic}

هر کلاستر Classic این قاعده‌ها را می‌گیرد:

- **Store near limit**، **Memory near limit** و **Temp store near limit**: یک هشدار در 80% حدّ، برای 5 دقیقه.
- **Split-brain**: دو node که هم‌زمان سرو می‌کنند.
- **Node down**.

nodeای که حدّی گزارش نمی‌کند قاعده‌اش را ساکت نمی‌گذارد بلکه ناموجود می‌کند، تا نبودِ حدّ هرگز با حدّ سالم اشتباه گرفته نشود.

## همان Overview مثل هر broker دیگر {#the-same-overview-as-every-other-broker}

کلاستر Classic روی همان [Overview](/fa/guide/cluster-overview) باز می‌شود که Artemis، Kafka و RabbitMQ: یک حکم سلامت، آنچه اول به توجه نیاز دارد، اعداد کلیدی، فعالیت اخیر و nodeها. هر عدد می‌گوید دقیق است، تخمین، گزارش‌نشده، پنهان یا ناموجود، و هرگز به این دلیل 0 نمی‌خواند که خوانده نشده است.

![چیدمان Overview در Rahdar، اینجا روی یک کلاستر Artemis با یک node از کار افتاده: حکم، موارد باز، و اعداد کلیدی خوانده‌شده از 5 node از 7 و علامت‌خورده به‌عنوان کران پایین. کلاستر Classic روی همین چیدمان باز می‌شود.](/blog/2026-12-activemq-classic-dashboard/overview-light.webp)

روی [Dashboard](/fa/guide/dashboard) سطح estate، کلاستر Classic کنار بقیه است، با backlog، پیام‌های در حال پردازش، consumerها، dead letterها و هشدارهای فعالش در همان ستون‌ها. Dashboard از چیزی خوانده می‌شود که Rahdar از قبل ذخیره کرده، پس باز کردنش درخواستی به broker نمی‌فرستد.

## پیام‌ها، dead letterها و جست‌وجو {#messages-dead-letters-and-search}

destinationها و subscriptionهای durable، مرور، ارسال، انتقال، کپی و حذف پیام‌ها، dead letterها، کار انبوه روی صف‌ها و انتقال‌ها همه روی Classic کار می‌کنند، هر کدام با پیش‌نمایش و یک ورودی audit.

Classic از ابتدای صف تا `maxBrowsePageSize` آن مرور می‌کند. وقتی صف بلندتر است، صفحه می‌گوید یک پنجره نشان می‌دهد و نام تنظیم را می‌برد، و مجموع دقیق می‌ماند.

صف‌های Classic همراه بقیهٔ estate در [جست‌وجوی پیام](/fa/guide/message-search) جست‌وجو می‌شوند. Classic با selector فیلتر می‌کند (اولویت، زمان، headerها، ویژگی‌های برنامه) و بدنه را نمی‌بیند، پس شرط روی بدنه یک scan از چیزی است که مرور برمی‌گرداند. صفی که بلندتر از آن است همین را می‌گوید و capture را پیشنهاد می‌کند. [Capture](/fa/guide/message-capture) روی Classic لازم دارد broker صف‌ها را روی topicها mirror کند (`useMirroredQueues="true"`)؛ وقتی topic آینه نیست، Rahdar رد می‌کند و `activemq.xml` دقیقی را که باید اضافه شود نشان می‌دهد.

![جست‌وجوی پیام در Rahdar: یک پرس‌وجو روی صف‌ها و topicهای shop.orders در Artemis، ActiveMQ Classic، Kafka و RabbitMQ، پاسخ هر کلاستر، و موارد یافت‌شده با کلاستر خودشان](/blog/2026-12-activemq-classic-dashboard/message-search-light.webp)

## انتقال یک backlog به Artemis {#moving-a-backlog-to-artemis}

اگر مهاجرت می‌کنید، یک صف Classic را می‌شود به یک صف Artemis در کلاستر دیگر منتقل کرد. پیش‌نمایش شمار دقیق و بایت‌های پیش‌بینی‌شده را می‌دهد و بررسی می‌کند مقصد آن‌ها را می‌پذیرد. اجرا پیام‌ها را دسته‌دسته جابه‌جا می‌کند، نتیجهٔ هر پیام را گزارش می‌دهد، می‌شود متوقف و از سر گرفته شود، و وقتی همه را جابه‌جا کند صف Classic را خالی می‌گذارد. [انتقال پیام](/fa/guide/message-transfer) را ببینید.

## محدودیت‌ها، صادقانه {#limits-honestly}

- نسخه‌های پشتیبانی‌شده ActiveMQ Classic 5.18 و بعد از آن‌اند؛ CI نسخه‌های 5.18.7 و 6.4.0 را آزمایش می‌کند ([نسخه‌های پشتیبانی‌شده](/fa/guide/supported-versions)).
- Jolokia باید روی هر node در دسترس باشد.
- آنچه Classic نمی‌تواند نشان داده نمی‌شود، و **Supported features** کلاستر آن را با دلیل فهرست می‌کند: منقضی کردن دستی پیام‌ها، ریست شمارنده‌ها، تنظیمات صف، tapها، routing، request-reply، پیکربندی broker و setup review.
- Rahdar کنارش به PostgreSQL نیاز دارد. کنسول داخلی به هیچ چیز نیاز ندارد.

اگر همیشه فقط به یک broker نگاه می‌کنید، کنسولی که همراهش می‌آید خوب است. Rahdar با یک جفت، با چند کلاستر، یا با چند broker از انواع مختلف جایش را باز می‌کند.

## شروع کار {#try-it}

Rahdar را از [شروع سریع](/fa/guide/quickstart) اجرا کنید و در **Clusters → Register cluster** گزینهٔ ActiveMQ Classic را انتخاب کنید. Rahdar متن‌باز و تحت Apache-2.0 است؛ کد در [GitHub](https://github.com/sudoitir/rahdar) است.

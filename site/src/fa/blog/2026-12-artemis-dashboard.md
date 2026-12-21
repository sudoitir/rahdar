---
title: "داشبورد ActiveMQ Artemis: live، backup و split brain در یک نگاه"
description: "داشبوردی برای کلاسترهای Apache ActiveMQ Artemis: نقش live و backup پرسیده از هر node، split brain تأییدشده، خواندن دسته‌ای Jolokia و راه‌حل broker.xml."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-artemis-dashboard/artemis-topology-light.webp
tags:
  - artemis
  - activemq
  - dashboard
  - monitoring
---

# داشبورد ActiveMQ Artemis: live، backup و split brain در یک نگاه {#activemq-artemis-dashboard-live-backup-and-split-brain-at-a-glance}

Apache Artemis (ActiveMQ Artemis، تا وقتی با 2.50 پروژهٔ مستقل Apache شد) یک کنسول مدیریت بر پایهٔ Hawtio همراه دارد، در `http://host:8161/console` روی هر broker، که به‌طور پیش‌فرض به localhost محدود است ([مستندات Artemis](https://activemq.apache.org/components/artemis/documentation/latest/management-console.html)). همان brokerی را نشان می‌دهد که باز کرده‌اید. در کلاستری از جفت‌های live و backup، پرسش‌های پس از بیدار شدن دربارهٔ همهٔ آن‌ها با هم است: کدام nodeها live هستند، آیا backupی جا را گرفت، آیا دو node از یک جفت با هم live‌اند، و backlog روی کدام node نشسته است.

ما Rahdar را می‌سازیم، کنسول متن‌باز برای Artemis، ActiveMQ Classic، Kafka و RabbitMQ، پس این نوشته صفحه‌های Artemis آن را مثال می‌زند. هر رفتاری که شرح داده می‌شود در [راهنمای Artemis](/fa/guide/artemis) آمده است.

**خلاصه**

- نقش HA را با پرسیدن از هر node که فعال است یا نه، در هر چرخه، یاد بگیرید، هرگز از پیکربندی.
- split brain را فقط روی شواهد تأییدشده اعلام کنید، وگرنه یک failover برنامه‌ریزی‌شده شما را بیدار می‌کند.
- هر node را با یک درخواست دسته‌ای بخوانید، تا داشبورد هیچ‌وقت دلیل افتادن یک broker نباشد.

## یک URL مدیریت کلاستر را پیدا می‌کند {#one-management-url-finds-the-cluster}

URL مدیریت یک broker و حساب مدیریت را به Rahdar بدهید، و بقیهٔ کلاستر را از خود broker پیدا می‌کند. Artemis فقط connectorهای Core را اعلام می‌کند، نه اینکه endpoint مدیریت یک broker کجاست، پس Rahdar برای کلاستر یک الگوی URL مدیریت نگه می‌دارد (URL شما با میزبان آزاد)، میزبان هر node دیگر را در آن می‌گذارد، و آدرس را فقط وقتی نگه می‌دارد که brokerی که جواب می‌دهد NodeID مورد انتظار را گزارش کند. **Check connection** هر node یافت‌شده را فهرست می‌کند، با نقش، NodeID، نسخه و URL مدیریتش، و اینکه هر حساب آنجا چه کرد.

Rahdar یک broker را با NodeID می‌شناسد، نه با URLای که وارد کرده‌اید، پس همان broker که با آدرس IP یا پورت دیگری رسیده باشد هنوز یک broker است، و نمی‌شود آن را در دو کلاستر ثبت کرد.

## live، backup و split brain {#live-backup-and-split-brain}

یک جفت live و backup یک NodeID دارند. Rahdar هرگز نقش HA را از پیکربندی حدس نمی‌زند: در هر چرخه از هر node می‌پرسد فعال است یا نه، و topology پاسخ را نشان می‌دهد.

![topology در Artemis داخل Rahdar: سه جفت live و backup با وضعیت replication، یک backup در دسترس نبودن با دلیلش، و پنل جزئیات برای یک node](/blog/2026-12-artemis-dashboard/artemis-topology-light.webp)

split brain دقت می‌خواهد. nodeها در فراخوانی‌های جدا خوانده می‌شوند، پس در یک failover برنامه‌ریزی‌شده ممکن است دو node هر دو گفته باشند فعال‌اند بی‌آنکه هرگز با هم live بوده باشند. دو node از یک جفت که در یک چرخه فعال‌اند *مظنون* است؛ همان یافته در چرخهٔ بعدی *بحرانی* است، و فقط بحرانی هشدار می‌دهد. خواندن‌های چرخه‌های مختلف انحراف نمونه‌برداری‌اند و مظنون بودن را پاک می‌کنند. پس تشخیص حدود دو چرخهٔ لایهٔ HA طول می‌کشد، به‌طور پیش‌فرض 5 ثانیه. استدلال در [دسترس‌پذیری بالای Artemis: live، backup و split brain](/fa/blog/2026-12-artemis-high-availability-live-backup-split-brain) آمده است.

## Overview کلاستر که اعتراف می‌کند چه را نتوانست بخواند {#a-cluster-overview-that-admits-what-it-could-not-read}

هر کلاستر Artemis روی یک [Overview](/fa/guide/cluster-overview) باز می‌شود: یک حکم سلامت، آنچه اول به توجه نیاز دارد (هشدارهای فعال، یافته‌های setup review، subscriptionهای متوقف)، اعداد کلیدی، فعالیت اخیر و nodeها. وقتی بعضی nodeها جواب نمی‌دهند، اعداد می‌گویند از چند node آمده‌اند و به‌عنوان کران پایین علامت می‌خورند.

![Overview یک کلاستر Artemis با یک node از کار افتاده در Rahdar: حکم و موارد بازش، هشدارها و یافته‌های setup review که به توجه نیاز دارند، و اعداد کلیدی خوانده‌شده از 5 node از 7 و علامت‌خورده به‌عنوان کران پایین](/blog/2026-12-artemis-dashboard/overview-light.webp)

## ملایم با brokerها {#gentle-on-the-brokers}

Rahdar از JMX استفاده نمی‌کند. مدیریت از راه Jolokia است: خواندن‌ها در یک درخواست برای هر node دسته می‌شوند، نه یکی برای هر صف، بر اساس سرعت تغییر هر چیز لایه‌بندی شده‌اند، و پشت یک rate limiter برای هر node هستند. کلاینت Core در Artemis کانال دوم است، برای اعلان‌ها و I/O وفادار پیام.

وقتی قابلیتی نیست (کلاینت Core در دسترس نیست، یا عملیات مدیریتی ارائه نشده)، صفحه‌هایی که به آن نیاز دارند نشان داده نمی‌شوند. **Supported features** کلاستر هر کدام را با دلیل و قطعهٔ دقیق `broker.xml` که فعالش می‌کند فهرست می‌کند.

## فراتر از داشبورد {#beyond-the-dashboard}

داشبورد می‌گوید کجا نگاه کنید. روی Artemis، Rahdar این‌ها را هم دارد:

- **[Flow](/fa/guide/flow)**: producerها، addressها، صف‌ها و consumerها برای کل کلاستر در یک گراف، با divertها، bridgeها و گام‌های بین nodeها، هر مسیر با نرخش برچسب‌خورده.
- **[Setup review](/fa/guide/setup-review)** برای پیکربندی HA، clustering، durability و امنیت پیام.
- **[انتقال پیام](/fa/guide/message-transfer)** بین صف‌ها، nodeها و کلاسترها، که هرگز تنها نسخهٔ یک پیام را نگه نمی‌دارد.
- **[پیکربندی broker](/fa/guide/broker-configuration)**: تنظیمات address، تنظیمات امنیتی، divertها، addressها و صف‌ها را اعلان کنید، canary-first اعمال کنید، و drift هر node را ببینید.

![صفحهٔ Flow یک کلاستر Artemis در Rahdar: جمع‌ها در همهٔ مسیرها، لایه‌هایی که نشان داده می‌شوند، و گراف destinationها و subscriptionهایی که به آن‌ها مسیر می‌دهند، هر مسیر با نرخش برچسب‌خورده](/blog/2026-12-artemis-dashboard/flow-light.webp)

## محدودیت‌ها، صادقانه {#limits-honestly}

- نسخه‌های پشتیبانی‌شده Artemis 2.33.0 و بعد از آن‌اند؛ CI نسخه‌های 2.33.0 و 2.57.0 را آزمایش می‌کند، دو سر بازه ([نسخه‌های پشتیبانی‌شده](/fa/guide/supported-versions)).
- Rahdar کنارش به PostgreSQL نیاز دارد، و endpoint Jolokia brokerها باید از آن در دسترس باشد.
- تشخیص split brain عمداً حدود دو چرخهٔ HA طول می‌کشد، تا یک failover برنامه‌ریزی‌شده آن را اعلام نکند.

برای یک broker روی لپ‌تاپ، کنسولی که همراه Artemis می‌آید انتخاب ساده‌تری است. Rahdar با جفت‌ها، چند node و چند کلاستر جایش را باز می‌کند، یا وقتی Artemis کنار Kafka، RabbitMQ یا ActiveMQ Classic است.

## شروع کار {#try-it}

Rahdar را از [شروع سریع](/fa/guide/quickstart) اجرا کنید و یک کلاستر Artemis را با یک URL مدیریت ثبت کنید. Rahdar متن‌باز و تحت Apache-2.0 است؛ کد در [GitHub](https://github.com/sudoitir/rahdar) است.

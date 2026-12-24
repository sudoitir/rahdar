---
title: "داشبورد ActiveMQ Artemis: وضعیت live، backup و split brain"
description: "مانیتورینگ کلاستر ActiveMQ Artemis: نقش live و backup از خود نودها، تشخیص split brain بدون هشدار اشتباه، خواندن دسته‌ای با Jolokia و تنظیم broker.xml."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-artemis-dashboard/artemis-topology-light.webp
tags:
  - artemis
  - activemq
  - dashboard
  - monitoring
---

# داشبورد ActiveMQ Artemis: وضعیت live، backup و split brain {#activemq-artemis-dashboard-live-backup-and-split-brain-at-a-glance}

کنسولی که همراه Artemis می‌آید با Hawtio ساخته شده و روی هر بروکر در `http://host:8161/console` است. به صورت پیش‌فرض هم فقط از localhost باز می‌شود ([مستندات Artemis](https://activemq.apache.org/components/artemis/documentation/latest/management-console.html)). این کنسول همان بروکری را نشان می‌دهد که بازش کرده‌اید.

حالا کلاستری را در نظر بگیرید که چند جفت live و backup دارد و نصف شب هشدار داده. باید بدانید کدام نودها live هستند و backupی جای live را گرفته یا نه. شاید دو نود یک جفت با هم live شده باشند. backlog هم روی یکی از همین نودهاست و معلوم نیست کدام. برای جواب این‌ها باید همهٔ بروکرها را کنار هم ببینید.

ما Rahdar را می‌سازیم، یک کنسول متن‌باز برای Artemis، ActiveMQ Classic، کافکا و RabbitMQ. مثال‌های این نوشته از صفحه‌های Artemis آن است و توضیح کامل هر رفتار در [راهنمای Artemis](/fa/guide/artemis) هست. Artemis هم از نسخهٔ 2.50 پروژهٔ مستقلی در Apache شده و قبل از آن اسمش ActiveMQ Artemis بود.

**خلاصه**

- نقش HA را در هر دور از خود نودها بپرسید. فایل تنظیمات برای این کار قابل اعتماد نیست.
- برای split brain با یک بار دیدن هشدار ندهید، وگرنه با هر failover برنامه‌ریزی‌شده بیدارتان می‌کند.
- از هر نود با یک درخواست دسته‌ای بخوانید تا خود داشبورد باری روی بروکر نشود.

## پیدا کردن کلاستر از روی یک آدرس {#one-management-url-finds-the-cluster}

آدرس مدیریت یکی از بروکرها و حساب مدیریت را به Rahdar می‌دهید و بقیهٔ کلاستر را از همان بروکر پیدا می‌کند. البته Artemis فقط connectorهای Core را اعلام می‌کند و نمی‌گوید آدرس مدیریت هر بروکر چیست. Rahdar از آدرسی که داده‌اید یک الگو می‌سازد که host آن خالی است، host نودهای دیگر را در آن می‌گذارد و آدرس را فقط وقتی نگه می‌دارد که بروکر پشت آن همان NodeID مورد انتظار را اعلام کند. با **Check connection** همهٔ نودهای پیداشده را می‌بینید، همراه نقش، NodeID، نسخه، آدرس مدیریت و نتیجهٔ امتحان هر حساب روی آن نود.

شناسهٔ بروکر برای Rahdar همان NodeID است. اگر یک بروکر را یک بار با IP و یک بار با پورت دیگری وارد کنید، باز هم یک بروکر حساب می‌شود و نمی‌شود آن را در دو کلاستر ثبت کرد.

## live، backup و split brain {#live-backup-and-split-brain}

live و backup یک جفت، NodeID مشترک دارند. Rahdar در هر دور از هر نود می‌پرسد active است یا نه و همان جواب را در توپولوژی نشان می‌دهد. نقش را هیچ‌وقت از روی تنظیمات حدس نمی‌زند.

![توپولوژی Artemis در Rahdar: سه جفت live و backup با وضعیت replication، یک backup که در دسترس نیست همراه دلیلش، و پنل جزئیات یک نود](/blog/2026-12-artemis-dashboard/artemis-topology-light.webp)

تشخیص split brain کمی دقت می‌خواهد. هر نود با یک درخواست جدا خوانده می‌شود، پس وسط یک failover برنامه‌ریزی‌شده ممکن است هر دو نود گفته باشند active هستند، بدون اینکه حتی یک لحظه با هم live بوده باشند. Rahdar اگر دو نود یک جفت را در یک دور active ببیند، آن را *suspected* حساب می‌کند. اگر در یک دور بعدی هم همین را ببیند *critical* می‌شود و تازه آن وقت هشدار می‌دهد. اختلافی که از خواندن در دو دور مختلف آمده باشد خطای نمونه‌برداری است و حالت suspected را برمی‌دارد.

با این حساب تشخیص حدود دو دور HA طول می‌کشد و هر دور به صورت پیش‌فرض ۵ ثانیه است. در [نوشتهٔ high availability در Artemis](/fa/blog/2026-12-artemis-high-availability-live-backup-split-brain) بیشتر توضیح داده‌ایم.

## وقتی یکی از نودها جواب نمی‌دهد {#a-cluster-overview-that-admits-what-it-could-not-read}

کلاستر Artemis که باز شود، اول صفحهٔ [Overview](/fa/guide/cluster-overview) را می‌بینید. وضعیت کلی کلاستر بالای صفحه است و بعد چیزهایی که باید زودتر به آن‌ها برسید: هشدارهای فعال، یافته‌های setup review و subscriptionهایی که متوقف مانده‌اند. عددهای اصلی، فعالیت‌های اخیر و نودها هم همان‌جا هستند. اگر چند نود جواب نداده باشند، کنار عددها نوشته می‌شود از چند نود آمده‌اند و خود عدد هم به عنوان حداقل علامت می‌خورد.

![صفحهٔ Overview یک کلاستر Artemis که یک نودش از کار افتاده: حداقل ۷۹٬۸۹۶ پیام مانده که از ۵ نود از ۶ نود خوانده شده، backlog هر نود live، نود standby که جواب نمی‌دهد، و سه صفی که باید به آن‌ها رسیدگی شود.](/blog/2026-12-artemis-dashboard/overview-light.webp)

## چقدر بار روی بروکر می‌گذارد {#gentle-on-the-brokers}

Rahdar با JMX کاری ندارد و مدیریت را از راه Jolokia انجام می‌دهد. هر نود یک درخواست دسته‌ای می‌گیرد و برای هر صف درخواست جدا فرستاده نمی‌شود. چیزهایی که دیرتر عوض می‌شوند کمتر خوانده می‌شوند و هر نود rate limiter خودش را دارد. برای اعلان‌ها و خواندن و نوشتن خود پیام‌ها، بدون اینکه چیزی از پیام تغییر کند، از کلاینت Core استفاده می‌کند.

ممکن است کلاینت Core به بروکر نرسد یا یک عملیات مدیریتی در دسترس نباشد. در این حالت صفحه‌هایی که به آن وابسته‌اند نشان داده نمی‌شوند. دلیلش را در **Supported features** همان کلاستر پیدا می‌کنید، با تکه‌ای از `broker.xml` که باید اضافه کنید تا فعال شود.

## غیر از داشبورد {#beyond-the-dashboard}

برای Artemis این‌ها را هم دارد:

- **[Flow](/fa/guide/flow)**: گراف producerها، addressها، صف‌ها و consumerهای کل کلاستر، همراه divertها، bridgeها و مسیر بین نودها. نرخ عبور پیام روی هر مسیر نوشته شده است.
- **[Setup review](/fa/guide/setup-review)**: بررسی تنظیمات HA، کلاسترینگ، durability و تنظیماتی که به گم نشدن پیام مربوط می‌شوند.
- **[انتقال پیام](/fa/guide/message-transfer)** بین صف‌ها، نودها و کلاسترها. در هیچ مرحله‌ای تنها نسخهٔ پیام دست Rahdar نیست.
- **[تنظیمات بروکر](/fa/guide/broker-configuration)**: address settingها، security settingها، divertها، addressها و صف‌ها را تعریف می‌کنید، اول روی یک نود canary اعمال می‌شوند و بعد می‌بینید تنظیمات هر نود چقدر با تعریف شما فرق دارد.

![صفحهٔ Flow یک کلاستر Artemis: انتخاب لایه‌ها، و گرافی که از producerها به destinationها و بعد به subscriptionها می‌رسد. نرخ هر مسیر روی آن نوشته شده و subscriptionهای بدون consumer قرمز هستند.](/blog/2026-12-artemis-dashboard/flow-light.webp)

## محدودیت‌ها {#limits-honestly}

- Artemis باید 2.33.0 یا جدیدتر باشد. در CI دو سر این بازه، یعنی 2.33.0 و 2.57.0، تست می‌شوند ([نسخه‌های پشتیبانی‌شده](/fa/guide/supported-versions)).
- کنارش PostgreSQL لازم دارید و Rahdar باید به Jolokia روی بروکرها دسترسی داشته باشد.
- split brain حدود دو دور HA دیرتر اعلام می‌شود. این تأخیر عمدی است تا failover برنامه‌ریزی‌شده هشدار ندهد.

اگر یک بروکر روی لپ‌تاپ دارید، با کنسول خود Artemis راحت‌ترید. Rahdar وقتی به کار می‌آید که چند جفت، چند نود یا چند کلاستر داشته باشید، یا کنار Artemis کافکا، RabbitMQ یا ActiveMQ Classic هم باشد.

## نصب و امتحان {#try-it}

Rahdar را با [شروع سریع](/fa/guide/quickstart) بالا بیاورید و کلاستر Artemis را با یک آدرس مدیریت ثبت کنید. کد آن با مجوز Apache-2.0 در [GitHub](https://github.com/sudoitir/rahdar) است.

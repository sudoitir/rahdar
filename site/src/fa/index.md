---
layout: home
title: "Rahdar"
titleTemplate: یک کنسول برای Kafka، RabbitMQ، ActiveMQ و Artemis
head:
  - - meta
    - name: description
      content: ببینید در Apache Kafka، RabbitMQ، Apache ActiveMQ Classic و Apache ActiveMQ Artemis چه چیزی گیر کرده و چرا، و بعد با پیش‌نمایش درستش کنید. متن‌باز، روی سرورهای خودتان.

hero:
  name: Rahdar
  text: یک کنسول برای Kafka، RabbitMQ، ActiveMQ و Artemis
  tagline: ببینید در همهٔ کلاسترهایتان چه چیزی گیر کرده و چرا. بعد درستش کنید، اول با پیش‌نمایش. متن‌باز، روی سرورهای خودتان.
  actions:
    - theme: brand
      text: با یک فرمان امتحان کنید
      link: /fa/guide/quickstart#try-it
    - theme: alt
      text: نصب
      link: /fa/guide/quickstart#install-it
    - theme: alt
      text: GitHub
      link: https://github.com/sudoitir/rahdar

features:
  - title: ملایم با بروکر
    details: خواندن دسته‌ای، poll چندلایه، محدودیت نرخ برای هر نود. Rahdar هرگز نباید دلیل از کار افتادن یک بروکر باشد.
    link: /fa/guide/
  - title: پیش‌نمایش پیش از هر کار مخرب
    details: dry run دامنهٔ اثر را می‌گوید. نگه‌داشتن دکمه آن را تأیید می‌کند.
    link: /fa/guide/
  - title: وضعیت از بروکرها، نه از پیکربندی
    details: این‌که کدام نود live است در هر poll از خود نودهای live پرسیده می‌شود.
    link: /fa/guide/
  - title: فقط کاری که کلاستر شما می‌تواند
    details: بقیه در Supported features فهرست می‌شود، با دلیل و آنچه فعالش می‌کند.
    link: /fa/guide/
---

![داشبورد: نود artemis-b2 هفت دقیقه است که پاسخ نداده، ۶۱٬۲۱۸ پیام در ledger.postings منتظر است و هر ثانیه ۱۴۳ پیام بیشتر می‌شود، و چهار کلاستر روی Artemis، Kafka، RabbitMQ و ActiveMQ Classic هرکدام نشان می‌دهند چه می‌رسد، چه منتظر است و چه می‌رود.](/img/readme/dashboard-light.webp)

## چهار سیستم، با زبان خودشان

- **Apache Kafka®** نسخهٔ ۲٫۱ و بالاتر، در حالت KRaft و ZooKeeper. گروه‌ها و lag به تفکیک partition، reset کردن offset با پیش‌نمایش، پیکربندی topic با منبع هر مقدار، ACLها، تراکنش‌ها، بروکرها به تفکیک rack. [راهنمای Kafka](/fa/guide/kafka) و [نسخه‌های پشتیبانی‌شدهٔ بروکر](/fa/guide/supported-versions) را ببینید.
- **RabbitMQ** نسخهٔ ۳٫۱۳ و بالاتر (۴.x آزمایش شده). نودها با alarmها و partitionهایشان، virtual hostها، bindingها، policyها همراه با صف‌هایی که با آن‌ها می‌خوانند، shovel و federation، صف‌های classic، quorum و stream. [راهنمای RabbitMQ](/fa/guide/rabbitmq) را ببینید.
- **Apache ActiveMQ® Classic** نسخهٔ ۵٫۱۸ و بالاتر (۶.x آزمایش شده). یک بروکر یا جفت shared-store، destinationها، پیام‌ها، dead letterها، هشدار فضای store و حافظه، و انتقال backlog به Artemis. [راهنمای ActiveMQ Classic](/fa/guide/activemq) را ببینید.
- **Apache ActiveMQ® Artemis** نسخهٔ ۲٫۳۳٫۰ و بالاتر. جفت‌های live و backup، Flow، Message search، ردیابی درخواست و پاسخ، پیکربندی بروکر با drift به تفکیک نود، بررسی راه‌اندازی.

Rahdar از طریق [OpenBroker](https://github.com/sudoitir/openbroker)، یک SDK متن‌باز بروکر با یک درایور برای هر سیستم، با بروکرها صحبت می‌کند.

## وسط یک مشکل هستید؟

- [ریست ایمن offset در consumer group](/fa/blog/2026-12-reset-kafka-consumer-group-offsets-safely)
- [حذف یک topic در Kafka](/fa/blog/2026-12-delete-kafka-topic-safely)
- [فرستادن دوبارهٔ dead letterها](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis)
- [خواندن درست lag](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate)

## فهرست کوتاه «نه»

- عددی را که نتوانسته بخواند صفر نشان نمی‌دهد.
- کاری را که کلاستر شما نمی‌تواند انجام دهد پیشنهاد نمی‌کند. Supported features آن را با دلیل فهرست می‌کند.
- یک رکورد Kafka را جابه‌جا یا حذف نمی‌کند. رکورد تغییرناپذیر است و میان همهٔ خواننده‌ها مشترک.
- گروه مصرف‌کننده‌ای را که هنوز عضو دارد reset نمی‌کند.
- صف classic یا quorum در RabbitMQ را browse نمی‌کند. خواندن، پیام‌ها را از مصرف‌کننده‌هایشان می‌گیرد.
- backlog یک stream در RabbitMQ را تخمین نمی‌زند. stream چنین چیزی ندارد.
- منبع RabbitMQ را که با همان پیکربندی دوباره ساخته شده از قبلی تشخیص نمی‌دهد. تأییدیه این را می‌گوید.
- پرس‌وجوی بیش از حد بزرگ را کوتاه نمی‌کند. رد می‌کند و تخمین را می‌دهد.
- دیسک شما را آزاد نمی‌کند، مصرف‌کننده‌هایتان را restart نمی‌کند و بروکرهایتان را راه‌اندازی، متوقف یا میزبانی نمی‌کند.
- از شما نمی‌خواهد پایگاه داده‌اش را دوباره بسازید. ارتقا آن را درجا تغییر می‌دهد و داده‌هایتان را نگه می‌دارد.

## با یک فرمان امتحانش کنید

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up
```

Rahdar را همراه با بروکرهای نمونهٔ Kafka، RabbitMQ و Artemis راه می‌اندازد و راه ورود را چاپ می‌کند. حدود ۳ گیگابایت حافظه و ۹۰۰ مگابایت دانلود می‌خواهد و چیزی نگه نمی‌دارد.

برای نصب، بروکرهای شما از پیش وجود دارند؛ Rahdar آن‌ها را ثبت می‌کند، اجرا نمی‌کند. کلاستر را در رابط کاربری با URL مدیریتی Artemis، bootstrap serverهای Kafka یا URLهای مدیریت RabbitMQ ثبت کنید؛ پیش از ذخیره، بررسی می‌شود که به تک‌تک بروکرها می‌رسد. [شروع سریع کامل ←](/fa/guide/quickstart)

<small>Apache، Apache Kafka، Kafka، Apache ActiveMQ، ActiveMQ و Artemis نشان‌های تجاری بنیاد نرم‌افزار Apache هستند؛ RabbitMQ نشان تجاری مالک آن است. Rahdar به آن‌ها وابسته نیست و از سوی آن‌ها تأیید نشده است.</small>

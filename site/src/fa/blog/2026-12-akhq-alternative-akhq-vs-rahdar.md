---
title: "جایگزین AKHQ: مقایسهٔ AKHQ و Rahdar برای عملیات Kafka"
description: "AKHQ یا Rahdar برای مدیریت Kafka؟ مقایسه‌ای مستند از امکانات، امنیت، audit، MCP و پشتیبانی چند broker، همراه با جاهایی که AKHQ انتخاب بهتری است."
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-akhq-alternative-akhq-vs-rahdar/messages-light.webp
tags:
  - kafka
  - akhq
  - comparison
  - tools
---

# جایگزین AKHQ: مقایسهٔ AKHQ و Rahdar برای عملیات Kafka {#akhq-alternative-akhq-vs-rahdar-for-kafka-operations}

[AKHQ](https://github.com/tchiotludo/akhq)، که پیش‌تر KafkaHQ نام داشت، سال‌هاست اسب بارکش بی‌سروصدای رابط‌های گرافیکی Kafka است. README آن فهرست بلندی از شرکت‌های شناخته‌شده‌ای دارد که از آن استفاده می‌کنند، مجوزش Apache-2.0 است و آخرین نسخه‌اش، 0.29.2، در ۱ دسامبر ۲۰۲۶ منتشر شد. اگر AKHQ برایتان کار می‌کند، این نوشته قصد ندارد منصرفتان کند.

این نوشته برای تیم‌هایی است که کم‌کم از کنسولشان بیش از آن چیزی می‌خواهند که AKHQ برایش ساخته شده: کنسول‌هایی که جای تغییر production شده‌اند، مجموعه‌هایی که RabbitMQ یا ActiveMQ Artemis را کنار Kafka دارند، یا دستیارهای هوش مصنوعی‌ای که باید بیش از خواندن اجازه داشته باشند. سازندهٔ Rahdar ما هستیم، پس بی‌طرف نیستیم. هر ادعا دربارهٔ AKHQ در ادامه به مستندات خود آن لینک داده شده، و بخشی هم دربارهٔ جاهایی هست که AKHQ انتخاب بهتری است.

**خلاصه**

- **AKHQ** یک رابط گرافیکی پخته و فقط برای Kafka است با پوشش گستردهٔ اکوسیستم: Kafka Connect، ksqlDB، سه نوع schema registry، رمزگشایی Avro و Protobuf، گزینه‌های ورود فراوان و یک سرور MCP فقط‌خواندنی. پایگاه داده لازم ندارد.
- **Rahdar** کلاسترهای Kafka، RabbitMQ و Artemis را در یک estate می‌آورد و هر تغییر را چیزی می‌داند که باید پیش‌نمایش شود، با همان پیش‌نمایش سنجیده شود، هر جا لازم است برای تأیید نگه داشته شود و در audit ثبت شود. به PostgreSQL نیاز دارد.
- بر اساس کاری که آدم‌ها در کنسول می‌کنند انتخاب کنید: بیشتر نگاه کردن، یا تغییر دادن هم.

## کنار هم {#side-by-side}

| | AKHQ | Rahdar |
| --- | --- | --- |
| مجوز | Apache-2.0 | Apache-2.0 |
| سیستم‌ها | Apache Kafka | Apache Kafka 2.1 به بعد، RabbitMQ 3.13 به بعد، ActiveMQ Classic 5.18 به بعد، ActiveMQ Artemis 2.33 به بعد |
| اجرا | یک سرویس، پیکربندی YAML ([پیکربندی کلاستر](https://akhq.io/docs/configuration/brokers/)) | یک container به‌علاوهٔ PostgreSQL، دو replica برای HA ([شروع سریع](/fa/guide/quickstart)) |
| Kafka Connect و ksqlDB | دارد ([پیکربندی کلاستر](https://akhq.io/docs/configuration/brokers/)) | Kafka Connect: فهرست، ساخت، تغییر، توقف موقت، ازسرگیری، راه‌اندازی مجدد و حذف connectorها، هر کدام با پیش‌نمایش ([راهنمای Kafka](/fa/guide/kafka#kafka-connect)). ksqlDB ندارد |
| Schema registry | Confluent، TIBCO و AWS Glue ([صفحهٔ اصلی](https://akhq.io/)) | فقط سازگار با Confluent: ثبت نسخه‌ای از Avro، Protobuf یا JSON Schema، تغییر compatibility و حذف subjectها، هر کدام اول با پیش‌نمایش؛ binding هر topic رکوردها را رمزگشایی و رمزگذاری می‌کند |
| جست‌وجوی پیام | گروه‌هایی از شرط روی key، value، headerها و subjectها، عبارت منظم RE2، URL قابل اشتراک ([جست‌وجوی دادهٔ topic](https://akhq.io/docs/topic-data-search/)) | SQL WHERE روی key، partition، offset، فیلدهای body و headerها، با سقف اسکن اعلام‌شده ([راهنمای Kafka](/fa/guide/kafka#filtering-a-topic)) |
| Offsetها | به‌روزرسانی و حذف offset ([groups](https://akhq.io/docs/configuration/authentifications/groups/)) | ریست با پیش‌نمایش برای هر partition، بررسی etag و تأیید با نگه داشتن دکمه |
| کنترل دسترسی | گروه‌هایی از نقش با الگوی منبع و کلاستر | نقش‌ها در سه سطح سراسری، محیط و کلاستر؛ مجوز ناموجود با دلیلش نشان داده می‌شود |
| ورود | Basic، LDAP، OIDC، GitHub، header، JWT، AWS MSK IAM | کاربران محلی با عامل دوم، OIDC SSO، کلید API؛ یک directory مثل LDAP از راه پلاگین |
| Audit | رویدادها به یک topic در Kafka برای اقدام‌های فهرست‌شده ([audit](https://akhq.io/docs/configuration/audit/)) | هر فراخوانی تغییردهنده، در PostgreSQL، پیش و پس از فراخوانی broker |
| تأیید | در مستنداتش توضیح داده نشده | دروازهٔ تأیید با [سیاست‌هایی که خودتان می‌گذارید](/fa/guide/approvals)؛ دو تأییدکننده لازم است |
| MCP | ابزارهای خواندن، `akhq.mcp.enabled` | ابزارهای خواندن و تغییر، فهرست ابزار برای هر کلید، پیش‌نمایش و تأیید ([راهنمای MCP](/fa/guide/mcp)) |

## جایی که AKHQ می‌درخشد {#where-akhq-shines}

گستردگی AKHQ در اکوسیستم Kafka واقعی است. یک ورودی کلاستر می‌تواند یک schema registry، هر تعداد کلاستر Kafka Connect و نمونهٔ ksqlDB را، هر کدام با اعتبارنامهٔ خودش، در بر بگیرد. جست‌وجوی پیام واقعاً خوب است: می‌توانید گروه‌هایی از شرط‌ها را ترکیب کنید، از عبارت‌های منظم RE2 با تضمین زمان خطی استفاده کنید و جست‌وجو را به شکل لینک به اشتراک بگذارید، و همین مدل جست‌وجو پشت REST API و ابزار MCP به نام `akhq.find_message_in_topic` هم هست.

با کمترین اصطکاک هم در ساختارهای هویتی موجود جا می‌افتد: LDAP، OIDC، GitHub، یک header مورد اعتماد از reverse proxy، یا AWS MSK IAM.

## دو نکتهٔ پیکربندی که خوب است بدانید {#two-configuration-details-worth-knowing}

این دو مستقیماً از مستندات AKHQ آمده‌اند و اگر آن را در production اجرا می‌کنید مهم‌اند:

- صفحهٔ groups هشدار می‌دهد که اگر secret امضای JWT تنظیم نشده باشد، «the API will not enforce the group role, and the restriction is in the UI only» ([groups](https://akhq.io/docs/configuration/authentifications/groups/)). secret را تنظیم کنید.
- صفحهٔ audit یادآوری می‌کند که برای دانستن اینکه چه کسی کاری کرده، امنیت باید روشن باشد؛ وگرنه نام کاربر در رویداد audit خالی می‌ماند ([audit](https://akhq.io/docs/configuration/audit/)). رویدادهای audit به topicی در Kafka می‌روند که خودتان انتخاب می‌کنید؛ این برای یک خط لولهٔ SIEM راحت است و یعنی سابقه در کلاستری می‌ماند که خودتان هم مدیرش هستید.

هیچ‌کدام بیش از آنکه نقص باشد، انتخابی است که اپراتور باید آگاهانه انجامش دهد.

## جایی که Rahdar فرق دارد {#where-rahdar-is-different}

### تغییرها اول پیش‌نمایش‌اند {#changes-are-previews-first}

در Rahdar هیچ کار مخربی با یک کلیک اجرا نمی‌شود. [ریست offset](/fa/blog/2026-12-reset-kafka-consumer-group-offsets-safely) یک consumer group، offset فعلی هر partition، مقصد، و رکوردهایی را که group رد می‌کند یا دوباره می‌خواند نشان می‌دهد. [حذف topic](/fa/blog/2026-12-delete-kafka-topic-safely) groupهایی را که هنوز روی آن offset دارند نام می‌برد و رکوردهایی را که پاک می‌کند تخمین می‌زند. truncate هر groupی را که رکوردهای نخوانده‌اش را از دست می‌دهد فهرست می‌کند. بعد:

- عملیات فقط با etag پیش‌نمایش اجرا می‌شود، پس اگر در این فاصله عضوی پیوسته یا topic از نو ساخته شده باشد، به عنوان کهنه رد می‌شود؛
- دکمهٔ تأیید تعداد را می‌گوید و باید فشار داده و نگه داشته شود؛
- هر جا دروازهٔ تأیید روشن باشد، نفر دومی پیش از اجرا تأیید می‌کند و بررسی‌ها آن موقع دوباره اجرا می‌شوند؛
- رویداد audit پیش از فراخوانی broker نوشته و با نتیجه کامل می‌شود، همراه با offsetها یا تخمین‌های مربوط.

![پیام‌های یک topic در Kafka از offset 5: گروه‌هایی که آن را می‌خوانند با lag هرکدام، یک ردیف برای هر رکورد با کلید، partition، offset و فیلدهای بدنهٔ JSON آن، و کنار فهرست بدنهٔ کامل رکورد بازشده.](/blog/2026-12-akhq-alternative-akhq-vs-rahdar/messages-light.webp)

### عددها می‌گویند چقدر مطمئن‌اند {#numbers-say-how-sure-they-are}

lag در Kafka که از partitionها جمع زده می‌شود اغلب یک تخمین است، و Rahdar همین را می‌گوید («≈ 12 400»، با دلیلش) به جای اینکه یک عدد صحیح مطمئن چاپ کند. عددی که نمی‌تواند بخواند **Unavailable** است، هرگز 0. [چرا lag یک تخمین است](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) حسابش را توضیح می‌دهد.

### دستیارهایی که می‌توانند عمل کنند، با همان قواعد {#assistants-that-can-act-under-the-same-rules}

AKHQ 0.29.2 یک سرور MCP دارد؛ ابزارهای موجود در کد آن همه خواندنی‌اند: جست‌وجوی topicها، groupها، schemaها و ACLها، پیدا کردن پیام‌ها و گرفتن جزئیات. اگر MCP روشن باشد و امنیت خاموش، هنگام راه‌اندازی هشدار می‌دهد، چون در آن حالت endpoint دادهٔ topicها را بی‌نام در دسترس می‌گذارد. طراحی معقول و محتاطانه‌ای است.

سرور MCP در Rahdar به دستیار اجازهٔ تغییر هم می‌دهد، چون از پسش برمی‌آید: هر ابزار تغییر اول پیش‌نمایش می‌گیرد، فقط با etag همان پیش‌نمایش اجرا می‌شود، `confirm` باید نام group یا topic باشد، و هر جا دروازه روشن باشد برای تأیید نگه داشته می‌شود. یک کلید هیچ‌وقت از صاحبش فراتر نمی‌رود و می‌شود آن را به ابزارهای مشخصی محدود کرد، و هر فراخوانی، حتی خواندن، به نام آن شخص در audit ثبت می‌شود. [نوشتهٔ MCP](/fa/blog/2026-12-kafka-mcp-server-for-claude-and-cursor) پیکربندی کلاینت‌های Claude Code، Claude Desktop و Cursor را دارد.

### یک estate برای سه سیستم {#one-estate-for-three-systems}

اگر RabbitMQ یا ActiveMQ Artemis هم دارید، Rahdar آن‌ها را کنار Kafka نشان می‌دهد، با سلامتی روی یک مقیاس، و صفحه‌های مشترک (subscriptionها، destinationها، مرور، هشدارها، audit) روی هر سیستم با واژگان خودش کار می‌کنند. Rahdar روی [OpenBroker](/fa/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis) ساخته شده، یک SDK متن‌باز جاوا با یک API برای هر سه.

## کجا AKHQ انتخاب بهتری است {#when-akhq-is-the-better-choice}

- فقط Kafka اجرا می‌کنید و در رابط گرافیکی به ksqlDB یا schema registryهای TIBCO یا Glue نیاز دارید.
- جست‌وجوی پیام با گروه‌های شرط، عبارت منظم RE2 و لینک‌های قابل اشتراک می‌خواهید.
- ترجیح می‌دهید پایگاه داده نداشته باشید و رویدادهای audit در یک topic در Kafka برایتان کافی است.
- کنسولتان بیشتر برای نگاه کردن است و تغییرها از مسیرهای دیگری می‌گذرند.

Rahdar انتخاب بهتری است وقتی کنسول جایی است که تغییرهای production اتفاق می‌افتند و می‌خواهید هر کدام پیش‌نمایش، بررسی، هر جا مهم است تأیید و ثبت شود؛ وقتی دستیارها باید عمل کنند و نه فقط بخوانند؛ یا وقتی Kafka کنار RabbitMQ، ActiveMQ Classic یا Artemis زندگی می‌کند.

## امتحانش کنید {#try-it}

Rahdar مجوز Apache-2.0 دارد و [شروع سریع](/fa/guide/quickstart) آن را در چند دقیقه با Docker Compose اجرا می‌کند. بیش از دو گزینه را می‌سنجید؟ [مقایسهٔ Kafbat UI و Rahdar](/fa/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar) را هم بخوانید. اگر جایی دربارهٔ AKHQ اشتباه کرده‌ایم، یک issue باز کنید تا درستش کنیم؛ و اگر این نوشته کمک کرد، یک ستاره در [GitHub](https://github.com/sudoitir/rahdar) به دیگران کمک می‌کند Rahdar را پیدا کنند.

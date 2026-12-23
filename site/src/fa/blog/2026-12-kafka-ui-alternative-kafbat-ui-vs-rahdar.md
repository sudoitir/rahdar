---
title: "جایگزین Kafka UI: مقایسهٔ Kafbat UI و Rahdar"
description: "Kafbat UI یا Rahdar برای Kafka؟ مقایسه‌ای منصفانه و مستند از امکانات، استقرار، ایمنی، MCP و پشتیبانی چند broker، همراه با جاهایی که Kafbat UI انتخاب بهتری است."
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar/kafka-group-light.webp
tags:
  - kafka
  - kafka-ui
  - comparison
  - tools
---

# جایگزین Kafka UI: مقایسهٔ Kafbat UI و Rahdar {#kafka-ui-alternative-kafbat-ui-vs-rahdar-compared}

اگر «Kafka UI» را جست‌وجو کرده باشید، احتمالاً به [Kafbat UI](https://github.com/kafbat/kafka-ui) رسیده‌اید؛ ادامهٔ جامعه‌محور پروژه‌ای که خیلی‌ها هنوز آن را provectus kafka-ui صدا می‌زنند. رایگان است، مجوز Apache-2.0 دارد، با یک `docker run` بالا می‌آید و کارهای زیادی می‌کند. پس چرا کسی دنبال جایگزین بگردد؟

معمولاً به یکی از سه دلیل: مجموعهٔ سیستم‌ها فقط Kafka نیست، کنسول جایی شده که آدم‌ها production را در آن تغییر می‌دهند و تیم ترمز می‌خواهد، یا کسی می‌خواهد یک دستیار هوش مصنوعی را به کلاسترها وصل کند. این نوشته Kafbat UI را با Rahdar، کنسول متن‌بازی که ما می‌سازیم، از همین جنبه‌ها و بقیه مقایسه می‌کند. سازندهٔ Rahdar ما هستیم، پس این را یک نظر مستند بخوانید: هر ادعا دربارهٔ Kafbat UI به README یا مستندات آن، به همان شکلی که در ۱۲ دسامبر ۲۰۲۶ بودند (آخرین نسخه v1.5.1)، لینک داده شده، و بخش آخر می‌گوید کجا Kafbat UI انتخاب بهتری است.

**خلاصه**

- **Kafbat UI را انتخاب کنید** اگر یک رابط سبک و فقط برای Kafka می‌خواهید، با ksqlDB، serdeهای AWS Glue و serdeهای سفارشی، IAM ابری و پشتیبانی سرویس‌های مدیریت‌شده، و بدون پایگاه داده‌ای که باید اجرا کنید.
- **Rahdar را انتخاب کنید** وقتی Kafka را کنار RabbitMQ، ActiveMQ Classic یا ActiveMQ Artemis اجرا می‌کنید، یا وقتی از کنسول برای تغییر production استفاده می‌شود و برای هر تغییر، حتی تغییری که یک دستیار هوش مصنوعی می‌دهد، پیش‌نمایش، اجرای مشروط، دروازهٔ تأیید و audit می‌خواهید.
- هر دو Apache-2.0 هستند و هر دو کنترل دسترسی مبتنی بر نقش، پوشاندن داده، audit log و سرور MCP دارند.

## در یک نگاه {#at-a-glance}

| | Kafbat UI | Rahdar |
| --- | --- | --- |
| مجوز | Apache-2.0 ([مخزن](https://github.com/kafbat/kafka-ui)) | Apache-2.0 ([مخزن](https://github.com/sudoitir/rahdar)) |
| سیستم‌ها | Apache Kafka، از جمله MSK، Azure Event Hubs و Kafka مدیریت‌شدهٔ Google Cloud ([امکانات](https://ui.docs.kafbat.io/overview/features)) | Apache Kafka 2.1 به بعد، RabbitMQ 3.13 به بعد، ActiveMQ Classic 5.18 به بعد، ActiveMQ Artemis 2.33 به بعد ([نسخه‌های پشتیبانی‌شده](/fa/guide/supported-versions)) |
| اجرا | یک container، پیکربندی با YAML، متغیر محیطی یا ویزارد در رابط ([README](https://github.com/kafbat/kafka-ui#getting-started)) | یک container به‌علاوهٔ PostgreSQL؛ برای HA دو replica پشت load balancer ([شروع سریع](/fa/guide/quickstart)) |
| Kafka Connect و ksqlDB | دارد (Connect و KSQL منابع RBAC هستند، [مستندات RBAC](https://ui.docs.kafbat.io/configuration/rbac-role-based-access-control)) | Kafka Connect: فهرست، ساخت، تغییر، توقف موقت، ازسرگیری، راه‌اندازی مجدد و حذف connectorها، هر کدام با پیش‌نمایش ([راهنمای Kafka](/fa/guide/kafka#kafka-connect)). ksqlDB ندارد |
| Schema registry | ساخت و مدیریت schemaهای Avro، JSON Schema و Protobuf؛ پلاگین‌های serde مثل AWS Glue و Smile ([README](https://github.com/kafbat/kafka-ui#schema-registry)) | یک registry سازگار با Confluent: فهرست subjectها و نسخه‌ها، ثبت نسخه‌ای از Avro، Protobuf یا JSON Schema، تغییر compatibility و حذف یک subject، هر کدام اول با پیش‌نمایش؛ binding هر topic هنگام مرور رکوردها را رمزگشایی و هنگام تولید رمزگذاری می‌کند. AWS Glue هنوز پشتیبانی نمی‌شود |
| مرور پیام | JSON، متن و Avro، نمای زنده، فیلتر CEL ([امکانات](https://ui.docs.kafbat.io/overview/features)) | همهٔ partitionها در یک جدول، فیلتر SQL WHERE با سقف اسکن اعلام‌شده، دنبال کردن زنده ([راهنمای Kafka](/fa/guide/kafka#filtering-a-topic)) |
| Lag مصرف‌کننده | کل و به تفکیک partition | به تفکیک partition، با برچسب تخمین هر جا که تخمین باشد |
| ریست offset | دارد (اکشن RBAC به نام `RESET_OFFSETS`) | دارد، با پیش‌نمایش برای هر partition، بررسی etag و تأیید با نگه داشتن دکمه |
| حذف topic | دارد | پیش‌نمایشی که groupهای دارای offset و تخمین رکوردها را می‌گوید، بررسی etag، تأیید با نگه داشتن دکمه |
| دروازهٔ تأیید | در مستنداتش توضیح داده نشده | دارد، با [سیاست‌هایی که خودتان می‌گذارید](/fa/guide/approvals)؛ دو تأییدکننده لازم است |
| Audit log | دارد ([مستندات audit](https://ui.docs.kafbat.io/configuration/audit-log)) | هر فراخوانی تغییردهنده، پیش از فراخوانی broker نوشته و با نتیجه کامل می‌شود |
| احراز هویت | OAuth 2.0، LDAP، basic، IAM ابری | کاربران محلی با عامل دوم، OIDC SSO، کلید API؛ یک directory مثل LDAP از راه پلاگین |
| سرور MCP | دارد، `mcp.enabled`، SSE روی `/mcp/sse` ([مستندات MCP](https://ui.docs.kafbat.io/faq/mcp)) | دارد، Streamable HTTP روی `/mcp` با فهرست ابزار برای هر کلید ([راهنمای MCP](/fa/guide/mcp)) |

## استقرار: یک container، یا یک container و یک پایگاه داده {#deployment-one-container-or-one-container-and-a-database}

شروع سریع Kafbat UI یک فرمان است و برای نصب ماندگار فقط یک فایل پیکربندی mount می‌کنید ([README](https://github.com/kafbat/kafka-ui#persistent-installation)). پایگاه داده‌ای در کار نیست. برای لپ‌تاپ یک توسعه‌دهنده یا یک تیم کوچک، رقابت با این سخت است.

Rahdar به PostgreSQL نیاز دارد. این هزینه‌ای واقعی است و عمداً آنجاست: کاربران، نقش‌ها، کلیدهای API، تنظیمات، audit، تاریخچهٔ metricها و تأییدهای در انتظار آنجا نگه داشته می‌شوند، و دو replica از Rahdar می‌توانند برای دسترس‌پذیری بالا از آن مشترکاً استفاده کنند. [شروع سریع](/fa/guide/quickstart) هر دو را با Docker Compose بالا می‌آورد. اگر به آنچه در این پایگاه داده نگه داشته می‌شود نیاز ندارید، اجرای Kafbat UI کار کمتری دارد.

## عمق در Kafka {#kafka-depth}

از نظر گستردگی امکانات خود Kafka، Kafbat UI بخش بیشتری از اکوسیستم را پوشش می‌دهد: connectorهای Kafka Connect، ksqlDB، پلاگین‌های serde مثل AWS Glue و Smile، و پشتیبانی درجه‌یک از سرویس‌های مدیریت‌شده و IAM ابری. Rahdar connectorهای Kafka Connect را مدیریت می‌کند ولی ksqlDB را نه، و پشتیبانی‌اش از schema registry فقط registryهای سازگار با Confluent را در بر می‌گیرد.

Rahdar در عملیات خود کلاستر عمیق‌تر می‌رود: تغییر ACLها که به صورت دسترسی مؤثر پیش و پس از تغییر بررسی می‌شود («User:app loses READ on topic orders»)، تراکنش‌های معلقی که consumerهای `read_committed` را متوقف می‌کنند، انتخاب leader ترجیحی و جابه‌جایی replicaها با throttle الزامی، ثبت schema، تغییر compatibility و حذف subject که پیش‌نمایش می‌شوند و می‌توانند برای تأیید نگه داشته شوند، و نمای topologyای که می‌گوید به کدام brokerها رسیده است. [راهنمای Kafka](/fa/guide/kafka) بیشتر این‌ها را فهرست کرده است.

## ایمنی وقتی آدم‌ها production را تغییر می‌دهند {#safety-when-people-change-production}

بیشترین تفاوت فلسفی دو پروژه همین‌جاست.

Kafbat UI با RBAC کنترل می‌کند چه کسی چه کاری بکند و اقدام‌ها را در audit log خود ثبت می‌کند. این به پرسش «آیا این شخص اجازهٔ ریست offset دارد؟» جواب می‌دهد.

Rahdar این را اضافه می‌کند: «آیا این شخص می‌داند ریست چه می‌کند، و آیا هنوز همان ریست است؟». هر عملیات مخرب اول پیش‌نمایش می‌شود. [ریست offset](/fa/blog/2026-12-reset-kafka-consumer-group-offsets-safely) در Kafka، offset فعلی و مقصد هر partition را با تعداد رکوردهای ردشده یا دوباره‌خوانده نشان می‌دهد؛ [حذف topic](/fa/blog/2026-12-delete-kafka-topic-safely) groupهایی را که هنوز offset دارند نام می‌برد و رکوردهای از دست‌رفته را تخمین می‌زند. بعد عملیات فقط با etag همان پیش‌نمایش اجرا می‌شود، پس اگر در این فاصله عضوی پیوسته یا topic از نو ساخته شده باشد، به عنوان کهنه رد می‌شود. دکمهٔ تأیید تعداد را می‌گوید و باید فشار داده و نگه داشته شود. هر جا دروازهٔ تأیید روشن باشد، نفر دومی پیش از اجرا تأیید می‌کند.

![صفحهٔ یک consumer group در Kafka: نوع، وضعیت، اعضا و هر partition با lag، offset ثبت‌شده و end offset، کندترین در ابتدا](/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar/kafka-group-light.webp)

عددها هم دربارهٔ خودشان صادق‌اند. lagی که از partitionهایی جمع شده که حساب نتوانسته همه را بخواند، به شکل «≈ 12 400» با دلیلش نشان داده می‌شود، و عددی که خوانده نمی‌شود **Unavailable** است، هرگز 0. دربارهٔ [اینکه چرا lag یک تخمین است](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) جداگانه نوشته‌ایم.

## MCP و دستیارهای هوش مصنوعی {#mcp-and-ai-assistants}

هر دو یک سرور MCP دارند. سرور Kafbat UI با `mcp.enabled` روشن می‌شود و روی SSE در `/mcp/sse` سرو می‌شود؛ مستنداتش نشان می‌دهد چطور VS Code و Claude را از راه `mcp-remote` وصل کنید ([مستندات MCP](https://ui.docs.kafbat.io/faq/mcp)).

سرور Rahdar به‌طور پیش‌فرض روی `/mcp` روشن است و با یک کلید API شخصی احراز هویت می‌کند که هیچ‌وقت از اختیارات صاحبش فراتر نمی‌رود و می‌شود آن را به ابزارهای مشخصی محدود کرد. تغییرهای Kafka از راه MCP همان مسیر پیش‌نمایش، etag، `confirm` و تأیید را طی می‌کنند که در رابط کاربری، و هر فراخوانی، حتی خواندن، به نام آن شخص و با نام کلید در audit ثبت می‌شود. [نوشتهٔ MCP](/fa/blog/2026-12-kafka-mcp-server-for-claude-and-cursor) پیکربندی آمادهٔ Claude Code، Claude Desktop و Cursor را دارد.

## بیش از یک broker {#more-than-one-broker}

اگر Kafka تنها broker شماست، از این بخش بگذرید. اگر نیست، احتمالاً همین نقطهٔ تصمیم است. Rahdar کلاسترهای Kafka، RabbitMQ و Artemis را در یک estate می‌گذارد، با سلامتی که روی یک مقیاس سنجیده می‌شود، و صفحه‌های مشترک (subscriptionها، destinationها، مرور، purge، audit، هشدارها) روی هر سیستم به زبان خود آن سیستم کار می‌کنند. یک quorum queue در RabbitMQ همان quorum queue نامیده می‌شود؛ یک consumer group که یک topic را می‌خواند «group on topic» است. آنچه سیستمی نمی‌تواند پنهان است و Supported features آن را با دلیلش فهرست می‌کند. بیشتر در [مقایسهٔ Kafka، RabbitMQ و Artemis](/fa/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate).

## کجا Kafbat UI انتخاب بهتری است {#when-kafbat-ui-is-the-better-choice}

با خودتان دربارهٔ نیازتان صادق باشید. Kafbat UI انتخاب بهتری است وقتی:

- فقط Kafka اجرا می‌کنید و یک container بدون پایگاه داده می‌خواهید؛
- از رابط کاربری به ksqlDB یا یک registry در AWS Glue متکی هستید؛
- روی MSK، Event Hubs یا Kafka مدیریت‌شدهٔ Google Cloud هستید و یکپارچگی IAM آن‌ها را آماده می‌خواهید؛
- بیشتر آدم‌ها از کنسول برای نگاه کردن استفاده می‌کنند، نه تغییر دادن.

Rahdar انتخاب بهتری است وقتی تغییرهای production در کنسول اتفاق می‌افتند و به پیش‌نمایش، یک جفت چشم دوم و یک سابقهٔ ماندگار نیاز دارند؛ وقتی دستیارها روی brokerهای شما کار انجام می‌دهند؛ یا وقتی Kafka کنار RabbitMQ یا Artemis است.

## هر دو را امتحان کنید {#try-both}

هیچ چیز مانع نیست که یک هفته هر دو را روی یک کلاستر اجرا کنید و با استفادهٔ واقعی تصمیم بگیرید. [شروع سریع](/fa/guide/quickstart) Rahdar چند دقیقه طول می‌کشد. اگر AKHQ را هم می‌سنجید، [مقایسهٔ AKHQ و Rahdar](/fa/blog/2026-12-akhq-alternative-akhq-vs-rahdar) را بخوانید.

اگر این مقایسه منصفانه و مفید بود، یک ستاره در [GitHub](https://github.com/sudoitir/rahdar) به دیگران کمک می‌کند پیدایش کنند. اگر جایی فکر می‌کنید با Kafbat UI منصف نبوده‌ایم، یک issue باز کنید تا اصلاحش کنیم.

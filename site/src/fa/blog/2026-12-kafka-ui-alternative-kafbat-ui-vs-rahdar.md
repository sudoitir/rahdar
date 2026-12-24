---
title: "جایگزین Kafka UI: مقایسه Kafbat UI و Rahdar"
description: "Kafbat UI یا Rahdar برای مدیریت کافکا؟ مقایسهٔ امکانات، نصب، کنترل تغییرات، MCP و پشتیبانی از چند بروکر، با لینک به مستندات و جاهایی که Kafbat UI بهتر است."
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar/kafka-group-light.webp
tags:
  - kafka
  - kafka-ui
  - comparison
  - tools
---

# جایگزین Kafka UI: مقایسه Kafbat UI و Rahdar {#kafka-ui-alternative-kafbat-ui-vs-rahdar-compared}

اگر دنبال «Kafka UI» گشته باشید احتمالاً به [Kafbat UI](https://github.com/kafbat/kafka-ui) رسیده‌اید. ادامهٔ همان پروژه‌ای است که خیلی‌ها هنوز به اسم provectus kafka-ui می‌شناسند و حالا جامعهٔ کاربرانش آن را جلو می‌برد. رایگان است، مجوز Apache-2.0 دارد، با یک `docker run` بالا می‌آید و امکاناتش هم کم نیست.

کسانی که با این حال دنبال جایگزین می‌گردند معمولاً غیر از کافکا بروکر دیگری هم دارند. بعضی‌ها هم از همین کنسول روی production تغییر می‌دهند و کنترل بیشتری لازم دارند، یا می‌خواهند یک دستیار هوش مصنوعی را به کلاسترها وصل کنند.

اینجا Kafbat UI را با Rahdar مقایسه کرده‌ایم، کنسول متن‌بازی که خودمان می‌سازیم. پس بی‌طرف نیستیم، ولی سند حرف‌هایمان را گذاشته‌ایم. هر چه دربارهٔ Kafbat UI گفته‌ایم به README یا مستندات خودش لینک دارد، به همان شکلی که در ۱۲ دسامبر ۲۰۲۶ بود (آخرین نسخه v1.5.1). آخر نوشته هم گفته‌ایم کجا Kafbat UI انتخاب بهتری است.

**خلاصه**

- **Kafbat UI** سبک است، فقط برای کافکاست و پایگاه داده نمی‌خواهد. ksqlDB، serde برای AWS Glue، serde سفارشی، IAM ابری و سرویس‌های مدیریت‌شده را هم پشتیبانی می‌کند.
- **Rahdar** را وقتی بردارید که کنار کافکا RabbitMQ، ActiveMQ Classic یا ActiveMQ Artemis هم دارید. یا وقتی با کنسول روی production تغییر می‌دهید و می‌خواهید هر تغییر، حتی تغییری که دستیار هوش مصنوعی می‌دهد، اول پیش‌نمایش داشته باشد، اگر وضعیت در این فاصله عوض شده بود اجرا نشود، نفر دوم تأییدش کند و در audit بماند.
- هر دو Apache-2.0 هستند و هر دو دسترسی بر اساس نقش، data masking، audit log و MCP server دارند.

## مقایسه در یک جدول {#at-a-glance}

| | Kafbat UI | Rahdar |
| --- | --- | --- |
| مجوز | Apache-2.0 ([مخزن](https://github.com/kafbat/kafka-ui)) | Apache-2.0 ([مخزن](https://github.com/sudoitir/rahdar)) |
| سیستم‌ها | کافکا، از جمله MSK، Azure Event Hubs و کافکای مدیریت‌شدهٔ Google Cloud ([امکانات](https://ui.docs.kafbat.io/overview/features)) | کافکا 2.1 به بعد، RabbitMQ 3.13 به بعد، ActiveMQ Classic 5.18 به بعد، ActiveMQ Artemis 2.33 به بعد ([نسخه‌های پشتیبانی‌شده](/fa/guide/supported-versions)) |
| نصب | یک container، تنظیمات با YAML، متغیر محیطی یا ویزارد داخل رابط ([README](https://github.com/kafbat/kafka-ui#getting-started)) | یک container به اضافهٔ PostgreSQL؛ برای HA دو replica پشت load balancer ([شروع سریع](/fa/guide/quickstart)) |
| Kafka Connect و ksqlDB | دارد (در RBAC هم Connect و KSQL جزو منابع‌اند، [مستندات RBAC](https://ui.docs.kafbat.io/configuration/rbac-role-based-access-control)) | Kafka Connect: دیدن، ساختن، تغییر، pause، resume، restart و حذف connector، هر کدام با پیش‌نمایش ([راهنمای کافکا](/fa/guide/kafka#kafka-connect)). ksqlDB ندارد |
| schema registry | ساختن و مدیریت schemaهای Avro، JSON Schema و Protobuf؛ پلاگین serde مثل AWS Glue و Smile ([README](https://github.com/kafbat/kafka-ui#schema-registry)) | یک registry سازگار با Confluent: دیدن subjectها و نسخه‌ها، ثبت نسخهٔ جدید Avro، Protobuf یا JSON Schema، تغییر compatibility و حذف subject، همه با پیش‌نمایش؛ اگر تاپیک را به schema وصل کنید رکوردها موقع مرور decode و موقع فرستادن encode می‌شوند. AWS Glue هنوز نیست |
| مرور پیام | JSON، متن و Avro، نمای زنده، فیلتر CEL ([امکانات](https://ui.docs.kafbat.io/overview/features)) | همهٔ پارتیشن‌ها در یک جدول، فیلتر SQL WHERE با سقف اسکنی که اعلام می‌شود، دنبال کردن زنده ([راهنمای کافکا](/fa/guide/kafka#filtering-a-topic)) |
| consumer lag | جمع کل و هر پارتیشن | هر پارتیشن، و اگر عدد تخمینی باشد علامت دارد |
| ریست آفست | دارد (در RBAC با `RESET_OFFSETS`) | دارد، با پیش‌نمایش هر پارتیشن، چک etag و نگه داشتن دکمه |
| حذف تاپیک | دارد | پیش‌نمایش گروه‌هایی که آفست دارند و تخمین رکوردها، چک etag، نگه داشتن دکمه |
| تأیید نفر دوم | در مستنداتش نیامده | دارد، با [policyهایی که خودتان تعریف می‌کنید](/fa/guide/approvals)؛ دست‌کم دو تأییدکننده لازم است |
| audit log | دارد ([مستندات audit](https://ui.docs.kafbat.io/configuration/audit-log)) | هر درخواستی که چیزی را تغییر بدهد، قبل از رفتن به بروکر ثبت می‌شود و نتیجه بعداً به آن اضافه می‌شود |
| ورود | OAuth 2.0، LDAP، basic، IAM ابری | کاربر محلی با عامل دوم، OIDC SSO، کلید API؛ دایرکتوری مثل LDAP با پلاگین |
| MCP server | دارد، `mcp.enabled`، از نوع SSE روی `/mcp/sse` ([مستندات MCP](https://ui.docs.kafbat.io/faq/mcp)) | دارد، Streamable HTTP روی `/mcp`، با فهرست ابزار جدا برای هر کلید ([راهنمای MCP](/fa/guide/mcp)) |

## نصب: با پایگاه داده یا بدون آن {#deployment-one-container-or-one-container-and-a-database}

Kafbat UI را با یک دستور اجرا می‌کنید و برای نصب دائمی هم کافی است یک فایل تنظیمات mount کنید ([README](https://github.com/kafbat/kafka-ui#persistent-installation)). پایگاه داده‌ای هم لازم ندارد. برای لپ‌تاپ یا تیم کوچک سخت می‌شود چیزی از این راحت‌تر پیدا کرد.

Rahdar بدون PostgreSQL کار نمی‌کند، و این واقعاً هزینه دارد. کاربرها، نقش‌ها، کلیدهای API، تنظیمات، audit، تاریخچهٔ متریک‌ها و درخواست‌هایی که منتظر تأیید مانده‌اند همه آنجا هستند، و دو replica از Rahdar هم می‌توانند برای high availability از یک پایگاه داده استفاده کنند. [شروع سریع](/fa/guide/quickstart) هر دو را با Docker Compose بالا می‌آورد. اگر هیچ‌کدام از این‌ها به کارتان نمی‌آید، با Kafbat UI دردسر کمتری دارید.

## امکانات مخصوص کافکا {#kafka-depth}

Kafbat UI بخش بزرگ‌تری از ابزارهای دور و بر کافکا را پوشش می‌دهد. connectorهای Kafka Connect، ksqlDB، پلاگین serde مثل AWS Glue و Smile، و پشتیبانی خوب از سرویس‌های مدیریت‌شده و IAM ابری را دارد. Rahdar هم connectorها را مدیریت می‌کند ولی ksqlDB ندارد، و از schema registryها فقط با آن‌هایی کار می‌کند که با Confluent سازگارند.

در کار با خود کلاستر، Rahdar جلوتر است. وقتی یک ACL را عوض می‌کنید دسترسی واقعی را قبل و بعد از تغییر نشان می‌دهد، مثلاً «User:app loses READ on topic orders». تراکنش‌های معلقی (hanging transaction) را که جلوی consumerهای `read_committed` را گرفته‌اند پیدا می‌کند. انتخاب preferred leader و جابه‌جا کردن replica هم هست، که برای دومی باید throttle تعیین کنید. ثبت schema، تغییر compatibility و حذف subject پیش‌نمایش دارند و می‌شود برایشان تأیید نفر دوم گذاشت. صفحهٔ توپولوژی هم می‌گوید به کدام بروکرها وصل شده است. بیشتر این‌ها در [راهنمای کافکا](/fa/guide/kafka) آمده.

## وقتی با کنسول روی production تغییر می‌دهید {#safety-when-people-change-production}

بیشترین فرق این دو همین‌جاست.

در Kafbat UI با RBAC تعیین می‌کنید چه کسی اجازهٔ چه کاری دارد و کارها در audit log می‌مانند. پس معلوم است این شخص می‌تواند آفست را ریست کند یا نه.

Rahdar یک قدم جلوتر می‌رود: همان آدم قبل از ریست باید ببیند دقیقاً چه اتفاقی می‌افتد، و اگر بعد از دیدنش وضعیت عوض شد، ریست انجام نشود. هر کاری که چیزی را پاک یا جابه‌جا می‌کند اول پیش‌نمایش دارد. در [ریست آفست](/fa/blog/2026-12-reset-kafka-consumer-group-offsets-safely) برای هر پارتیشن آفست فعلی و مقصد را می‌بینید، با تعداد رکوردهایی که رد می‌شوند یا دوباره خوانده می‌شوند. در [حذف تاپیک](/fa/blog/2026-12-delete-kafka-topic-safely) گروه‌هایی که هنوز آفست دارند با اسم می‌آیند و تعداد رکوردهایی که از دست می‌رود تخمین زده می‌شود.

بعد فقط با etag همان پیش‌نمایش می‌شود اجرایش کرد. اگر در این فاصله عضوی به گروه اضافه شده یا تاپیک دوباره ساخته شده باشد، درخواست رد می‌شود. تعداد روی خود دکمه نوشته شده و باید آن را فشار بدهید و نگه دارید. اگر approval gate روشن باشد، اجرا منتظر تأیید نفر دوم می‌ماند.

![صفحهٔ یک consumer group کافکا: نوع، وضعیت، اعضا، و همهٔ پارتیشن‌ها با lag، آفست commit شده و آخرین آفست، از کندترین به بعد](/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar/kafka-group-light.webp)

دربارهٔ عددها هم همین‌قدر سخت‌گیریم. اگر حساب نتوانسته باشد همهٔ پارتیشن‌ها را بخواند، جمع lag به شکل «≈ 12 400» با دلیلش می‌آید. عددی هم که خوانده نشده **Unavailable** است و هیچ‌وقت 0 نوشته نمی‌شود. اینکه [چرا lag تخمینی است](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) نوشتهٔ جدایی دارد.

## MCP و دستیارهای هوش مصنوعی {#mcp-and-ai-assistants}

هر دو MCP server دارند. در Kafbat UI با `mcp.enabled` روشن می‌شود و از نوع SSE روی `/mcp/sse` است. در مستنداتش هم نوشته چطور VS Code و Claude را با `mcp-remote` وصل کنید ([مستندات MCP](https://ui.docs.kafbat.io/faq/mcp)).

در Rahdar از اول روی `/mcp` روشن است. دستیار با یک کلید API شخصی وارد می‌شود که از صاحبش دسترسی بیشتری ندارد و می‌شود آن را به چند ابزار مشخص محدود کرد. تغییر در کافکا از طریق MCP همان پیش‌نمایش، etag، `confirm` و تأییدی را می‌خواهد که در رابط وب هست. هر درخواست، حتی خواندن، به اسم خود شخص و با اسم کلید در audit می‌ماند. تنظیمات آماده برای Claude Code، Claude Desktop و Cursor در [نوشتهٔ MCP](/fa/blog/2026-12-kafka-mcp-server-for-claude-and-cursor) هست.

## وقتی فقط کافکا ندارید {#more-than-one-broker}

اگر کافکا تنها بروکرتان است این بخش به کارتان نمی‌آید. اگر نیست، احتمالاً همین یک مورد تکلیف انتخاب را روشن می‌کند.

Rahdar کلاسترهای کافکا، RabbitMQ و Artemis را یک جا نشان می‌دهد و سلامت همه را با یک معیار می‌سنجد. subscriptionها، destinationها، مرور پیام، purge، audit و هشدارها بین همه مشترک است، ولی اسم‌ها همان اسم‌های خود سیستم می‌ماند. quorum queue در RabbitMQ همان quorum queue است و گروهی که یک تاپیک کافکا را می‌خواند «group on topic». کاری که سیستمی بلد نیست در صفحه‌ها نمی‌آید و در Supported features با دلیلش نوشته شده است. [مقایسهٔ کافکا، RabbitMQ و ActiveMQ](/fa/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate) بیشتر به این موضوع می‌پردازد.

## کجا Kafbat UI انتخاب بهتری است {#when-kafbat-ui-is-the-better-choice}

Kafbat UI را بردارید اگر:

- فقط کافکا دارید و یک container بدون پایگاه داده می‌خواهید؛
- از داخل رابط با ksqlDB یا AWS Glue کار می‌کنید؛
- روی MSK، Event Hubs یا کافکای مدیریت‌شدهٔ Google Cloud هستید و اتصال آماده به IAM آن‌ها را لازم دارید؛
- بیشتر آدم‌ها فقط برای نگاه کردن سراغ کنسول می‌روند.

Rahdar برای تیمی مناسب‌تر است که تغییرات production را در کنسول انجام می‌دهد و می‌خواهد قبلش پیش‌نمایش ببیند، یک نفر دیگر هم نگاهش کند و سابقه‌اش بماند. اگر قرار است دستیار هوش مصنوعی روی بروکرها کاری انجام بدهد، یا کنار کافکا RabbitMQ یا Artemis هم دارید، باز Rahdar را پیشنهاد می‌کنیم.

## هر دو را امتحان کنید {#try-both}

می‌شود یک هفته هر دو را به یک کلاستر وصل کرد و دید کدام بیشتر به کار تیم می‌آید. [شروع سریع](/fa/guide/quickstart) Rahdar چند دقیقه طول می‌کشد. اگر AKHQ هم جزو گزینه‌هایتان است، [مقایسهٔ AKHQ و Rahdar](/fa/blog/2026-12-akhq-alternative-akhq-vs-rahdar) را بخوانید.

اگر مقایسه به کارتان آمد، استار دادن در [GitHub](https://github.com/sudoitir/rahdar) کمک می‌کند بقیه هم پیدایش کنند. اگر هم جایی در حق Kafbat UI کم گذاشته‌ایم، issue باز کنید تا درستش کنیم.

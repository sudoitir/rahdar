---
title: "جایگزین رابط مدیریت RabbitMQ برای کلاسترهای واقعی"
description: "رابط مدیریت RabbitMQ کجا کافی است، کجا متوقف می‌شود، و Rahdar چطور پیش‌نمایش، تأیید، audit و یک نمای واحد روی کلاسترهای RabbitMQ، Kafka و Artemis اضافه می‌کند."
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-rabbitmq-management-ui-alternative/rabbitmq-topology-light.webp
tags:
  - rabbitmq
  - management-ui
  - comparison
  - operations
---

# جایگزین رابط مدیریت RabbitMQ برای کلاسترهای واقعی {#rabbitmq-management-ui-alternative-for-real-clusters}

هر اپراتور RabbitMQ پورت 15672 را می‌شناسد. پلاگین مدیریت همراه RabbitMQ می‌آید، با یک `rabbitmq-plugins enable` فعال می‌شود، و اجازه می‌دهد از مرورگر صف بسازید، نرخ پیام‌ها را ببینید و کاربران، policyها و permissionها را مدیریت کنید. برای یک ماشین توسعه همین کافی است.

بخش جالب، چیزی است که مستندات خود RabbitMQ دربارهٔ آن می‌گوید. [راهنمای پلاگین مدیریت](https://www.rabbitmq.com/docs/management) محدودیت‌هایش را صریح فهرست می‌کند: سیستم پایش با سیستمی که پایش می‌شود در هم تنیده است، مقداری سربار دارد، فقط دادهٔ اخیر را نگه می‌دارد («think hours, not days or months»)، رابط کاربری ساده‌ای دارد، و طراحی‌اش سادگی استفاده را بر بیشترین دسترس‌پذیری مقدم می‌دارد. برای پایش production، همان صفحه Prometheus و Grafana را توصیه می‌کند.

این نوشته دربارهٔ نیمهٔ دیگر کار است: گرداندن کلاستر. ساختن و حذف کردن چیزها، تغییر policyها و permissionها، purge کردن صف‌ها، وقتی بیش از یک نفر و بیش از یک کلاستر در کار است. اینجاست که Rahdar، کنسول متن‌باز برای RabbitMQ، Kafka و ActiveMQ Artemis، جور دیگری کار می‌کند. سازندهٔ Rahdar ما هستیم، پس بخش آخر صریحاً می‌گوید کجا رابط داخلی انتخاب بهتری است.

**خلاصه**

- پلاگین مدیریت را نگه دارید: Rahdar از راه HTTP API همین پلاگین با RabbitMQ حرف می‌زند، پس در هر حال لازم است.
- وقتی تغییرها به پیش‌نمایش، تأیید با نگه داشتن دکمه، تأییدکنندهٔ دوم و audit نیاز دارند، یا چند کلاستر دارید، یا RabbitMQ کنار Kafka یا Artemis است، Rahdar را اضافه کنید.
- برای metricهای بلندمدت، همان‌طور که RabbitMQ توصیه می‌کند، Prometheus و Grafana را نگه دارید. Rahdar یک کنسول عملیاتی است، نه پایگاه دادهٔ سری زمانی.

## مقایسه {#the-comparison}

| | رابط مدیریت RabbitMQ | Rahdar |
| --- | --- | --- |
| نصب | پلاگین همراه، که روی هر node فعال می‌شود | یک container به‌علاوهٔ PostgreSQL ([شروع سریع](/fa/guide/quickstart)) |
| دامنه | همان کلاستری که باز کرده‌اید | همهٔ کلاسترهای ثبت‌شدهٔ RabbitMQ، Kafka و Artemis در یک estate |
| دسترسی | تگ‌های مجوز (`management`، `policymaker`، `monitoring`، `administrator`) یا scopeهای OAuth 2 | نقش‌ها در سطح سراسری، محیط و کلاستر، کاربران محلی با عامل دوم، OIDC SSO، کلید API ([تیم‌ها و مجوزها](/fa/guide/teams-and-permissions)) |
| تغییر policy | با ذخیره اعمال می‌شود | پیش‌نمایش صف‌ها و exchangeهایی را که الگو می‌گیرد فهرست می‌کند، و آن‌هایی را که policy با اولویت بالاتر از پیش برده |
| تغییر permission | با ذخیره اعمال می‌شود | پیش‌نمایش حقوق کاربر را پیش و پس از تغییر نشان می‌دهد |
| حذف virtual host | با تأیید اعمال می‌شود | پیش‌نمایش همهٔ صف‌ها و exchangeهایی را که می‌روند نام می‌برد، تأیید با نگه داشتن دکمه، و تأیید نفر دوم هر جا دروازه روشن باشد |
| purge یا حذف صف | با تأیید اعمال می‌شود | پیش‌نمایش پیام‌های از دست‌رفته، consumerهای قطع‌شده و bindingهای حذف‌شده، تأیید با نگه داشتن دکمه |
| Audit | یک لاگ دسترسی HTTP، به‌طور پیش‌فرض خاموش، که با `management.http_log_dir` روشن می‌شود | هر فراخوانی تغییردهنده، پیش از فراخوانی broker نوشته و با نتیجه کامل می‌شود |
| Topology | فهرست nodeها و جزئیات | گرافی از nodeها با alarmها و partitionها، و shovelها و لینک‌های federation که تا brokerهای مقصد کشیده شده‌اند |
| دستیارهای هوش مصنوعی | بخشی از پلاگین نیست | سرور MCP: تنظیمات خود RabbitMQ (virtual hostها، bindingها، policyها، permissionها، shovelها) فقط‌خواندنی‌اند؛ ابزارهای مشترک streamها را مرور می‌کنند، پیام می‌فرستند، purge می‌کنند و صف و exchange می‌سازند یا حذف می‌کنند، با همان dry run و تأییدها ([راهنمای MCP](/fa/guide/mcp)) |

ردیف‌های نصب، دسترسی و audit برای رابط مدیریت از [راهنمای پلاگین مدیریت](https://www.rabbitmq.com/docs/management) آمده‌اند؛ ردیف‌های Rahdar از [راهنمای RabbitMQ](/fa/guide/rabbitmq).

## پیش‌نمایش برای تغییرهایی که درد دارند {#previews-for-the-changes-that-hurt}

تغییرهایی که حادثه‌های RabbitMQ را می‌سازند به ندرت عجیب‌اند. policyای که الگویش بیش از آنچه قرار بوده صف می‌گیرد. ویرایش یک permission که بی‌صدا `write` را از یک service account می‌گیرد. virtual hostی که چون «خالی به نظر می‌رسید» حذف شد.

Rahdar پیش از فرستادن هر چیزی، هر کدام از این‌ها را با کلمات پیش‌نمایش می‌کند:

- **Policyها.** پیش‌نمایش صف‌ها و exchangeهایی را که الگو همین حالا می‌گیرد فهرست می‌کند، همان‌طور که Rahdar روی فهرست‌ها تطبیقشان می‌دهد، و آن‌هایی را که یک policy با اولویت بالاتر از پیش برده علامت می‌زند. operator policy کنارشان نشان داده و علامت زده می‌شود.
- **Permissionها.** تنظیم یا پاک کردن الگوهای configure، write و read یک کاربر، حقوق او را پیش و پس از تغییر نشان می‌دهد.
- **Virtual hostها.** حذف یکی از آن‌ها همهٔ صف‌ها، exchangeها و پیام‌های داخلش را نابود می‌کند، و پیش‌نمایش نامشان را می‌برد. حذف با فشار دادن و نگه داشتن دکمه تأیید می‌شود، هر جا دروازه روشن باشد برای تأیید نگه داشته می‌شود، و روی همان وضعیتی اجرا می‌شود که پیش‌نمایش خوانده است. اگر در این فاصله چیزی عوض شده باشد، به عنوان کهنه رد می‌شود و دوباره پیش‌نمایش می‌گیرید.
- **صف‌ها و exchangeها.** حذف و purge هزینه‌شان را می‌گویند: پیام‌های از دست‌رفته، consumerهای قطع‌شده، bindingهای حذف‌شده. purge پیام‌های تأییدنشده را نگه می‌دارد.

یک هشدار صادقانه، که خود دیالوگ تأیید هم تکرارش می‌کند: RabbitMQ به یک منبع شناسهٔ نسخه (incarnation) نمی‌دهد. اگر صفی پیش از اجرای تغییر شما حذف و با همان پیکربندی دوباره اعلان شود، تغییر روی صف جدید اعمال می‌شود. Rahdar پیش‌نمایش‌هایش را به پیکربندی گره می‌زند، همین را می‌گوید، و بیش از آنچه broker اجازه می‌دهد کاری از دستش برنمی‌آید.

## چرا Rahdar صف classic شما را نمی‌خواند {#why-rahdar-will-not-read-your-classic-queue}

رایج‌ترین درخواستی که می‌شنویم این است: «فقط پیام‌های این صف را نشانم بده». برای یک **stream**، Rahdar این کار را می‌کند: از یک offset می‌خواند و چیزی را برنمی‌دارد. برای یک **صف classic یا quorum**، با ذکر دلیل در صفحه، رد می‌کند. RabbitMQ فقط می‌تواند پیام‌های یک صف را به یک consumer بدهد، و برداشتن آن‌ها برای نگاه کردن، پرچم‌های redelivery، شمار تحویل و ترتیب را برای برنامه‌هایی که واقعاً آن صف را مصرف می‌کنند عوض می‌کند. Send و Purge در دسترس می‌مانند. اگر لازم است ببینید چه چیزی گیر کرده، یک policy برای dead-letter که به یک stream می‌فرستد طراحی امن‌تری است، و دربارهٔ [صف‌های dead letter در RabbitMQ، Kafka و Artemis](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis) نوشته‌ایم.

## پیام‌هایی که به هیچ‌جا نرسیدند {#messages-that-went-nowhere}

اگر با routing keyای به یک exchange پیام بفرستید که هیچ bindingی با آن جور نیست، RabbitMQ پیام را دور می‌اندازد. Rahdar از راه [OpenBroker](/fa/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis) با `mandatory` و publisher confirm می‌فرستد، و وقتی پیام به هیچ صفی نرسد همین را می‌گوید: «No queue received the message: the exchange has no binding that matches routing key 'k'. Nothing was stored.» دیالوگ به bindingهای همان exchange لینک می‌دهد.

## یک نما روی همهٔ کلاسترها {#one-view-across-clusters}

رابط مدیریت برای هر کلاستر جداست: یک تب مرورگر برای هر کلاستر و یک دسته اعتبارنامه برای هر کدام. Rahdar هر کلاستر را یک بار، با نامی که nodeهایش گزارش می‌کنند، ثبت می‌کند و هر URL مدیریت و endpoint AMQP را جداگانه بررسی می‌کند؛ پس «15672 روی rabbit-2 رد شد» حتی وقتی rabbit-1 جواب داده دیده می‌شود. سلامت روی یک مقیاس سنجیده می‌شود: partition، alarm حافظه یا دیسک (که همهٔ publisherها را متوقف می‌کند) یا quorum queueی که اکثریتش را از دست داده بحرانی است؛ node متوقف یا quorum queue با replica ناکافی، وضعیت تنزل‌یافته است. اگر Kafka یا Artemis هم دارید، آن کلاسترها در همان estate می‌نشینند.

![topology یک کلاستر سه‌nodeی RabbitMQ در Rahdar: وضعیت، حافظه، دیسک آزاد و file descriptorهای هر node، nodeهای در alarm، partitionها، shovelها و لینک‌های federation، و پنل جزئیات یک node](/blog/2026-12-rabbitmq-management-ui-alternative/rabbitmq-topology-light.webp)

بیشتر در [مقایسهٔ Kafka، RabbitMQ و Artemis](/fa/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate).

## شروع کار {#getting-started}

Rahdar به پلاگین `rabbitmq_management` و یک حساب نیاز دارد. برای نگاهی فقط‌خواندنی، تگ `monitoring` و یک permission روی هر virtual host به آن بدهید. فقط با تگ، RabbitMQ فهرست صف‌ها و exchangeها را خالی برمی‌گرداند و خطایی هم نمی‌دهد. `'^$'` با هیچ نامی جور نیست؛ پس حساب آنچه را هست می‌بیند ولی اجازهٔ خواندن، نوشتن یا configure هیچ‌کدام را ندارد:

~~~bash
rabbitmqctl add_user rahdar '<a long password>'
rabbitmqctl set_user_tags rahdar monitoring
rabbitmqctl set_permissions -p / rahdar '^$' '^$' '^$'
~~~

خط آخر را برای هر virtual host تکرار کنید. اگر یکی جا بماند، Rahdar نام آن و دستور لازم را روی فهرست‌هایی که آن را کم دارند می‌گوید ([آنچه حساب نمی‌بیند](/fa/guide/rabbitmq#what-the-account-cannot-see)).

بعد Rahdar را از [شروع سریع](/fa/guide/quickstart) اجرا کنید و در **Clusters → Register cluster** گزینهٔ RabbitMQ را انتخاب کنید. اگر می‌خواهید streamها را مرور کنید و پیام بفرستید، endpointهای AMQP را هم بدهید؛ بدون آن‌ها کلاستر مدیریت می‌شود ولی مسیر داده ندارد. پلاگین‌های اختیاری (event exchange، shovel، federation، stream) هر کدام یک نما را باز می‌کنند، و بررسی ثبت نام هر کدام را که نیست می‌گوید.

## کجا رابط مدیریت انتخاب بهتری است {#when-the-management-ui-is-the-better-choice}

- یک کلاستر، چند نفر، و تغییرهایی که هر کس کشیک است انجام می‌دهد: پلاگین از قبل آنجاست و اجرایش هزینه‌ای ندارد.
- کاربران، export و import تعریف‌ها، feature flagها یا تنظیمات دیگر سطح broker را مدیریت می‌کنید که Rahdar پوشش نمی‌دهد. Rahdar کاربران را با تگ‌هایشان فهرست می‌کند؛ آن‌ها را نمی‌سازد.

Rahdar وقتی جایش را باز می‌کند که چند نفر چند کلاستر را تغییر می‌دهند، تغییری به پیش‌نمایش و تأییدکنندهٔ دوم نیاز دارد، و بعداً کسی می‌پرسد چه کسی چه کرد.

Rahdar متن‌باز (Apache-2.0) است. آن را از [شروع سریع](/fa/guide/quickstart) اجرا کنید، و اگر این نوشته به کارتان آمد، یک ستاره در [GitHub](https://github.com/sudoitir/rahdar) به اپراتورهای دیگر کمک می‌کند پیدایش کنند.

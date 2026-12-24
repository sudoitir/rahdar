---
title: "جایگزین پنل مدیریت RabbitMQ (Management UI) برای production"
description: "پنل مدیریت RabbitMQ برای چه کارهایی کافی است، کجا کم می‌آورد، و Rahdar چطور پیش‌نمایش تغییرات، تأیید نفر دوم، audit و دیدن چند کلاستر کنار هم را اضافه می‌کند."
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-rabbitmq-management-ui-alternative/rabbitmq-topology-light.webp
tags:
  - rabbitmq
  - management-ui
  - comparison
  - operations
---

# جایگزین پنل مدیریت RabbitMQ (Management UI) برای production {#rabbitmq-management-ui-alternative-for-real-clusters}

هر کس با RabbitMQ کار کرده پورت 15672 را می‌شناسد. پلاگین management همراه خود RabbitMQ می‌آید و با یک `rabbitmq-plugins enable` روشن می‌شود. بعد از آن می‌شود از مرورگر صف ساخت، نرخ پیام‌ها را دید و کاربر و policy و permission را مدیریت کرد. روی سیستم توسعه چیز بیشتری لازم ندارید.

خود RabbitMQ هم محدودیت‌های این پنل را پنهان نکرده است. در [راهنمای پلاگین management](https://www.rabbitmq.com/docs/management) نوشته که مانیتورینگش به همان سیستمی گره خورده که مانیتور می‌شود، کمی سربار دارد، فقط داده‌های اخیر را نگه می‌دارد («think hours, not days or months»)، رابط کاربری‌اش ساده است و موقع طراحی، سادگی کار را به بالاترین حد دسترس‌پذیری ترجیح داده‌اند. همان صفحه برای مانیتورینگ production استفاده از Prometheus و Grafana را توصیه می‌کند.

ولی مانیتورینگ فقط بخشی از کار است. اینجا سراغ کارهای روزمرهٔ خود کلاستر می‌رویم، یعنی وقتی چند نفر روی چند کلاستر صف می‌سازند و حذف می‌کنند، policy و permission عوض می‌کنند یا صفی را purge می‌کنند. ما Rahdar را برای همین می‌سازیم، یک کنسول متن‌باز برای RabbitMQ، کافکا و ActiveMQ Artemis. چون سازنده‌اش خودمان هستیم، آخر نوشته صریح گفته‌ایم کجا همان پنل خود RabbitMQ بهتر است.

**خلاصه**

- پلاگین management را خاموش نکنید. Rahdar از طریق HTTP API همین پلاگین با RabbitMQ حرف می‌زند و بدون آن کار نمی‌کند.
- Rahdar وقتی به کار می‌آید که بخواهید تغییرات پیش‌نمایش داشته باشند، با نگه داشتن دکمه تأیید شوند، نفر دومی هم تأییدشان کند و در audit بمانند. یا وقتی چند کلاستر دارید، یا کنار RabbitMQ کافکا یا Artemis هم هست.
- برای متریک‌های بلندمدت همان Prometheus و Grafana را نگه دارید که RabbitMQ توصیه می‌کند. Rahdar کنسول عملیات است و جای پایگاه دادهٔ سری زمانی را نمی‌گیرد.

## مقایسهٔ Management UI و Rahdar {#the-comparison}

| | RabbitMQ Management UI | Rahdar |
| --- | --- | --- |
| نصب | پلاگین همراه RabbitMQ، روی هر نود جدا فعال می‌شود | یک container به اضافهٔ PostgreSQL ([شروع سریع](/fa/guide/quickstart)) |
| چه چیزی را می‌بینید | کلاستری که باز کرده‌اید | همهٔ کلاسترهای RabbitMQ، کافکا و Artemis که ثبت شده‌اند، یک جا |
| دسترسی | تگ‌ها (`management`، `policymaker`، `monitoring`، `administrator`) یا scopeهای OAuth 2 | نقش در سطح کل، محیط و کلاستر، کاربر محلی با عامل دوم، OIDC SSO، کلید API ([تیم‌ها و مجوزها](/fa/guide/teams-and-permissions)) |
| تغییر policy | با ذخیره اعمال می‌شود | پیش‌نمایش می‌گوید الگو به کدام صف‌ها و exchangeها می‌خورد و روی کدام‌ها policy دیگری با اولویت بالاتر برنده است |
| تغییر permission | با ذخیره اعمال می‌شود | پیش‌نمایش حقوق کاربر را قبل و بعد از تغییر نشان می‌دهد |
| حذف virtual host | با تأیید اعمال می‌شود | پیش‌نمایش اسم همهٔ صف‌ها و exchangeهایی که حذف می‌شوند را می‌آورد؛ باید دکمه را نگه دارید، و اگر approval gate روشن باشد نفر دوم هم باید تأیید کند |
| purge یا حذف صف | با تأیید اعمال می‌شود | پیش‌نمایش پیام‌هایی که از دست می‌روند، consumerهایی که قطع می‌شوند و bindingهایی که حذف می‌شوند، و بعد نگه داشتن دکمه |
| audit | یک لاگ دسترسی HTTP که پیش‌فرض خاموش است و با `management.http_log_dir` روشن می‌شود | هر درخواستی که چیزی را تغییر بدهد، قبل از رفتن به بروکر ثبت می‌شود و نتیجه بعداً به آن اضافه می‌شود |
| توپولوژی | فهرست نودها و جزئیاتشان | گراف نودها با آلارم‌ها و partitionها، و shovelها و لینک‌های federation تا بروکری که به آن می‌رسند |
| دستیار هوش مصنوعی | در پلاگین نیست | MCP server: تنظیمات خاص RabbitMQ (virtual host، binding، policy، permission، shovel) فقط خواندنی است؛ ابزارهای مشترک stream را مرور می‌کنند، پیام می‌فرستند، purge می‌کنند و صف و exchange می‌سازند یا حذف می‌کنند، با همان dry run و تأییدها ([راهنمای MCP](/fa/guide/mcp)) |

آنچه دربارهٔ نصب، دسترسی و audit در Management UI نوشته‌ایم از [راهنمای پلاگین management](https://www.rabbitmq.com/docs/management) است و ستون Rahdar از [راهنمای RabbitMQ](/fa/guide/rabbitmq).

## تغییرهایی که بهتر است اول پیش‌نمایششان را ببینید {#previews-for-the-changes-that-hurt}

دردسرهای RabbitMQ معمولاً از یک کار ساده شروع می‌شوند. الگوی یک policy به صف‌هایی هم می‌خورد که کسی حواسش به آن‌ها نبوده، یا موقع ویرایش permission یک سرویس `write` از قلم می‌افتد. گاهی هم یک virtual host را حذف کرده‌اند چون «خالی به نظر می‌رسید».

Rahdar قبل از اینکه چیزی به بروکر بفرستد می‌نویسد چه اتفاقی می‌افتد:

- **policy.** صف‌ها و exchangeهایی را می‌بینید که الگو همین الان به آن‌ها می‌خورد. این تطبیق را Rahdar از روی فهرست‌ها انجام می‌دهد. جایی که policy دیگری با اولویت بالاتر برنده است علامت خورده، و اگر operator policy داشته باشید آن هم با علامت خودش کنارشان می‌آید.
- **permission.** الگوهای configure، write و read کاربر را که عوض یا پاک کنید، حقوقش را قبل و بعد از تغییر می‌بینید.
- **virtual host.** با حذف آن همهٔ صف‌ها، exchangeها و پیام‌های داخلش هم از بین می‌روند و پیش‌نمایش اسمشان را می‌آورد. برای تأیید باید دکمه را فشار بدهید و نگه دارید، و اگر approval gate روشن باشد حذف منتظر نفر دوم می‌ماند. اگر از زمان پیش‌نمایش چیزی عوض شده باشد حذف رد می‌شود و باید دوباره پیش‌نمایش بگیرید.
- **صف و exchange.** قبل از حذف یا purge می‌بینید چند پیام از دست می‌رود، چه consumerهایی قطع می‌شوند و چه bindingهایی حذف می‌شوند. purge به پیام‌های ack نشده دست نمی‌زند.

یک محدودیت هم هست که در خود پنجرهٔ تأیید نوشته‌ایم. RabbitMQ برای صف یا exchange شناسه‌ای ندارد که با حذف و ساخت دوباره عوض شود. پس اگر بین پیش‌نمایش و اجرا کسی صف را حذف کند و با همان تنظیمات دوباره بسازد، تغییر شما روی صف جدید اعمال می‌شود. Rahdar پیش‌نمایش را به تنظیمات گره می‌زند و با چیزی که RabbitMQ در اختیارش می‌گذارد بیشتر از این نمی‌تواند.

## چرا Rahdar پیام‌های classic queue را نشان نمی‌دهد {#why-rahdar-will-not-read-your-classic-queue}

بیشتر از هر چیز از ما می‌خواهند پیام‌های داخل یک صف را نشان بدهیم. برای **stream** این کار را می‌کنیم، چون از یک آفست خوانده می‌شود و چیزی از آن کم نمی‌شود. برای **classic queue و quorum queue** نه، و دلیلش هم در خود صفحهٔ صف نوشته شده است.

RabbitMQ پیام‌های صف را فقط به consumer می‌دهد. اگر برای نگاه کردن برشان داریم، علامت redelivery و تعداد تحویل و ترتیب پیام‌ها برای برنامه‌ای که واقعاً از آن صف می‌خواند عوض می‌شود. Send و Purge سر جایشان هستند. اگر می‌خواهید ببینید چه پیام‌هایی گیر کرده‌اند، راه امن‌ترش این است که با یک policy پیام‌های dead letter را به یک stream بفرستید. در [نوشتهٔ dead letter queue](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis) این موضوع را برای RabbitMQ، کافکا و Artemis توضیح داده‌ایم.

## پیام‌هایی که به هیچ صفی نمی‌رسند {#messages-that-went-nowhere}

پیامی به یک exchange می‌فرستید و routing key آن با هیچ‌کدام از bindingها جور نیست. RabbitMQ پیام را دور می‌ریزد. Rahdar پیام را از طریق [OpenBroker](/fa/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis) با `mandatory` و publisher confirm می‌فرستد و اگر هیچ صفی آن را نگرفته باشد این پیام را می‌بینید: «No queue received the message: the exchange has no binding that matches routing key 'k'. Nothing was stored.» از همان پنجره هم می‌شود به bindingهای آن exchange رفت.

## چند کلاستر کنار هم {#one-view-across-clusters}

با Management UI برای هر کلاستر یک تب باز می‌کنید و با نام کاربری و رمز همان کلاستر وارد می‌شوید. در Rahdar هر کلاستر یک بار ثبت می‌شود، با همان اسمی که نودهایش گزارش می‌دهند. آدرس‌های management و AMQP هم یکی‌یکی چک می‌شوند، پس اگر rabbit-2 روی 15672 اتصال را رد کند آن را می‌بینید، حتی وقتی rabbit-1 جواب داده است.

سلامت همهٔ کلاسترها با یک معیار سنجیده می‌شود. network partition، آلارم حافظه یا دیسک (که همهٔ publisherها را متوقف می‌کند) و quorum queueی که اکثریتش را از دست داده critical حساب می‌شوند. نودی که خاموش است یا quorum queueی که replica کم دارد degraded است. کلاسترهای کافکا و Artemis هم اگر داشته باشید همان‌جا هستند.

![توپولوژی یک کلاستر سه‌نودی RabbitMQ در Rahdar: وضعیت، حافظه، دیسک آزاد و file descriptorهای هر نود، نودهایی که آلارم دارند، partitionها، shovelها و لینک‌های federation، و جزئیات یکی از نودها](/blog/2026-12-rabbitmq-management-ui-alternative/rabbitmq-topology-light.webp)

اگر چند نوع بروکر دارید، [مقایسهٔ کافکا، RabbitMQ و ActiveMQ](/fa/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate) را هم ببینید.

## وصل کردن RabbitMQ به Rahdar {#getting-started}

پلاگین `rabbitmq_management` باید روشن باشد و Rahdar یک حساب می‌خواهد. اگر فعلاً فقط می‌خواهید نگاه کنید، تگ `monitoring` را به حساب بدهید و روی هر virtual host هم یک permission. تگ تنها کافی نیست، چون RabbitMQ بدون هیچ خطایی فهرست صف‌ها و exchangeها را خالی برمی‌گرداند. الگوی `'^$'` به هیچ اسمی نمی‌خورد. حساب با آن می‌بیند چه چیزهایی هست، ولی نمی‌تواند هیچ‌کدام را بخواند، در آن بنویسد یا تنظیمش را عوض کند:

~~~bash
rabbitmqctl add_user rahdar '<a long password>'
rabbitmqctl set_user_tags rahdar monitoring
rabbitmqctl set_permissions -p / rahdar '^$' '^$' '^$'
~~~

خط آخر را برای هر virtual host تکرار کنید. اگر یکی جا بماند، Rahdar در همان فهرست‌هایی که ناقص شده‌اند اسم آن virtual host و دستور لازم را می‌نویسد ([چیزهایی که حساب نمی‌بیند](/fa/guide/rabbitmq#what-the-account-cannot-see)).

بعد Rahdar را با [شروع سریع](/fa/guide/quickstart) بالا بیاورید و در **Clusters → Register cluster** گزینهٔ RabbitMQ را انتخاب کنید. اگر می‌خواهید stream مرور کنید یا پیام بفرستید آدرس‌های AMQP را هم بدهید؛ بدون آن‌ها فقط مدیریت کلاستر را دارید. پلاگین‌های event exchange، shovel، federation و stream اختیاری‌اند و هر کدام یکی از صفحه‌ها را فعال می‌کند. موقع ثبت کلاستر می‌بینید کدامشان نصب نیست.

## کجا همان Management UI بهتر است {#when-the-management-ui-is-the-better-choice}

- یک کلاستر دارید و چند نفر، و هر کس on-call باشد خودش تغییر را می‌دهد. پلاگین همین الان نصب است و هزینه‌ای هم ندارد.
- کارتان با ساختن کاربر، export و import کردن definitionها، feature flagها یا تنظیمات دیگری در سطح بروکر است که Rahdar ندارد. Rahdar کاربرها و تگ‌هایشان را فهرست می‌کند ولی کاربر نمی‌سازد.

اگر چند نفر روی چند کلاستر تغییر می‌دهند، بعضی تغییرها را باید کس دیگری هم ببیند، و گاهی چند هفته بعد می‌پرسند این کار را چه کسی کرده، Rahdar به کارتان می‌آید.

Rahdar متن‌باز است (Apache-2.0) و با [شروع سریع](/fa/guide/quickstart) بالا می‌آید. اگر این نوشته به دردتان خورد، استار دادن در [GitHub](https://github.com/sudoitir/rahdar) کمک می‌کند بقیه هم راحت‌تر پیدایش کنند.

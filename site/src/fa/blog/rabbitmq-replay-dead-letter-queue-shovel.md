---
title: "برگرداندن پیام‌های Dead Letter Queue در RabbitMQ با shovel"
description: "پیام‌های dead letter queue را در RabbitMQ با shovel چطور به صف اصلی برگردانیم، و اگر بروکر وسط کار بیفتد هر ack-mode چند پیام گم یا تکراری می‌کند."
date: 2027-01-07
author: Mahdi Amirabdollahi
tags:
  - dead-letter-queue
  - rabbitmq
  - shovel
  - operations
image: /blog/rabbitmq-replay-dead-letter-queue-shovel/killed-mid-run.webp
---

# برگرداندن پیام‌های Dead Letter Queue در RabbitMQ با shovel {#replay-a-rabbitmq-dead-letter-queue-with-shovel}

مشکل consumer را حل کرده‌اید و حالا چند هزار پیام در dead letter queue مانده که باید به صف اصلی برگردد. در RabbitMQ یک dynamic shovel با `"src-delete-after": "queue-length"` همین کار را می‌کند: هر چه موقع شروع در صف باشد می‌برد و بعد خودش را پاک می‌کند. به `ack-mode` هم دست نزنید تا روی پیش‌فرضش، `on-confirm`، بماند. پنج بار با ۱۰۰٬۰۰۰ پیام وسط کار بروکر را kill کردم. هیچ پیامی گم نشد و هر بار بین ۳۷۹ تا ۷۳۱ پیام دو بار رسید. با `no-ack` همین اتفاق بین ۲۲٬۳۶۲ تا ۵۰٬۵۵۸ پیام را از بین برد.

البته پیش‌فرض هم همه‌جا امن نیست. وقتی صف مقصد پر بود یا routing key را اشتباه نوشته بودم، بدون اینکه چیزی از کار بیفتد پیام گم شد.

این‌ها را ۲۴ دسامبر ۲۰۲۶ با ایمیج `rabbitmq:4.4.0-management` روی بروکر تک‌نود اجرا کردم و صف‌ها quorum بودند، مگر جایی که گفته باشم. هر پیام id خودش را داشت و آخر کار idها را در هر دو صف شمردم.

## اجرای replay {#the-replay}

صف `orders` یک policy دارد که پیام‌های reject‌شده را به exchange با نام `shop.dlx` می‌فرستد و `orders.dlq` هم به همان وصل است. برای برگرداندنشان:

```bash
rabbitmq-plugins enable rabbitmq_shovel rabbitmq_shovel_management

rabbitmqctl set_parameter shovel replay-orders '{
  "src-protocol": "amqp091", "src-uri": "amqp://", "src-queue": "orders.dlq",
  "dest-protocol": "amqp091", "dest-uri": "amqp://", "dest-queue": "orders",
  "ack-mode": "on-confirm", "src-delete-after": "queue-length"
}'

rabbitmqctl shovel_status --formatter=json
```

این وضعیت shovel وسط کار روی صفی با ۲۰۰٬۰۰۰ پیام است، کمی کوتاه‌شده:

```text
"name":"replay-orders","state":"running","source_queue":"orders.dlq","destination_queue":"orders","remaining":136838,"remaining_unacked":136780,"forwarded":63220
```

کارش که تمام شود دیگر نه در `shovel_status` هست و نه در `list_parameters`. فرم **Move messages** در صفحهٔ هر صف در management UI هم همین shovel را با `on-confirm` و `queue-length` می‌سازد.

بار اول بهتر است به جای `"queue-length"` یک عدد بگذارید. با `"src-delete-after": 10` از ۱٬۰۰۰ پیام من ده تا رفت و ۹۹۰ تا ماند. عدد را با `no-ack` نمی‌شود گذاشت و بروکر قبولش نمی‌کند.

## اگر بروکر وسط کار بیفتد {#killed-halfway}

صبر کردم ۳۰ درصد پیام‌ها برسد، بروکر را با `docker kill` انداختم و دوباره روشن کردم. تعریف shovel روی بروکر می‌ماند، برای همین خودش دوباره وصل شد و ادامه داد.

![تعداد پیام‌های گم‌شده و تکراری در پنج اجرا برای هر ack-mode. on-confirm هر بار 0 پیام گم کرد و 379 تا 731 پیام دو بار رسید. on-publish در یک اجرا 578 پیام گم کرد و تا 766 پیام رسیده را در dead letter queue جا گذاشت. no-ack بین 22,362 تا 50,558 پیام گم کرد](/blog/rabbitmq-replay-dead-letter-queue-shovel/killed-mid-run.webp)

- **`on-confirm`** اول منتظر تأیید مقصد می‌ماند و بعد پیام را از dead letter queue برمی‌دارد. اگر بروکر بین این دو بیفتد، از آن پیام دو نسخه دارید. shovel به‌صورت پیش‌فرض حداکثر ۱٬۰۰۰ پیام در راه دارد (`src-prefetch-count`) و تکراری‌ها هم از همین کمتر بود. روی صف classic دو بار از این بیشتر شد، یک بار ۱٬۴۷۵ و یک بار ۲٬۷۹۲.
- **`on-publish`** همین که پیام را فرستاد ack می‌کند، پس هم ممکن است گم کند هم تکراری بفرستد. در یکی از این پنج بار ۵۷۸ پیام گم شد. یک بار ششم هم اجرا کردم که ۱۹۳ تا گم کرد.
- **`no-ack`** سقف prefetch ندارد. بروکر صف را پشت سر هم برای shovel می‌فرستد و فراموشش می‌کند، پس هر چه هنوز در حافظهٔ shovel بود با افتادن بروکر از بین رفت.

بعداً بخشی از این‌ها را روی یک بروکر تازه تکرار کردم. `on-confirm` در سه اجرا باز هم چیزی گم نکرد و `no-ack` یک بار ۱۴٬۵۰۸ و یک بار ۴۴٬۸۵۴ پیام گم کرد.

`on-publish` بدون افتادن بروکر هم ایراد دارد. شانزده بار با ۱٬۰۰۰ پیام اجرایش کردم و کاری به کارش نداشتم. پانزده بار وقتی shovel خودش را پاک کرد، ۹۱ تا ۱۶۸ پیام با اینکه به مقصد رسیده بودند هنوز در dead letter queue هم بودند. اگر دوباره اجرایش کنید این‌ها دو بار می‌روند.

## افتادن مقصد یا لغو وسط کار {#target-down-or-cancelled}

این بار مقصد را روی بروکر دوم گذاشتم و فقط همان را kill کردم. جداگانه هم وسط کار shovel را پاک کردم تا ببینم لغو کردن چه می‌کند. باز با ۱۰۰٬۰۰۰ پیام:

| `ack-mode` | بروکر مقصد افتاد | shovel وسط کار پاک شد |
| --- | --- | --- |
| `on-confirm` | 0 گم شد، 34 تا 68 دو بار رسید (3 اجرا) | 0 گم شد، 368 و 971 رسیده بود ولی در DLQ هم مانده بود |
| `on-publish` | 4,220 تا 13,969 گم شد (3 اجرا) | 0 گم شد، 0 و 74 رسیده بود ولی در DLQ هم مانده بود |
| `no-ack` | 68,790 گم شد (1 اجرا) | 65,724 و 69,346 گم شد |

پس اگر replay را نصفه لغو کنید و بعد دوباره راه بیندازید، تعدادی پیام دوباره فرستاده می‌شود، حتی با `on-confirm`.

برای `no-ack` با مقصد خاموش فقط یک نتیجه دارم. دوباره که امتحان کردم، بروکر مبدأ حافظه کم آورد و kill شد. سقف حافظهٔ کانتینر ۱.۵ گیگابایت بود و دنبال علتش نرفتم.

## on-confirm کجا پیام گم می‌کند {#how-on-confirm-loses-messages}

**مقصد پر است و قبول نمی‌کند.** برای `orders` مقدار `max-length` را ۱۰۰ گذاشتم با `overflow: reject-publish` و ۱٬۰۰۰ پیام را برگرداندم. نتیجه به `src-delete-after` بستگی داشت:

- با `queue-length`، پیامی که مقصد رد کرده بود هم انجام‌شده حساب شد. shovel بعد از بردن ۲۳۴ تا ۴۰۱ پیام خودش را پاک کرد و بقیه در dead letter queue ماند. چیزی گم نشد، ولی از تمام شدن shovel نمی‌شد نتیجه گرفت که پیام‌ها رفته‌اند.
- با `never` که پیش‌فرض است، بین ۲۶۴ تا ۷۵۰ پیام از ۱٬۰۰۰ تا از بین رفت. در دو اجرایی که زمانش را گرفتم کمتر از ۰٫۳ ثانیه طول کشید و وضعیت shovel هنوز `running` بود.

shovel پیام ردشده را با `basic.reject` به صف پس می‌دهد و این یک تحویل ناموفق حساب می‌شود. quorum queue [به‌صورت پیش‌فرض](https://www.rabbitmq.com/docs/quorum-queues#poison-message-handling) تا ۲۰ بار تحمل می‌کند و بعد پیام را دور می‌اندازد یا dead letter می‌کند. خود dead letter queue معمولاً dead letter exchange ندارد، پس دور می‌اندازد. وقتی روی `orders.dlq` مقدار `delivery-limit: -1` گذاشتم چیزی گم نشد. با صف‌های classic هم همین‌طور.

**پیام جایی برای رفتن ندارد.** اگر `dest-exchange` بگذارید و `dest-exchange-key` غلط تایپی داشته باشد، پیام به هیچ صفی نمی‌رسد ولی بروکر باز هم تأییدش می‌کند. دوازده بار با ۱٬۰۰۰ پیام امتحان کردم. بین ۲۰۶ تا ۱٬۰۰۰ پیام ناپدید شد و بقیه در dead letter queue ماند. shovel هم هر بار عادی تمام شد.

اشتباه در `dest-queue` دردسر کمتری دارد. shovel [همان صف را می‌سازد](https://www.rabbitmq.com/docs/shovel-dynamic)، از نوع classic و durable، و پیام‌ها را در آن می‌ریزد. اگر هم هیچ مقصدی با `dest-` ننویسید، پیام به همان exchange برمی‌گردد که از آن آمده بود، یعنی اینجا به dead letter exchange. هر ۱٬۰۰۰ پیام یک دور زد و دوباره در `orders.dlq` نشست.

## x-death بعد از replay {#x-death-after-a-replay}

یک پیام را برگرداندم، دوباره reject کردم و headerها را کنار هم گذاشتم:

```text
first death   count:1  exchange:shop  routing-keys:order.created  x-first-death-exchange:shop
after replay  count:1  exchange:""    routing-keys:orders         x-first-death-exchange:""
```

count به ۲ نرسید و بعد از سه بار replay هم ۱ ماند. پس اگر consumer شما با `count > 3` پیام را کنار می‌گذارد، برای پیام‌های برگشته هیچ‌وقت به آن نمی‌رسد. exchange و routing key اصلی هم رفته، چون `dest-queue` پیام را از default exchange می‌فرستد. اگر بعداً لازمشان دارید قبل از replay ذخیره‌شان کنید.

اگر پیام را به همان exchange اصلی بفرستید این دو درست می‌مانند. با یک تنظیم دیگر هم معلوم می‌شود هر پیام چند بار replay شده است:

```json
"dest-exchange": "shop", "dest-exchange-key": "order.created", "dest-add-forward-headers": true
```

count باز هم ۱ است، ولی هر replay یک مورد به `x-shovelled` اضافه می‌کند و بعد از دو بار، دو مورد در آن بود. فقط حواستان باشد که exchange پیام را به همهٔ صف‌هایی می‌دهد که با آن key وصل‌اند، از جمله صف‌هایی که مشکلی نداشتند.

پروتکل `local` که برای صف‌های داخل یک کلاستر است درست می‌شمارد: ۲، ۳، ۴. ولی این هم یک دام دارد. وقتی quorum queue را تازه پر کرده بودم، با `queue-length` طول صف را ۰ خواند، خودش را پاک کرد و هیچ پیامی نبرد. ده ثانیه بعد همان shovel درست کار کرد.

## اگر مشکل اصلی هنوز حل نشده باشد {#if-the-cause-is-not-fixed}

۱٬۰۰۰ پیام را برگرداندم در حالی که consumer هنوز همه را reject می‌کرد. با `queue-length` و `on-confirm` هر پیام یک بار امتحان شد و برگشت و shovel ایستاد. با `never` در ده ثانیه ۴۸٬۵۲۱ بار reject شد، یعنی همان پیام‌ها حدود ۵۰ دور چرخیدند. تا وقتی shovel را پاک نکردم هم تمام نشد.

`no-ack` با `queue-length` اینجا بدون اینکه بروکر بیفتد هم پیام گم کرد، از ۱٬۰۰۰ تا یک بار ۲۹۰ و یک بار ۶۲ پیام. shovel به تعداد خودش رسیده بود، ولی بروکر هنوز پیام‌های برگشتی را برایش می‌فرستاد و آن‌ها همان لحظهٔ ارسال ack شده بودند.

## بعد از افتادن بروکر چه چیزی را نگاه کنید {#after-a-crash}

دو چیز را انتظار نداشتم:

- **شاید shovel هنوز آنجا باشد.** در دو اجرا از پنج اجرای `on-confirm` همهٔ پیام‌ها رسیده بود ولی دو دقیقه بعد shovel هنوز تعریف شده بود. اگر بماند، dead letterهای بعدی را هم یک‌راست برمی‌گرداند. یکی از همین‌ها بعد از اینکه `orders` را برای آزمایش بعدی پاک کردم آن را دوباره ساخت، آن هم از نوع classic.
- **شاید خود dead letter queue از قبل درست نباشد.** در آزمایشی بدون shovel، بلافاصله بعد از rejectها بروکر را kill کردم. در quorum queue برای ۱۰۰٬۰۰۰ id بین ۱۰۲٬۳۹۱ تا ۱۱۷٬۴۶۴ پیام بود و صف classic هم ۱٬۶۹۶ پیام آخر را از دست داده بود. اگر یک دقیقه صبر می‌کردم و بعد kill می‌کردم هیچ‌کدام پیش نمی‌آمد. برای همین در پنج اجرای تصویر بالا پیام‌ها را مستقیم در `orders.dlq` نوشتم.

```bash
rabbitmqctl list_parameters
rabbitmqctl list_queues name messages type
rabbitmqctl clear_parameter shovel replay-orders
```

## پیشنهاد من {#what-i-would-do}

- اول consumer را درست کنید، بعد ده پیام بفرستید و ببینید واقعاً پردازش می‌شوند.
- `queue-length` را حتماً خودتان بنویسید، چون پیش‌فرض `never` است. `on-confirm` را هم عوض نکنید.
- ببینید صف مقصد جا دارد و `reject-publish` روی آن نیست.
- consumer اگر یک id را قبلاً پردازش کرده باید از آن رد شود. shovel در همهٔ آزمایش‌ها `message_id` را نگه داشت، ولی مقدارش را باید فرستندهٔ پیام گذاشته باشد.
- آخر کار تعداد پیام‌های دو صف را مقایسه کنید و مطمئن شوید shovel پاک شده است. در 4.4 با `src-delete-after-duration` می‌شود [سقف زمانی](https://www.rabbitmq.com/docs/shovel-dynamic#time-based-deletion) هم گذاشت که به‌صورت پیش‌فرض از ۶۰ ثانیه کمتر نمی‌شود و با هر اتصال دوبارهٔ shovel از نو شروع می‌شود.

همهٔ این‌ها با بروکر تک‌نود و پیام‌های کوچک بود. کلاستر با چند replica، قطع برق، shovel با AMQP 1.0 و streamها را امتحان نکرده‌ام.

## وضعیت در Rahdar {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) یک کنسول متن‌باز برای کافکا، RabbitMQ، ActiveMQ Classic و Artemis است. هنوز نمی‌تواند dead letterهای RabbitMQ را برگرداند، پس برای این کار همان shovel را به کار ببرید. ولی dynamic shovelها را با وضعیت، مبدأ و مقصدشان نشان می‌دهد و اگر یکی جا مانده باشد می‌توانید بعد از دیدن پیش‌نمایش پاکش کنید. توضیحش در [راهنمای RabbitMQ](/fa/guide/rabbitmq#shovels-and-federation) هست. دربارهٔ تفاوت بروکرها هم در [راهنمای dead letter در کافکا، RabbitMQ و Artemis](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis) نوشته‌ایم.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت‌های تجاری صاحبانشان هستند. Rahdar به آن‌ها وابسته نیست و مورد تأیید آن‌ها هم نیست.</small>

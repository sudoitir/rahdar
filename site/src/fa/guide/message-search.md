---
title: "Message search"
seoTitle: "جست‌وجوی پیام در همهٔ کلاسترها با SQL | Rahdar"
description: "پیام‌های همهٔ کلاسترهای Kafka، RabbitMQ، ActiveMQ Classic و Artemis را که اجازهٔ خواندنشان را دارید با یک کوئری SQL جست‌وجو کنید و هزینه را پیش از اجرا ببینید."
---

# Message search {#message-search}

Message search صف‌های Artemis و ActiveMQ Classic، topicهای Kafka و streamهای RabbitMQ را در همهٔ کلاسترهایی که اجازهٔ خواندنشان را دارید با یک کوئری می‌خواند. ایندکس پیام‌ها و capture برای Artemis، ActiveMQ Classic و RabbitMQ است. فهرست کامل را در [Features by system](/fa/guide/supported-versions#features-by-system) ببینید.

![Message search روی همهٔ کلاسترها: یک کوئری روی هر چیزی که نامش orders است، پاسخ هر کلاستر، نتایج در طول زمان با رنگی برای هر کلاستر، و پیام‌های Artemis و Kafka در یک فهرست همراه با متنشان.](/img/readme/message-search-light.webp)

سؤالی که اپراتور با آن می‌آید این است: *«سفارش ۴۴۷۱ کجا رفت؟»* broker نمی‌تواند جواب بدهد. selector در Artemis و ActiveMQ فقط headerها و propertyها را می‌بیند و **بدنهٔ پیام را نه**، و هر بار فقط یک صف در یک نود. Kafka و RabbitMQ اصلاً فیلتری ندارند. Message search همین سؤال را با یک کوئری روی همهٔ صف‌های همهٔ کلاسترها جواب می‌دهد:

```sql
SELECT * FROM * WHERE body->>'orderId' = '4471' LIMIT 50
```

## صفحه {#the-page}

صفحه را با **g** و بعد **w** یا از **Message search** در منوی estate باز کنید. این صفحه به estate تعلق دارد و داخل یک کلاستر نیست. سه ناحیه دارد: کوئری، نتیجه و بازرس (inspector) که یک پیام را کنار صفحه نشان می‌دهد. نشانی قدیمی `/clusters/<id>/sql` همین صفحه را با نام آن کلاستر در کوئری باز می‌کند. کوئری در fragment نشانی نگه داشته می‌شود و هیچ‌وقت به سرور نمی‌رود. لینک کوئری را برای بازبینی باز می‌کند و اجرا نمی‌کند.

برای جست‌وجوی یک کلاستر به `message:read` روی آن نیاز دارید. کلاستری که می‌بینید و نمی‌توانید بخوانید با مجوز لازمش فهرست می‌شود و جست‌وجو نمی‌شود.

### دامنه {#scope}

نوار دامنه نشان می‌دهد چه چیزی جست‌وجو می‌شود: همهٔ کلاسترها یا آن‌هایی که کوئری با `cluster = 'prod-eu'`، `cluster IN (...)` یا `system = 'kafka'` نام می‌برد، و بازهٔ زمانی که به شرط `timestamp` تبدیل می‌شود. انتخاب از فهرست شرط را برایتان می‌نویسد و شرطی که خودتان بنویسید فهرست را به‌روز می‌کند.

### نتیجه‌ها {#results}

هر کلاستر با یک chip گزارش می‌دهد: کامل، در حال اجرا، ناقص، ناموفق، جست‌وجو‌نشده (با علت: مجوز، بودجه، مشغول یا لغو دسترسی) یا پشتیبانی‌نشده. وقتی کلاستری تمام نشود نتیجه **Partial** است و صفحه می‌گوید کدام و چرا، با **Retry failed** که فقط کلاسترهای ناموفق را دوباره می‌خواند. نتیجه‌ها همان جدول سایر صفحه‌ها را دارند و هر ردیف در inspector باز می‌شود. کوئری `COUNT(*)` با `GROUP BY` گروه‌ها و یک histogram نشان می‌دهد.

## یک گویش واقعی، یک زیرمجموعهٔ کوچک {#a-real-dialect-a-small-subset}

فقط `SELECT`. یک `FROM`، و `WHERE`، `GROUP BY`، `ORDER BY` و `LIMIT`. بدون join، subquery، union و CTE، و هیچ تغییری قابل بیان نیست. تنها تابع تجمیعی `COUNT(*)` است. کوئری به درخت تجزیه و روی فهرست ثابتی از ستون‌ها اعتبارسنجی می‌شود و خطا روی همان token با دلیل و در صورت امکان پیشنهاد نشان داده می‌شود.

### بند FROM در هر سیستم {#the-from-clause-per-system}

| سیستم | wildcard | نکته |
|---|---|---|
| Kafka | `*` هر تعداد نویسه، `regex('...')` | log را با partition و offset می‌خواند. چیزی به broker سپرده نمی‌شود |
| Artemis | `*` یک واژه، `#` هر تعداد واژه | broker با selector فیلتر می‌کند |
| ActiveMQ Classic | `*` یک بخش، `>` بقیه | broker با selector فیلتر می‌کند. browse حداکثر `maxBrowsePageSize` پیام از هر صف می‌دهد |
| RabbitMQ | `*` هر تعداد نویسه، `regex('...')` | streamها را با offset می‌خواند. صف classic یا quorum بدون capture خوانده نمی‌شود |

پیشوند `broker.` پیام‌ها را از broker زنده می‌خواند، `index.` از ایندکس، و بدون پیشوند از ایندکس وقتی همهٔ صف‌های نام‌برده capture دارند و در غیر این صورت از broker.

### ستون‌ها {#columns}

ستون‌های هدف (رایگان): `cluster`، `system`، `subscription`، `destination`، `node`. روی Artemis و ActiveMQ Classic رایگان: `priority`، `durable`، `timestamp`، `expiration`، `size`، `jmsType`، `correlationId`، `groupId`، `userId` و `props.<name>`. فقط Kafka: `key`، `partition`، `timestamp_type`. روی Kafka و streamهای RabbitMQ: `offset`. `key`، `partition` و `offset` در `WHERE`، `SELECT` و `ORDER BY` کار می‌کنند و جایی که پیام‌های یک کلاستر آن را ندارند `NULL` است؛ `key = 'x'` آن ردیف‌ها را کنار می‌گذارد و `key IS NULL` نگه‌شان می‌دارد. فقط RabbitMQ: `exchange` و `routing_key`. اسکن: `body`، `body->>'path'`، `messageId`، `messageType` و `replyTo`. ستون‌های `cluster` و `system` پیش از رسیدن به broker حل می‌شوند.

## هزینهٔ یک کوئری، پیش از اجرا {#what-a-query-costs-before-you-run-it}

هر شرط سطح بالای `AND` در یکی از سه رده است: **Target** (انتخاب کلاستر و صف، رایگان)، **Pushdown** (تبدیل به selector، فقط Artemis و ActiveMQ Classic) یا **Scan** (Rahdar هر پیام برگشتی را بررسی می‌کند). **خط هزینه** زیر ویرایشگر پیش از اجرا می‌گوید کوئری شما کدام است. هر جست‌وجو در یک بودجهٔ مشترک بین همهٔ کلاسترها اجرا می‌شود:

| حد | پیش‌فرض | تنظیم |
|---|---|---|
| صف و topic خوانده‌شده | 50 | `rahdar.sql.max-targets` |
| پیام بررسی‌شده | 50,000 | `rahdar.sql.scan-cap` |
| ردیف برگشتی | 2,000 | `rahdar.sql.max-rows` |
| زمان | 30 s | `rahdar.sql.timeout` |
| کلاستر هم‌زمان | 4 | `rahdar.sql.clusters-at-once` |
| جست‌وجوی هم‌زمان روی یک کلاستر | 3 | `rahdar.sql.permits-per-cluster` |

کوئری بیش از بودجه با برآورد و سقف رد می‌شود و هیچ‌وقت بریده نمی‌شود. کلاستری که حین خواندن بودجه‌اش تمام شود **Partial** است و کلاستری که شروع نشده **Not searched** با علت. **Load next** پنجرهٔ بعد را با بودجهٔ تازه می‌خواند.

## نمونه‌ها {#worked-examples}

```sql
SELECT * FROM * WHERE body->>'orderId' = '4471' LIMIT 50;
SELECT cluster, COUNT(*) FROM * WHERE timestamp > now() - INTERVAL '1 day' GROUP BY cluster;
SELECT * FROM "ORDER.*" WHERE priority > 4 AND durable = true LIMIT 200;
SELECT * FROM index."ORDER.*" WHERE MATCH (body) AGAINST ('"order 4471" -cancelled') ORDER BY match_rank DESC LIMIT 50;
```

## نوشتن، اجرا و توقف {#writing-running-and-stopping}

**Ctrl Enter** اجرا می‌کند، **Ctrl Shift Enter** tail می‌کند و **Ctrl .** متوقف می‌کند. توقف stream را می‌بندد و خواندن از brokerها را رها می‌کند؛ ردیف‌های رسیده می‌مانند و صفحه می‌گوید کل جواب نیستند. **Escape** هیچ‌وقت متوقف نمی‌کند. همهٔ کلیدها در [Keyboard](/fa/guide/keyboard#message-search) است. شرط روی فیلدی که برای شما masked است رد می‌شود و نام فیلد و کلاستر را می‌گوید.

## کوئری‌های ذخیره‌شده و تاریخچه {#saved-queries-and-history}

**Queries** (کلید **o**) سه برگه دارد: **Saved** (خصوصی یا مشترک با همهٔ کسانی که Message search را باز می‌کنند؛ کلاستری که بیننده نمی‌بیند "(hidden cluster)" نوشته می‌شود)، **History** (30 روز روی سرور، فقط برای خودتان) و **Examples**. بارگذاری یک کوئری آن را در ویرایشگر می‌گذارد و اجرا نمی‌کند.

## ایندکس اختیاری {#the-optional-index}

ایندکس پیام برای هر صف **اختیاری**، محدود به retention و دورریختنی است. دو راه پر شدن دارد: **Sampled** (یک poll این پیام را دید؛ پیامی که بین دو poll رسید و مصرف شد ثبت نمی‌شود) و **Captured** (صف این پیام را route کرد، چه کسی مصرفش کرده باشد چه نه).

## Capture در هر سیستم {#capture-per-system}

Capture شکاف poll را می‌بندد، برای هر صف اختیاری است و routing را روی broker شما عوض می‌کند، پس مجوز و صفحهٔ خودش را دارد: [Message capture](/fa/guide/message-capture). در Artemis یک divert غیرانحصاری، در ActiveMQ Classic یک صف `Consumer.rahdar-<name>.VirtualTopic.Mirror.<queue>` روی topic آینه، و در RabbitMQ یک stream با همان bindingهای صف ساخته می‌شود. Kafka نیازی ندارد، چون log نگه داشته می‌شود. در RabbitMQ پیام‌هایی که مستقیم به default exchange منتشر شوند capture نمی‌شوند.

ActiveMQ Classic باید صف‌ها را به topic آینه کند. اگر topic آینه نباشد capture رد می‌شود و متن لازم برای `activemq.xml` نشان داده می‌شود:

```xml
<broker useMirroredQueues="true" ...>
  <destinationPolicy><policyMap><policyEntries>
    <policyEntry queue="Consumer.*.VirtualTopic.Mirror.>" producerFlowControl="false" memoryLimit="64mb"/>
  </policyEntries></policyMap></destinationPolicy>
</broker>
```

## live tail {#the-live-tail}

tail یک poll است و هیچ‌وقت مصرف نمی‌کند. وقتی دامنه یک کلاستر است یا همهٔ صف‌ها از ایندکس خوانده می‌شوند مجاز است، حداکثر 50 ردیف در ثانیه نشان می‌دهد و ردیف‌های نگه‌داشته‌شده را می‌شمارد. صفحه همیشه می‌گوید tail sampled است یا captured.

## اقدام روی نتیجه {#acting-on-a-result}

نمی‌شود، عمداً. اقدام روی یک نتیجه از عملیات پیام معمول می‌گذرد که dry run، سقف دسته‌ای و audit را دارد.

## Audit و حاکمیت داده {#audit-and-data-governance}

هر جست‌وجو یک رویداد audit با متن masked، کلاسترها، هدف‌ها و ردیف‌ها دارد و برای هر کلاستر یک رویداد جدا. جزئیات masking در [Data governance](/fa/guide/data-governance) است.

## تصمیم‌ها {#decisions}

- [ADR-0274](/reference/adr/0274-message-search-spans-the-estate): یک جست‌وجو روی estate (English)
- [ADR-0058](/reference/adr/0058-sql-console-query-model): گویش، اعتبارسنجی AST و تقسیم predicate (English)
- [ADR-0059](/reference/adr/0059-message-index-is-opt-in-and-disposable): ایندکس (English)
- [ADR-0062](/reference/adr/0062-message-capture-is-a-divert-into-a-ring-bounded-queue): capture (English)

## نوشته‌های مرتبط {#related-posts}

- [dead letter queue](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis): چطور علت شکست پیام‌ها را پیدا کنید و دوباره بفرستیدشان.
- [درس‌هایی از ساخت یک کنسول broker](/fa/blog/2026-12-lessons-building-a-broker-neutral-console): چرا جست‌وجو پیش از اجرا هزینه‌اش را می‌گوید.

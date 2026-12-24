---
title: "ضبط پیام"
seoTitle: "ضبط همه پیام‌های یک address در Artemis | Rahdar"
description: "پیام‌های یک address در Artemis را در صفی حلقه‌ای ضبط کنید که Rahdar مالک آن است: چه چیزی روی broker ساخته می‌شود، هزینه‌اش چیست و چطور حذف می‌شود."
---

# ضبط پیام (Message capture) {#message-capture}

ضبط پیام روی Artemis، ActiveMQ Classic و RabbitMQ کار می‌کند. این صفحه Artemis را شرح می‌دهد که در آن ضبط یک divert است؛ اینکه در هر سیستم چه چیزی ساخته می‌شود در [Message search](/fa/guide/message-search#capture-per-system) آمده است. [قابلیت‌ها به تفکیک سیستم](/fa/guide/supported-versions#features-by-system) را هم ببینید.

live tail و message index هر دو به پرسشی ضعیف‌تر از ظاهرشان جواب می‌دهند. هر دو **polling** می‌کنند: هر چند ثانیه یک صف را browse می‌کنند و ثبت می‌کنند که در همان لحظه چه چیزی روی آن بوده است. صفی که سریع‌تر از این فاصله خالی می‌شود دیده نمی‌شود، و بیشتر صف‌های سالم در بیشتر اوقات همین‌طورند.

ضبط پیام این شکاف را می‌بندد. این قابلیت اختیاری است، برای هر صف جداگانه روشن می‌شود و مسیردهی را روی brokerهای شما تغییر می‌دهد. برای همین این صفحه دقیقاً می‌گوید چه چیزی ساخته می‌شود و دقیقاً چطور از بین می‌رود.

## ضبط پیام چیست {#what-it-is}

یک **divert غیرانحصاری** (non-exclusive) هر پیامی را که یک address مسیردهی می‌کند در صفی کپی می‌کند که Rahdar مالک آن است و خودش آن را خالی می‌کند. مصرف‌کننده‌های شما دست‌نخورده می‌مانند: divert غیرانحصاری کپی می‌کند و پیام را برنمی‌دارد. Rahdar فقط از کپی خودش مصرف می‌کند.

```
ORDER.IN ──non-exclusive divert──► rahdar.capture.<instance>.ORDER.IN.<subscription>
   (per node)                          ring-size N · address-full-policy=DROP
                                       expiry-delay · non-durable
                                              │
                                       Core consumer
                                              │
                             live tail · message index · request-reply
```

## روی هر node زنده چه چیزی ساخته می‌شود {#what-it-creates-on-each-live-node}

| شیء | دلیل |
|---|---|
| `divert` از address مبدأ، از نوع **non-exclusive** | خود کپی. مسیردهی production تغییر نمی‌کند. |
| یک **صف non-durable با اندازهٔ حلقه‌ای** | کپی‌ها را نگه می‌دارد. `ring-size` یعنی broker به‌جای بزرگ شدن، قدیمی‌ترین پیام را دور می‌ریزد. |
| `address-setting` روی `rahdar.capture.#` | `address-full-policy=DROP` تا broker هرگز به‌خاطر Rahdar بلاک نشود یا به paging نرود، به‌علاوهٔ یک `expiry-delay` تا عمر یک tap رهاشده هم مثل اندازه‌اش محدود باشد. مستندات خود Artemis دربارهٔ paging روی addressی که صف‌های ring دارد هشدار می‌دهد. به همین دلیل این بخشی از tap است و اختیاری نیست. |
| `security-setting` روی `rahdar.capture.#` | مصرف از آن صف را به نقش broker خود Rahdar محدود می‌کند. صف ضبط یک نسخهٔ کامل و دوم از payload production است. اگر بدون محافظ ساخته شود، شنود ترافیک شما را به هر clientی می‌دهد که broker مجازش کرده است. |

نقشی که اتصال Rahdar دارد یک تنظیم است: `rahdar.capture.broker-role` با پیش‌فرض `amq`. Rahdar نمی‌تواند آن را کشف کند، چون broker هیچ خواندنی برای «من کی هستم» ندارد.

## خودش از بین نمی‌رود {#it-does-not-disappear-on-its-own}

divertها، address settingها و security settingهایی که از راه management API ساخته شوند **بعد از restart شدن broker هم می‌مانند**. این را روی Artemis 2.56.0 اندازه گرفتیم و فرض نکردیم. [ADR-0065](/reference/adr/0065-runtime-broker-configuration-persists-across-restarts) را ببینید.

پس حذف همیشه یک کار صریح است:

- **subscription را در Rahdar حذف کنید.** این کار divert، صف، address setting و security setting را از هر nodeای که نصب شده بودند پاک می‌کند.
- اگر خود Rahdar از بین رفته باشد، ring و expiry delay هزینه را محدود می‌کنند: صف حداکثر `ring-size` پیام نگه می‌دارد، هیچ‌کدام قدیمی‌تر از expiry delay نیست و صف در journal نوشته نمی‌شود. هزینه ثابت و محدود است، ولی حذفش با خود شماست.

## چه کارهایی را رد می‌کند {#what-it-will-refuse-to-do}

دو بررسی پیش از نصب انجام می‌شود، هر دو چون جایگزینشان بی‌صدا شکست می‌خورد:

- **یک divert انحصاری (exclusive) از قبل روی address مبدأ هست.** Artemis divertهای exclusive را پیش از بقیه اعمال می‌کند. بنابراین divert ضبط که پشت آن بنشیند هیچ پیامی نمی‌بیند: درست نصب می‌شود و چیزی ثبت نمی‌کند، و این از یک صف ساکت قابل تشخیص نیست. ضبط رد می‌شود و پیام خطا نام آن divert و addressی را می‌آورد که ترافیکش واقعاً به آن می‌رود.
- **اختیار لازم برای محدود کردن صف ضبط وجود ندارد.** ضبط رد می‌شود و پیام خطا `security-setting`ی را نشان می‌دهد که این اختیار را می‌دهد.

## نتیجهٔ ضبط‌شده چه ادعایی دارد {#what-a-captured-result-claims}

ضبط **در سطح address** کار می‌کند. divert در مرحلهٔ مسیردهی address کپی می‌کند، پیش از fan-out در multicast. بنابراین برای addressی که چند صف به آن bind شده، index به‌ازای هر پیام مسیردهی‌شده یک ردیف دارد و واقعاً نمی‌تواند بگوید کدام subscription آن را گرفته است. console این را روی هر نتیجه‌ای که شامل آن می‌شود می‌گوید. anycast تأثیری نمی‌بیند، چون address و صف یکی هستند.

ضبط **به‌ازای هر node** هم هست. tap یک شیء محلی node است و هر node زنده divert، صف ضبط و consumer مخصوص خودش را دارد. در یک جفت replicated، divert در bindings journal نگهداری می‌شود. بنابراین backupی که ارتقا می‌یابد معمولاً با divert از قبل موجود بالا می‌آید (اندازه‌گیری شده، نه فرض‌شده) و جایی که نباشد، دور بعدی reconcile آن را نصب می‌کند. در هر دو حالت شکاف ثبت می‌شود و میانگین‌گیری آن را پنهان نمی‌کند: subscription وضعیت را به‌ازای هر node گزارش می‌دهد و queryای که از nodeی بخواند که ضبط نمی‌کند این را اعلام می‌کند.

ردیف‌های ضبط‌شده را می‌توان با نام **اصلی** صف query کرد. نگاشت از صف ضبط به address مبدأ وضعیت خود Rahdar است و header broker نیست. `_AMQ_ORIG_MESSAGE_ID` شناسهٔ پیام مبدأ را اضافه می‌کند. جایی که broker آن را کپی نکرده باشد، گزینهٔ «verify on broker» با ذکر دلیل غیرفعال نشان داده می‌شود و هرگز پنهان نمی‌شود.

## چه چیزی آن را محدود می‌کند {#what-bounds-it}

| حد | پیش‌فرض | در لحظهٔ رسیدن به حد چه می‌شود |
|---|---|---|
| `ring-size` | 10,000 | broker قدیمی‌ترین را دور می‌ریزد. تعداد دورریخته تخمین زده می‌شود و به‌ازای هر node گزارش می‌شود. |
| `expiry-delay` | 24h | broker آن را منقضی می‌کند. `auto-create-expiry-resources` خاموش است، پس چیزی جمع نمی‌شود. |
| نرخ ingest | 500/s به‌ازای هر subscription | پیام‌های بیش از نرخ دور ریخته و شمرده می‌شوند تا یک جریان پرحجم نتواند بقیه را گرسنه بگذارد. |
| اندازهٔ body | 256 KiB برای هر پیام | کوتاه‌شده ذخیره و علامت‌گذاری می‌شود و هرگز کامل به Postgres منتقل نمی‌شود. |
| نگهداری (retention) | ۷ روز | partitionها حذف می‌شوند. |
| حجم ذخیره‌شده | 5 GiB برای هر subscription | subscription تنزل می‌کند و این را اعلام می‌کند. |

یک **capture filter** اختیاری، که یک filter expression در Artemis است، چیزی را که broker کپی می‌کند و چیزی را که Rahdar ذخیره می‌کند محدود می‌کند، بدون هیچ هزینه‌ای برای هیچ‌کدام.

## مجوزها {#permissions}

روشن و خاموش کردن ضبط به `capture:write` نیاز دارد. این عمداً `settings:write` نیست: ضبط مسیردهی broker را به‌صورت زمان‌بندی‌شده تغییر می‌دهد و نسخهٔ دومی از payload production می‌سازد. این اختیاری متفاوت از تغییر دادن دفعات polling در Rahdar است. هر نصب و هر حذف پیش از فراخوانی broker audit می‌شود و بعد با نتیجه به‌روز می‌شود.

## تصمیم‌ها {#decisions}

- [ADR-0062](/reference/adr/0062-message-capture-is-a-divert-into-a-ring-bounded-queue) (English): سازوکار
- [ADR-0066](/reference/adr/0066-a-capture-tap-must-never-block-a-producer) (English): چرا address ضبط خودکار ساخته می‌شود
- [ADR-0065](/reference/adr/0065-runtime-broker-configuration-persists-across-restarts) (English): چرا حذف صریح است
- [ADR-0059](/reference/adr/0059-message-index-is-opt-in-and-disposable) (English): indexی که ضبط در آن می‌نویسد

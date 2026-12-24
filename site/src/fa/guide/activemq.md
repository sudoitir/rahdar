---
title: "ActiveMQ Classic"
seoTitle: "کنسول مدیریت ActiveMQ Classic و مهاجرت به Artemis | Rahdar"
description: "مدیریت broker یا جفت ActiveMQ Classic: گره‌ی در حال سرویس، destinationها، پیام‌ها، dead letterها، هشدار ذخیره‌ساز و حافظه، و انتقال backlog به Artemis."
---

# ActiveMQ Classic {#activemq-classic}

یک broker از Apache ActiveMQ Classic، یا یک جفت با ذخیره‌ساز مشترک، را ثبت کنید تا کنار کلاسترهای Artemis، Kafka و RabbitMQ روی همان داشبورد و topology بیاید. نسخه‌های پشتیبانی‌شده در [Supported broker versions](/fa/guide/supported-versions) آمده است.

## ثبت یک broker یا یک جفت {#register-a-broker-or-a-pair}

در **Clusters → Register cluster** (`/clusters/new?system=activemq`) گزینه‌ی ActiveMQ Classic را انتخاب کنید و هر گره را تعریف کنید:

- یک **نام**؛
- یک **OpenWire URL**، `tcp://host:61616` یا `ssl://host:61617`. آدرس‌های failover و discovery پذیرفته نمی‌شوند، چون Rahdar خودش به گره‌ها وصل می‌شود؛
- یک **Jolokia URL** مثل `https://host:8161/api/jolokia`. برای همه‌ی گره‌ها لازم است، چون Rahdar از هر گره می‌پرسد کدام قفل ذخیره‌ساز را دارد.

یک حساب (نام کاربری و گذرواژه) برای هر دو به کار می‌رود، و اگر گواهی‌ها را JVM نمی‌شناسد یک **TLS bundle**. **Check connection** از همه‌ی گره‌ها می‌پرسد و نشان می‌دهد کدام سرویس می‌دهد و کدام آماده‌به‌کار است، و کدام قابلیت‌ها در دسترس‌اند، کدام نیستند و چرا، و کدام هنوز معلوم نیست. تا ثبت نکنید چیزی ذخیره نمی‌شود. جفتی که هر دو گره‌اش سرویس می‌دهند پذیرفته نمی‌شود، چون این split brain روی یک ذخیره‌ساز است.

## روی Classic چه کار می‌کند {#what-works-on-classic}

destinationها و durable subscriptionها، مرور، ارسال، جابه‌جایی، کپی و حذف پیام، dead letterها، کار گروهی روی چند صف و انتقال پیام، هرکدام با پیش‌نمایش و ثبت در audit. Classic از ابتدای صف تا `maxBrowsePageSize` مرور می‌کند: وقتی صف بلندتر است، صفحه می‌گوید یک پنجره را نشان می‌دهد، تنظیم را نام می‌برد و شمارش کل دقیق می‌ماند.

آنچه Classic نمی‌تواند نشان داده نمی‌شود و **Supported features** آن را با دلیلش فهرست می‌کند: منقضی کردن دستی پیام، صفر کردن شمارنده‌ها، تنظیمات صف، tapها، routing، request-reply، Message search و پیکربندی broker.

## جست‌وجوی پیام و capture {#message-search-and-capture}

صف‌های Classic در [Message search](/fa/guide/message-search) با بقیهٔ estate جست‌وجو می‌شوند. Classic با selector فیلتر می‌کند و بدنه را نمی‌بیند، پس شرط روی بدنه اسکن چیزی است که browse برمی‌گرداند، حداکثر `maxBrowsePageSize` پیام از هر صف. [Capture](/fa/guide/message-capture) در Classic نیاز دارد broker صف‌ها را به topic آینه کند: `useMirroredQueues="true"` و یک policy برای صف‌های نگهدارنده. اگر topic آینه نباشد Rahdar رد می‌کند و `activemq.xml` لازم را نشان می‌دهد.

## کدام گره سرویس می‌دهد {#who-is-live}

Rahdar در هر نمونه‌برداری از همه‌ی گره‌ها می‌پرسد کدام قفل را دارد و هرگز به اطلاعات ثبت اعتماد نمی‌کند. پس از failover، topology گره‌ی آماده‌به‌کار را در حال سرویس نشان می‌دهد. اگر دو گره هم‌زمان سرویس بدهند، هشدار بحرانی **Split-brain** فعال می‌شود.

## هشدارها {#alerts}

هر کلاستر Classic هشدارهای **Store near limit**، **Memory near limit** و **Temp store near limit** (هشدار در ۸۰٪ حد به مدت ۵ دقیقه)، **Split-brain** و **Node down** را دارد. گره‌ای که حدی گزارش نمی‌کند، قانونش را «در دسترس نیست» نشان می‌دهد، نه ساکت.

## انتقال backlog به Artemis {#move-a-backlog-to-artemis}

روی یک صف Classic با **Transfer** پیام‌ها را به یک صف Artemis در کلاستری دیگر ببرید. پیش‌نمایش تعداد دقیق و حجم تخمینی را می‌دهد و بررسی می‌کند مقصد آن‌ها را می‌پذیرد. اجرا پیام‌ها را دسته‌دسته جابه‌جا می‌کند، نتیجه‌ی هر پیام را گزارش می‌دهد، قابل توقف و ادامه است و وقتی همه را جابه‌جا کند صف Classic خالی می‌ماند. [Message transfer](/fa/guide/message-transfer) را ببینید.

## سیاست endpoint {#the-endpoint-policy}

هر آدرسی که Rahdar به آن وصل می‌شود اول بررسی می‌شود. آدرس‌های link-local، از جمله metadata ابری، به‌طور پیش‌فرض رد می‌شوند. **Settings → Installation** بازه‌ها را رد یا مجاز می‌کند و الگوهای نام میزبان را رد می‌کند ([Configuration](/fa/guide/configuration)).

## نوشته‌های مرتبط {#related-posts}

- [داشبورد ActiveMQ Classic](/fa/blog/2026-12-activemq-classic-dashboard): چطور ۱۲ پیام مرده store را پر کرد و کدام عددها زودتر خبر می‌دهند.

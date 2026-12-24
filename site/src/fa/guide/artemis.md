---
title: "Apache Artemis"
seoTitle: "کنسول مدیریت Apache Artemis | Rahdar"
titleTemplate: "کنسول مدیریت ActiveMQ Artemis | Rahdar"
description: "یک کلاستر Apache ActiveMQ Artemis را از یک نشانی مدیریتی کنترل کنید: نقش live و backup هر نود، قابلیت‌سنجی همراه با اصلاح broker.xml و صفحه‌های اختصاصی."
---

# Apache Artemis {#apache-artemis}

یک کلاستر Artemis را همان‌طور که پایین‌تر آمده ثبت کنید تا کنار کلاسترهای Kafka و RabbitMQ وارد estate شود و سلامتش با همان مقیاس سنجیده شود. صفحه‌های اختصاصی Artemis در ناوبری کلاستر هستند و فقط برای کلاستر Artemis نمایش داده می‌شوند. صفحه‌های مشترک همهٔ سیستم‌ها روی Artemis هم کار می‌کنند. نسخه‌های پشتیبانی‌شده در [نسخه‌ها و قابلیت‌های پشتیبانی‌شده](/fa/guide/supported-versions) آمده است.

واژگان Rahdar برای Artemis همان واژگان بقیهٔ بخش‌هاست: **address** یک مقصد است و **queue** یک اشتراک.

![توپولوژی Artemis در Rahdar: جفت‌های live و backup که نقش هر نود از خود نود پرسیده می‌شود](/img/readme/artemis-topology-light.webp)

## ثبت یک کلاستر {#register-a-cluster}

نشانی مدیریتی یک broker کافی است: همان نشانی و حساب مدیریتی را به Rahdar بدهید (و اگر brokerها حساب جداگانه‌ای برای Core دارند، آن را هم)، و Rahdar بقیهٔ کلاستر را از خود broker پیدا می‌کند. اگر بخواهید بیش از یک seed بدهید، چند نشانی را در همان کادر بنویسید و با ویرگول، فاصله یا خط جدید از هم جدا کنید. هر نشانی همان‌طور که Rahdar از آن استفاده می‌کند نمایش داده می‌شود.

Artemis فقط connectorهای Core را اعلام می‌کند و هرگز نمی‌گوید endpoint مدیریتی یک broker کجاست. برای همین Rahdar برای کلاستر یک **management URL pattern** نگه می‌دارد (`http://{host}:8161/console/jolokia`: نشانی شما با میزبانِ آزاد، قابل ویرایش در *Advanced*)، میزبان هر نود دیگر را در آن می‌گذارد و از همان نشانی می‌پرسد کدام broker پاسخ می‌دهد. نشانی فقط وقتی نگه داشته می‌شود که broker پاسخ‌دهنده NodeID همان نود را گزارش کند. در غیر این صورت نود با ذکر دلیل به‌عنوان «پیداشده» فهرست می‌شود و می‌توانید نشانی‌اش را دستی بدهید. اگر نام میزبان شما به چند نشانی IP resolve شود، Rahdar هرکدام را به‌عنوان یک seed امتحان می‌کند.

**Check connection** هر نودی را که پیدا کرده فهرست می‌کند، با نقش، NodeID، نسخه و نشانی مدیریتی‌اش (و اینکه از seed شما آمده، از pattern یا دستی تعیین شده)، و نتیجهٔ حساب مدیریتی و حساب Core در آن نود: پذیرفته شد، رد شد، در دسترس نبود یا امتحان نشد. ردشدن حساب Core پذیرفته‌شدن حساب مدیریتی را پنهان نمی‌کند. اگر پیکربندی در حال اجرای brokerها قابل خواندن باشد، این بررسی پیشنهاد می‌دهد آن را به‌عنوان نخستین revision اعلام‌شدهٔ کلاستر **adopt** کنید (بپذیرید). وقتی نودها با هم هم‌خوان باشند این گزینه روشن است، و وقتی نباشند خاموش است و تفاوت‌ها فهرست می‌شوند. در هر دو حالت چیزی روی broker نوشته نمی‌شود.

هر broker Artemis فقط یک بار ثبت می‌شود. Rahdar یک broker را با NodeIDای که گزارش می‌کند می‌شناسد، نه با نشانی‌ای که شما تایپ کرده‌اید. پس اگر همان broker را با نشانی IP، با پورت دیگری یا با یک / در انتهای نشانی وارد کنید، باز هم همان broker است. اگر هر brokerی که بررسی به آن می‌رسد یا پیدایش می‌کند از قبل به یک کلاستر ثبت‌شده تعلق داشته باشد، **Check connection** می‌گوید کدام کلاستر است، به آن لینک می‌دهد و دکمهٔ **Register cluster** غیرفعال می‌ماند. این حتی وقتی فقط بخشی از brokerها هم‌پوشانی دارند صدق می‌کند، و وقتی دو نفر همزمان همان brokerها را ثبت می‌کنند هم: یک کلاستر ساخته می‌شود و ثبت دیگری به همین شکل رد می‌شود. brokerی که از data directory یک broker دیگر کلون یا بازیابی شده باشد همان NodeID را دارد، پس Rahdar آن را همان broker می‌گیرد. اگر journal تازه‌ای به آن بدهید، NodeID خودش را می‌گیرد.

## قابلیت‌سنجی (capability gating) {#capability-gating}

اگر یکی از قابلیت‌های Artemis در دسترس نباشد (کلاینت Core قابل دسترس نیست یا یک عملیات مدیریتی در اختیار نیست)، Rahdar به‌جای پنهان کردن آن ویژگی، می‌گوید کدام قابلیت است و دقیقاً همان قطعهٔ `broker.xml` را نشان می‌دهد که آن را روشن می‌کند. قابلیتی که هنوز وضعش معلوم نشده، کنترل را فعال نگه می‌دارد و عدم‌قطعیت را اعلام می‌کند.

Artemis برای یک address فقط یک `security-setting` را اعمال می‌کند، همانی که از همه مشخص‌تر است. بنابراین هر قطعه همهٔ مجوزهایی را که ویژگی لازم دارد دوباره می‌نویسد. برای مثال، اعلان‌های `activemq.notifications` به هر سه مورد زیر نیاز دارند:

```xml
<security-setting match="activemq.notifications">
  <permission type="consume" roles="amq"/>
  <permission type="createNonDurableQueue" roles="amq"/>
  <permission type="deleteNonDurableQueue" roles="amq"/>
</security-setting>
```

اعلان‌های connection، session، delivered و expired فقط وقتی تولید می‌شوند که notification plugin پیکربندی شده باشد، و همین صفحه قطعهٔ آن را هم پیشنهاد می‌دهد. جایی که قطعه یک address یا security setting است، در همان ردیف گزینهٔ **Declare it in Configuration** هست که پیش‌نمایش import را روی آن باز می‌کند ([پیکربندی broker](/fa/guide/broker-configuration)).

## آنچه حساب نمی‌بیند {#what-the-account-cannot-see}

broker از هر divert و bridge جداگانه محافظت می‌کند و شاید فهرست queueهایش را هم به حساب ندهد. Rahdar نام‌هایی را که broker می‌دهد با ردیف‌هایی که توانسته بخواند مقایسه می‌کند؛ پس فهرست routeها و subscriptionها یک خط دارد که می‌گوید چند route روی کدام نود پنهان است، یا کدام نود queueهایش را نمی‌دهد، همراه با بخشی که باید تغییر کند:

- در `etc/management.xml`، متدهای `get*` و `is*` برای divertها و bridgeها، و `listQueues` برای خود broker؛
- اگر broker دسترسی‌ها را از `etc/broker.xml` بررسی می‌کند، `view` روی `mops.divert.#`، `mops.bridges.#` و `mops.broker.listQueues`.

**در broker فقط نزدیک‌ترین match حساب می‌شود؛ پس همه‌ی roleهایی را که این دسترسی را لازم دارند بنویسید**، نه فقط role این حساب را: یک entry تازه دسترسی roleهایی را که نام نبرده است می‌گیرد. در `etc/broker.xml` این entry همه‌ی نوع‌های permission در match گسترده‌تر، مثل `mops.#`، را هم جایگزین می‌کند: entryای که فقط `view` دارد `edit` را از همه می‌گیرد و دیگر کسی نمی‌تواند یک bridge را متوقف یا اجرا کند. برای همین entryهای divertها و bridgeها `edit` هم دارند. برای هر نوع، roleهایی را بنویسید که امروز آن را دارند و نوعی را که هیچ roleی ندارد حذف کنید.

## کدام نود live است {#who-is-live}

یک جفت live و backup یک NodeID مشترک دارند. Rahdar نقش HA را هرگز از روی پیکربندی حدس نمی‌زند: در هر چرخه از هر نود می‌پرسد فعال است یا نه، و صفحهٔ Topology همان پاسخ را نشان می‌دهد ([دسترس‌پذیری بالا](/fa/guide/high-availability#broker-pairs-in-topology) همهٔ حالت‌ها را با توضیح فهرست کرده است).

split brain فقط با شواهد تأییدشده اعلام می‌شود ([ADR-0012](/reference/adr/0012-corroborated-split-brain)، به انگلیسی). نودها در فراخوانی‌های جداگانه خوانده می‌شوند، پس یک failover برنامه‌ریزی‌شده می‌تواند دو نود بگذارد که هر دو «فعال» گفته‌اند، هرچند هیچ‌وقت همزمان live نبوده‌اند. فعال بودن دو نودِ یک جفت در یک چرخه یعنی *suspected* (مشکوک)؛ همین یافته در چرخهٔ بعدی *critical* (بحرانی) است و فقط critical هشدار می‌دهد. اگر این پاسخ‌ها از چرخه‌های مختلف باشند، فقط اختلاف زمانِ نمونه‌برداری است و مشکوک بودن پاک می‌شود. پس تشخیص تقریباً دو چرخهٔ لایهٔ HA طول می‌کشد، که به‌طور پیش‌فرض ۵ ثانیه است.

## بدون JMX: Jolokia برای مدیریت، Core برای پیام‌ها {#no-jmx-jolokia-for-management-core-for-messages}

Rahdar از JMX استفاده نمی‌کند. بستر مدیریت Jolokia روی HTTP است: خواندن‌ها دسته‌ای‌اند، یک درخواست برای هر نود و هرگز یک درخواست برای هر queue، بر اساس سرعت تغییر هر چیز لایه‌بندی شده‌اند و پشت یک rate limiter برای هر نود قرار دارند. کلاینت Core در Artemis کانال دوم است و برای اعلان‌ها و برای خواندن و نوشتن پیام‌ها بدون هیچ تغییری به کار می‌رود. ویژگی‌هایی که به آن نیاز دارند به در دسترس بودنش وابسته‌اند، آن هم آشکارا و همراه با `broker.xml`ای که آن را روشن می‌کند.

## ویژگی‌های ساخته‌شده برای Artemis {#features-built-for-artemis}

اینها ویژگی‌های Artemis هستند یا بخشی مخصوص Artemis دارند. ماتریس [نسخه‌ها و قابلیت‌های پشتیبانی‌شده](/fa/guide/supported-versions#features-by-system) آن‌ها را در برابر همهٔ سیستم‌ها فهرست می‌کند.

- **[Message search](/fa/guide/message-search)** و index اختیاری پیام‌هایش، که فقط از queueهای Artemis می‌گیرد.
- **[Message capture](/fa/guide/message-capture)** در یک queue متعلق به Rahdar که اندازه‌اش حلقه‌ای محدود است.
- **[Message transfer](/fa/guide/message-transfer)** میان queueها و کلاسترها.
- **[پیکربندی broker](/fa/guide/broker-configuration)**: address settingها، security settingها، divertها، addressها و queueهایی را که یک کلاستر باید اجرا کند اعلام کنید، اول روی canary اعمال کنید و drift هر نود را ببینید.
- **[Setup review](/fa/guide/setup-review)** برای پیکربندی HA، کلاسترینگ، پایداری داده و ایمنی پیام.
- **[Flow](/fa/guide/flow)** و ردیابی request-reply، که نمای flowهایش فقط روی کلاسترهای Artemis ارائه می‌شود.

## نوشته‌های مرتبط {#related-posts}

- [داشبورد ActiveMQ Artemis](/fa/blog/2026-12-artemis-dashboard): live، backup و split brain در یک نگاه.
- [high availability در Artemis](/fa/blog/2026-12-artemis-high-availability-live-backup-split-brain): چطور یک جفت به دو broker با نقش live می‌رسد.

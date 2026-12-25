<div align="center">

<img src="web/public/favicon.svg" alt="" width="96" height="96">

# Rahdar

**رابط وب و کنسول عملیاتی متن‌باز برای Apache Kafka®، RabbitMQ، Apache ActiveMQ® Classic و Apache ActiveMQ® Artemis.**

هر کلاستری که اجرا می‌کنید در یک estate است، lag به‌عنوان همان تخمینی که هست نشان داده می‌شود، پیش از هر کار مخرب پیش‌نمایش می‌بینید، و دروازهٔ تأییدی که هم انسان‌ها و هم دستیارها را نگه می‌دارد.

**[امتحان کنید](#امتحان-کنید)** · **[شروع سریع](#شروع-سریع)** · **[وب‌سایت](https://rahdar.dev/fa/)** · **[مستندات](https://rahdar.dev/fa/guide/)**

[English](README.md) · [简体中文](README.zh.md) · **فارسی**

[![CI](https://github.com/sudoitir/rahdar/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/sudoitir/rahdar/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/sudoitir/rahdar?sort=semver&label=release)](https://github.com/sudoitir/rahdar/releases)
[![Docker pulls](https://img.shields.io/docker/pulls/sudoit1/rahdar?logo=docker&label=pulls)](https://hub.docker.com/r/sudoit1/rahdar)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/sudoitir/rahdar/badge)](https://scorecard.dev/viewer/?uri=github.com/sudoitir/rahdar)
[![Licence](https://img.shields.io/badge/licence-Apache--2.0-blue)](LICENSE)

</div>

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-dark.webp"><img src="docs/img/readme/dashboard-light.webp" alt="داشبورد: نود artemis-b2 هفت دقیقه است که پاسخ نداده، ۶۱٬۲۱۸ پیام در ledger.postings منتظر است و هر ثانیه ۱۴۳ پیام بیشتر می‌شود، و چهار کلاستر روی Artemis، Kafka، RabbitMQ و ActiveMQ Classic هرکدام نشان می‌دهند چه می‌رسد، چه منتظر است و چه می‌رود."></picture>

<sub>همهٔ کلاسترها در یک estate: اول آنچه به کسی نیاز دارد، بعد مجموع‌هایی که می‌گویند چقدر مطمئن‌اند.</sub>

<div dir="rtl" align="right">

## امتحان کنید

یک فرمان، Rahdar را همراه با بروکرهای کوچک Kafka، RabbitMQ و Artemis راه می‌اندازد. بروکرها از پیش ثبت شده‌اند و پیام در آن‌ها جریان دارد:

</div>

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up
```

<div dir="rtl" align="right">

وقتی آماده شد، نشانی، نام کاربری و گذرواژه را چاپ می‌کند. اجرای اول حدود ۹۰۰ مگابایت دانلود دارد و بعد از آن حدود یک دقیقه طول می‌کشد. به Docker با Compose نسخهٔ 2.23.1 یا بالاتر و حدود ۳ گیگابایت حافظه نیاز دارد، فقط روی کامپیوتر خودتان جواب می‌دهد و چیزی نگه نمی‌دارد: با Ctrl+C متوقفش کنید و با `docker compose -p rahdar-try down -v` پاکش کنید.

## نصب با دستیار کدنویسی

این خط را در Claude Code، Codex، Cursor یا هر دستیاری که می‌تواند فرمان اجرا کند بگذارید:

</div>

```text
Read and follow https://rahdar.dev/deploy/SKILL.md
```

<div dir="rtl" align="right">

دستیار می‌پرسد چه می‌خواهید (نسخه‌ی آزمایشی، Docker یا Kubernetes، پایگاه داده‌ی تازه یا مال خودتان)، می‌گوید چه کاری خواهد کرد و بعد نصب می‌کند. در Claude Code به شکل پلاگین هم هست: اول `/plugin marketplace add sudoitir/rahdar` و بعد `/plugin install rahdar@rahdar`. اگر می‌خواهید خودتان نصب کنید، ادامه را بخوانید.

## شروع سریع

برای نصب روی بروکرهای خودتان: Rahdar و Postgres آن، از روی ایمیج منتشرشده. بروکرهایتان همان‌طور که هستند می‌مانند: آن‌ها را در رابط کاربری ثبت می‌کنید و هیچ‌کدام از این دستورها بروکری راه نمی‌اندازد.

</div>

```bash
base=https://raw.githubusercontent.com/sudoitir/rahdar/main/deploy/compose
mkdir -p rahdar/compose rahdar/postgres && cd rahdar/compose   # the compose file mounts ../postgres
curl -sO "$base/compose.prod.yaml"
for f in postgresql.conf 10-pg-stat-statements.sql; do curl -s "${base%/compose}/postgres/$f" -o "../postgres/$f"; done
curl -s "$base/.env.example" | sed \
  -e "s|^SECRET_KEY=.*|SECRET_KEY=$(openssl rand -base64 32)|" \
  -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|" > .env
docker compose -f compose.prod.yaml --env-file .env up -d
docker compose -f compose.prod.yaml logs rahdar | grep -A4 'Created administrator'
```

<div dir="rtl" align="right">

سپس <http://localhost:8080> را باز کنید و با کاربر `admin` و رمزی که خط آخر چاپ می‌کند وارد شوید. این رمز فقط یک بار نشان داده می‌شود و در اولین ورود، رمز دلخواه خودتان را انتخاب و تأیید دومرحله‌ای‌ای را که نقش admin می‌خواهد راه‌اندازی می‌کنید.

</div>

<details>
<summary dir="rtl">از روی کلون مخزن با <code>just</code>، یا یک کانتینر تنها روی Postgres خودتان</summary>

```bash
git clone https://github.com/sudoitir/rahdar && cd rahdar
just up          # دو replica پشت HAProxy، قفل‌شده روی آخرین نسخه (just up-single: یک replica)
```

```bash
docker run -p 8080:8080 \
  -e RAHDAR_DB_URL=jdbc:postgresql://db:5432/rahdar \
  -e RAHDAR_DB_USER=rahdar \
  -e RAHDAR_DB_PASSWORD=... \
  -e RAHDAR_SECRET_KEY="$(openssl rand -base64 32)" \
  sudoit1/rahdar:latest
```

</details>

<div dir="rtl" align="right">

### روی Kubernetes

برای محیط عملیاتی Helm chart را نصب کنید: دو replica که کار را بین خود تقسیم می‌کنند، یک pod که با استاندارد امنیتی `restricted` سازگار است، و ارتقا بدون قطعی. PostgreSQL نسخهٔ 18 یا بالاتر و دو Secret را خودتان می‌آورید؛ [راهنمای Kubernetes](https://rahdar.dev/fa/guide/kubernetes) ساختن آن‌ها را نشان می‌دهد.

</div>

```bash
helm repo add rahdar https://rahdar.dev/charts
helm install rahdar rahdar/rahdar -n rahdar \
  --set database.url=jdbc:postgresql://postgres.example.com:5432/rahdar \
  --set database.existingSecret=rahdar-db \
  --set secretKey.existingSecret=rahdar-keys
```

<div dir="rtl" align="right">

همهٔ متغیرها، تنظیمی که reverse proxy برای جریان SSE لازم دارد و راه بازیابی اولین ورودِ ازدست‌رفته در [راهنمای پیکربندی](https://rahdar.dev/fa/guide/configuration) آمده است.

## چه کارهایی می‌کند

</div>

| | |
|---|---|
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/overview-dark.webp"><img src="docs/img/readme/overview-light.webp" alt="نمای کلی یک کلاستر Artemis با یک نود از کار افتاده: دست‌کم ۷۹٬۸۹۶ پیام منتظر، خوانده‌شده از ۵ نود از ۶، backlog هر نود live، نود standby که پاسخ نمی‌دهد، و سه صفی که به کسی نیاز دارند."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/overview-kafka-dark.webp"><img src="docs/img/readme/overview-kafka-light.webp" alt="نمای کلی یک کلاستر Kafka با همان چیدمان: با ۳ topic که فقط یک replica دارند و خطر آن شروع می‌شود، بعد آنچه می‌رسد، منتظر است و می‌رود، سه broker، و گروه‌هایی که هیچ عضوی ندارند."></picture> |
| هر کلاستر با نمای کلی خودش باز می‌شود: سلامت، موارد باز، عددهای کلیدی، فعالیت اخیر و نودها. | همین چیدمان روی Kafka، RabbitMQ و ActiveMQ Classic؛ آنچه یک سیستم گزارش نمی‌دهد همین را می‌گوید. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-trends-dark.webp"><img src="docs/img/readme/dashboard-trends-light.webp" alt="نیمهٔ پایین داشبورد: پیام در ثانیه و پیام‌های منتظر در یک ساعت اخیر، هر دو با نشانی در لحظه‌ای که artemis-b2 دیگر پاسخ نداد و فاصلهٔ پررنگ میان آنچه می‌رسد و آنچه می‌رود، و زیر آن‌ها backlogهای دیگر و اینکه چه رخ داده و کی."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-clusters-dark.webp"><img src="docs/img/readme/dashboard-clusters-light.webp" alt="هر کلاستر در یک خط، روی Artemis، Kafka، RabbitMQ و ActiveMQ Classic: چه می‌رسد، چه روی یک مقیاس مشترک منتظر است، چه می‌رود و چند نود پاسخ می‌دهد، با ۵ از ۶ به رنگ قرمز. زیر آن‌ها نمودارها، backlogهای دیگر و رویدادها."></picture> |
| توان عملیاتی و backlog در همهٔ کلاسترها، با این‌که هر نمودار کدام کلاسترها را پوشش می‌دهد. | کلاسترها به تفکیک سیستم، آن‌هایی که نیاز به توجه دارند اول، سپس بیشترین backlogها و subscriptionهای متوقف. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/board-dark.webp"><img src="docs/img/readme/board-light.webp" alt="یک برد به نام Payments on call: پیام‌های منتظر با هشدار، ورودی و خروجی در ثانیه و تعداد مصرف‌کننده‌های یک صف به‌صورت عدد، دو نمودار به تفکیک subscription با نشان لحظه‌هایی که هشداری شروع شده یا کسی چیزی را تغییر داده، و زیر آن‌ها بزرگ‌ترین صف‌ها و هشدارهای فعال."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/outlook-dark.webp"><img src="docs/img/readme/outlook-light.webp" alt="صفحهٔ Outlook: آنچه اگر کسی کاری نکند از دست می‌رود یا تمام می‌شود. یک گروه Kafka که رکوردهایش نخوانده پاک شده، گروهی که رکوردهایش شاید تا ۹ ساعت دیگر منقضی شود، دو نود که فضای ذخیره‌شان پر می‌شود و زمان آن، و دیتابیس خود Rahdar."></picture> |
| بردهایی که خودتان می‌سازید یا برد آمادهٔ هر سیستم، با نشان هشدارها و تغییرها روی نمودار. | Outlook: آنچه اگر کسی کاری نکند از دست می‌رود یا تمام می‌شود. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/offset-reset-dark.webp"><img src="docs/img/readme/offset-reset-light.webp" alt="پیش‌نمایش reset کردن offsetها: offset فعلی و جدید هر partition و تعداد رکوردهای ردشده، با دکمه‌ای که با نگه‌داشتن تأیید می‌شود و تعداد partitionها را نام می‌برد."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/transactions-dark.webp"><img src="docs/img/readme/transactions-light.webp" alt="صفحهٔ تراکنش‌ها با یک تراکنش معلقِ علامت‌خورده، و پیش‌نمایش abort آن که partitionهایی را که آزاد می‌کند و fence شدن producer را نام می‌برد."></picture> |
| آنچه reset کردن offset در هر partition رد می‌کند یا دوباره می‌خواند، پیش از تأیید. | یک تراکنش معلق، پیدا و abort شده، با دامنه‌ای که اول گفته می‌شود. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dead-letters-dark.webp"><img src="docs/img/readme/dead-letters-light.webp" alt="پیش‌نمایش بازگرداندن یک topic dead letter در Kafka: چند رکورد به کدام topic برمی‌گردند، چند رکورد چون مبدأشان معلوم نیست می‌مانند، قاعدهٔ partition، و هشداری که پیش از دکمهٔ نگه‌داشتنی باید تأیید شود."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/message-search-dark.webp"><img src="docs/img/readme/message-search-light.webp" alt="Message search روی همهٔ کلاسترها: یک کوئری روی هر چیزی که نامش orders است، پاسخ هر کلاستر، نتایج در طول زمان با رنگی برای هر کلاستر، و پیام‌های Artemis و Kafka در یک فهرست همراه با متنشان."></picture> |
| dead letterها پس از پیش‌نمایش به topicهایی که از آن آمده‌اند بازگردانده می‌شوند. | یک کوئری فقط‌خواندنی روی Artemis، ActiveMQ Classic، Kafka و RabbitMQ، با پاسخ هر کلاستر. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/rabbitmq-topology-dark.webp"><img src="docs/img/readme/rabbitmq-topology-light.webp" alt="توپولوژی RabbitMQ: یک کلاستر سه‌نودی با وضعیت، حافظه، دیسک آزاد و file descriptorهای هر نود، شمارش نودهای دارای alarm یا partition و shovelها و federation linkها، و پنل جزئیات یک نود؛ یک جعبه بروکر دیگری را با host آن نام می‌برد."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/artemis-topology-dark.webp"><img src="docs/img/readme/artemis-topology-light.webp" alt="توپولوژی Artemis: سه جفت live و backup با وضعیت replication، یک backup دردسترس‌نبودنی با دلیلش، و پنل جزئیات یک نود."></picture> |
| توپولوژی RabbitMQ: نودها با بارشان، alarmها، shovelها و federation linkها. | توپولوژی Artemis، با نقش HA که از هر نود poll می‌شود. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/flow-dark.webp"><img src="docs/img/readme/flow-light.webp" alt="صفحهٔ Flow یک کلاستر Artemis: لایه‌های قابل نمایش، و گرافی از producerها از راه destinationها تا subscriptionهایی که به آن‌ها مسیر می‌دهند، هر مسیر با نرخش و هر subscription بدون مصرف‌کننده به رنگ قرمز."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/messages-dark.webp"><img src="docs/img/readme/messages-light.webp" alt="پیام‌های یک topic در Kafka از offset 5: گروه‌هایی که آن را می‌خوانند با lag هرکدام، یک ردیف برای هر رکورد با کلید، partition، offset و فیلدهای بدنهٔ JSON آن، و کنار فهرست بدنهٔ کامل رکورد بازشده."></picture> |
| Flow: از producerها از راه destinationها و مسیرها تا subscriptionها و مصرف‌کننده‌ها. | رکوردهای هر topic از یک offset، با فیلتر SQL WHERE. |

<div dir="rtl" align="right">

Rahdar از طریق [OpenBroker](https://github.com/sudoitir/openbroker)، یک SDK متن‌باز بروکر با یک درایور برای هر سیستم، با بروکرها صحبت می‌کند. صفحه‌هایی که همهٔ سیستم‌ها دارند (estate، subscriptionها و destinationها، مرور پیام‌ها، purge، گزارش ممیزی، API و MCP) روی هر کدام و با واژگان خودِ همان سیستم کار می‌کنند، و کاری که یک کلاستر نتواند انجام دهد نشان داده نمی‌شود و همراه با دلیل در تنظیمات همان کلاستر فهرست می‌شود.

</div>

| سیستم | پشتیبانی‌شده | راهنما |
| --- | --- | --- |
| Apache Kafka® | نسخهٔ ۲٫۱ و بالاتر، در حالت KRaft و ZooKeeper | [Kafka](https://rahdar.dev/guide/kafka) |
| RabbitMQ | نسخهٔ ۳٫۱۳ و بالاتر (۴.x آزمایش شده) | [RabbitMQ](https://rahdar.dev/guide/rabbitmq) |
| Apache ActiveMQ® Classic | نسخهٔ ۵٫۱۸ و بالاتر (۶.x آزمایش شده) | [راهنمای ActiveMQ Classic](https://rahdar.dev/fa/guide/activemq) |
| Apache ActiveMQ® Artemis | نسخهٔ ۲٫۳۳٫۰ و بالاتر | [راهنما](https://rahdar.dev/fa/guide/) |

<div dir="rtl" align="right">

جزئیات و آنچه بیرون از این بازه‌ها رخ می‌دهد: [نسخه‌های پشتیبانی‌شدهٔ بروکر](https://rahdar.dev/guide/supported-versions).

### Apache Kafka

- **[Consumer groupها](https://rahdar.dev/guide/kafka#consumer-groups)**: groupهای classic، consumer و share همراه با وضعیت، اعضا و lag. lag یک تخمین است و همین‌طور علامت‌گذاری می‌شود: بازش کنید تا همهٔ partitionها را ببینید، کندترین اول، با offset ثبت‌شده، انتهای لاگ و سن نمونه.
- **[Reset کردن offsetها](https://rahdar.dev/guide/kafka#reset-offsets)**: به earliest، latest، یک زمان یا یک offset، با پیش‌نمایش برای هر partition از آنچه group رد می‌کند یا دوباره می‌خواند. groupی که عضو دارد، با نام اعضا، رد می‌شود؛ reset روی همان وضعیتی اجرا می‌شود که پیش‌نمایش شد، با نگه‌داشتن دکمه تأیید می‌شود، جایی که دروازه روشن است منتظر تأیید می‌ماند، و با offsetهای پیش و پس از آن ممیزی می‌شود، پس می‌شود آن را برگرداند.
- **[پیکربندی topic](https://rahdar.dev/guide/kafka#topic-configuration)**: هر تنظیم همراه با اینکه مقدارش از کجا می‌آید، با تغییر از راه یک بازبینی که بروکر پیش از اعمال هر چیزی اعتبارسنجی‌اش می‌کند.
- **[ACLها](https://rahdar.dev/guide/kafka#acls)**: فهرست، افزودن و حذف، همراه با دسترسی مؤثر هر principal پیش و پس از تغییر.
- **[تراکنش‌ها](https://rahdar.dev/guide/kafka#transactions)**: تراکنش معلقی که consumerهای read-committed را عقب نگه می‌دارد علامت می‌خورد، و abort کردنش پیش‌نمایش دارد، با نگه‌داشتن دکمه تأیید و ممیزی می‌شود.
- **[نمای کلاستر](https://rahdar.dev/guide/kafka#the-cluster-view)**: هر بروکر، اینکه Rahdar از آدرس advertise‌شده‌اش به آن رسیده یا نه، اینکه کدام بروکرها replicaها را شریک‌اند، و quorum کنترلرهای KRaft.
- **روی صفحه‌های مشترک**: یک topic را بر اساس partition و offset یا زمان مرور کنید، بدون پیوستن به group؛ رکوردهای نخوانده یک group را purge کنید یا یک topic را truncate کنید، با گفتن دامنهٔ اثر، از جمله هر groupی که رکوردهای نخوانده‌اش را از دست می‌دهد.

### RabbitMQ

- **[ثبت کلاستر](https://rahdar.dev/guide/rabbitmq#register-a-cluster)**: URLهای مدیریت و endpointهای AMQP اختیاری با یک حساب؛ بررسی به هر endpoint جداگانه می‌رسد و هر نود، alarmهایش و هر partition شبکه را نام می‌برد.
- **[نودها](https://rahdar.dev/guide/rabbitmq#nodes)**: نسخه، مدت کارکرد، listenerها و pluginها؛ alarm حافظه یا دیسک علامت می‌خورد چون همهٔ publisherها را مسدود می‌کند.
- **[Virtual hostها، bindingها، policyها و permissionها](https://rahdar.dev/guide/rabbitmq#virtual-hosts)**: هر تغییر ابتدا پیش‌نمایش می‌شود، تغییرهای مخرب با نگه‌داشتن دکمه تأیید می‌شوند، هرجا دروازهٔ تأیید روشن است نگه داشته می‌شوند و در audit ثبت می‌شوند. پیش‌نمایش یک policy صف‌ها و exchangeهایی را که با آن می‌خوانند فهرست می‌کند.
- **[Shovel و federation](https://rahdar.dev/guide/rabbitmq#shovels-and-federation)**: shovelهای پویا و لینک‌های federation با وضعیتشان، با نشانی‌های بدون اعتبارنامه.
- **روی صفحه‌های مشترک**: صف‌های classic، quorum و stream با backlog که تخمین علامت‌گذاری می‌شود (stream backlog ندارد)؛ مرور یک stream با offset بدون برداشتن هیچ پیامی؛ انتشار پیام از راه یک exchange و اعلام اینکه هیچ صفی آن را نگرفته است. منبعی که با همان پیکربندی دوباره ساخته شود از قبلی تشخیص داده نمی‌شود، و تأیید همین را می‌گوید.

### Apache Artemis

- **توپولوژی**: جفت‌های live/backup و وضعیت replication آن‌ها. نقش HA در هر چرخه از تک‌تک نودها poll می‌شود و هرگز از پیکربندی خوانده نمی‌شود؛ اگر در یک جفت دو نود هم‌زمان live باشند، هشدار split-brain داده می‌شود.
- **[Flow](https://rahdar.dev/guide/flow)**: کدام اپلیکیشن به کدام آدرس پیام می‌فرستد، آن آدرس از مسیر divertها، bridgeها و پرش‌های کلاستر به کدام صف‌ها می‌رسد، و چه کسی با چه نرخی آن‌ها را مصرف می‌کند. مشکلاتی مثل انباشت پیام بدون مصرف‌کننده با کلمات روشن گفته می‌شوند، و از کلاینت‌ها فقط تا وقتی کسی صفحه را نگاه می‌کند نمونه‌برداری می‌شود.
- **[Message search](https://rahdar.dev/fa/guide/message-search)**: Artemis نمی‌تواند بگوید *سفارش ۴۴۷۱ کجا رفت*. تنها فیلتر سمت سرورش JMS selector است: فقط هدرها را می‌بیند و هیچ‌وقت بدنهٔ پیام را نه، آن هم هر بار فقط یک صف روی یک نود. Rahdar از پسش برمی‌آید:

</div>

```sql
SELECT * FROM "ORDER.*"
WHERE body->>'orderId' = '4471'
LIMIT 50
```

<div dir="rtl" align="right">

زبان کوئری فقط `SELECT` فقط‌خواندنی است و با فهرست ثابتی از ستون‌ها سنجیده می‌شود، پس هیچ کوئری‌ای نمی‌تواند چیزی را تغییر دهد. شرط‌های روی هدر به JMS selector تبدیل می‌شوند و هزینه‌ای ندارند؛ شرط‌های روی بدنه نیاز به پیمایش دارند، و **نوار plan پیش از اجرای کوئری می‌گوید کدام حالت است**. کوئری‌ای که از سقف هزینه بگذرد همراه با برآوردش رد می‌شود، نه اینکه بی‌صدا نتیجه‌اش بریده شود. می‌توانید tail زنده اضافه کنید یا برای یک صف [capture کامل](https://rahdar.dev/fa/guide/message-capture) را روشن کنید: یک کپی با ظرفیت محدود روی خود بروکر که Rahdar آن را تخلیه می‌کند، تا حتی پیامی که بین دو poll مصرف شده هم قابل پیدا کردن باشد.

- **منابع همهٔ نودها**: صف‌ها، آدرس‌ها، مصرف‌کننده‌ها، نشست‌ها، اتصال‌ها و تولیدکننده‌ها در یک جدول مجازی؛ هر ردیف نشان می‌دهد مال کدام نود است و از طریق SSE به‌روز می‌ماند.
- **عملیات روی پیام**: مرور، ارسال، جابه‌جایی، retry، منقضی‌کردن، حذف و purge. هر فراخوانی تغییردهنده `?dryRun=true` را می‌پذیرد، عملیات گروهی در سمت سرور سقف دارند و نتیجه به تفکیک نود گزارش می‌شود.
- **ردیابی request-reply**: درخواست‌ها در همهٔ آدرس‌ها و نودها به پاسخ‌هایشان وصل می‌شوند و آمار تأخیر و timeout با انتظاراتی که تعریف کرده‌اید سنجیده می‌شود.
- **[پیکربندی بروکر](https://rahdar.dev/fa/guide/broker-configuration)**: address settingها، security settingها، divertها، bridgeها و صف‌هایی را که کلاستر باید داشته باشد تعریف کنید و مسیریابی بینشان را روی یک بوم بچینید. آن‌ها را اول روی یک نود قناری اعمال کنید، در حالی که پیش از هر نوشتنی همهٔ خطرها گفته می‌شود، یا به‌صورت بخشی از `broker.xml` خروجی بگیرید و ببینید هر نود کجا از تعریف فاصله گرفته است. در اولین اجرا، Rahdar وضعیت فعلی کلاستر را به‌عنوان نسخهٔ ۱ پیشنهاد می‌دهد؛ بی‌اجازهٔ شما چیزی پذیرفته نمی‌شود، و هیچ bridgeای هرگز پذیرفته نمی‌شود، چون بروکر فقط بخشی از آن را گزارش می‌کند.
- **[بازبینی راه‌اندازی](https://rahdar.dev/guide/setup-review)**: پیکربندی HA، کلاسترینگ، ماندگاری و ایمنی پیام در هر کلاستر با اشتباه‌های شناخته‌شده سنجیده می‌شود: یک جفت replication تنها که نمی‌تواند در رأی‌گیری quorum برنده شود، redistribution که روی `-1` مانده، connectorی که `localhost` را اعلام می‌کند، نبودِ آدرس dead-letter. هر یافته شواهدش را به تفکیک نود و اصلاحیهٔ `broker.xml` را همراه دارد، و می‌توان آن را با ذکر دلیل و به‌صورت ثبت‌شده، به‌عنوان ریسکی شناخته‌شده پذیرفت.
- **[ارسال هشدار](https://rahdar.dev/guide/alert-delivery)**: Slack، Microsoft Teams، PagerDuty (incidentها همراه با هشدار باز و بسته می‌شوند)، ایمیل و webhookهای امضاشده؛ هرکدام پیش از ذخیره آزمایش می‌شود و گزارش ارسال می‌گوید چرا یک اعلان نرسیده است.
- **[حاکمیت داده](https://rahdar.dev/guide/data-governance)**: هدرها و propertyهای حساس پوشانده می‌شوند، اطلاعات شخصی (PII) خودکار دسته‌بندی می‌شود و پوشاندنشان به نقش بیننده بستگی دارد.
- **حاکمیت**: احراز هویت در همه‌جا، نقش‌ها و مجوزها در سه سطح سراسری ← محیط ← کلاستر، توکن‌های API، OIDC/SSO اختیاری، و گزارش ممیزی‌ای که هر تغییر و نتیجه‌اش را ثبت می‌کند.
- **[سرور MCP](https://rahdar.dev/fa/guide/mcp)**: همین قابلیت‌ها برای دستیار هوش مصنوعی، با همان مجوزها و همان گزارش ممیزی. ابزارهای `kafka_*` آن چیزی را تغییر نمی‌دهند که پیش‌تر پیش‌نمایش داده نشده باشد، و هرجا دروازهٔ تأیید روشن است منتظر یک انسان می‌مانند.
- **[تأیید نفر دوم](https://rahdar.dev/fa/guide/approvals)**: تغییرهایی که خودتان انتخاب می‌کنید، مثل هر purge در production، پیش از اجرا به تأیید نفر دوم نیاز دارند. بخشی از خود Rahdar است و پلاگین نمی‌خواهد.
- **[پلاگین‌ها](https://rahdar.dev/guide/plugins)**: فایل `.jar` یک پلاگین را از رابط کاربری نصب کنید؛ با صفحه‌ها، API، ابزارهای دستیار و داده‌های مخصوص خودش. پیش از تأیید، هر کاری که می‌تواند بکند نشان داده می‌شود و جز در صورت نیاز، راه‌اندازی مجدد لازم نیست. به‌روزرسانی‌ها نشان می‌دهند چه چیزی عوض می‌شود و قابل بازگشت‌اند؛ پلاگینی که خطا بدهد هرگز Rahdar را از کار نمی‌اندازد. برای شروع یک پلاگین از [قالب آماده](examples/plugin-template) استفاده کنید.

## چرا

«راهدار» (*Rahdar*) از «راه» + «دار» (نگه‌دارنده) ساخته شده است: نگهبانی که همهٔ راه‌هایی را که پیام‌هایتان می‌پیمایند باز و امن نگه می‌دارد.

Rahdar **هر کلاستری را که اجرا می‌کنید در یک estate** می‌گذارد، بروکرش هر چه باشد. سلامت روی یک مقیاس سنجیده می‌شود و همهٔ backlogها در یک جدول‌اند، بدترین اول: صف‌های Artemis و groupهای Kafka کنار هم، هر کدام با نام خودش. هر عدد می‌گوید چقدر مطمئن است: عمق یک صف Artemis دقیق است، lag یک group در Kafka تخمین است و تفکیک هر partition را همراه دارد، و عددی که Rahdar نتواند بخواند همین را می‌گوید، نه اینکه صفر نشان بدهد. هیچ کار مخربی پیش از آن‌که ببینید چه می‌کند اجرا نمی‌شود، و جایی که دروازهٔ تأیید روشن است، نفر دوم باید تأییدش کند.

## چطور کار می‌کند

چهار قاعده در سراسر محصول برقرار است:

- **از پایه، هوای بروکر را دارد.** خواندن‌ها دسته‌ای است (در Artemis، برای هر نود یک POST به Jolokia، هرگز یکی برای هر صف)، polling لایه‌بندی شده و برای هر نود محدودیت نرخ وجود دارد. Rahdar هرگز نباید دلیل از پا افتادن یک بروکر باشد.
- **پیش‌فرض، ایمنی است.** هر فراخوانی مخرب را می‌شود اول به‌صورت dry run اجرا کرد و دامنهٔ اثرش را می‌گوید، و purge، حذف، truncate و resetها با نگه‌داشتن دکمه‌ای که تعداد را نام می‌برد تأیید می‌شوند.
- **وضعیت از بروکرها می‌آید، نه از پیکربندی.** نقش‌های HA در Artemis از تک‌تک نودها poll می‌شود، و سلامت یک کلاستر Kafka از بروکرها و quorumش ساخته می‌شود.
- **صداقت دربارهٔ قابلیت‌ها.** هر صفحه فقط کاری را نشان می‌دهد که کلاستر متصل می‌تواند انجام دهد. بقیه در **Supported features** با دلیل و راه فعال‌کردن فهرست می‌شوند، که در Artemis همان `broker.xml` دقیق است.

Java 25 · Spring Boot 4.2 · PostgreSQL با Liquibase · React 19 + Vite + Mantine 9 · TanStack Router/Query/Virtual · React Flow · SDK [OpenBroker](https://github.com/sudoitir/openbroker) با درایورهای ActiveMQ Classic، Artemis، Kafka و RabbitMQ · SSE · یک ایمیج کانتینر. [معماری](https://rahdar.dev/reference/architecture) و [همهٔ تصمیم‌های ثبت‌شده](https://rahdar.dev/reference/adr/) را بخوانید.

## مشارکت

[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=coverage)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Maintainability](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=sqale_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Reliability](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=reliability_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Security](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=security_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)

پرسش‌ها و ایده‌ها را در [Discussions](https://github.com/sudoitir/rahdar/discussions/categories/q-a)، باگ‌ها را در [issues](https://github.com/sudoitir/rahdar/issues/new/choose) و آسیب‌پذیری‌ها را از طریق [گزارش خصوصی](https://github.com/sudoitir/rahdar/security/advisories/new) ([SECURITY.md](SECURITY.md)) مطرح کنید. برای بیلد به JDK 25، Node 26، Docker و [`just`](https://github.com/casey/just#packages) نیاز دارید؛ یک dev container هم آماده است.

</div>

یادداشت‌های مهندسی (انگلیسی): <https://rahdar.dev/blog/>

```bash
just dev-up          # Postgres + یک جفت واقعی primary/backup از Artemis + یک نود Kafka + Rahdar، از روی سورس
just dev             # یا: بک‌اند :8080 و Vite :5173 با هم، همراه با live reload
just verify          # همهٔ بررسی‌های CI
```

<div dir="rtl" align="right">

فرمان `ADMIN_PASSWORD=… just demo` (اجرای اول به `NEW_ADMIN_PASSWORD=…` و اجراهای بعدی به `ADMIN_TOTP_SECRET=…` هم نیاز دارند) دو جفت live/backup دیگر اضافه می‌کند و هر شش نود را با ترافیکی شبیه محیط واقعی پر می‌کند: divertها، یک bridge، پرش‌های کلاستر، صفی بدون مصرف‌کننده که مدام پرتر می‌شود، انباشت واقعی dead-letter و یک نود متوقف. همچنین یک کلاستر Kafka سه‌بروکره ثبت می‌کند، با groupهایی که عقب نمی‌مانند و groupهایی که عقب می‌افتند، یک topic فشرده‌شده (compacted)، ACLها و یک تراکنش معلق، و یک کلاستر RabbitMQ سه‌نودی. نام این کلاسترها در کنسول `eu-west-artemis`، `us-east-kafka` و `ap-south-rabbitmq` است. جز داشبورد و نمای کلی Artemis که دادهٔ نمونه نشان می‌دهند، تصاویر بالا از چنین استکی ضبط شده‌اند.

هر قابلیت از فرایند **OpenSpec** می‌گذرد و تصمیم‌های مهم به‌صورت [**ADR**](docs/adr/) ثبت می‌شوند. از [`CONTRIBUTING.md`](CONTRIBUTING.md) شروع کنید.

## انتشار نسخه‌ها

هر شبی که `main` اپلیکیشن را تغییر داده باشد، `sudoit1/rahdar:nightly` از آن ساخته می‌شود: آنچه نسخهٔ بعدی خواهد داشت. نسخهٔ پایدار را با دست می‌سازیم: Actions → Release، یا `gh workflow run release.yml -f ref=main`. آن اجرا کامیت را با CalVer (`YYYY.MM.PATCH`) تگ می‌کند و یک ایمیج را با سه نام می‌فرستد: `2026.12.0` (تغییرناپذیر)، `2026.12` (تازه‌ترین نسخهٔ همان ماه) و `latest`، و GitHub Release با عنوان «Rahdar 2026.12.0» را باز می‌کند. فایل jar و `.sha256` آن به [GitHub Release](https://github.com/sudoitir/rahdar/releases) پیوست می‌شود و یادداشت‌ها از پیام‌های commit ساخته می‌شوند. npm بستهٔ `@rahdar/plugin-sdk` را وقتی نسخهٔ پایدار آن را تغییر داده باشد منتشر می‌کند، و `@rahdar/client` را با هر نسخهٔ پایدار. API پلاگین و کلاینت جاوا وقتی به Maven Central می‌رسند که نگهدارنده همان نسخه را آنجا منتشر کند.

| تگ | چیست |
| --- | --- |
| `:latest` | نسخهٔ پایدار جاری |
| `:YYYY.MM` | تازه‌ترین نسخهٔ پایدار آن ماه |
| `:YYYY.MM.N` | یک نسخهٔ پایدار؛ تغییرناپذیر |
| `:nightly` | `main` در شب گذشته؛ نسخهٔ انتشار نیست، برای امتحان آنچه در راه است |

برای نصبی که نباید جابه‌جا شود یک تگ نسخه را پین کنید. تغییرات ناسازگار بالای یادداشت همان نسخه آمده‌اند.

## مجوز

[Apache-2.0](LICENSE)؛ همان مجوزی که خود Artemis و Kafka دارند.

Apache، Apache Kafka، Kafka، Apache ActiveMQ، ActiveMQ و Artemis نشان‌های تجاری بنیاد نرم‌افزار Apache هستند؛ RabbitMQ نشان تجاری مالک آن است. Rahdar به آن‌ها وابسته نیست و از سوی آن‌ها تأیید نشده است. این نام‌ها فقط برای توصیف بروکرهایی به کار رفته‌اند که Rahdar با آن‌ها کار می‌کند.

</div>

---

<div align="center">

اگر در وقتتان صرفه‌جویی کرد، با یک ⭐ به دیده‌شدنش کمک کنید.

</div>

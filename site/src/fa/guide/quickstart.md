---
title: "شروع سریع"
seoTitle: "نصب Rahdar با Docker Compose: شروع سریع | Rahdar"
description: "Rahdar و PostgreSQL آن را از ایمیج منتشرشده اجرا کنید، وارد شوید و اولین کلاستر Kafka، RabbitMQ یا Artemis را ثبت کنید."
---

# شروع سریع {#quickstart}

## امتحان کنید {#try-it}

یک فرمان، Rahdar را همراه با بروکرهای کوچک Kafka، RabbitMQ و Artemis راه می‌اندازد. بروکرها از پیش ثبت شده‌اند و پیام در آن‌ها جریان دارد:

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up
```

وقتی آماده شد، نشانی، نام کاربری و گذرواژه را چاپ می‌کند. اجرای اول حدود 900 مگابایت دانلود دارد و بعد از آن حدود یک دقیقه طول می‌کشد.

- **نیازها**: Docker با Compose نسخه 2.23.1 یا بالاتر و حدود 3 گیگابایت حافظه. برای پورت دیگر، `RAHDAR_TRY_PORT=9090` را پیش از `docker compose` بگذارید.
- **عمداً چیزی در آن خراب است**: یک consumer group در Kafka عقب می‌ماند و RabbitMQ از فاکتورها دست می‌کشد.
- **بروکرهای خودتان** را هم می‌توانید در آن ثبت کنید. نشانی بروکری که روی همین کامپیوتر است از آنجا `host.docker.internal` است. در Linux بروکر باید روی نشانی Docker bridge هم گوش بدهد، و بروکر Kafka باید نشانی‌ای را advertise کند که Rahdar به آن می‌رسد.
- **چیزی نگه داشته نمی‌شود.** فقط روی کامپیوتر خودتان جواب می‌دهد؛ با Docker Engine قدیمی‌تر از 28، دیگران در همان شبکه هم شاید به صفحه ورود برسند. با Ctrl+C متوقفش کنید و با `docker compose -p rahdar-try down -v` پاکش کنید.

## نصب با دستیار کدنویسی {#let-your-coding-agent-install-it}

این خط را در Claude Code، Codex، Cursor یا هر دستیاری که می‌تواند فرمان اجرا کند بگذارید:

```text
Read and follow https://rahdar.dev/deploy/SKILL.md
```

دستیار می‌پرسد چه می‌خواهید (نسخه‌ی آزمایشی، Docker یا Kubernetes، پایگاه داده‌ی تازه یا مال خودتان)، می‌گوید چه کاری خواهد کرد و بعد نصب می‌کند. گذرواژه‌ها و کلیدها در فایل‌هایی روی سیستم خودتان نوشته می‌شوند، نه در گفتگو. [متنی که دستیار می‌خواند](https://rahdar.dev/deploy/SKILL.md).

در Claude Code به شکل پلاگین هم هست: اول `/plugin marketplace add sudoitir/rahdar` و بعد `/plugin install rahdar@rahdar`.

## نصب {#install-it}

Rahdar به یک پایگاه داده PostgreSQL و دسترسی شبکه به بروکرهای شما نیاز دارد. کلاسترهای Kafka، RabbitMQ، ActiveMQ Classic و Artemis شما همان‌طور که هستند می‌مانند: آن‌ها را در رابط کاربری ثبت می‌کنید و هیچ‌چیز در این بخش بروکر راه نمی‌اندازد.

Rahdar و Postgres آن، از ایمیج منتشرشده:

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

نشانی <http://localhost:8080> را باز کنید و با نام کاربری `admin` و گذرواژه‌ای که آخرین خط چاپ می‌کند وارد شوید. این گذرواژه فقط یک بار نمایش داده می‌شود: در اولین ورود گذرواژه خودتان را انتخاب می‌کنید و تأیید دومرحله‌ای را هم راه می‌اندازید، چون نقش admin آن را الزامی می‌کند.

کاربر Postgres فایل `postgresql.conf` و فایل SQL را با دسترسی خودش می‌خواند، نه با دسترسی شما. اگر umask سیستم شما فایل‌های تازه را فقط برای مالک قابل‌خواندن می‌کند (`077`)، Postgres با خطای `could not open configuration file … Permission denied` متوقف می‌شود: دستور `chmod a+r ../postgres/*` را اجرا کنید و دوباره آن را بالا بیاورید. `just up` این کار را خودش انجام می‌دهد.

<details>
<summary>از روی clone با <code>just</code>، یا یک کانتینر تنها روی Postgres خودتان</summary>

[`just`](https://github.com/casey/just#packages) ابزار اجرای وظایفی است که این مخزن از آن استفاده می‌کند. اجرای `just` بدون آرگومان همه وظایف را گروه‌بندی‌شده فهرست می‌کند.

```bash
git clone https://github.com/sudoitir/rahdar && cd rahdar
just up
```

`just up` اول `just setup` را اجرا می‌کند: روی یک checkout تازه، فایل `deploy/compose/.env` را با `SECRET_KEY` و `DB_PASSWORD` تصادفی می‌نویسد و `RAHDAR_IMAGE` را روی تازه‌ترین تگ منتشرشده ثابت می‌کند. بعد دو replica از Rahdar را پشت HAProxy و روی یک Postgres بالا می‌آورد و منتظر می‌ماند تا جواب بدهند (`just up-single` فقط یک replica و بدون load balancer بالا می‌آورد). برای جلو بردن نسخه ثابت‌شده، بعداً دوباره `just setup` را اجرا کنید.

یک کانتینر تنها روی Postgres‌ای که از قبل دارید:

```bash
docker run -p 8080:8080 \
  -e RAHDAR_DB_URL=jdbc:postgresql://db:5432/rahdar \
  -e RAHDAR_DB_USER=rahdar \
  -e RAHDAR_DB_PASSWORD=... \
  -e RAHDAR_SECRET_KEY="$(openssl rand -base64 32)" \
  sudoit1/rahdar:latest
```

</details>

## اولین ورود {#first-login}

نام کاربری `admin` است. در اولین اجرا روی یک پایگاه داده خالی، گذرواژه ساخته می‌شود و **فقط یک بار** در لاگ کانتینر چاپ می‌شود. برای خواندنش، آخرین دستور بلوک بالا را دوباره اجرا کنید.

در اولین ورود باید گذرواژه جدید بگذارید. اگر گذرواژه اولیه را پیش از تغییر گم کنید، تنها راه بازیابی این است که ردیف آن را مستقیم در Postgres بازنشانی کنید: هنوز جریان بازنشانی گذرواژه وجود ندارد.

نقش داخلی **ADMIN** تأیید دومرحله‌ای می‌خواهد. بنابراین بلافاصله بعد از انتخاب گذرواژه، Rahdar از شما می‌خواهد یک برنامه authenticator راه بیندازید (کد QR را اسکن کنید و با یک کد تأیید کنید) یا یک passkey ثبت کنید، و ده کد بازیابی یک‌بارمصرف را فقط یک بار نشان می‌دهد. آن‌ها را نگه دارید: وقتی دستگاه‌تان گم شود، همین‌ها راه برگشت به حساب هستند. از آن به بعد هر ورود اول گذرواژه و بعد یک کد می‌خواهد.

اسکریپت یا `curl` هم به همین ترتیب وارد می‌شود. `POST /api/v1/auth/login` برای حسابی که فاکتور دوم دارد با `{"status": "SECOND_FACTOR_REQUIRED", …}` جواب می‌دهد و `POST /api/v1/auth/second-factor` بدنه `{"totpCode": "123456"}` را می‌گیرد. حسابی که هنوز فاکتوری ندارد، یکی را با `POST /api/v1/auth/mfa/totp` راه می‌اندازد (`secret` و یک `otpauthUri` برمی‌گرداند) و با `POST /api/v1/auth/mfa/totp/confirm` و `{"code": "123456"}` تأییدش می‌کند؛ این درخواست کدهای بازیابی را برمی‌گرداند. از کلیدهای API کد خواسته نمی‌شود.

## ثبت کلاستر {#register-a-cluster}

وارد شوید و به **Clusters → Register cluster** بروید (یا دکمه‌ای که روی estate خالی هست). ثبت کلاستر یک صفحه مستقل در `/clusters/new` است که می‌توانید به آن لینک بدهید: `/clusters/new?system=kafka` آن را روی Apache Kafka باز می‌کند. اول سیستم بروکر را انتخاب کنید. Rahdar سیستم‌هایی را که درایور آن‌ها را دارد فهرست می‌کند و بعد فقط اتصال همان سیستم را می‌پرسد. وقتی **Check connection** روی همین اطلاعاتِ واردشده موفق شد، به کلاستر یک نام، توضیح و محیط (environment) بدهید و **Register cluster** فعال می‌شود. تا آن موقع، و دوباره به‌محض اینکه بعد از بررسی یکی از اطلاعات تغییر کند، این دکمه غیرفعال می‌ماند و دلیلش کنار آن نوشته شده است.

اعتبارنامه‌ها با `RAHDAR_SECRET_KEY` رمزگذاری و ذخیره می‌شوند و دیگر نمایش داده نمی‌شوند.

### Apache Kafka {#apache-kafka}

یک یا چند **bootstrap servers** را به شکل `host:port` وارد کنید و با ویرگول، فاصله یا خط جدید از هم جدا کنید. پورت پیش‌فرض 9092 است، هر سرور زیر فیلد به‌صورت یک مورد جدا نمایش داده می‌شود، و سروری که با scheme نوشته شده باشد (`PLAINTEXT://k1:9092`) یا حساب کاربری داشته باشد رد می‌شود و پیام می‌گوید چه چیزی را باید بردارید. یک سرور کافی است: Rahdar بقیه بروکرها را از همان می‌پرسد.

**Security protocol** را انتخاب کنید: plaintext، TLS، SASL روی plaintext یا SASL روی TLS. پروتکل SASL **mechanism** را هم می‌پرسد: `PLAIN`، `SCRAM-SHA-256` یا `SCRAM-SHA-512` نام کاربری و گذرواژه می‌گیرند (یا هر دو را بدهید یا هیچ‌کدام) و `OAUTHBEARER` یک توکن می‌گیرد. SASL روی plaintext اعتبارنامه‌ها را رمزنشده می‌فرستد، پس فرم هشدار می‌دهد اما باز هم اجازه ثبت می‌دهد. برای پروتکل TLS می‌توانید یک **گواهی** انتخاب کنید: اینکه Rahdar به چه کسی اعتماد کند و به بروکری که گواهی کلاینت می‌خواهد چه نشان دهد. آن را پیش‌تر در **Administration → Certificates** اضافه کنید. بررسی نام میزبان همیشه روشن است: بروکری که گواهی‌اش نشانی تبلیغ‌شده خودش را نداشته باشد رد می‌شود. شناسه کلاینت (client id) زیر *Advanced* است.

**Check connection** نسخه Kafka را گزارش می‌دهد (جایی که بروکرها بیشتر از این نمی‌توانند بگویند، به‌صورت حد پایین) و همین‌طور حالت (mode) آن، هر بروکر با نشانی‌ای که **advertise** می‌کند و اینکه Rahdar در همان نشانی به آن رسیده یا نه، کوروم کنترلر یا دلیل در دسترس نبودنش، و کارهایی که حساب مجاز به انجامشان است. بررسی ناموفق علتش را می‌گوید و اینکه چه باید کرد:

| علت | معنی | قدم بعدی |
| --- | --- | --- |
| نام resolve نمی‌شود | DNS برای یکی از سرورها جوابی ندارد. | املای نام را بررسی کنید و ببینید شبکه Rahdar آن را resolve می‌کند. |
| اتصال رد شد | هیچ‌چیز روی آن پورت گوش نمی‌دهد. | پورت و listener را بررسی کنید. |
| اتصال timeout شد | یک فایروال یا مسیر، ترافیک را دور می‌اندازد. | مسیر شبکه از سمت Rahdar را بررسی کنید. |
| گواهی مورد اعتماد نیست، یا با نام میزبان نمی‌خواند | TLS شکست خورد. | گواهی‌ای انتخاب کنید که به گواهی بروکر اعتماد دارد، و ببینید گواهی نشانی تبلیغ‌شده را نام برده باشد. |
| احراز هویت ناموفق بود | بروکر اعتبارنامه‌ها را رد کرد. | mechanism، نام کاربری و secret را بررسی کنید. |
| حساب اجازه describe کردن کلاستر را ندارد | اعتبارنامه‌ها پذیرفته شدند، اما حساب مجوز لازم را ندارد. | مجوز `Describe` را روی کلاستر بدهید. این با رد شدن گذرواژه فرق دارد. |
| این نسخه Kafka پشتیبانی نمی‌شود | کلاستر از 2.1 قدیمی‌تر است. | [نسخه‌های پشتیبانی‌شده بروکر](/fa/guide/supported-versions) را ببینید. |

ممکن است یک bootstrap server جواب بدهد و در همان حال بروکری نشانی‌ای را تبلیغ کند که Rahdar به آن نمی‌رسد، مثلاً نامی که فقط داخل شبکه کلاستر resolve می‌شود. در این حالت بررسی، همان بروکر و نشانی تبلیغ‌شده‌اش را «نرسیده» اعلام می‌کند: **advertised listeners** هر بروکر باید از Rahdar در دسترس باشد. اگر به بعضی بروکرها رسیده باشد و به بعضی نه، بعد از یک هشدار که می‌گوید کلاستر در حالت degraded نمایش داده می‌شود، باز هم می‌توانید ثبت کنید.

هر کلاستر Kafka فقط یک بار ثبت می‌شود، با شناسه کلاستری که بروکرهایش گزارش می‌کنند. اگر بررسی کلاستری پیدا کند که قبلاً ثبت شده، حتی با نام دیگر، به همان کلاستر لینک می‌دهد و **Register cluster** غیرفعال می‌ماند.

### RabbitMQ {#rabbitmq}

آدرس‌های مدیریت، endpointهای اختیاری AMQP و حساب کاربری در [RabbitMQ](/fa/guide/rabbitmq#register-a-cluster) توضیح داده شده‌اند.

### Apache Artemis {#apache-artemis}

آدرس مدیریت یک بروکر کافی است. ثبت کلاستر و کمبودهای قابلیتی که اولین اجرا گزارش می‌کند در [Apache Artemis](/fa/guide/artemis#register-a-cluster) آمده است.

## بعدی {#next}

- [Configuration](/fa/guide/configuration): همه متغیرهایی که می‌خواند و آنچه یک reverse proxy لازم دارد
- [Broker configuration](/fa/guide/broker-configuration): تعریف آنچه یک کلاستر Artemis باید اجرا کند،
  و بستن کمبودهای قابلیتی که اولین اجرا گزارش می‌کند
- [Message search](/fa/guide/message-search): پرسیدن سؤالی که چند صف را پوشش می‌دهد
- [MCP server](/fa/guide/mcp): همین قابلیت‌ها برای یک دستیار

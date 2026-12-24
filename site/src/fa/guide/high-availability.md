---
title: "دسترس‌پذیری بالا"
seoTitle: "دسترس‌پذیری بالا: چند replica پشت load balancer | Rahdar"
description: "دو یا چند replica از Rahdar را پشت load balancer و روی یک Postgres اجرا کنید، با probeها، تخلیه نرم و failover."
---

# دسترس‌پذیری بالا {#high-availability}

replicaهای Rahdar بدون حالت (stateless) هستند: اگر چند replica یک پایگاه‌داده Postgres را به اشتراک بگذارند و پشت یک load balancer باشند، مثل یک نمونه رفتار می‌کنند. نشست‌ها، تنظیمات، مالکیت کلاسترها و عملیات در حال اجرا در پایگاه‌داده نگه‌داری می‌شوند و رویدادهای stream هم از همین راه به همه replicaها می‌رسند. برای همین load balancer به sticky session نیازی ندارد.

## استقرار مرجع {#the-reference-deployment}

فایل `deploy/compose/compose.ha.yaml` دو replica، HAProxy و Postgres را اجرا می‌کند، و CI با هر تغییر در image یک replica را در آن از کار می‌اندازد:

```bash
cp deploy/compose/.env.example .env      # set DB_*, SECRET_KEY
docker compose -f deploy/compose/compose.ha.yaml --env-file .env up -d
```

Postgres و HAProxy فایل‌هایی را که stack mount می‌کند (`deploy/postgres/*` و `deploy/compose/ha/haproxy.cfg`) با کاربر خودشان می‌خوانند. اگر clone را با umask سخت‌گیرانه (`077`) ساخته باشید، این فایل‌ها فقط برای مالک خوانا می‌مانند و هر دو سرویس با `Permission denied` بالا نمی‌آیند. نتیجه این است که هر replica در فراخوانی‌های پایگاه‌داده شکست می‌خورد و هیچ چیز روی پورت 8080 پاسخ نمی‌دهد. با `chmod a+r deploy/postgres/* deploy/compose/ha/haproxy.cfg` فایل‌ها را خوانا کنید؛ `just up` این کار را برای شما انجام می‌دهد.

`just up` همین stack را از روی یک clone و با secretهای تولیدشده اجرا می‌کند. Rahdar روی `http://127.0.0.1:8080` در دسترس است (برای تغییر آن `RAHDAR_BIND` را تنظیم کنید) و Postgres روی میزبان منتشر نمی‌شود. `just ha-failover` image را می‌سازد و همان آزمون failover را اجرا می‌کند که CI اجرا می‌کند: replicaی را که مالک یک کلاستر است از کار می‌اندازد، سپس replica دیگر را به‌صورت نرم متوقف می‌کند و بررسی می‌کند که در توقف نرم هیچ درخواستی شکست نخورد و هیچ رویداد stream گم نشود. replica دوم بعد از آماده شدن اولی شروع می‌شود، پس migrationهای schema فقط یک بار اجرا می‌شوند. Postgres در اینجا فقط یک container است و دسترس‌پذیری آن با خود شماست (سرویس مدیریت‌شده، Patroni و مانند آن). نشانی failover، سطح دسترسی‌ها و بودجه اتصال‌ها را در [اجرای Rahdar روی PostgreSQL خارجی](/reference/external-database) (انگلیسی) ببینید.

همه replicaها باید از یک `RAHDAR_SECRET_KEY` و یک پایگاه‌داده استفاده کنند.

## هر replica چه کاری می‌کند {#what-each-replica-does}

- **درخواست‌ها و streamها**: هر replica می‌تواند هر درخواستی را پاسخ بدهد. رویدادی که روی یک replica ایجاد شود ظرف یک ثانیه به کلاینت‌های همه replicaها می‌رسد، و کلاینتی که به replica دیگری وصل شود رویدادهای broker را که از دست داده بود دوباره دریافت می‌کند.
- **کار روی broker**: مالک هر کلاستر ثبت‌شده فقط یک replica است. همان replica آن را scrape می‌کند، اشتراک‌های اعلان آن را نگه می‌دارد، از آن نمونه می‌گیرد و capture آن را هماهنگ می‌کند. کلاسترها به‌طور مساوی بین replicaهای آماده پخش می‌شوند، پس افزودن یک replica بار را تقسیم می‌کند و چند برابر نمی‌کند.
- **کارهای سراسری نصب** (نظافت، نگه‌داری پارتیشن‌ها، sweepها) در هر tick یک بار و روی هر replicaی که اول برسد اجرا می‌شوند.

صفحه Settings → **Rahdar health** replicaها، وضعیت آن‌ها، آخرین زمان گزارش هر کدام و کلاسترهایی را که هر کدام مالک است فهرست می‌کند. اعداد نودهای broker در آن صفحه همان‌هایی است که replicaِ پاسخ‌دهنده می‌بیند.

## زمان‌بندی‌ها {#timings}

| رویداد | زمان |
| --- | --- |
| load balancer مسیریابی به replica از کار افتاده را متوقف می‌کند | حدود ۲ ثانیه (`inter 1s`، `fall 2`) |
| کلاسترهای replica از کار افتاده به دیگری منتقل می‌شوند | ظرف ۲۰ ثانیه |
| scrape و اشتراک‌های آن‌ها دوباره کار می‌کنند | ظرف ۲۵ ثانیه |
| replicaی که خاموش می‌شود کلاسترهایش را تحویل می‌دهد | ظرف ۱ ثانیه |
| replica جدید سهم خود از کلاسترها را می‌گیرد | ظرف ۱۰ ثانیه پس از آماده شدن |
| تنظیمی که روی یک replica تغییر کرده در همه اعمال می‌شود | ظرف ۲ ثانیه |

heartbeat، عمر lease، تأخیر drain و مهلت اجرا (run grace) به‌ترتیب `rahdar.ha.heartbeat` (۵ ثانیه)، `rahdar.ha.ttl` (۱۵ ثانیه)، `rahdar.ha.drain-delay` (۵ ثانیه) و `rahdar.ha.run-grace` (۲۰ ثانیه) هستند.

## Probeها {#probes}

| مسیر | زمانی 200 برمی‌گرداند که | کاربرد |
| --- | --- | --- |
| `/livez` | فرایند در حال اجراست | liveness و startup probe |
| `/readyz` | replica آماده است، به replicaهای دیگر دسترسی دارد و در حال drain نیست | readiness و health check برای load balancer |

هیچ‌کدام به broker وابسته نیستند: از کار افتادن یک broker هرگز باعث restart یا خارج شدن Rahdar از مسیر نمی‌شود. تا زمانی که migrationها اجرا نشده باشند، هیچ‌کدام از دو probe پاسخ نمی‌دهند. برای startup probe زمان کافی بگذارید تا migrationهای اولین بوت تمام شوند.

## خاموش کردن و restart مرحله‌ای {#shutting-down-and-rolling-restarts}

replica پس از دریافت `SIGTERM` این کارها را به ترتیب انجام می‌دهد:

1. `/readyz` را ناموفق می‌کند، کلاسترهایش را به replicaهای دیگر می‌دهد و به اندازه `drain-delay` صبر می‌کند تا load balancer متوجه شود.
2. به کلاینت‌های stream خود می‌گوید دوباره وصل شوند (آن‌ها فوراً به replica دیگری می‌روند و رویدادی از دست نمی‌دهند) و دیگر streamهای جدید را نمی‌پذیرد.
3. به عملیات گروهی و انتقال‌های در حال اجرا ۲۰ ثانیه فرصت می‌دهد تمام شوند، سپس آن‌ها را متوقف می‌کند و همراه با پیشرفتشان به‌عنوان قطع‌شده ثبت می‌کند.
4. کارهای خود را متوقف می‌کند، رکوردهای بافرشده را می‌نویسد و اتصال‌های broker را می‌بندد.

بین `SIGTERM` و `SIGKILL` دست‌کم ۴۵ ثانیه فاصله بگذارید (`stop_grace_period` در compose و `terminationGracePeriodSeconds` در Kubernetes). replicaها را یکی‌یکی restart کنید و منتظر بمانید تا هر کدام دوباره آماده شود.

اگر replicaی به‌جای خاموشی عادی از کار بیفتد، عملیات در حال اجرای آن ظرف یک دقیقه به‌عنوان قطع‌شده ثبت می‌شوند و کلاسترهایش مثل جدول بالا به replicaهای دیگر می‌روند.

## load balancer خودتان {#your-own-load-balancer}

هر load balancer از نوع HTTP کار می‌کند، به شرطی که:

- `GET /readyz` را بررسی کند و replica را بعد از یک یا دو شکست از مسیر خارج کند؛
- `GET /api/v1/stream` (Server-Sent Events) را بافر نکند: در nginx با `proxy_buffering off`؛ HAProxy و Traefik همان‌طور که هستند درست کار می‌کنند؛
- اتصال‌های بیکار را بیش از ۲۰ ثانیه باز نگه دارد، که فاصله keep-alive در stream است؛
- `%2F` و `%25` را در مسیر بدون تغییر عبور دهد، چون شناسه منبع به آن‌ها نیاز دارد (بخش [پشت reverse proxy](./configuration.md#reverse-proxy) را ببینید)؛
- به session affinity نیازی نداشته باشد.

فایل `deploy/compose/ha/haproxy.cfg` یک نمونه کارا است.

## محدودیت‌ها {#limits}

- هر replica یک اتصال اضافه به پایگاه‌داده نگه می‌دارد که برای گوش دادن به replicaهای دیگر استفاده می‌شود.
- محدودیت هر نود برای فراخوانی‌های مدیریتی برای هر replica جداگانه اعمال می‌شود، در فراخوانی‌هایی که اپراتور شروع می‌کند. polling زمان‌بندی‌شده برای هر کلاستر فقط یک مالک دارد.
- سری‌های متریک plugin همراه با مالکیت کلاستر بین replicaها جابه‌جا می‌شوند، پس `/actuator/prometheus` را روی همه replicaها scrape کنید.
- اگر plugin به restart نیاز داشته باشد، replicaی را که روی آن نصب شده restart می‌کند. بقیه در صورت امکان تغییر را بدون restart برمی‌دارند.
- در زمانی که مالک یک کلاستر عوض می‌شود، اعلان‌های broker (یعنی ورودی‌های تاریخچه Events) ممکن است در همان چند ثانیه انتقال از دست بروند یا دو بار ثبت شوند. وضعیت scrapeشده، مثل عمق صف‌ها و topology، تحت تأثیر قرار نمی‌گیرد.

## جفت‌های broker در Topology {#broker-pairs-in-topology}

هرچه تا اینجا گفته شد درباره replicaهای خود Rahdar بود. برای brokerهایی که Rahdar مدیریت می‌کند، **Topology** دسترس‌پذیری بالای هر جفت را نشان می‌دهد؛ هر وضعیت با کلمه بیان می‌شود و رنگ فقط تأکید است. هر جفت یک NodeID مشترک دارد. صفحه آن را یک گروه می‌کشد که به نام primary خودش نام‌گذاری شده («alpha pair»)، با دو نود در ترتیبی ثابت و وضعیت replication که با کلمه میان آن‌ها نوشته می‌شود.

| صفحه چه می‌گوید | معنی |
| --- | --- |
| Serving | نود پاسخ می‌دهد و خودش را active اعلام می‌کند |
| Replicating, in sync | backup از primary پیروی می‌کند |
| Not caught up | replication عقب است؛ failover در این لحظه ممکن است پیام‌ها را از بین ببرد |
| Standby | غیرفعال است و وضعیت replication گزارش نمی‌کند |
| Split brain | دو نود از یک جفت هم‌زمان سرویس می‌دهند. این وضعیت بحرانی است: هر دو کاشی علامت split می‌گیرند و سرایند گروه به رنگ danger درمی‌آید |
| Stopped | broker راه‌اندازی نشده است |
| Unreachable | Rahdar نتوانسته به آن برسد؛ خطا کنار این کلمه نمایش داده می‌شود |
| Not polled | نود پیدا شده اما نشانی مدیریت ندارد. آن را انتخاب کنید و از **Add a management URL** استفاده کنید |

یک نود را انتخاب کنید تا نقش، جفت، نسخه (با یادداشتی وقتی نسخه خارج از محدوده پشتیبانی‌شده یا آزمایش‌شده Rahdar است)، NodeID، نشانی‌ها، آخرین زمان پاسخ و روشی را که Rahdar آن را پیدا کرده ببینید. گزینه **Show as** نمودار را با جدولی از همان داده‌ها عوض می‌کند. اگر بیش از ۲۴ نود وجود داشته باشد، کاشی‌ها کوچک‌تر می‌شوند و صفحه این را اعلام می‌کند، و جفت‌های سالم جمع‌شده شروع می‌شوند؛ جدول همیشه همه نودها را فهرست می‌کند.

## نوشته‌های مرتبط {#related-posts}

- [دسترس‌پذیری بالا در Artemis و split brain](/fa/blog/2026-12-artemis-high-availability-live-backup-split-brain): چطور هر دو broker یک جفت live می‌شوند.
- [acks=all و min.insync.replicas](/fa/blog/2026-12-kafka-durability-acks-min-insync-replicas): وقتی یک broker از کار می‌افتد چه چیزی رکورد Kafka را حفظ می‌کند.
- [داشبورد ActiveMQ Artemis](/fa/blog/2026-12-artemis-dashboard): live، backup و split brain در یک صفحه.

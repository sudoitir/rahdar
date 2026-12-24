---
title: "پیکربندی"
seoTitle: "پیکربندی Rahdar: متغیرهای محیطی | Rahdar"
description: "متغیرهای محیطی‌ای که Rahdar می‌خواند، کدام‌ها الزامی‌اند و دو لایه‌ی پیکربندی آن."
---

# پیکربندی {#configuration}

## متغیرهای محیطی {#environment}

| متغیر | الزامی | توضیح |
|---|---|---|
| `RAHDAR_DB_URL` | بله | `jdbc:postgresql://host:5432/rahdar` |
| `RAHDAR_DB_USER` / `_DB_PASSWORD` | بله | - |
| `RAHDAR_DB_POOL_SIZE` | خیر | تعداد اتصال‌هایی که هر replica باز نگه می‌دارد، به‌طور پیش‌فرض 16. مجموع اتصال‌های همه‌ی replicaها، به‌اضافه‌ی اتصال گوش‌دهنده‌ی هر کدام و pool افزونه‌ها، باید کمتر از `max_connections` سرور بماند. درخواستی که بیش از ۵ ثانیه منتظر اتصال بماند شکست می‌خورد و کوئری‌ای که از ۳۰ ثانیه بگذرد لغو می‌شود. فقط Message search، خروجی‌گرفتن‌ها و نگهداری برای تراکنش خودشان این سقف را بالاتر می‌برند |
| `RAHDAR_SECRET_KEY` | با provider از نوع `env` | کلیدی که همه‌ی رازهای ذخیره‌شده را محافظت می‌کند. Base64 یک کلید **دقیقاً ۳۲ بایتی** باشد، وگرنه برنامه بالا نمی‌آید: `openssl rand -base64 32`. برای نگه‌داشتن چند نسخه‌ی کلید، [رازها و چرخش کلید](#secrets-and-key-rotation) را ببینید |
| `RAHDAR_CAPTURE_BROKER_ROLE` | برای capture | نقشی که کاربر broker خودِ Rahdar دارد. صف‌های capture به همین نقش محدود می‌شوند و تا وقتی تنظیم نشود، ضبط پیام رد می‌شود. نقش اختصاصی بسازید و از `amq` پیش‌فرض استفاده نکنید |
| `RAHDAR_CONFIG_ENCRYPT_KEY` | خیر | مقدارهای `{cipher}` ذخیره‌شده در `rahdar_config_property` را رمزگشایی می‌کند. این کلید باید با `RAHDAR_SECRET_KEY` **متفاوت** باشد و نباید یکی را برای دیگری دوباره به کار ببرید |
| `RAHDAR_PUBLIC_URL` | برای passkeyها | نشانی‌ای که کاربران Rahdar را با آن باز می‌کنند، مثلاً `https://rahdar.example.com` (property با نام `rahdar.public-url`؛ قبلاً `rahdar.alerting.public-url` بود). اگر تنظیم شده باشد، اعلان‌های هشدار به صفحه‌ی هشدارهای همان کلاستر لینک می‌دهند، [ارسال هشدارها](/fa/guide/alert-delivery) را ببینید. **passkeyها** هم به همین نشانی بسته‌اند: بدون آن، کاربران هنوز می‌توانند از برنامه‌ی احراز هویت (authenticator app) استفاده کنند ولی نه از passkey، و صفحه‌ی حساب کاربری همین را می‌گوید. passkey به host وابسته است؛ پس تغییر host (نه فقط port یا مسیر) همه‌ی passkeyهای ثبت‌شده با host قبلی را بی‌اثر می‌کند. کدهای بازیابی و برنامه‌های احراز هویت همچنان کار می‌کنند. اگر مقدار چیزی غیر از نشانی `http` یا `https` باشد، راه‌اندازی شکست می‌خورد |
| `RAHDAR_SWAGGER_UI_ENABLED` | خیر | با مقدار `true`، Swagger UI را در `/swagger-ui.html` ارائه می‌کند. به‌طور پیش‌فرض خاموش است؛ سند OpenAPI در `/v3/api-docs` همیشه ارائه می‌شود. |
| `RAHDAR_IDENTITY_LOCAL_RECOVER` | خیر | **راه اضطراری (break-glass).** یک نام کاربری محلی. Rahdar هنگام راه‌اندازی آن حساب را باز می‌کند، برنامه‌ی احراز هویت، passkeyها، کدهای بازیابی و دستگاه‌های مورد اعتمادش را حذف می‌کند، توکن‌های API آن را باطل می‌کند، در ورود بعدی تغییر گذرواژه را اجباری می‌کند، نشست‌هایش را پایان می‌دهد و این کار را در audit trail و یک هشدار در لاگ ثبت می‌کند. وقتی تنها مدیر سیستم هم دستگاهش و هم کدهای بازیابی‌اش را از دست داده است از آن استفاده کنید. **بعد از راه‌اندازی مجدد آن را بردارید**، وگرنه راه‌اندازی بعدی دوباره حساب را بازیابی می‌کند. نام کاربری ناشناخته به‌صورت خطا لاگ می‌شود و چیزی را تغییر نمی‌دهد. مدیر با گذرواژه‌ی فعلی وارد می‌شود، گذرواژه‌ی جدید می‌گذارد و فاکتور تازه‌ای ثبت می‌کند |
| `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` | پشت proxy خارج از بازه‌های خصوصی | یک عبارت منظم (regular expression) که با نشانی reverse proxyهای شما جور باشد. فقط این نشانی‌ها اجازه دارند نشانی کلاینت را با `X-Forwarded-For` تعیین کنند؛ محدودیت‌های ورود و audit trail از همین نشانی استفاده می‌کنند. مقدار پیش‌فرض به loopback، `10/8`، `172.16/12`، `192.168/16` و `fc00::/7` اعتماد می‌کند. هرگز آن را خالی نگذارید، چون به همه‌ی کلاینت‌ها اعتماد می‌شود |
| `JAVA_OPTS` | خیر | پیش‌فرض `-XX:MaxRAMPercentage=50` است |

## رازها و چرخش کلید {#secrets-and-key-rotation}

هر رازِ ذخیره‌شده با یک data key تصادفی مخصوص خودش مهروموم می‌شود و آن data key را یک **key-encryption key** (KEK) نسخه‌دار می‌پیچد. رازها شامل اعتبارنامه‌های broker و bridge، رازهای کانال‌های اعلان، رازهای افزونه‌ها و نسخه‌ی اصلی مهروموم‌شده‌ی پیام‌ها در governance هستند.
KEKها را یک key provider فراهم می‌کند. provider یک بار، هنگام راه‌اندازی، انتخاب می‌شود و راه جایگزینی وجود ندارد: اگر provider نتواند کلید معتبری بدهد، Rahdar بالا نمی‌آید و نام provider را می‌گوید.

### Providerها {#providers}

`rahdar.secrets.provider` یکی از آن‌ها را انتخاب می‌کند. در متغیر محیطی، خط تیره و نقطه هر دو به زیرخط (_) تبدیل می‌شوند؛ پس `rahdar.secrets.vault.uri` می‌شود `RAHDAR_SECRETS_VAULT_URI`.

| Provider | کلیدها کجا هستند | تنظیمات (مقدار پیش‌فرض در کروشه) |
|---|---|---|
| `env` (پیش‌فرض) | `RAHDAR_SECRET_KEY`: یک کلید base64 ساده (نسخه‌ی ۱) یا `1=<b64>,2=<b64>` برای چند نسخه | ندارد |
| `file` | یک پوشه از فایل‌های `kek-<n>` (base64 یک کلید ۳۲ بایتی؛ `n` شماره‌ی نسخه است). volume یک Kubernetes Secret که mount شده باشد مناسب است | `rahdar.secrets.file.directory` |
| `vault` | HashiCorp Vault KV نسخه‌ی ۲. فیلد `kek` هر نسخه‌ی زنده‌ی KV یک نسخه‌ی کلید است | `rahdar.secrets.vault.uri`، `.mount` [`secret`]، `.path`، `.oidc-path` [برابر `.path`]، `.authentication` [`token`؛ یا `approle`، `kubernetes`]، `.token`، `.role-id`، `.secret-id`، `.kubernetes-role`، `.kubernetes-token-path` [`/var/run/secrets/kubernetes.io/serviceaccount/token`] |
| `kubernetes` | یک Kubernetes Secret با کلیدهای `kek-<n>` که با service account پاد از طریق API server خوانده می‌شود | `rahdar.secrets.kubernetes.secret-name`، `.namespace` [namespace خودِ پاد]، `.api-url` [`https://kubernetes.default.svc`]، `.token-path` [`/var/run/secrets/kubernetes.io/serviceaccount/token`]، `.ca-path` [`/var/run/secrets/kubernetes.io/serviceaccount/ca.crt`] |

service account مربوط به provider از نوع `kubernetes` فقط روی همان یک Secret به دسترسی `get` نیاز دارد.

هر کلید باید base64 دقیقاً ۳۲ بایت باشد. نسخه‌ی کلید همان عددی است که در نامش آمده (`kek-2`، یا `2=` در متغیر محیطی، یا نسخه‌ی KV در Vault).

### Vault به‌طور پیش‌فرض نسخه‌های کمی نگه می‌دارد {#vault-keeps-few-versions-by-default}

KV نسخه‌ی ۲ از هر راز فقط **۱۰ نسخه** نگه می‌دارد و با نوشته‌شدن نسخه‌ی یازدهم قدیمی‌ترین را پاک می‌کند. هر نوشتن یک نسخه حساب می‌شود، حتی اگر فقط `oidc-client-secret` را عوض کند. پاک‌شدن نسخه‌ای که رازهای ذخیره‌شده هنوز زیر آن پیچیده شده‌اند، آن رازها را ناخوانا می‌کند. پس:

- `max_versions` را روی آن مسیر بالا ببرید (مثلاً `vault kv metadata put -max-versions=0 secret/rahdar` که در آن `0` یعنی نامحدود).
- `oidc-client-secret` را با `rahdar.secrets.vault.oidc-path` در مسیر جدا نگه دارید تا ویرایش آن هیچ‌وقت نسخه‌ای به مسیر کلید اضافه نکند.
- نسخه‌ای را که هنوز استفاده می‌شود هرگز پاک یا destroy نکنید. **Administration → Encryption keys** نسخه‌ای را که رازهای ذخیره‌شده از آن استفاده می‌کنند ولی provider ندارد، به‌عنوان missing فهرست می‌کند و لاگ هم با شماره‌ی نسخه و تعداد هشدار می‌دهد.

### راز کلاینت OIDC {#the-oidc-client-secret}

راز کلاینت OIDC را هم provider می‌دهد، با نام `oidc-client-secret`: کلید فایل یا Kubernetes Secret با همین نام، فیلد `oidc-client-secret` در آخرین نسخه‌ی `.oidc-path` در Vault، یا `RAHDAR_OIDC_CLIENT_SECRET` با provider از نوع `env`. آن را فقط همین‌جا تنظیم کنید: اگر provider از نوع `env` نباشد، راز کلاینتی که در تنظیمات OIDC خودِ Rahdar وارد شود خطا است.

### چرخش کلید {#rotating-the-key}

چرخش آنلاین است. همه‌ی رازها را بدون توقف سرویس و بدون اینکه هیچ رازی به‌صورت آشکار خوانده شود، به نسخه‌ی تازه‌ی کلید می‌برد.

1. نسخه‌ی تازه‌ای به provider اضافه کنید (`kek-2`، `1=…,2=…` یا یک نسخه‌ی جدید KV). **نسخه‌ی قدیمی را نگه دارید.**
2. در **Administration → Encryption keys** گزینه‌ی **Rotate key** را بزنید. به مجوز `settings:write` و یک ورود اخیر نیاز دارد. همین کار معادل `POST /api/v1/settings/secrets/rotations` است.
3. رازهای تازه فوراً از نسخه‌ی جدید استفاده می‌کنند. یک job پس‌زمینه بقیه را دسته‌دسته دوباره می‌پیچد. چرخش را تا رسیدن به **Succeeded** دنبال کنید: دست‌کم ۳۰ ثانیه بعد از شروع صبر می‌کند تا همه‌ی replicaها نسخه‌ی جدید را بشناسند، و در این فاصله می‌توانید با خیال راحت Rahdar را راه‌اندازی مجدد کنید.
4. کلید قدیمی را فقط بعد از آن از provider حذف کنید. **Security** ردیف‌های زیر هر نسخه را می‌شمارد، پس می‌بینید یک نسخه‌ی قدیمی کی دیگر استفاده نمی‌شود.

اگر چرخش شکست خورد (خطایش store و ردیف را نام می‌برد)، کلیدهای قدیمی را در provider نگه دارید، علت را رفع کنید و دوباره شروعش کنید: فقط آنچه هنوز زیر نسخه‌ای قدیمی‌تر است دوباره پیچیده می‌شود. حذف زودهنگام کلید قدیمی رازهای زیر آن را ناخوانا می‌کند و تنها راه بازگشت این است که آن‌ها را دوباره وارد کنید.

### تغییر provider {#changing-provider}

1. کلید فعلی را در provider جدید با شماره‌ی نسخه‌ای **دست‌کم برابر** نسخه‌ی فعلی بگذارید.
2. `rahdar.secrets.provider` (و تنظیمات آن) را عوض و راه‌اندازی مجدد کنید. Rahdar فقط وقتی بالا می‌آید که provider جدید نسخه‌ی فعلی را داشته باشد.
3. نسخه‌ی جدیدتری به provider جدید اضافه کنید و مثل بالا به آن بچرخید. فقط بعد از آن provider قدیمی را کنار بگذارید.

### ارتقا از نسخه‌ی قدیمی‌تر {#upgrading-from-an-earlier-version}

رازهایی که نسخه‌های قدیمی‌تر ذخیره کرده‌اند در اولین راه‌اندازی دور ریخته می‌شوند، چون قالب ذخیره‌سازی عوض شده است. اعتبارنامه‌های broker (کلاسترها و bridgeها)، رازهای کانال‌های اعلان و رازهای افزونه‌ها را دوباره وارد کنید. نسخه‌های اصلی governance که قبلاً مهروموم شده‌اند دیگر در دسترس نیستند. چیز دیگری از دست نمی‌رود.

### پنهان‌سازی {#redaction}

گذرواژه‌ها، توکن‌ها، کلیدهای API، مقدارهای bearer، user-info در URL و کلیدهای خصوصی در لاگ‌ها، پارامترهای audit، پاسخ‌های خطا و خروجی broker.xml به‌صورت `[redacted]` پوشانده می‌شوند، حتی اگر رازی از مسیری برسد که Rahdar انتظارش را نداشت. Rahdar فقط روی console لاگ می‌نویسد.

## ویژگی‌ها {#features}

هر ویژگی اختیاری را می‌شود هنگام راه‌اندازی خاموش کرد و تا وقتی خاموشش نکنید روشن است:

```bash
RAHDAR_FEATURES_SQL_ENABLED=false        # rahdar.features.sql.enabled
```

شناسه‌ها این‌ها هستند: `queues`، `resources`، `messages`، `routing`، `metrics`، `alerting`،
`events`، `rr`، `sql`، `brokerconfig`، `triage`، `mcp`، `apitokens`، `identity-local`
و `identity-oidc`. در متغیر محیطی خط تیره به زیرخط تبدیل می‌شود. ویژگی خاموش صفحه، API و ابزار دستیار ندارد: ورودی منوی آن نیست، نشانی‌اش توضیح می‌دهد که خاموش است و نام همین property را می‌گوید، و API آن با `404 feature-disabled` جواب می‌دهد. جدول‌هایش همچنان migrate می‌شوند، پس روشن‌کردن دوباره فقط یک راه‌اندازی مجدد است. kernel و platform (کلاسترها، brokerها، scrape، امنیت، audit، تنظیمات، stream) را نمی‌شود خاموش کرد، و ویژگی‌ای را که ویژگی دیگری `requires` می‌کند تا وقتی آن یکی روشن است نمی‌شود خاموش کرد: Rahdar بالا نمی‌آید و می‌گوید کدام.

`GET /api/v1/manifest` فهرست چیزهایی را که در این نصب روشن است برمی‌گرداند.

## Consumer health {#consumer-health}

| Property | پیش‌فرض | توضیح |
|---|---|---|
| `rahdar.consumer-health.quiet-up-to` | 100000 | صف dead-letter یا صف پیام‌های منقضی‌شده تا این تعداد پیام را می‌تواند بدون مصرف‌کننده نگه دارد؛ بیشتر از آن، نداشتن مصرف‌کننده گزارش می‌شود. این صف‌ها در Artemis و ActiveMQ Classic مدت نگهداری ندارند و آن‌قدر بزرگ می‌شوند که broker جلوی تولیدکننده‌ها را می‌گیرد |

برای یک صف یا یک گروه Kafka، در هر سیستمی، خودتان بگویید: منوی آن را در **Subscriptions** باز کنید و **No consumers expected…** را بزنید. در اسکریپت از این استفاده کنید: `PUT /api/v1/clusters/{id}/subscriptions/{kind}/{path}/quiet-mark` با `{"quietUpTo": 50000, "note": "Kept for the auditors"}`. تا آن تعداد پیام می‌تواند بدون مصرف‌کننده منتظر بماند، حتی اگر dead-letter باشد. `0` یعنی انتظار دارید مصرف‌کننده داشته باشد. `DELETE` این علامت را برمی‌دارد. دسترسی `subscription:update` لازم است.

## Message search {#message-search}

حدهای Message search (`rahdar.sql.*`) از این propertyها می‌آیند که در لایهٔ استقرار یا به شکل `RAHDAR_SQL_<NAME>` تنظیم می‌شوند. معنی هر کدام و مقدار پیش‌فرضش در [ADR-0274](/reference/adr/0274-message-search-spans-the-estate) آمده است.

| property | پیش‌فرض |
|---|---|
| `rahdar.sql.max-targets` | 50 |
| `rahdar.sql.scan-cap` | 50000 |
| `rahdar.sql.max-rows` | 2000 |
| `rahdar.sql.timeout` | 30s |
| `rahdar.sql.max-concurrent-queries` | 2 |
| `rahdar.sql.clusters-at-once` | 4 |
| `rahdar.sql.permits-per-cluster` | 3 |
| `rahdar.sql.max-groups` | 1000 |
| `rahdar.sql.histogram-buckets` | 120 |
| `rahdar.sql.tail-max-rate` | 50 |
| `rahdar.sql.tail-lifetime` | 30m |
| `rahdar.sql.history-retention` | 30d |
| `rahdar.sql.max-saved-per-user` | 200 |
| `rahdar.sql.sample-cache-entries` | 2000 |
| `rahdar.sql.sample-ttl` | 60s |

## دو لایه‌ی پیکربندی {#the-two-planes}

پیکربندی عمداً دو بخش شده و مرز آن این است که چه کسی یک مقدار را عوض می‌کند و کِی.

**لایه‌ی operator** (`rahdar_setting`) چیزهایی را نگه می‌دارد که اپراتور هنگام اجرای Rahdar تنظیم می‌کند: فاصله‌ی pollها، بازه‌های نگهداری، سقف عملیات دسته‌ای، سقف هزینه‌ی Message search. تغییرها همان لحظه اثر می‌کنند، audit می‌شوند و به راه‌اندازی مجدد نیاز ندارند. هر زمان‌بندی که از تنظیمات اپراتور می‌آید یک trigger است که هر بار مقدار را دوباره می‌خواند و یک annotation ثابت نیست؛ برای همین تغییر فاصله بی‌درنگ اثر می‌کند.

**لایه‌ی deploy** (property‌های bootstrap در Spring Cloud) چیزهایی را نگه می‌دارد که به استقرار تعلق دارند: datasource، کلیدها، issuer مربوط به OIDC. مقدارهای این لایه را می‌شود به‌صورت `{cipher}` ذخیره کرد و با `RAHDAR_CONFIG_ENCRYPT_KEY` رمزگشایی کرد.
configuration server وجود ندارد.

دلیل این تقسیم در [ADR-0047](/reference/adr/0047-two-configuration-planes) (English) آمده و اینکه یک زمان‌بندی چطور تنظیم تغییرکرده را برمی‌دارد در [ADR-0048](/reference/adr/0048-settings-driven-dynamic-schedules) (English).

## ورود و نشست‌ها {#sign-in-and-sessions}

زیر **Settings → Sessions** و **Settings → Password login**، بدون راه‌اندازی مجدد:

| تنظیم | کلید | پیش‌فرض | توضیح |
|---|---|---|---|
| Idle timeout | `security.session.idle-timeout` | `30m` | نشست چقدر می‌تواند بدون هیچ کاری از طرف کاربر بماند. فقط درخواست‌هایی که چیزی را تغییر می‌دهند و درخواست‌هایی که console ظرف یک دقیقه بعد از یک کلیک یا فشردن کلید می‌فرستد حساب می‌شوند. polling و stream زنده حساب نمی‌شوند، پس تبِ رهاشده از حساب خارج می‌شود. اسکریپتی که باید وارد بماند `X-Rahdar-Activity: 1` می‌فرستد |
| Absolute session lifetime | `security.session.absolute-lifetime` | `12h` | نشست چند وقت بعد از ورود تمام می‌شود، هرقدر هم فعال باشد |
| Password minimum length | `identity-local.password.min-length` | `12` | کمترین تعداد نویسه‌ای که یک گذرواژه‌ی محلی جدید باید داشته باشد |
| Breached-password check | `identity-local.password.breach-lookup` | خاموش | یک کلید. اگر روشن باشد، گذرواژه‌ی محلی جدید با سرویس آنلاین گذرواژه‌های لو رفته هم سنجیده می‌شود: فقط ۵ نویسه‌ی اول SHA-1 آن از Rahdar بیرون می‌رود و اگر جست‌وجو شکست بخورد، گذرواژه پذیرفته می‌شود. فهرست آفلاین ۱۰۰٬۰۰۰ گذرواژه‌ی رایج همیشه استفاده می‌شود |
| Trusted device lifetime | `identity-local.mfa.trusted-device-lifetime` | `30d` | کاربر بعد از ارائه‌ی فاکتور دوم هنگام ورود می‌تواند آن مرورگر را مورد اعتماد کند: تا این مدت، گذرواژه به‌تنهایی از آن مرورگر کافی است. `0` دستگاه‌های مورد اعتماد را خاموش می‌کند: گزینه‌اش نمایش داده نمی‌شود و دستگاه‌های موجود نادیده گرفته می‌شوند. دستگاه مورد اعتماد برای کارهایی که از کاربر می‌خواهند دوباره هویتش را تأیید کند باز هم به فاکتور دوم نیاز دارد، و حتی وقتی حساب به‌خاطر شکست‌ها از جای دیگری قفل شده باشد صاحبش را وارد می‌کند. تغییر گذرواژه، ریست فاکتورهای حساب و غیرفعال‌کردن آن، دستگاه‌های مورد اعتمادش را باطل می‌کند |

مدت را به‌شکل `30m`، `12h`، `30d` یا ISO-8601 (`PT30M`) می‌نویسند. کاربر در **Account → Sessions** می‌بیند کجا وارد شده و هر کدام از آن نشست‌ها را پایان می‌دهد؛ مدیر همین کار را برای هر کاربر از **Administration → Users → Sessions** انجام می‌دهد. [ADR-0145](/reference/adr/0145-session-lifetimes-and-session-management) (English) را ببینید.

## پایگاه داده {#database}

PostgreSQL، با schemaای که Liquibase مالکش است و هنگام راه‌اندازی migrate می‌شود. Rahdar به‌جای تولید DDL، mapping را در زمان boot با schema‌ی migrate‌شده می‌سنجد، پس schemaای که از مسیر خارج شده باشد بلند و آشکار شکست می‌خورد و بی‌صدا رد نمی‌شود.

Rahdar روی PostgreSQL نسخه‌ی 18 یا بالاتر، مدیریت‌شده یا highly available که خودش اداره نمی‌کند هم کار می‌کند، در schemaای که شما انتخاب می‌کنید (`currentSchema` در JDBC URL) و با نقشی که superuser نیست. هنگام boot نسخه، دسترسی‌ها و اینکه اتصال session خودش را حفظ می‌کند بررسی می‌شود (پس pooler باید در حالت session باشد)، و اگر چیزی کم باشد راه‌اندازی با نام راه‌حل رد می‌شود. راهنمای [اجرای Rahdar روی PostgreSQL خارجی](/reference/external-database) (English) دسترسی‌ها، TLS، poolerها، URLهای failover (`targetServerType=primary`) و بودجه‌ی اتصال را پوشش می‌دهد.

یک read replica اختیاری، تا وقتی به‌اندازه‌ی کافی به primary نزدیک باشد، خواندن‌های سنگین تاریخچه و خروجی‌گرفتن‌ها را جواب می‌دهد، و در غیر این صورت primary جواب می‌دهد:

| Property | پیش‌فرض | توضیح |
|---|---|---|
| `rahdar.database.read.url` | ندارد | JDBC URL مربوط به standby. تنظیم‌نشده یعنی همه‌ی خواندن‌ها از primary انجام می‌شود |
| `rahdar.database.read.username` / `.password` | همان primary | اعتبارنامه‌ی standby |
| `rahdar.database.read.pool-size` | `8` | تعداد اتصال‌هایی که هر replica از Rahdar به standby نگه می‌دارد |
| `rahdar.database.read.max-lag` | `30s` | بیشترین عقب‌ماندگی standby که هنوز اجازه‌ی جواب‌دادن به خواندن دارد. پاسخی که از آن داده شود می‌گوید ممکن است عقب باشد |

Postgres مالک پیکربندی، کاربران و audit trail است. جدول‌هایی که از broker مشتق می‌شوند، یعنی `subscription_snapshot` و `metric_sample`، یک **cache دورریختنی** هستند: از دست رفتنشان فقط به قیمت تاریخچه تمام می‌شود، نه داده‌های اصلی.

## Reverse proxy {#reverse-proxy}

stream زنده‌ی UI از نوع Server-Sent Events روی `GET /api/v1/stream` است و proxyای که جلوی Rahdar قرار دارد **نباید آن را buffer کند**:

- nginx: `proxy_buffering off;` روی همان مسیر
- Apache: بدون output buffering روی همان مسیر
- Traefik: همین‌طور که هست کار می‌کند

بدون این، نمودار topology و جدول صف‌ها فقط با poll پنج‌ثانیه‌ای به‌روز می‌شوند و محصول انگار به‌زور زنده است.

یک منبع (resource) در یک بخش URL با شناسه‌اش آدرس‌دهی می‌شود، پس نامی که اسلش یا درصد دارد به‌شکل `%2F` یا `%25` می‌رسد
(`/api/v1/clusters/…/resources/artemis.queue/orders%252Feu`). proxy باید این‌ها را همان‌طور که آمده‌اند رد کند، وگرنه به چنین منبعی نمی‌شود رسید:

- nginx: `proxy_pass` **بدون** بخش URI (`proxy_pass http://rahdar:8080;` و نه
  `http://rahdar:8080/`) که request line را بی‌تغییر می‌فرستد
- Apache: `AllowEncodedSlashes NoDecode` و `ProxyPass … nocanon`
- HAProxy و Traefik: همین‌طور که هستند کار می‌کنند

## مانیتورینگ {#monitoring}

`/actuator/prometheus` سلامت خودِ Rahdar و بارش روی هر broker را export می‌کند، و export با OTLP با متغیرهای استاندارد `OTEL_*` روشن می‌شود. متریک‌ها، داشبورد Grafana و قاعده‌های هشدار در [Observability](/fa/guide/observability) هستند.

## اتصال به brokerها {#broker-connections}

اتصال‌ها از راه UI ثبت می‌شوند و نه با متغیر محیطی ([شروع سریع](/fa/guide/quickstart#register-a-cluster)). اینکه یک اتصال چه چیزی ذخیره می‌کند به سیستم کلاستر بستگی دارد. همه‌ی رازها در حالت ذخیره رمز می‌شوند، هیچ‌وقت از API برنمی‌گردند و هیچ‌وقت در audit log نوشته نمی‌شوند.

| سیستم | یک اتصال چه چیزی ذخیره می‌کند |
| --- | --- |
| Apache Kafka | bootstrap serverها، security protocol، مکانیزم SASL، حساب (نام کاربری و گذرواژه، یک کلاینت OAuth، یا یک توکن)، گواهی و client id. |
| RabbitMQ | URLهای management، endpointهای اختیاری AMQP، حسابی (نام کاربری و گذرواژه، یا یک توکن) که برای هر دو به کار می‌رود، گواهی، virtual host مربوط به event exchange و فاصله‌ی watch. |
| Apache Artemis | endpointهای management اولیه، الگوی URL مدیریتی که به هر node دیگر آدرس خودش را می‌دهد، اعتبارنامه‌های management و Core، و گواهی. |

همه‌ی این‌ها را در **Settings → Connection** خودِ کلاستر ویرایش کنید، که فیلدهای سیستم همان کلاستر را نشان می‌دهد.
**Check connection** همان بررسی ثبت‌نام را اجرا می‌کند و چیزی ذخیره نمی‌کند، و **Save connection** فقط وقتی پیشنهاد می‌شود که بررسی همین مقدارها گذشته باشد. رازی که خالی بماند رازِ ذخیره‌شده را نگه می‌دارد، اما رازِ ذخیره‌شده هیچ‌وقت به جایی فرستاده نمی‌شود که برایش داده نشده بود: تغییر bootstrap server، protocol، mechanism یا نام کاربری دوباره راز را می‌خواهد. تغییر یک حساب از شما می‌خواهد با نگه‌داشتن دکمه تأیید کنید.

روی Artemis، Jolokia HTTP انتقال اصلی است؛ کلاینت Core در Artemis کانال دوم است برای اعلان‌ها و ورودی/خروجی دقیق پیام، و ویژگی‌هایی که به آن نیاز دارند به در دسترس‌بودنش وابسته‌اند، آشکارا و همراه با `broker.xml`ی که آن را فعال می‌کند. روی Kafka، Rahdar از پروتکل‌های admin و consumer در Kafka با حسابی که داده‌اید استفاده می‌کند؛ کارهایی که حساب اجازه‌شان را ندارد با دلیلِ خودِ broker به‌صورت unavailable نشان داده می‌شوند.

[ADR-0002](/reference/adr/0002-broker-transport-and-capability-model) (English) را ببینید.

### گواهی‌ها {#certificates}

اتصال به‌طور پیش‌فرض به همان مراجعی اعتماد دارد که Java به آن‌ها اعتماد دارد. اگر بروکرها گواهی یک مرجع داخلی را دارند یا گواهی کلاینت می‌خواهند، در **Administration → Certificates** یک گواهی اضافه کنید و در فرم اتصال انتخابش کنید. متن یا فایل PEM می‌گیرد: گواهی مراجع مورد اعتماد، گواهی کلاینت با کلید خصوصی‌اش، یا هر دو. فایل PKCS#12 را با `openssl pkcs12 -in client.p12 -nodes` به PEM تبدیل کنید. فایلی که گواهی و کلیدش را با هم دارد همان‌طور که هست در **Client certificate** می‌رود.

- **برای تمدید، همان گواهی را جایگزین کنید.** کلاسترهایی که از آن استفاده می‌کنند با گواهی تازه دوباره وصل می‌شوند و چیزی restart نمی‌شود. capture یا انتقالی که در حال اجراست تا قطع شدن ارتباطش با همان اتصال قبلی ادامه می‌دهد.
- کلید خصوصی رمزنگاری‌شده ذخیره می‌شود و دیگر نشان داده نمی‌شود. صفحه می‌گوید هر گواهی تا چه زمانی اعتبار دارد.
- گواهی‌ای را که کلاستری از آن استفاده می‌کند نمی‌شود حذف کرد.
- افزودن، جایگزینی و حذف به `cluster:write` روی همه‌ی کلاسترها نیاز دارد.

SSL bundleهای پیکربندی خود Rahdar (`SPRING_SSL_BUNDLE_*`) را هم می‌شود انتخاب کرد، ولی فقط از همان پیکربندی تغییر می‌کنند. نخستین گواهی را وقتی اضافه کنید، و کلیدهای رمزنگاری را وقتی بچرخانید، که همه‌ی replicaها نسخه‌ای با این صفحه را اجرا می‌کنند. نسخه‌های قدیمی‌تر نمی‌توانند از این گواهی‌ها استفاده کنند، و اگر به یکی از آن‌ها برگردید اتصال‌های وابسته تا ارتقای دوباره کار نمی‌کنند.

## کلاسترها در یک فایل {#clusters-file}

نشانی یک فایل YAML را در `RAHDAR_CLUSTERS_FILE` بگذارید تا Rahdar کلاسترهای نوشته‌شده در آن را ثبت کند و همان‌طور نگه دارد. هر مورد
همان بدنه‌ی [`POST /api/v1/clusters`](./api.md) است، بدون `adopt` و با نام محیط به‌جای شناسه‌ی آن. اگر گذرواژه را در خود فایل می‌نویسید، آن را داخل گیومه بگذارید:

```yaml
clusters:
  - name: eu-west-kafka
    system: kafka
    environment: Production        # اگر نباشد ساخته می‌شود
    connection:
      bootstrapServers: ["kafka-1.example.com:9093"]
      securityProtocol: SASL_SSL
      saslMechanism: SCRAM-SHA-512
      credentials:
        username: rahdar
        password: ${file:/etc/rahdar/secrets/eu-west-kafka}   # از فایل خوانده می‌شود
  - name: eu-west-artemis
    system: artemis
    connection:
      seedUrls: ["https://artemis-1.example.com:8161/console/jolokia"]
      credentials:
        username: rahdar
        password: ${env:EU_WEST_ARTEMIS_PASSWORD}
```

- **هر دقیقه** یکی از replicaها فایل و رازهایی را که در آن نام برده شده می‌خواند و تغییرها را اعمال می‌کند. همه‌ی replicaها باید همین فایل را داشته باشند.
- **کلاستری با همان نام و همان سیستم** که از قبل ثبت شده باشد به فایل سپرده می‌شود و تاریخچه و دسترسی‌هایش می‌ماند.
- **کنسول اتصال این کلاسترها را نشان می‌دهد اما تغییر نمی‌دهد** و خود کلاستر را هم حذف نمی‌کند. نشانی یک نود Artemis را هنوز می‌شود در کنسول تعیین کرد و فایل به آن دست نمی‌زند.
- **برداشتن یک مورد از فایل کلاستر را حذف نمی‌کند.** بعد از آن می‌توانید دوباره در کنسول ویرایش یا حذفش کنید.
- **برای تغییر نام**، مورد را از فایل بردارید، نام کلاستر را در کنسول عوض کنید و مورد را با نام تازه برگردانید.
- **اگر یک مورد خطا بدهد**، بقیه اعمال می‌شوند. دلیل در لاگ می‌آید و Rahdar یک دقیقه بعد دوباره تلاش می‌کند؛ فاصله‌ی تلاش‌ها کم‌کم تا ۳۰ دقیقه بیشتر می‌شود. موردی که اصلاح شود، در نوبت بعدی خواندن فایل امتحان می‌شود.

این تغییرها در audit trail به نام `system` ثبت می‌شوند و منتظر تأیید نمی‌مانند: هر کس بتواند فایل را بنویسد، تصمیم با اوست.

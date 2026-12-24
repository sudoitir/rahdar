---
title: "مشاهده‌پذیری"
seoTitle: "مشاهده‌پذیری با OpenTelemetry، Prometheus و Grafana | Rahdar"
description: "متریک‌ها، trace‌ها و لاگ‌های Rahdar را با OpenTelemetry صادر کنید، لاگ‌ها را به‌صورت JSON بخوانید و داشبورد Grafana و قوانین هشدار Prometheus هر نسخه را وارد کنید."
---

# مشاهده‌پذیری {#observability}

Rahdar می‌تواند متریک‌ها، trace‌ها و لاگ‌های خودش را با OTLP صادر کند، لاگ‌ها را به‌صورت JSON بنویسد و متریک‌های Prometheus را ارائه دهد. تا وقتی صادرکردن را روشن نکنید، هیچ داده‌ای از Rahdar بیرون نمی‌رود. بخش **Rahdar health** در Settings بدون هیچ‌کدام از این تنظیمات، jobها، نودهای broker، pool پایگاه داده و کلاینت‌های stream را نشان می‌دهد.

## روشن کردن صادرکردن OTLP {#turn-on-otlp-export}

صادرکردن از [متغیرهای محیطی استاندارد OpenTelemetry SDK](https://opentelemetry.io/docs/specs/otel/configuration/sdk-environment-variables/) استفاده می‌کند. نشانی collector را بدهید و سیگنال‌هایی را که می‌خواهید روشن کنید:

```bash
OTEL_EXPORTER_OTLP_ENDPOINT=http://collector:4318
OTEL_METRICS_EXPORTER=otlp
OTEL_TRACES_EXPORTER=otlp
OTEL_LOGS_EXPORTER=otlp
```

| متغیر | کاربرد |
| --- | --- |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | نشانی پایه collector (OTLP روی HTTP). مسیرهای `/v1/traces`، `/v1/metrics` و `/v1/logs` به آن اضافه می‌شود. هر سیگنال `OTEL_EXPORTER_OTLP_<SIGNAL>_ENDPOINT` مخصوص خودش را هم دارد. |
| `OTEL_METRICS_EXPORTER`، `OTEL_TRACES_EXPORTER`، `OTEL_LOGS_EXPORTER` | برای صادرکردن آن سیگنال روی `otlp` بگذارید. اگر تنظیم نشود، آن سیگنال صادر نمی‌شود. |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | برای trace و لاگ، `http/protobuf` (پیش‌فرض) یا `grpc`. متریک‌ها همیشه از راه HTTP می‌روند. |
| `OTEL_EXPORTER_OTLP_HEADERS` | هدرهایی که با هر صادرکردن فرستاده می‌شوند، مثلاً `authorization=Bearer …`. |
| `OTEL_TRACES_SAMPLER`، `OTEL_TRACES_SAMPLER_ARG` | نمونه‌بردار، مثلاً `parentbased_traceidratio` با `0.1`. Rahdar به‌طور پیش‌فرض همه trace‌ها را نمونه می‌گیرد، چون ابزاری مدیریتی با ترافیک کم است. |
| `OTEL_SERVICE_NAME` | نام سرویس روی همه چیزهایی که صادر می‌شود. پیش‌فرض `rahdar` است. |
| `OTEL_RESOURCE_ATTRIBUTES` | ویژگی‌های اضافه برای resource، مثلاً `deployment.environment=prod`. |
| `OTEL_SDK_DISABLED` | مقدار `true` کل OpenTelemetry SDK را خاموش می‌کند. |

اگر با فایل‌های compose کار می‌کنید، این متغیرها را در `.env` بگذارید. فهرستشان در `.env.example` هست و `compose.prod.yaml` و `compose.ha.yaml` آن‌ها را به Rahdar می‌رسانند. متغیر خالی مثل متغیر تنظیم‌نشده حساب می‌شود.

فشرده‌سازی، timeout و بقیه متغیرهای `OTEL_EXPORTER_OTLP_*` همان‌طور کار می‌کنند که مشخصات OpenTelemetry می‌گوید. احتمال نمونه‌برداری را می‌شود با `MANAGEMENT_TRACING_SAMPLING_PROBABILITY` هم تنظیم کرد.

## چه چیزی trace می‌شود {#what-is-traced}

هر trace یک درخواست HTTP یا یک اجرای job پس‌زمینه را در همه کارهایی که به راه می‌اندازد دنبال می‌کند:

- خود درخواست HTTP؛
- هر فراخوانی مدیریتی **Jolokia** (`jolokia`)، با برچسب `host:port` نود و نتیجه‌اش؛
- هر فراخوانی **Core** (`core browse`، `core send` و برای drain یا transfer، `core receiver.open`، `core sender.open`، `core receiver.commit` / `core sender.commit`)، با برچسب نود و عملیات؛
- هر عملیات **messaging** روی یک اتصال بلندمدت به broker (مصرف‌کننده یک پلاگین، capture، relay): ارسال، دریافت، پردازش توسط handler و تأیید نهایی. نام و برچسب این‌ها از قراردادهای messaging در OpenTelemetry می‌آید (`messaging.system`، `messaging.destination.name`، `messaging.operation.type`)؛
- هر اجرای **job** (`job <id>`)، به‌طوری که یک دور scrape یک span ریشه است و فراخوانی‌های Jolokia زیر آن قرار می‌گیرند؛
- هر کوئری **پایگاه داده**، با متن دستور و بدون مقدار پارامترها.

trace کردن داخل خود broker در محدوده کار نیست: span در سمت Rahdar از فراخوانی پایان می‌یابد. Rahdar هیچ‌وقت trace context (`traceparent`) را در پیام نمی‌نویسد. پیامی که Rahdar می‌فرستد، جابه‌جا می‌کند، دوباره امتحان می‌کند یا relay می‌کند، دقیقاً همان propertyهایی را نگه می‌دارد که تولیدکننده‌اش داده بود، و trace context خودِ تولیدکننده هرگز بازنویسی نمی‌شود.

## هیچ چیز محرمانه‌ای صادر نمی‌شود {#nothing-secret-is-exported}

spanها، ویژگی‌ها و لاگ‌هایی که صادر می‌شوند از همان پالایش (redaction) لاگ کنسول Rahdar می‌گذرند (ADR-0133). اگر اعتبارنامه‌ای در یک خط لاگ، پیام یک exception یا ویژگی یک span باشد، به‌صورت `[redacted]` بیرون می‌رود. محتوای پیام‌ها، هدرهای پیام، آرگومان‌های فراخوانی مدیریتی و مقدار پارامترهای پایگاه داده هرگز ثبت نمی‌شوند، و نشانی broker پیش از آنکه برچسب شود به `host:port` کوتاه می‌شود.

## لاگ JSON همراه با شناسه trace {#json-logs-with-trace-ids}

`LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` را تنظیم کنید تا لاگ کنسول به یک شیء JSON با قالب [ECS](https://www.elastic.co/guide/en/ecs/current/) در هر خط تبدیل شود، آن هم پالایش‌شده. هر خطِ یک درخواست trace‌شده `traceId` و `spanId` دارد که با شناسه‌های trace صادرشده یکی است، پس از جست‌وجوی لاگ می‌شود از لاگ به trace رفت و از trace به لاگ بازگشت. قالب‌های دیگری که Spring Boot پشتیبانی می‌کند (`logstash` و `gelf`) به همین شکل کار می‌کنند. شناسه‌های trace حتی وقتی صادرکردن OTLP خاموش است هم در خط‌های لاگ می‌آیند.

خطاهایی که کنسول در مرورگر به آن‌ها برمی‌خورد هم با logger `rahdar.console` لاگ و همراه بقیه خط‌های لاگ صادر می‌شوند ([عیب‌یابی](./diagnostics.md#errors-in-the-console)).

## متریک‌ها {#metrics}

`/actuator/prometheus` این متریک‌ها را ارائه می‌دهد، و یک pipeline OTLP با تبدیل نام پیش‌فرض همین نام‌ها را می‌دهد. مقدار `node` همیشه `host:port` مربوط به broker است و هیچ‌وقت نشانی کامل آن نیست.

| متریک | معنی |
| --- | --- |
| `rahdar_job_lag_seconds{job_id}` | چند ثانیه که job از آخرین اجرای تمام‌شده‌اش، از فاصله زمانی‌اش عقب افتاده است. اگر طبق برنامه پیش برود صفر است، و تا وقتی فاصله‌اش معلوم نشده `NaN`. |
| `rahdar_job_degraded{job_id}` | تا وقتی در سه برابر فاصله job هیچ اجرایی تمام نشده باشد ۱، وگرنه ۰. هشدار گیرکردن job از آن استفاده می‌کند. |
| `rahdar_job_seconds_{count,sum,max}{job_id,feature,error}` | اجرای jobها. برای اجرای موفق، `error` برابر `none` است. |
| `rahdar_broker_management_seconds_{count,sum,max}{node,outcome,error}` | فراخوانی‌های مدیریتی Jolokia. `outcome` یا `SUCCESS` است یا `ERROR`. سری با `quantile="0.95"` صدک ۹۵ است. |
| `rahdar_broker_requests_total{node}` | درخواست‌های مدیریتی که Rahdar به یک نود راه داده است. |
| `rahdar_broker_calls_total{kind}` | درخواست‌های مدیریتی که Rahdar به broker‌ها فرستاده، به تفکیک نوع: `single`، `batch` (خواندن دسته‌ای)، `core` (کلاینت Core) یا `transfer`. |
| `rahdar_broker_permit_wait_seconds_{count,sum,max}{node}` | زمانی که درخواست‌ها برای سقف نرخ آن نود منتظر ماندند. |
| `rahdar_broker_permit_timeouts_total{node}` | درخواست‌هایی که رد شدند، چون سقف نرخ ۵ ثانیه پر ماند. |
| `rahdar_broker_core_seconds_{count,sum,max}{node,operation,error}` | فراخوانی‌های انتقال Core. |
| `rahdar_broker_links{state}` | اتصال‌های broker (مصرف‌کننده‌های پلاگین، captureها، relayها) به تفکیک وضعیت: `open`، `recovering` یا `failed`. اتصالی که در `recovering` بماند، نودش را از دست داده است. |
| `rahdar_broker_link_transitions_total{state}` | تغییر وضعیت اتصال‌های broker، به تفکیک وضعیتی که به آن وارد شده‌اند. بالا رفتن شمار `recovering` نشانه اتصالی است که مدام قطع و وصل می‌شود. |
| `rahdar_rr_latency_seconds{cluster,address}` | تأخیر request-reply، با صدک‌های ۰٫۵، ۰٫۹۵ و ۰٫۹۹. |
| `rahdar_stream_clients` | کلاینت‌های event stream که به این instance وصل‌اند. |
| `hikaricp_connections_{active,idle,max,pending}` | pool پایگاه داده Rahdar. |
| `jvm_threads_live_threads` | threadهای زنده Rahdar. در کار عادی ثابت است. |

`/actuator/prometheus` و `/actuator/metrics` به مجوز `settings:read` در سطح کل نصب نیاز دارند. این سری‌ها هر کلاستر را با شناسه و هر destination را با نام می‌آورند، پس خواندن بدون احراز هویت چیزهایی را به فراخواننده نشان می‌دهد که بررسی scope اجازه دیدنشان را نمی‌دهد. scraper باید با یک API token که `settings:read` دارد احراز هویت کند:

```yaml
scrape_configs:
  - job_name: rahdar
    scheme: https
    authorization:
      type: Bearer
      credentials_file: /etc/prometheus/rahdar.token
    static_configs:
      - targets: ["rahdar.example:8080"]
```

## داشبورد و قوانین هشدار {#dashboard-and-alert-rules}

هر نسخه یک داشبورد Grafana و قوانین هشدار Prometheus همراه دارد که CI آن‌ها را با نام متریک‌های بالا تطبیق می‌دهد:

- در مخزن: [`deploy/observability/`](https://github.com/sudoitir/rahdar/tree/main/deploy/observability)؛
- در هر GitHub release: `rahdar-observability-<version>.tar.gz` و فایل `.sha256` آن.

**داشبورد.** در Grafana به *Dashboards*، سپس *New* و *Import* بروید، فایل `grafana/rahdar-overview.json` را بارگذاری کنید و data source مربوط به Prometheus خودتان را انتخاب کنید. فیلترهای `node` و `job` دارد و پنل‌هایی برای lag و خطای jobها، نرخ فراخوانی‌های مدیریتی، تأخیر و نتیجه آن‌ها، انتظار و timeout سقف نرخ، تأخیر Core، pool پایگاه داده، کلاینت‌های stream و threadها.

**قوانین هشدار.** فایل `prometheus/rahdar-alerts.yml` را به `rule_files` در `prometheus.yml` اضافه کنید و Prometheus را reload کنید. این قوانین برای این موارد هشدار می‌دهند: job گیرکرده یا ناموفق، نودی که بیش از ۱۰٪ فراخوانی‌های مدیریتی‌اش شکست می‌خورد، فراخوانی‌های مدیریتی کند (p95 بالای ۲ ثانیه)، permit timeout، pool پایگاه داده‌ای که صف دارد یا تقریباً پر شده، و بیش از ۵۰۰ thread زنده به مدت ۱۵ دقیقه (threadهای Rahdar با تنظیمات محدود می‌شوند، پس رشد پیوسته به نشت اشاره دارد). نسخه ویرایش‌شده را با `promtool check rules rahdar-alerts.yml` بررسی کنید.

## ارتقا {#upgrading}

این تغییرها در متریک‌ها کوئری‌های موجود را می‌شکنند:

- برچسب `node` اکنون `host:port` است، در حالی که پیش‌تر نشانی کامل Jolokia بود؛
- `rahdar_rr_latency_seconds` اکنون `rahdar_rr_latency_seconds` است؛
- `rahdar_job_seconds` برچسب `error` را می‌گیرد (برابر `none` وقتی اجرا موفق بوده است).

داشبورد و قوانینی که همراه نسخه می‌آیند از نام‌های جدید استفاده می‌کنند.

## نوشته‌های مرتبط {#related-posts}

- [داشبورد Kafka](/fa/blog/2026-12-kafka-dashboard): عددهایی که کنار متریک‌های خودتان ارزش دیدن دارند.
- [consumer lag در Kafka](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate): در حال رشد، ثابت یا نامتوازن، و معنی هرکدام.
- [درس‌هایی از ساخت یک کنسول broker](/fa/blog/2026-12-lessons-building-a-broker-neutral-console): چطور از brokerهای زیاد بخوانیم بدون اینکه بارشان زیاد شود.

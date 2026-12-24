---
title: "RabbitMQ"
seoTitle: "رابط مدیریت (UI) برای کلاستر RabbitMQ | Rahdar"
description: "مدیریت کلاستر RabbitMQ در Rahdar: گره‌ها، virtual hostها، bindingها، policyها، دسترسی‌ها، shovel و federation، و رفتار صفحه‌های مشترک با صف‌ها و streamها."
---

# RabbitMQ {#rabbitmq}

کلاستر RabbitMQ را همان‌طور که در ادامه آمده ثبت کنید تا کنار کلاسترهای Artemis و Kafka وارد estate شود و سلامتش با همان مقیاس سنجیده شود. صفحه‌های اختصاصی آن در منوی کلاستر هستند و فقط برای کلاستر RabbitMQ دیده می‌شوند. صفحه‌هایی که همه سیستم‌ها مشترکاً دارند روی RabbitMQ هم کار می‌کنند، با تفاوت‌هایی که پایین‌تر آمده است. اینکه کدام نسخه‌های RabbitMQ پشتیبانی می‌شوند در [Supported broker versions](/fa/guide/supported-versions) آمده است.

واژه‌های Rahdar برای RabbitMQ از همان واژگان بقیه‌جاها پیروی می‌کنند: **exchange** یک destination است و **queue** (از نوع classic، quorum یا stream) یک subscription. هر نوع نام اصلی خودش را دارد، پس در یک ردیف «Quorum queue» یا «Stream» می‌بینید، نه یک واژه خنثی.

## ثبت یک کلاستر {#register-a-cluster}

در **Clusters → Register cluster** گزینه RabbitMQ را انتخاب کنید (`/clusters/new?system=rabbitmq`). این موارد را وارد می‌کنید:

- **Management URLs**، یک یا چند آدرس، مثل `https://rabbit-1:15671`. Rahdar آن‌ها را به ترتیب امتحان می‌کند. پیشوند مسیر مجاز است و آدرس هرگز نام کاربری یا گذرواژه نمی‌گیرد.
- **AMQP endpoints**، اختیاری، مثل `amqps://rabbit-1:5671`. مرور یک stream، فرستادن پیام و تحویل‌های افزونه‌ها از این‌ها استفاده می‌کنند. کلاستری که بدون آن‌ها ثبت شود قابل مدیریت است، اما data plane ندارد.
- **یک حساب کاربری** که برای هر دو به کار می‌رود: نام کاربری و گذرواژه، یا یک توکن (Rahdar آن را روی management API به‌صورت bearer token می‌فرستد و روی AMQP به‌عنوان گذرواژه با نام کاربری خالی، که همان راهی است که افزونه OAuth 2 در RabbitMQ آن را می‌پذیرد).
- یک **گواهی** اگر JVM به گواهی بروکرها اعتماد ندارد، **virtual host of the event exchange** (پیش‌فرض `/`) و **watch interval** (پیش‌فرض ۱۰ ثانیه).

**Check connection** هر endpoint را جداگانه بررسی می‌کند، پس حتی وقتی rabbit-1 جواب داده باشد، پیامی مثل «15672 on rabbit-2 refused» را می‌بینید. این بررسی پایین‌ترین نسخه گره‌ها را گزارش می‌کند، اینکه کلاستر یک گره دارد یا چند گره، هر گره با نام RabbitMQ خودش (`rabbit@host`) و اینکه در حال اجراست یا نه، alarmها و network partition احتمالی، و اینکه حساب کاربری چه کارهایی را می‌تواند بکند: خواندن و نوشتن در management، event exchange، مرور پیام، shovel، federation و stream، و برای هر مورد که نتواند، راه رفعش. اگر هیچ management URL جواب ندهد ثبت متوقف می‌شود و دلیلش گفته می‌شود:

| پیام بررسی | معنی | کار لازم |
| --- | --- | --- |
| Not a RabbitMQ management API | چیزی جواب داد، اما افزونه management نیست. | افزونه `rabbitmq_management` را فعال کنید، یا پیشوند مسیر را بررسی کنید. |
| Authorization | حساب وارد شد، اما اجازه خواندن کلاستر را ندارد. | تگ `monitoring` را به آن بدهید: `rabbitmqctl set_user_tags <user> monitoring`. |
| Data plane unreachable | AMQP endpoint داده شده، اما هیچ‌کدام اتصال را نمی‌پذیرد. | آن‌ها را درست کنید، یا بدون AMQP endpoint ثبت کنید تا فقط مدیریت شود. |
| Version not supported | یک گره قدیمی‌تر از 3.13 است. | [Supported broker versions](/fa/guide/supported-versions) را ببینید. |

کلاستری که فقط بعضی endpointهایش جواب می‌دهند، پس از هشداری که نام endpointهای بی‌پاسخ را می‌گوید ثبت می‌شود. هر کلاستر RabbitMQ فقط یک بار ثبت می‌شود، با همان نام کلاستری که گره‌هایش گزارش می‌کنند.

## آنچه حساب نمی‌بیند {#what-the-account-cannot-see}

تگ `monitoring` به‌تنهایی کافی نیست. این تگ گره‌ها، connectionها، channelها و نام همه‌ی virtual hostها را نشان می‌دهد، ولی RabbitMQ هر چه را داخل virtual hostی است که حساب روی آن permission ندارد از فهرست‌ها کنار می‌گذارد و این را نمی‌گوید. روی هر virtual host یک permission به حساب بدهید:

```bash
rabbitmqctl set_user_tags <user> monitoring
rabbitmqctl set_permissions -p 'orders' <user> '^$' '^$' '^$'
```

`^$` با هیچ نامی جور نیست؛ پس حساب محتوای virtual host را می‌بیند ولی اجازه‌ی خواندن، نوشتن یا configure هیچ‌کدام را ندارد. برای مرور یک stream اجازه‌ی read روی همان stream هم لازم است و برای فهرست shovelها تگ `policymaker` هم. حسابی که از LDAP یا OAuth 2 می‌آید، دسترسی به virtual host را همان‌جا می‌گیرد. حساب `administrator` همه‌ی virtual hostها را بدون permission می‌بیند.

وقتی virtual hostی پنهان باشد، فهرست queueها، exchangeها، bindingها، policyها، shovelها و federation linkها یک خط دارند که نام آن‌ها و دستور لازم برای هر کدام را می‌گوید. تعداد صف‌ها و پیام‌های آن‌ها معلوم نیست و هرگز 0 نشان داده نمی‌شود. virtual hostی که بعد از آخرین بررسی ساخته شده باشد هم بلافاصله تعداد نامعلوم نشان می‌دهد و فهرست‌ها بعد از بررسی بعدی نامش را می‌گویند. Rahdar این را وقتی کلاستر را به عهده می‌گیرد، بعد از تغییر اتصال و هر ده دقیقه بررسی می‌کند؛ بعد از دادن دسترسی **Check again** را بزنید. در API و پاسخ‌های MCP همین اطلاعات در فیلد `gaps` است و وقتی چیزی کنار گذاشته نشده باشد این فیلد وجود ندارد.

## Topology {#topology}

**Observe → Topology** کلاستر را ترسیم می‌کند. گره‌هایش یک گروه‌اند و هر کاشی می‌گوید گره در حال اجراست یا نه و، وقتی broker گزارش کند، حافظه، دیسک، file descriptorها و uptime را هم نشان می‌دهد. عددی که broker گزارش نکرده باشد **Not reported** نوشته می‌شود، نه 0. یک **memory یا disk alarm** وضعیت خود گره است، چون همه publisherهای کلاستر را مسدود می‌کند. یک **network partition** به شکل یک link شکسته با رنگ danger بین دو گره‌ای نشان داده می‌شود که همدیگر را نمی‌بینند، و با متن هم توضیح داده می‌شود. پنل هر گره نسخه و listenerهایش را هم اضافه می‌کند.

**Shovelها** و **federation linkها** به شکل link به brokerهایی که به آن‌ها می‌رسند فهرست می‌شوند و جهتشان با کلمه نوشته می‌شود. هر broker دیگر یک کاشی است که با host و port شناخته می‌شود و آدرس هرگز کاربر، گذرواژه یا query نشان نمی‌دهد. link وضعیت خودش را دارد و linkای که وضعیتش خوانده نشده «نامشخص» است، نه «در حال اجرا». حداکثر ۵۰۰ link فهرست می‌شود و صفحه می‌گوید چند مورد جا مانده است. بدون افزونه shovel یا federation، صفحه می‌گوید چه چیزی را باید فعال کنید.

## Virtual hostها {#virtual-hosts}

**Configuration → Virtual hosts** هر virtual host را با توضیح، تگ‌ها، نوع پیش‌فرض صف، تعداد صف‌ها و پیام‌ها و محدودیت‌هایش فهرست می‌کند. تعدادهای virtual hostی که حساب اجازه‌ی ورود به آن را ندارد ([بالا](#what-the-account-cannot-see)) معلوم نیست و فقط حسابی با تگ `administrator` می‌تواند آن را حذف کند. ساختن، تغییر و حذف از همین صفحه انجام می‌شود. هر تغییر **اول پیش‌نمایش** می‌شود. حذف یک virtual host همه صف‌ها، exchangeها و پیام‌های داخلش را نابود می‌کند و پیش‌نمایشش آن‌ها را نام می‌برد. حذف با فشار دادن و نگه داشتن تأیید می‌شود، اگر gate روشن باشد برای تأیید نگه داشته می‌شود، و روی همان وضعیتی اجرا می‌شود که پیش‌نمایش خوانده است: اگر از آن موقع تغییر کرده باشد، به‌عنوان کهنه رد می‌شود و باید دوباره پیش‌نمایش بگیرید.

## Bindingها {#bindings}

**Messaging → Bindings** bindingهای یک exchange به یک queue یا به exchange دیگر را همراه با routing key و argumentها فهرست می‌کند و بر اساس virtual host، مبدأ یا مقصد فیلتر می‌شود. ساختن و حذف یک binding از همان مسیر پیش‌نمایش، نگه داشتن و audit می‌گذرد.

## Policyها {#policies}

**Configuration → Policies** هر policy را با pattern، چیزی که به آن اعمال می‌شود، اولویت و definition فهرست می‌کند و می‌گوید pattern همین حالا با چند queue و exchange جور است. پیش‌نمایش set یا clear، موارد جور را فهرست می‌کند، **آن‌طور که Rahdar جور می‌کند** (یک regular expression روی فهرست‌ها)، و مواردی را که policy دیگری با اولویت بالاتر از قبل برنده آن‌هاست. operator policy کنار policyها نشان داده می‌شود و علامت دارد.

## دسترسی‌ها {#permissions}

**Configuration → Permissions** الگوهای configure، write و read هر کاربر را به تفکیک virtual host و همچنین topic permissionهایش فهرست می‌کند. کاربران با نام و تگ‌ها فهرست می‌شوند و هش گذرواژه هرگز به مرورگر نمی‌رسد. تنظیم یا پاک کردن یک permission، حقوق کاربر را **پیش و پس از** تغییر پیش‌نمایش می‌کند.

## Shovel و federation {#shovels-and-federation}

**Messaging → Shovels and federation** dynamic shovelها را با وضعیت، مبدأ و مقصد، و federation linkها را با upstream و وضعیتشان فهرست می‌کند. آدرس‌ها بدون credentials نشان داده می‌شوند. یک dynamic shovel بعد از پیش‌نمایش قابل حذف است. shovelای که در فایل پیکربندی گره تعریف شده باشد رد می‌شود و دلیلش گفته می‌شود. بدون افزونه، صفحه می‌گوید در دسترس نیست و کدام افزونه آن را فعال می‌کند.

## صفحه‌های مشترک روی RabbitMQ {#the-shared-screens-on-rabbitmq}

| صفحه | روی RabbitMQ |
| --- | --- |
| Subscriptions | صف‌های classic، quorum و stream. از همین صفحه می‌توانید یکی بسازید: virtual host، نام، نوع (با یک خط درباره معنی هر نوع)، durable، argumentها، محدودیت تحویل برای صف‌های quorum و حداکثر سن برای streamها. |
| Destinations | exchangeها، با نوع و اینکه durable یا internal هستند. نام‌هایی که با `amq.` شروع می‌شوند حذف نمی‌شوند. **Publish** از طریق یک exchange و با یک routing key پیام می‌فرستد. |
| Consumers, Connections, Channels | بدون تغییر کار می‌کنند. یک connection را می‌شود بست؛ channel را نمی‌شود و همین را می‌گوید. |
| Metrics, Alerts | همان سری‌ها و قاعده‌های سیستم‌های دیگر. |
| Estate, health | بخش [Health](#health) را ببینید. |
| Topology | **Observe → Topology**، همان‌طور که [بالاتر](#topology) آمد. |

Producerها فهرست نمی‌شوند، چون RabbitMQ آن‌ها را در دسترس نمی‌گذارد. نماهایی که فقط برای Artemis یا Kafka وجود دارند، مثل flow، consumer groupها یا ACLها، برای کلاستر RabbitMQ نشان داده نمی‌شوند. سلامت consumerها از آمار پیام‌های صف به دست می‌آید و اگر این آمار خاموش باشد «نامشخص» نشان داده می‌شود.

### Backlog {#backlog}

backlog یک صف تعداد پیام‌های ready است. آمار management نمونه‌برداری می‌شود، پس این عدد یک **تخمین** است و همین را هم می‌گوید. یک **stream** هر پیام را تا وقتی retention پاکش کند نگه می‌دارد، پس اندازه‌اش کار منتظرمانده نیست: backlog آن با همین دلیل **Unavailable** نشان داده می‌شود و هرگز در صدر مرتب‌سازی بر اساس backlog نمی‌آید. اندازه آن در پنل صف است.

### مرور پیام‌ها {#browsing-messages}

فقط یک **stream** را می‌شود مرور کرد، چون فقط stream یک log است. خواندن از یک موقعیت و بر اساس offset انجام می‌شود، از اولین پیام یا از انتها، و خواندن هرگز پیامی را حذف نمی‌کند. یک **صف classic یا quorum را نمی‌شود مرور کرد**: RabbitMQ پیام‌های صف را فقط می‌تواند به یک consumer تحویل دهد، و این کار آن‌ها را از دست بقیه خواننده‌های صف بیرون می‌آورد، پس Rahdar این کار را نمی‌کند. صفحه این را همراه با دلیلش می‌گوید و Send و Purge سر جایشان می‌مانند.

### فرستادن پیام و `not-routed` {#sending-and-not-routed}

**Send** روی یک صف، پیام را از طریق default exchange منتشر می‌کند و همیشه به همان صف می‌رسد. **Publish** روی یک exchange یک routing key می‌گیرد. اگر هیچ صفی با کلیدی که جور باشد bind نشده باشد، RabbitMQ پیام را دور می‌اندازد و Rahdar آن را **not routed** گزارش می‌کند: «No queue received the message: the exchange has no binding that matches routing key 'k'. Nothing was stored.» پنجره گفتگو به Bindings فیلترشده روی همان exchange پیوند می‌دهد.

### حذف و purge {#deleting-and-purging}

حذف یا purge یک صف و حذف یک exchange روی کل کلاستر و یک‌جا اثر می‌گذارند و با هزینه‌شان پیش‌نمایش می‌شوند (پیام‌های از دست رفته، consumerهای قطع‌شده، bindingهای حذف‌شده). Purge پیام‌های unacknowledged را نگه می‌دارد.

### منبعی که با همان پیکربندی دوباره ساخته شد {#a-resource-recreated-with-the-same-configuration}

RabbitMQ منبعی را که دوباره ساخته شده از منبع قبلی تشخیص نمی‌دهد. پیش‌نمایش حذف، purge یا تغییر policy به **پیکربندی** منبع گره خورده است، نه به نسخه‌ای از آن. اگر منبع حذف شود و پیش از اجرای تغییر دوباره با همان پیکربندی ساخته شود، تغییر روی نسخه جدید اعمال می‌شود. پنجره تأیید و درخواستی که تأییدکننده می‌خواند همین جمله را دارند.

## Health {#health}

سلامت از آخرین خواندن کلاستر قضاوت می‌شود و با همان مقیاس سیستم‌های دیگر نشان داده می‌شود.

| سطح | چه زمانی |
| --- | --- |
| Critical | هیچ management URL جواب نمی‌دهد. یک گره network partition گزارش می‌کند. یک memory یا disk alarm فعال است. یک quorum queue یا stream اکثریت اعضایش را از دست داده است. |
| Degraded | یک گره در حال اجرا نیست. یک quorum queue یا stream replica کم دارد (under-replicated). mirrorهای صف classic هم‌گام نیستند (3.13). AMQP endpoint داده شده، اما هیچ‌کدام اتصال را نمی‌پذیرد. |

چیزی که هنوز خوانده نشده، مثل replicaهای صف پیش از اولین خواندن، یک یادداشت است و هرگز سالم حساب نمی‌شود. خواندنی که از دو دقیقه قدیمی‌تر باشد «نامشخص» نشان داده می‌شود، همراه با زمان خواندن. اگر کلاستر حالا نامی غیر از نام ثبت‌شده گزارش کند، بررسی سلامت متوقف می‌شود و این را می‌گوید. اگر کلاستر تغییر نام داده، اتصال را دوباره ذخیره کنید تا کلاستر با نام جدید از آن شما شود.

## دسترسی‌ها {#permissions-1}

| Permission | اجازه می‌دهد | نقش‌های پیش‌فرض |
| --- | --- | --- |
| `namespace:read` | دیدن virtual hostها. | Viewer، operator، admin |
| `namespace:write` | ساختن و تغییر virtual hostها. | Operator، admin |
| `namespace:delete` | حذف یک virtual host. | Admin |
| `policy:read` | دیدن policyها. | Viewer، operator، admin |
| `policy:write` | set و clear کردن policyها. | Operator، admin |
| `access-rule:read` | دیدن کاربران و permissionها. | Viewer، operator، admin |
| `access-rule:write` | set و clear کردن permissionها. | Admin |

ساختن queue یا exchange و همچنین publish، مثل سیستم‌های دیگر از `subscription:create`، `destination:create` و permission ارسال استفاده می‌کنند. bindingها و shovelها از `route:write` استفاده می‌کنند. برای اینکه نقش‌ها این permissionها را چطور حمل می‌کنند، [Teams and permissions](/fa/guide/teams-and-permissions) را ببینید.

## افزونه‌هایی که کلاستر لازم دارد {#plugins-the-cluster-needs}

| افزونه | برای چه | بدون آن |
| --- | --- | --- |
| `rabbitmq_management` | برای همه‌چیز. **الزامی است.** | بررسی با پیام «not a RabbitMQ management API» رد می‌شود. |
| `rabbitmq_event_exchange` | اعلان‌های زنده. اختیاری. | رویدادها به‌جای آن با polling و در بازه watch interval پیدا می‌شوند. |
| `rabbitmq_shovel` و `rabbitmq_shovel_management` | فهرست shovelها. اختیاری. | صفحه می‌گوید shovelها در دسترس نیستند و افزونه‌ها را نام می‌برد. |
| `rabbitmq_federation` و `rabbitmq_federation_management` | federation linkها. اختیاری. | صفحه می‌گوید federation در دسترس نیست و افزونه‌ها را نام می‌برد. |
| `rabbitmq_stream` | مرور streamها. اختیاری. | streamها را نمی‌شود مرور کرد و بررسی ثبت دلیلش را می‌گوید. |

## MCP {#mcp}

یک دستیار می‌تواند کلاستر RabbitMQ را با پنج ابزار فقط‌خواندنی بخواند: `rabbitmq_list_vhosts`، `rabbitmq_list_bindings`، `rabbitmq_list_policies`، `rabbitmq_list_permissions` و `rabbitmq_list_shovels` (که federation linkها را هم فهرست می‌کند). این ابزارها فقط به کلیدی عرضه می‌شوند که بتواند یک کلاستر RabbitMQ را بخواند. تغییرها در UI و API می‌مانند. گره‌ها و alarmهایشان در `describe_topology` هستند که برای همه سیستم‌ها کار می‌کند. [MCP](/fa/guide/mcp) را ببینید.

## نوشته‌های مرتبط {#related-posts}

- [جایگزین رابط مدیریت RabbitMQ](/fa/blog/2026-12-rabbitmq-management-ui-alternative): رابط داخلی کجا کافی است و کجا متوقف می‌شود.
- [dead letter queue](/fa/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis): در RabbitMQ، Kafka و Artemis چطور کار می‌کند و پیام‌ها را چطور برگردانیم.
- [مقایسهٔ Kafka، RabbitMQ و ActiveMQ](/fa/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate): کدام را کجا انتخاب کنیم.

---
title: "سرور MCP"
seoTitle: "سرور MCP برای Kafka، RabbitMQ و Artemis | Rahdar"
description: "Rahdar از Model Context Protocol پشتیبانی می‌کند تا دستیار هوش مصنوعی با همان دسترسی‌ها و ردپای ممیزیِ یک کاربر، به پرسش‌ها درباره‌ی کلاسترهای واقعی شما پاسخ بدهد."
---

# سرور MCP {#mcp-server}

Rahdar با [Model Context Protocol](https://modelcontextprotocol.io) کار می‌کند. به این ترتیب یک دستیار می‌تواند به پرسشی مثل *«چرا `ORDERS.DLQ` پر شده است»* روی کلاسترهای واقعی شما جواب بدهد و لازم نیست حدس بزند.

ابزارها بر اساس **قصد** طراحی شده‌اند: `diagnose`، `message_action` و `artemis_config_change`. آن‌ها آینه‌ی REST API نیستند. آینه‌ی API زمینه‌ی (context) مدل را صرف لوله‌کشی می‌کند و ساختن تشخیص را هم به خود مدل می‌سپارد. به همین دلیل ابزارها شکل پرسش‌های واقعی را دارند
([ADR-0045](/reference/adr/0045-mcp-server-is-a-capability-surface)).

## گرفتن کلید {#get-a-key}

وارد شوید، به منوی آواتار بروید و **Account** و بعد **API keys** و **New key** را انتخاب کنید. تاریخ انقضا، scope و مجوزهای کلید را مشخص کنید و اگر خواستید، **MCP tools**ی را که کلید اجازه‌ی صدا زدنشان را دارد هم انتخاب کنید. بعد مقدار کلید را کپی کنید. این مقدار فقط یک بار نمایش داده می‌شود. اگر کلید مال شخص خاصی نیست، از کلید یک [حساب سرویس](./teams-and-permissions.md#service-accounts) استفاده کنید.

- **انقضا.** هر کلید منقضی می‌شود، حداکثر به اندازه‌ی بیشینه‌ی عمری که نصب برای کلید تعیین کرده است، از لحظه‌ی ساخته شدنش (پیش‌فرض ۹۰ روز، در *Settings → API tokens → Maximum lifetime*). اگر این بیشینه را کم کنید، عمر کلیدهای موجود هم همان لحظه کوتاه می‌شود.
- **ابزارها.** کلیدی که به چند ابزار مشخص محدود شده فقط همان‌ها را می‌بیند، به‌علاوه‌ی `rahdar_help`. بقیه‌ی ابزارها برای آن کلید فهرست و توصیف نمی‌شوند و صدا زدنشان دقیقاً همان پاسخی را می‌دهد که برای ابزاری وجود ندارد.
- **چرخش (rotation).** **Rotate** یک secret تازه می‌سازد و secret قبلی را در بازه‌ی هم‌پوشانی چرخش (پیش‌فرض ۲۴ ساعت) فعال نگه می‌دارد. به این ترتیب می‌توانید پیکربندی دستیار را بدون قطعی عوض کنید. کلید مجوزها و تاریخ انقضای خودش را نگه می‌دارد.
- **محدودیت‌ها.** هر کلید می‌تواند در دقیقه ۶۰۰ درخواست بفرستد که حداکثر ۸ تای آن هم‌زمان در جریان باشد. هر کاربر هم روی مجموع کلیدهایش در دقیقه ۱٬۲۰۰ درخواست دارد. هر پاسخ سرآیندهای `RateLimit-Limit`، `RateLimit-Remaining` و `RateLimit-Reset` را دارد و به درخواست اضافه، `429` با `Retry-After` برمی‌گردد.
- **Usage** درخواست‌های روزانه‌ی هر کلید را نشان می‌دهد، همراه با تعداد درخواست‌های ردشده، محدودشده و ناموفق. مدیرانی که مجوز *See and revoke every user's API tokens* را دارند، همه‌ی کلیدها را در **Admin → API keys** می‌بینند. آنجا کلیدهای استفاده‌نشده علامت می‌خورند و هر کلیدی را می‌شود باطل کرد
  ([ADR-0136](/reference/adr/0136-token-rotation-lifetime-cap-limits-and-usage)).

## اتصال {#connect}

درخواست `POST /mcp` را به همان origin رابط کاربری بفرستید و کلید را به‌صورت bearer token بدهید.

```json
{
  "mcpServers": {
    "rahdar": {
      "type": "http",
      "url": "https://rahdar.example.com/mcp",
      "headers": { "Authorization": "Bearer as_..." }
    }
  }
}
```

کلاینت‌هایی که MCP نسخه‌ی 2026-07-28 را می‌فهمند و کلاینت‌های نسخه‌های قبلی به همین آدرس وصل می‌شوند و همان ابزارها را می‌بینند. صفحه‌ی وبی که روی سایت دیگری است نمی‌تواند آن را صدا بزند: درخواستی که `Origin` آن آدرس خود Rahdar نباشد `403` می‌گیرد.

برای آزمون سریع، بدون هیچ کلاینتی:

```bash
curl -s https://rahdar.example.com/mcp \
  -H "Authorization: Bearer as_..." \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

اسکریپت `scripts/mcp-config-e2e.sh` کل چرخه‌ی پیکربندی را روی همین مسیر اجرا می‌کند: handshake، `tools/list`، declare، plan، رد کردن یک plan کهنه، apply، همگرایی و همه‌ی انواع خواندن. این کار روی dev stack انجام می‌شود و اسکریپت آنچه را apply کرده پاک می‌کند، پس می‌شود دوباره اجرایش کرد.

## چه چیزی در دسترس است {#what-is-there}

| نوع | نام | کاربرد |
|---|---|---|
| Tool | `rahdar_help` | خودِ فهرست ابزارها: هر ابزار، وضعیتش و پارامترهایش |
| Tool | `estate_overview` | هر چه در همه‌ی کلاسترهایی که این کلید می‌بیند نیاز به توجه دارد، و جمع کل‌ها؛ از همین‌جا شروع کنید |
| Tool | `diagnose` | یک کلاستر (نقش HA هر نود، split-brain، replication lag، هشدارهای فعال) یا یک subscription از ابتدا تا انتها |
| Tool | `list_resources` | destinationها، subscriptionها، routeها، connectionها، channelها، consumerها و producerها، بر اساس `role`، هر کدام با id و kindش |
| Tool | `metric_series` | سری زمانیِ دسته‌بندی‌شده برای یک متریک |
| Tool | `artemis_config_diff` | پیکربندی هر نود در برابر اکثریت: کلیدهایی که انحراف دارند و نودهایی که فرق دارند |
| Tool | `artemis_config` | اعلامیه‌ی (declaration) کلاستر، انحرافش در هر نود، قطعه‌ی `broker.xml` یا applyهای گذشته |
| Tool | `browse_messages` | هدرهای یک subscription یا یک topic، یا بدنه‌ی یک پیام با id. روی topic مقدار `filter` یک SQL WHERE است و پاسخ می‌گوید چه چیزی را اسکن کرده |
| Tool | `trace_request_reply` | جریان‌ها، آمار تأخیر و timeout و انتظارات پیکربندی‌شده |
| Tool | `activity_log` | رویدادهای broker یا ردپای ممیزیِ خود Rahdar |
| Tool | `message_action` | move / retry / delete / expire / purge |
| Tool | `resource_lifecycle` | ساخت، به‌روزرسانی، pause، resume یا حذف یک subscription یا destination |
| Tool | `artemis_divert_lifecycle` | ساخت یا حذف یک divert |
| Tool | `artemis_config_change` | اعلام یک پیکربندی، یا apply کردن آن با canary در ابتدا و تأیید hazardها با id |
| Tool | `connection_action` | بستن یک connection، channel یا consumer، یا همه‌ی consumerهای یک destination |
| Tool | `send_message` | قرار دادن یک پیام در صف (روی Kafka رد می‌شود: از `produce_record` استفاده کنید) |
| Tool | `produce_record` | پیش‌نمایش یک رکورد برای یک topic، یا ارسال آن با `etag` همان پیش‌نمایش |
| Tool | `copy_records` | پیش‌نمایش کپی رکوردهای یک topic به topic دیگر، یا فرستادن دوباره‌ی رکوردهای یک dead-letter topic، و اجرای آن با `planHash` همان پیش‌نمایش؛ چیزی را حذف نمی‌کند |
| Tool | `describe_topology` | کلاستر هر سیستمی همان‌طور که **Observe → Topology** نشان می‌دهد: گروه‌ها، نودها با وضعیت و بارشان (عددی که broker گزارش نکند null است و دلیلش کنارش می‌آید)، یال‌ها، نوار سلامت و آنچه نیاز به توجه دارد. به `cluster:read` نیاز دارد |
| Tool | `prepare_cluster` | پیوندی به **Register cluster** که نشانی‌ها و نام‌های کاربری در آن پر شده‌اند. گذرواژه را خود شخص همان‌جا وارد می‌کند، اتصال را می‌آزماید و کلاستر را ثبت می‌کند. فراخوانی‌ای که گذرواژه یا توکن داشته باشد رد می‌شود. به `cluster:write` نیاز دارد |
| Tool | `kafka_list_groups`، `kafka_describe_group` | consumer groupها با وضعیت، اعضا و lag، و پارتیشن‌ها و اعضای یک گروه |
| Tool | `kafka_preview_offset_reset`، `kafka_reset_offsets` | آنچه یک reset جابه‌جا می‌کند، و خودِ reset که بر پایه‌ی همان پیش‌نمایش اجرا می‌شود |
| Tool | `kafka_topic_config`، `kafka_set_topic_config` | تنظیمات یک topic و منشأ هر تنظیم، و تغییر آن‌ها |
| Tool | `kafka_list_acls` | ACLهای کلاستر |
| Tool | `kafka_change_acls` | افزودن و حذف ACLها بعد از پیش‌نمایش |
| Tool | `kafka_list_quotas`، `kafka_set_quota` | سهمیه‌های کلاینت‌ها، و تعیین یا حذف یک محدودیت بعد از پیش‌نمایش |
| Tool | `kafka_list_connectors`، `kafka_describe_connector` | connectorهای Connect، اول آن‌هایی که خطا دارند، و taskها، خطاها، تنظیمات (بدون نمایش secretها) و topicهای یک connector |
| Tool | `kafka_change_connector`، `kafka_control_connector` | ساخت، تغییر یا حذف یک connector، و pause، resume یا restart آن، بعد از پیش‌نمایش |
| Tool | `kafka_list_transactions` | transactional idهای بازِ coordinator. `hangingOnly` آنچه مشکل دارد را پیدا می‌کند: تراکنش‌های بازی که coordinator از دست داده و تراکنش‌های hanging روی پارتیشن‌ها (`topic` جست‌وجو را محدود می‌کند) |
| Tool | `kafka_abort_transaction` | abort کردن تراکنشی که coordinator از دست داده، یا یک تراکنش hanging با idی که فهرست برمی‌گرداند، بعد از پیش‌نمایشش |
| Tool | `kafka_create_topic`، `kafka_increase_partitions`، `kafka_delete_topic`، `kafka_delete_group` | ساخت یک topic، افزودن پارتیشن به آن یا حذفش، و حذف یک گروه خالی، بعد از پیش‌نمایش |
| Tool | `kafka_list_partitions`، `kafka_list_replication`، `kafka_list_reassignments` | پارتیشن‌های یک topic؛ پارتیشن‌هایی که replica کم دارند، offline هستند یا روی preferred leader نیستند؛ جابه‌جایی‌های در حال انجام replicaها |
| Tool | `kafka_suggest_replicas`، `kafka_preview_reassign`، `kafka_reassign` | پیشنهاد چیدمان روی rackها، اینکه جابه‌جایی replicaهای یک پارتیشن چه چیزی را کپی می‌کند، و خود جابه‌جایی که همیشه throttle دارد |
| Tool | `kafka_preview_cancel_reassignment`، `kafka_cancel_reassignment` | اینکه لغو یک جابه‌جایی چه چیزی باقی می‌گذارد، و لغو آن |
| Tool | `kafka_preview_preferred_election`، `kafka_elect_preferred` | اینکه انتخاب preferred leaderها چه چیزی را عوض می‌کند، و خود انتخاب |
| Tool | `kafka_schema_subjects`، `kafka_schema_subject` | subjectهای schema، و نسخه‌ها و سازگاری یک subject |
| Tool | `kafka_register_schema`، `kafka_set_schema_compatibility`، `kafka_set_schema_binding`، `kafka_delete_subject` | ثبت schema، تعیین سازگاری، انتخاب روش decode یک topic، و حذف یک subject |
| Tool | `rabbitmq_list_vhosts`، `rabbitmq_list_bindings`، `rabbitmq_list_policies`، `rabbitmq_list_permissions`، `rabbitmq_list_shovels` | virtual hostها، bindingها، policyها، دسترسی‌ها، و shovelها و لینک‌های federation یک کلاستر RabbitMQ |
| Tool | `setup_review` | آخرین بازبینی پیکربندی یک کلاستر |
| Tool | `alert_rule` / `rahdar_setting` | قانون‌های هشدار؛ تنظیمات عملیاتی |
| Resource | `rahdar://clusters`، `rahdar://permissions`، `rahdar://tools` | آنچه این کلید می‌تواند ببیند و انجام بدهد |
| Resource | `cluster://{id}/topology`، `cluster://{id}/features`، `cluster://{id}/nodes/{nodeId}/settings` | نودها؛ آنچه خوشه می‌تواند انجام دهد، ویژگی به ویژگی، با دلیل و راه فعال کردن آنچه نمی‌تواند؛ تنظیمات مؤثر یک نود |
| Prompt | `triage_cluster`، `investigate_subscription`، `before_you_purge`، `tune_scrape_load` | runbookها |

## منبع‌ها، نقش‌ها و سیستم‌ها {#resources-roles-and-systems}

ابزار یک منبع را با **canonical id** آن نام می‌برد، مثل `artemis.queue/orders`. این همان `id`ای است که `list_resources` در هر سطر برمی‌گرداند، همراه با `kind` و `kindLabel` که سیستم به منبع می‌دهد. آرگومان‌ها به نام چیزی که منبع هست نام‌گذاری شده‌اند: `subscription`، `destination`، `resource` (هدف یک lifecycle) و `target`. `list_resources` یک `role` می‌گیرد که یکی از `destination`، `subscription`، `route`، `connection`، `channel`، `consumer` و `producer` است، و اگر بخواهید یک `kind` از آن.

ابزاری که فقط برای یک سیستم broker وجود دارد، id آن سیستم را به‌عنوان پیشوند دارد: `artemis_config`، `artemis_config_change`، `artemis_config_diff`، `artemis_divert_lifecycle`، ابزارهای `kafka_*` و `rabbitmq_*` و `setup_review`. چنین ابزاری فقط به کلیدی نشان داده می‌شود که بتواند کلاستری از آن سیستم را بخواند. اگر فراخوانی کلاستر سیستم دیگری را نام ببرد، خطای ابزار برمی‌گردد و می‌گوید آن کلاستر روی کدام سیستم اجرا می‌شود.

## قرارداد ایمنی {#the-safety-contract}

دستیاری که به API مدیریتی دسترسی دارد دقیقاً جایی است که مدل ایمنی باید ساده و صریح باشد. مدل ایمنی Rahdar این است:

- **دسترسی کلید هرگز از دسترسی صاحبش بیشتر نمی‌شود.** در هر فراخوانی، مجوزهای کلید با مجوزهای *فعلیِ* صاحبش اشتراک گرفته می‌شوند (فقط مجوزهای مشترک می‌مانند). پس اگر دسترسی یک نفر را محدود کنید، کلیدهایش هم همان لحظه محدود می‌شوند
  ([ADR-0046](/reference/adr/0046-mcp-authenticates-with-existing-api-tokens)).
- **عملیات تغییردهنده به‌صورت پیش‌فرض dry-run هستند.** اجرای واقعیِ مخرب علاوه بر آن نیاز دارد که `confirm` برابر نام خودِ subscription یا destination باشد. این با `override` مربوط به سقف عملیات گروهی فرق دارد، چون `override` به پرسش دیگری جواب می‌دهد و `confirm` هرگز جای آن را نمی‌گیرد. جایی که [approval gate](/fa/guide/approvals) روشن است، یک delete یا retry تأییدشده‌ی `message_action` هم برای تأیید نگه داشته می‌شود
  ([ADR-0179](/reference/adr/0179-an-approval-gate-in-the-service-layer-asks-one-provider)).
- **هر تغییر در Kafka اول پیش‌نمایش می‌شود و نگه داشته می‌شود.** `kafka_preview_offset_reset` نشان می‌دهد هر پارتیشن چه چیزی را رد می‌کند یا دوباره می‌خواند، چه کسی هنوز گروه را در اختیار دارد، و یک `etag` برمی‌گرداند. `kafka_reset_offsets`، `kafka_set_topic_config` و `kafka_abort_transaction` فقط با `etag` پیش‌نمایش خودشان اجرا می‌شوند، اگر وضعیت عوض شده باشد به‌عنوان کهنه رد می‌شوند، و هر جا approval gate روشن باشد برای تأیید نگه داشته می‌شوند. اجرای واقعی علاوه بر آن به `confirm` برابر با نام گروه، topic یا transactional id نیاز دارد. `kafka_set_topic_config` و `kafka_abort_transaction` هم به‌صورت پیش‌فرض پیش‌نمایش می‌دهند (`dryRun`). مثل هر ابزار تغییردهنده‌ی دیگر، وقتی نصب فقط‌خواندنی باشد پنهان می‌شوند.
- **apply پیکربندی همان قرارداد در مقیاس کلاستر است.** اجرای dry-run، plan و hazardهایش را برمی‌گرداند، همراه با idهای دقیقِ `acknowledge` که اجرای واقعی باید تکرارشان کند. اجرای واقعی نیاز دارد `confirm` برابر نام کلاستر و `expectedPlanHash` برابر hashی باشد که پیش‌نمایش داده شد. اول روی canary می‌رود و اولین شکست آن را متوقف می‌کند. [پیکربندی broker](/fa/guide/broker-configuration) را ببینید.
- **هر فراخوانی ممیزی می‌شود**، حتی خواندن‌ها، با نوع `MCP_TOOL_CALL` به نام صاحب کلید و همراه با نام کلید (`ada [token: laptop-agent]`)، و نام ابزار، کلاستر و نتیجه را ثبت می‌کند. ردیف‌هایی که یک عملیات تغییردهنده می‌نویسد، از جمله dry-runها، زیر همین ردیف قرار می‌گیرند
  ([ADR-0137](/reference/adr/0137-one-gate-on-the-mcp-transport)).
- **می‌شود کل نصب را فقط‌خواندنی کرد.** گزینه‌ی *Settings → MCP server → Read-only* همه‌ی ابزارهای تغییردهنده را پنهان می‌کند و برای هر کلیدی، با هر مقدار `confirm`، ردشان می‌کند. برای یک کلید فقط‌خواندنی هم کافی است به کلید فقط مجوزهای خواندن بدهید.
- **کلاستری که کلید روی آن مجوزی ندارد** با این پیام برمی‌گردد: *«no such cluster, or this key has no grant on it»*. پیام نه نام مجوزی را می‌آورد و نه وجود یک id را تأیید می‌کند.

## کشف ابزارها {#discovery}

`rahdar_help` یک ابزار است، نه یک resource اختیاری. یک فهرست واحد schemaها، متن راهنما، resource و دستورالعمل‌های سرور را می‌سازد، برای همین این‌ها هرگز با هم ناسازگار نمی‌شوند
([ADR-0054](/reference/adr/0054-mcp-discovery-is-a-tool-not-a-resource)).

## نوشته‌های مرتبط {#related-posts}

- [سرور MCP برای Kafka](/fa/blog/2026-12-kafka-mcp-server-for-claude-and-cursor): وصل کردن Claude و Cursor قدم به قدم، با کلید محدود.

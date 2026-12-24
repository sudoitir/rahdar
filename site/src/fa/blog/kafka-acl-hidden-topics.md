---
title: "ACL در کافکا: چرا بعضی تاپیک‌ها در لیست نیستند"
description: "کافکا چیزی را که اکانت شما اجازهٔ دیدنش را ندارد از لیست حذف می‌کند و خطا هم نمی‌دهد. روی کافکا 4.4 دسترسی‌ها را یکی‌یکی برداشتم تا ببینم چه چیزی پنهان می‌شود."
date: 2026-12-31
author: Mahdi Amirabdollahi
tags:
  - kafka
  - acl
  - security
  - operations
image: /blog/kafka-acl-hidden-topics/lag-with-a-hidden-topic.webp
---

# ACL در کافکا: چرا بعضی تاپیک‌ها در لیست نیستند {#kafka-acls-and-hidden-topics-why-lists-look-complete}

لیست تاپیک‌ها را می‌گیرید و تاپیکی که مطمئنید وجود دارد در آن نیست. دستور هم بدون خطا و با کد ۰ تمام شده است. به احتمال زیاد اکانت شما روی آن تاپیک `Describe` ندارد. کافکا هر تاپیک، گروه یا transactional ID را که اکانت اجازهٔ دیدنش را ندارد از لیست کنار می‌گذارد و چیزی دربارهٔ آن نمی‌گوید. اکانت مانیتورینگ برای اینکه همه‌چیز را ببیند باید روی همهٔ تاپیک‌ها، همهٔ گروه‌ها، همهٔ transactional IDها و خود کلاستر `Describe` داشته باشد.

اگر فقط یک اسم از لیست تاپیک‌ها کم باشد، معمولاً اتفاق بدی نمی‌افتد. ولی به همین دلیل lag یک consumer group هم کمتر از مقدار واقعی نشان داده می‌شود، یا یک consumer مدت‌ها روشن می‌ماند و هیچ پیامی نمی‌خواند.

این‌ها را ۲۴ دسامبر ۲۰۲۶ روی یک بروکر `apache/kafka:4.4.0` با `StandardAuthorizer` امتحان کردم. اول کار هیچ ACL تعریف نشده بود. به هر اکانت دسترسی‌های لازمش را دادم و بعد یکی‌یکی پس گرفتم. خروجی‌ها کوتاه شده‌اند.

## هر کلاینت چه دسترسی‌ای لازم دارد {#what-each-client-needs}

| کلاینت | دسترسی | خطا وقتی یکی کم باشد |
| --- | --- | --- |
| producer | `Write` روی تاپیک | `TopicAuthorizationException` |
| producer از نوع idempotent که پیش‌فرض است | همان | همان، با یک استثنا که پایین‌تر آمده |
| producer تراکنشی | `Write` روی تاپیک و روی transactional ID | `TransactionalIdAuthorizationException` در `initTransactions` |
| همان، وقتی آفست consumer را هم commit می‌کند | علاوه بر آن `Read` روی گروه و تاپیک مبدأ | `GroupAuthorizationException`، و برای تاپیک یک `KafkaException` ساده |
| consumer group | `Read` روی تاپیک و گروه | `TopicAuthorizationException` یا `GroupAuthorizationException` |
| share group | `Read` روی تاپیک و گروه | همان دو خطا |
| مانیتورینگ | `Describe` روی تاپیک‌ها، گروه‌ها، transactional IDها و کلاستر، `DescribeConfigs` روی تاپیک‌ها و کلاستر | خیلی وقت‌ها هیچ |

`Read` و `Write` خودشان `Describe` را هم دارند و لازم نیست آن را جدا به برنامه‌ها بدهید. برعکسش درست نیست: با `Describe` روی گروه به‌جای `Read`، هم consumer معمولی رد شد و هم share consumer.

سه تا از خطاها گمراه‌کننده‌اند:

- اگر producer از نوع idempotent روی تاپیک فقط `Describe` داشته باشد و روی هیچ تاپیکی `Write` نداشته باشد، خطای `ClusterAuthorizationException: Cluster authorization failed.` می‌گیرد. مشکل با `Write` روی تاپیک حل می‌شود. از کافکا 2.8 و [KIP-679](https://cwiki.apache.org/confluence/display/KAFKA/KIP-679%3A+Producer+will+enable+the+strongest+delivery+guarantee+by+default) به بعد دیگر `IdempotentWrite` لازم نیست.
- producer روی تاپیکی `Write` دارد که هنوز ساخته نشده. جواب `Not authorized to access topics: [newtopic]` است، در حالی که چیزی که کم دارد `Create` است.
- وقتی تراکنش آفست commit می‌کند و روی تاپیک مبدأ `Read` ندارد، پیام `Unexpected error in TxnOffsetCommitResponse: Topic authorization failed.` می‌آید و اسم تاپیک در آن نیست.

برنامه‌ها معمولاً با خطا متوقف می‌شوند و زود متوجه می‌شوید. اکانت مانیتورینگ بیشتر وقت‌ها خطایی نمی‌گیرد.

## بدون هر دسترسی چه چیزی را نمی‌بینید {#what-a-missing-right-hides}

| دسترسی‌ای که نیست | چه چیزی بدون خطا حذف می‌شود | در لاگ authorizer بروکر |
| --- | --- | --- |
| `Describe` روی تاپیک | خود تاپیک، در `kafka-topics.sh --list` و `kafka-get-offsets.sh` | برای لیست چیزی نیست |
| | ردیف‌های آن در lag مربوط به consumer group و share group | هست |
| | پارتیشن‌های آن در `kafka-transactions.sh describe` | هست |
| | تاپیک، برای consumerی که با الگو subscribe کرده | نیست |
| `Describe` روی گروه، وقتی روی کلاستر هم نباشد | گروه، در همهٔ لیست‌های گروه | نیست |
| `Describe` روی transactional ID | تراکنش، در `kafka-transactions.sh list` | یک خط برای هر ID پنهان |

ستون لاگ مربوط به تنظیم لاگ خود ایمیج است که درخواست‌های ردشده را در `kafka-authorizer.log` می‌نویسد. وقتی تاپیک یا گروهی از لیست حذف می‌شود، آنجا هم چیزی نوشته نمی‌شود. پس با گشتن در این لاگ نمی‌فهمید که لیستتان ناقص بوده است.

نبودن بقیهٔ دسترسی‌ها خطا می‌دهد. بدون `Describe` روی کلاستر، دستورهای `kafka-acls.sh --list` و `kafka-log-dirs.sh` و `kafka-metadata-quorum.sh` و `kafka-reassign-partitions.sh --list` همگی `ClusterAuthorizationException` برمی‌گردانند. بدون `DescribeConfigs` روی تاپیک هم کل `kafka-topics.sh --describe` شکست می‌خورد، حتی اگر اکانت اجازهٔ describe کردن آن تاپیک را داشته باشد.

## وقتی یک ردیف از lag کم می‌شود {#the-lag-that-lost-a-row}

گروه `billing` دو تاپیک را می‌خواند. با همهٔ دسترسی‌ها خروجی این بود:

```bash
kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --describe --group billing
```

```text
GROUP    TOPIC    PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders   0          5               20              15
billing  payroll  0          5               11              6
```

بعد `Describe` روی همهٔ تاپیک‌ها را برداشتم، فقط روی `orders` گذاشتم و همان دستور را دوباره زدم:

```text
GROUP    TOPIC    PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders   0          5               20              15
```

![خروجی یک دستور kafka-consumer-groups قبل و بعد از اینکه اکانت دسترسی Describe روی تاپیک payroll را از دست بدهد: اول دو ردیف با lag برابر ۱۵ و ۶، بعد یک ردیف با lag برابر ۱۵، و هر دو بار کد خروج ۰](/blog/kafka-acl-hidden-topics/lag-with-a-hidden-topic.webp)

جمع lag از ۲۱ به ۱۵ رسید و هیچ خطایی نیامد. روی کد خروج هم حساب نکنید، چون این ابزار حتی وقتی کلاً رد شود با ۰ تمام می‌شود. هر exporter هم که lag را با همین فراخوانی Admin API یعنی `listConsumerGroupOffsets` حساب کند، همین جواب ناقص را می‌گیرد. اگر گروه روی `payroll` گیر کرده باشد، هشداری نمی‌آید. اینکه خود عدد lag چقدر دقیق است بحث دیگری است و در [این نوشته دربارهٔ consumer lag](/fa/blog/2026-12-kafka-consumer-lag-is-an-estimate) آمده.

در share group هم ردیف تاپیک پنهان به همین شکل حذف شد. یک تراکنش باز هم داشتم که در هر دو تاپیک نوشته بود و پارتیشن `payroll` از آن حذف شد. ردیف اول بدون `Describe` روی `payroll` است و ردیف دوم با آن:

```text
TransactionalId  TransactionState  TopicPartitions
settle-1         Ongoing           orders-0
settle-1         Ongoing           payroll-0,orders-0
```

یک حالت هست که خطا می‌دهد. اگر گروه با پروتکل جدید `consumer` کار کند و عضو فعالی داشته باشد که تاپیک پنهان به آن رسیده، describe کردن گروه به این خطا می‌خورد:

```text
TopicAuthorizationException: The group has described topic(s) that the client is not authorized to describe.
```

گروه فعالی که با پروتکل classic کار می‌کرد این خطا را نداد. در assignment عضوش `payroll-0` دیده می‌شد، ولی آفست‌های `payroll` در جواب نبود.

## subscribe با الگو و consumerی که چیزی نمی‌خواند {#a-pattern-subscription-that-reads-nothing}

اگر consumer اسم تاپیکی را بیاورد که اجازهٔ خواندنش را ندارد، با `TopicAuthorizationException` می‌ایستد. با الگو این‌طور نیست. اکانت زیر روی گروه و `orders` دسترسی `Read` داشت و روی `payroll` هیچ:

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --command-config cons.properties --include 'payr.*' \
  --group reports --from-beginning --timeout-ms 8000
```

```text
org.apache.kafka.common.errors.TimeoutException
Processed a total of 0 messages
```

این timeout را هم خودم گذاشته بودم. سرویسی که timeout ندارد به poll کردن ادامه می‌دهد، عضو گروهش هم هست و از بیرون سالم به نظر می‌رسد. در لاگ authorizer هم خبری نبود. وقتی روی `payroll` دسترسی `Read` دادم، همان دستور ۱۰ رکورد خواند.

روی هر دو پروتکل classic و `consumer` نتیجه یکی بود، حتی وقتی خود بروکر الگو را بررسی می‌کرد. با الگوی `orders|payroll` هم فقط `orders` خوانده شد و اسمی از آن یکی نیامد. البته اگر اکانت روی تاپیکی که با الگو جور است `Describe` داشته باشد ولی `Read` نه، consumer خطا می‌دهد و اسم تاپیک را هم می‌گوید.

## وقتی «وجود ندارد» یعنی «اجازه ندارید» {#when-does-not-exist-means-not-allowed}

اگر اسم تاپیک پنهان را مستقیم به ابزارها بدهید، دو تا از آن‌ها می‌گویند چنین تاپیکی نیست:

```text
$ kafka-topics.sh ... --describe --topic payroll
Error while executing topic command : Topic 'payroll' does not exist as expected

$ kafka-configs.sh ... --describe --topic payroll
The topic 'payroll' doesn't exist and doesn't have dynamic config.
```

بروکر این را نگفته بود. در Admin API، متد `describeTopics` برای `payroll` خطای `TopicAuthorizationException` می‌دهد و برای اسمی که اصلاً وجود ندارد هم دقیقاً همین را می‌دهد. منطقی هم هست، چون بروکر نباید به کسی که اجازه ندارد بگوید چنین اسمی هست یا نه. ولی فقط با دیدن این پیام تاپیکی را نسازید یا پاک نکنید. لیست گروه‌هایی که [قبل از حذف تاپیک](/fa/blog/2026-12-delete-kafka-topic-safely) نگاه می‌کنید هم همین مشکل را دارد.

## برای گروه‌ها Describe روی کلاستر کافی نیست {#describe-on-the-cluster-is-not-enough-for-groups}

با `Describe` روی کلاستر اسم همهٔ گروه‌ها در لیست می‌آید، حتی اگر روی خود گروه‌ها هیچ دسترسی‌ای نداشته باشید. ولی جزئیاتشان را نمی‌دهد:

```text
GroupAuthorizationException: FindCoordinator request for groupId `CoordinatorKey(idValue='billing', type=GROUP)` failed due to authorization failure
```

با `--all-groups` هم دستور با اولین گروهی که اجازه‌اش را نداشت متوقف شد و اطلاعات هیچ گروهی را چاپ نکرد.

در حالت برعکس خطایی نمی‌بینید. وقتی فقط روی گروه `billing` دسترسی `Describe` بود و روی کلاستر نبود، `--list` و `--all-groups` همان `billing` را نشان دادند و معلوم نبود گروه دیگری هم هست.

## اکانت خودتان را چطور بررسی کنید {#how-to-check-your-own-account}

اسم تاپیکی را بپرسید که مطمئنید وجود ندارد. اکانتی که همهٔ تاپیک‌ها را می‌بیند جواب می‌گیرد که چنین تاپیکی نیست و بقیه خطای دسترسی می‌گیرند.

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --topic nobody-uses-this --partition 0 \
  --command-property allow.auto.create.topics=false --timeout-ms 3000 2>&1 \
  | grep -o 'nobody-uses-this=[A-Z_]*' | sort -u
```

| جواب | یعنی |
| --- | --- |
| `UNKNOWN_TOPIC_OR_PARTITION` | اکانت در حالت کلی اجازهٔ دیدن تاپیک‌ها را دارد |
| `TOPIC_AUTHORIZATION_FAILED` | لیست تاپیک‌ها ممکن است ناقص باشد |

`allow.auto.create.topics=false` را برندارید، وگرنه ممکن است همین بررسی تاپیک را بسازد. برای گروه‌ها `kafka-consumer-groups.sh --describe --group nobody-uses-this` را بزنید و ببینید `GroupIdNotFoundException` می‌آید یا `GroupAuthorizationException`. برای تراکنش‌ها هم `kafka-transactions.sh describe --transactional-id nobody-uses-this` یا می‌گوید این ID پیدا نشد یا می‌گوید دسترسی ندارید.

این بررسی یک حالت را تشخیص نمی‌دهد. روی همهٔ تاپیک‌ها `Describe` دادم و فقط برای `payroll` آن را deny کردم. جواب باز هم `UNKNOWN_TOPIC_OR_PARTITION` بود، ولی `payroll` در لیست نبود.

اگر اکانت روی کلاستر `Describe` دارد، اسم‌ها را هم می‌شود مقایسه کرد. خروجی log directoryها بر اساس دسترسی تاپیک فیلتر نمی‌شود و `payroll` که در لیست تاپیک‌ها نبود اینجا پیدا شد:

```bash
kafka-log-dirs.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --describe \
  | grep -o '"partition":"[^"]*"' | cut -d'"' -f4 | sed 's/-[0-9]*$//' | sort -u
```

همین موضوع از نظر امنیتی هم مهم است: `Describe` روی کلاستر اسم همهٔ تاپیک‌ها و گروه‌ها را نشان می‌دهد. آن را به اکانتی که نباید این اسم‌ها را بداند ندهید.

## دستورهای دادن دسترسی {#commands-to-grant}

برای مانیتورینگ، با این چهار دستور لیست‌ها در آزمایش من کامل شد:

```bash
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --operation DescribeConfigs --topic '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --group '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --transactional-id '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --operation DescribeConfigs --cluster
```

هیچ‌کدام اجازهٔ خواندن پیام نمی‌دهد. برای پیدا کردن تراکنش‌های معلق (hanging) هم کافی نیستند: `describe-producers` و `find-hanging` تا وقتی اکانت روی تاپیک‌ها `Read` نداشت رد می‌شدند، و با `Read` اکانت می‌تواند متن پیام‌ها را هم بخواند.

**قبل از اجرا `allow.everyone.if.no.acl.found` را نگاه کنید.** اگر `true` باشد، تاپیک و گروهی که ACL ندارد برای همه باز است، و با اولین ACL روی `'*'` همهٔ آن‌ها بسته می‌شوند. روی یک بروکر دیگر امتحانش کردم. بعد از دستور تاپیک، producerی که داشت در `orders` می‌نوشت `TopicAuthorizationException` گرفت و لیست تاپیک‌های یک اکانت دیگر خالی شد. بعد از دستور گروه هم consumerی که تا آن موقع می‌خواند `GroupAuthorizationException` گرفت. در چنین کلاستری اول ACL برنامه‌ها را تعریف کنید.

برای برنامه‌ها میان‌برهای خود ابزار معمولاً کافی است:

```bash
# producer, idempotent or not
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --producer --topic orders
# transactional producer
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --producer --topic orders --transactional-id tx1
# consumer group or share group
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --consumer --topic orders --group billing
```

`--producer` روی تاپیک `Create` هم می‌دهد. اگر تاپیک‌ها را جای دیگری می‌سازید، به‌جایش `--operation Write` بگذارید. producer تراکنشی که آفست consumer را commit می‌کند دستور سوم را هم لازم دارد. دسترسی لازم برای تک‌تک درخواست‌ها در [مستندات کافکا](https://kafka.apache.org/44/security/authorization-and-acls/) هست.

## چه چیزهایی را امتحان نکردم {#what-i-did-not-test}

همهٔ آزمایش‌ها روی کلاستر تک‌بروکری 4.4.0 با SASL/PLAIN بود. نسخه‌های قدیمی‌تر، authorizerهای دیگر، سرویس‌های مدیریت‌شده، Kafka Streams و Kafka Connect را امتحان نکرده‌ام. نتیجهٔ کلاینت‌ها هم از یک برنامهٔ کوچک Java با کلاینت 4.4.0 آمده و شاید متن خطا در کتابخانه‌های دیگر فرق کند.

## وضعیت در Rahdar {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) یک کنسول متن‌باز برای کافکا، RabbitMQ، ActiveMQ Classic و Artemis است. مثل بررسی بالا، اسمی را از بروکرها می‌پرسد که کسی از آن استفاده نمی‌کند. اگر لیستی ممکن است ناقص باشد، بالای آن این را می‌نویسد و می‌گوید چه دسترسی‌ای باید بدهید. می‌گوید «ممکن است»، چون اکانتی که فقط بعضی تاپیک‌ها را اجازه دارد شاید واقعاً همهٔ تاپیک‌های موجود را ببیند. دسترسی لازم برای هر لیست در [راهنمای کافکا](/fa/guide/kafka#what-the-account-cannot-see) آمده است.

<small>Apache Kafka، Apache ActiveMQ Artemis و RabbitMQ علامت‌های تجاری صاحبانشان هستند. Rahdar به آن‌ها وابسته نیست و مورد تأیید آن‌ها هم نیست.</small>

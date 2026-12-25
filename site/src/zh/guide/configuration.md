---
title: "配置"
seoTitle: "配置：环境变量与密钥轮换 | Rahdar"
description: "Rahdar 读取的环境变量及哪些必填，密钥提供方与在线密钥轮换，功能开关、会话、数据库、反向代理 与 Broker 连接的配置。"
---

# 配置 {#configuration}

## 环境变量 {#environment}

| 变量 | 是否必填 | 说明 |
|---|---|---|
| `RAHDAR_DB_URL` | 是 | `jdbc:postgresql://host:5432/rahdar` |
| `RAHDAR_DB_USER` / `_DB_PASSWORD` | 是 | - |
| `RAHDAR_DB_POOL_SIZE` | 否 | 每个副本保持打开的连接数，默认 16。所有副本的连接数之和，再加上各自的监听连接和插件的连接池，必须低于服务器的 `max_connections`。请求等待连接超过 5 秒会失败；查询运行超过 30 秒会被取消，Message search、导出和维护任务例外，它们会为自己的事务放宽这一限制 |
| `RAHDAR_SECRET_KEY` | 使用 `env` 提供方时必填 | 保护所有已存储密钥的主密钥。必须是**恰好 32 字节**的 Base64，否则应用无法启动：`openssl rand -base64 32`。要同时保存多个版本，参见[密钥与密钥轮换](#secrets-and-key-rotation) |
| `RAHDAR_CAPTURE_BROKER_ROLE` | 使用消息捕获时必填 | Rahdar 自身的 Broker 用户所持有的 Broker 角色。捕获队列只对该角色开放，未设置时拒绝消息捕获。请使用专用角色，不要用默认的 `amq` |
| `RAHDAR_CONFIG_ENCRYPT_KEY` | 否 | 用来解密存放在 `rahdar_config_property` 中的 `{cipher}` 值。它必须是与 `RAHDAR_SECRET_KEY` **不同**的密钥，不要复用 |
| `RAHDAR_PUBLIC_URL` | 使用通行密钥（passkey）时必填 | 用户打开 Rahdar 所用的地址，例如 `https://rahdar.example.com`（属性 `rahdar.public-url`，旧名 `rahdar.alerting.public-url`）。设置后，告警通知会链接回对应集群的告警页，参见[告警投递](/zh/guide/alert-delivery)。通行密钥也绑定在这个地址上：未设置时，用户仍可使用身份验证器应用，但不能使用通行密钥，账户页会说明这一点。通行密钥属于地址中的主机名，所以更换主机（只改端口或路径不算）会让此前登记的所有通行密钥失效；恢复码和身份验证器应用不受影响。如果设置的值不是 `http` 或 `https` 地址，启动会失败 |
| `RAHDAR_SWAGGER_UI_ENABLED` | 否 | 设为 `true` 时在 `/swagger-ui.html` 提供 Swagger UI。默认关闭；`/v3/api-docs` 处的 OpenAPI 文档始终提供。 |
| `RAHDAR_IDENTITY_LOCAL_RECOVER` | 否 | **应急恢复（break-glass）。** 填一个本地用户名。启动时 Rahdar 会解锁该账户，移除它的身份验证器应用、通行密钥、恢复码和受信任设备，吊销它的 API 令牌，要求下次登录时修改密码，结束它的所有会话，并把这次操作写入审计日志，同时在日志中输出一条警告。当唯一的管理员同时丢了设备和恢复码时使用。**重启后请删除这个变量**，否则下次重启会再次恢复该账户；用户名不存在时，日志会记一条错误，不会改动任何内容。管理员用现有密码登录，设置新密码，并重新登记新的验证因素 |
| `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` | 反向代理 不在私有地址段内时必填 | 一个正则表达式，匹配你的反向代理 地址。只有这些地址可以通过 `X-Forwarded-For` 设置客户端地址，登录限制和审计日志都使用这个地址。默认信任回环地址、`10/8`、`172.16/12`、`192.168/16` 和 `fc00::/7`。千万不要留空：留空等于信任所有客户端 |
| `JAVA_OPTS` | 否 | 默认为 `-XX:MaxRAMPercentage=50` |

## 密钥与密钥轮换 {#secrets-and-key-rotation}

每个已存储的密钥都用各自随机生成的数据密钥加密，数据密钥再由带版本的**密钥加密密钥**（KEK）封装。这里的密钥包括 Broker 和桥接的凭据、通知渠道的密钥、插件的密钥，以及治理功能中加密保存的消息原文。KEK 由密钥提供方提供。提供方在启动时选定一次，没有回退：如果提供方无法给出有效的密钥，Rahdar 不会启动，并会指出是哪个提供方的问题。

### 提供方 {#providers}

用 `rahdar.secrets.provider` 选择提供方。写成环境变量时，短横线和点号都换成下划线，所以 `rahdar.secrets.vault.uri` 对应 `RAHDAR_SECRETS_VAULT_URI`。

| 提供方 | 密钥存放位置 | 设置项（方括号内为默认值） |
|---|---|---|
| `env`（默认） | `RAHDAR_SECRET_KEY`：单个 Base64 密钥（版本 1），或用 `1=<b64>,2=<b64>` 表示多个版本 | 无 |
| `file` | 一个目录，里面是名为 `kek-<n>` 的文件（32 字节的 Base64，`n` 是版本号）。挂载的 Kubernetes Secret 卷可以直接用 | `rahdar.secrets.file.directory` |
| `vault` | HashiCorp Vault KV 版本 2。每个有效 KV 版本的 `kek` 字段就是一个密钥版本 | `rahdar.secrets.vault.uri`、`.mount` [`secret`]、`.path`、`.oidc-path` [与 `.path` 相同]、`.authentication` [`token`；也可选 `approle`、`kubernetes`]、`.token`、`.role-id`、`.secret-id`、`.kubernetes-role`、`.kubernetes-token-path` [`/var/run/secrets/kubernetes.io/serviceaccount/token`] |
| `kubernetes` | 一个 Kubernetes Secret，键名为 `kek-<n>`，通过 API 服务器读取，使用 Pod 的 service account | `rahdar.secrets.kubernetes.secret-name`、`.namespace` [Pod 自己的命名空间]、`.api-url` [`https://kubernetes.default.svc`]、`.token-path` [`/var/run/secrets/kubernetes.io/serviceaccount/token`]、`.ca-path` [`/var/run/secrets/kubernetes.io/serviceaccount/ca.crt`] |

`kubernetes` 提供方的 service account 需要对那个 Secret 有 `get` 权限。

每个密钥都必须是恰好 32 字节的 Base64。密钥的版本就是名称里的数字（`kek-2`，环境变量中的 `2=`，或者 Vault 中的 KV 版本号）。

### Vault 默认只保留少量版本 {#vault-keeps-few-versions-by-default}

KV 版本 2 对一个密钥只保留 **10 个版本**，写入第 11 个时会删除最旧的版本，而且每次写入都算数，哪怕只改了 `oidc-client-secret`。如果丢掉了仍有已存储密钥在使用的版本，这些密钥就无法读取。因此：

- 把该路径的 `max_versions` 设得足够大（例如 `vault kv metadata put -max-versions=0 secret/rahdar`，其中 `0` 表示不限）。
- 用 `rahdar.secrets.vault.oidc-path` 把 `oidc-client-secret` 放到单独的路径，这样修改它就不会给密钥路径增加版本。
- 不要删除或销毁仍在使用的版本。如果某个版本被已存储的密钥使用，而提供方里已经没有了，**Administration → Encryption keys** 会把它列为缺失，日志中也会给出警告，包含该版本号和受影响的数量。

### OIDC 客户端密钥 {#the-oidc-client-secret}

提供方同时提供 OIDC 客户端密钥，名称是 `oidc-client-secret`：文件或 Kubernetes Secret 中同名的键，Vault 中 `.oidc-path` 最新版本里的 `oidc-client-secret` 字段，使用 `env` 提供方时则是 `RAHDAR_OIDC_CLIENT_SECRET`。只在这里配置，别处都不要配：提供方不是 `env` 时，在 Rahdar 自己的 OIDC 设置里填写客户端密钥会报错。

### 轮换密钥 {#rotating-the-key}

轮换在线进行。它把每个密钥迁移到新的密钥版本，不需要停机，也从不会读取任何明文密钥。

1. 在提供方中添加一个新版本（`kek-2`、`1=…,2=…`，或者新的 KV 版本）。**保留旧版本。**
2. 在 **Administration → Encryption keys** 中选择 **Rotate key**。这需要 `settings:write` 权限和近期的登录。等价的 API 是 `POST /api/v1/settings/secrets/rotations`。
3. 新的密钥立即使用新版本，后台任务会分批重新封装其余的密钥。盯着这次轮换，直到它变为 **Succeeded**：它在开始后至少等待 30 秒，让每个副本都获知新版本；期间重启 Rahdar 是安全的。
4. 此后才可以从提供方中删除旧密钥。**Security** 页面会统计每个版本下的行数，所以你能看出旧版本何时不再被使用。

如果轮换失败（错误信息会指出存储和行），请在提供方中保留旧密钥，排除原因后重新开始：它只会重新封装仍在旧版本下的密钥。过早删除旧密钥会让它名下的密钥无法读取，唯一的补救办法是重新录入。

### 更换提供方 {#changing-provider}

1. 把当前密钥放进新的提供方，版本号**不低于**当前版本。
2. 修改 `rahdar.secrets.provider`（及其设置项）并重启。只有新的提供方持有当前版本，Rahdar 才能启动。
3. 在新的提供方中添加更新的版本，并按上文所述轮换到它。完成之后才可以停用旧的提供方。

### 从早期版本升级 {#upgrading-from-an-earlier-version}

早期版本存储的密钥会在首次启动时被丢弃，因为存储格式变了。请重新录入 Broker 凭据（集群和桥接）、通知渠道密钥和插件密钥。早期加密保存的治理原文将不再可用。其他内容都不会丢失。

### 脱敏 {#redaction}

密码、令牌、API 密钥、Bearer 值、URL 中的用户信息和私钥，在日志、审计参数、错误响应和 broker.xml 导出中都会被替换为 `[redacted]`，即使密钥是经由 Rahdar 没有预料到的途径出现的。Rahdar 只把日志输出到控制台。

## 功能开关 {#features}

每个可选功能都可以在启动时关闭，不关闭就是开启：

```bash
RAHDAR_FEATURES_SQL_ENABLED=false        # rahdar.features.sql.enabled
```

功能 id 有 `queues`、`resources`、`messages`、`routing`、`metrics`、`alerting`、`events`、`rr`、`sql`、`brokerconfig`、`triage`、`mcp`、`apitokens`、`identity-local` 和 `identity-oidc`；写成环境变量时，短横线换成下划线。被关闭的功能没有界面、没有 API，也没有助手工具：导航入口会消失，访问它的地址会说明该功能已关闭并指出对应的属性，它的 API 返回 `404 feature-disabled`。它的数据表仍会迁移，所以重新开启只需要重启。内核和平台部分（集群、Broker、抓取、安全、审计、设置、流）不能关闭；如果另一个功能 `requires` 某个功能，那么在后者开启时，它也不能被关闭，Rahdar 会拒绝启动并指出是哪一个。

`GET /api/v1/manifest` 会列出当前安装启用了哪些功能。

## Consumer health {#consumer-health}

| 属性 | 默认值 | 说明 |
|---|---|---|
| `rahdar.consumer-health.quiet-up-to` | 100000 | 死信队列或过期消息队列在没有消费者时最多可以存放多少条消息，超过后会报告它没有消费者。这类队列在 Artemis 和 ActiveMQ Classic 上没有保留期限，会一直增长，直到 broker 阻塞生产者 |

对任何系统上的单个队列或 Kafka 消费组，可以自己指定：在 **Subscriptions** 中打开它的菜单，选择 **No consumers expected…**。脚本中使用 `PUT /api/v1/clusters/{id}/subscriptions/{kind}/{path}/quiet-mark`，内容为 `{"quietUpTo": 50000, "note": "Kept for the auditors"}`。没有消费者时最多可以有这么多消息等待，死信也算在内。`0` 表示应当有消费者。`DELETE` 移除该标记。需要 `subscription:update` 权限。

## Message search {#message-search}

Message search（`rahdar.sql.*`）的上限来自下列属性，可在部署层设置，或写成 `RAHDAR_SQL_<NAME>`。每项的含义和默认值见 [ADR-0274](/reference/adr/0274-message-search-spans-the-estate)。

| 属性 | 默认值 |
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

## 两个配置平面 {#the-two-planes}

配置被有意分成两部分，区别在于谁在什么时候修改一个值。

**运维平面**（`rahdar_setting`）保存运维人员在 Rahdar 运行期间调整的内容：轮询频率、保留窗口、批量操作的上限、Message search 的成本上限。修改立即生效，有审计记录，不需要重启。所有可通过设置调整的调度都是会重新读取设置的触发器，而不是固定的注解，所以频率的改动马上就会生效。

**部署平面**（Spring Cloud bootstrap 属性）保存属于部署本身的内容：数据源、密钥、OIDC 颁发者。这里的值可以存成 `{cipher}`，用 `RAHDAR_CONFIG_ENCRYPT_KEY` 解密。没有配置服务器。

为什么这样划分，见 [ADR-0047](/reference/adr/0047-two-configuration-planes)（英文）；调度如何采用修改后的设置，见 [ADR-0048](/reference/adr/0048-settings-driven-dynamic-schedules)（英文）。

## 登录与会话 {#sign-in-and-sessions}

在 **Settings → Sessions** 和 **Settings → Password login** 下，无需重启即可修改：

| 设置 | 键 | 默认值 | 含义 |
|---|---|---|---|
| Idle timeout | `security.session.idle-timeout` | `30m` | 会话在用户没有任何操作的情况下可以保持多久。只有会修改数据的请求，以及控制台在用户点击或按键后一分钟内发出的请求才算活动。轮询和实时流不算，所以开着不动的标签页会被登出。必须保持登录的脚本要发送 `X-Rahdar-Activity: 1` |
| Absolute session lifetime | `security.session.absolute-lifetime` | `12h` | 登录之后多久会话必定结束，不论用户是否活跃 |
| Password minimum length | `identity-local.password.min-length` | `12` | 新的本地密码至少要有多少个字符 |
| Breached-password check | `identity-local.password.breach-lookup` | 关闭 | 一个开关。开启后，新的本地密码还会到在线的泄露密码服务中检查：离开 Rahdar 的只有其 SHA-1 的前五个字符，查询失败时密码照常通过。始终会使用离线的 10 万个最常见密码列表 |
| Trusted device lifetime | `identity-local.mfa.trusted-device-lifetime` | `30d` | 用户在登录时提供第二验证因素后，可以选择信任该浏览器：在这段时间内，只用密码就能从该浏览器登录。设为 `0` 会关闭受信任设备：不再提供这个选项，已有的设备也会被忽略。对于要求用户再次确认身份的操作，受信任设备仍然需要第二验证因素；即使账户因为来自其他地方的失败尝试而被锁定，受信任设备也能让其所有者登录。修改密码、重置账户的验证因素和禁用账户，都会吊销该账户的受信任设备 |

时长可以写成 `30m`、`12h`、`30d`，也可以用 ISO-8601 格式（`PT30M`）。用户可以在 **Account → Sessions** 中看到自己在哪些地方登录并结束其中任何一个会话；管理员可以在 **Administration → Users → Sessions** 中对任何用户做同样的事。参见 [ADR-0145](/reference/adr/0145-session-lifetimes-and-session-management)（英文）。

## 数据库 {#database}

使用 PostgreSQL，表结构由 Liquibase 管理，启动时自动迁移。Rahdar 在启动时对照已迁移的表结构校验映射，而不是生成 DDL，所以表结构一旦偏离，会明确报错，而不会悄悄出问题。

Rahdar 也可以运行在托管的或高可用的 PostgreSQL（18 或更高版本）上，这个数据库不由它管理。Schema 由你指定（JDBC URL 中的 `currentSchema`），连接用的角色不需要是超级用户。启动时它会检查版本、权限，以及连接是否保持会话（所以连接池必须是会话模式），缺少任何一项都会拒绝启动，并指出修复方法。指南[在外部 PostgreSQL 上运行 Rahdar](/reference/external-database)（英文）涵盖权限、TLS、连接池、故障转移 URL（`targetServerType=primary`）和连接预算。

可以选配一个只读副本：只要它落后主库不多，就由它处理繁重的历史读取和导出，否则由主库处理：

| 属性 | 默认值 | 说明 |
|---|---|---|
| `rahdar.database.read.url` | 无 | 备库的 JDBC URL。不设置表示所有读取都走主库 |
| `rahdar.database.read.username` / `.password` | 与主库相同 | 备库的凭据 |
| `rahdar.database.read.pool-size` | `8` | 每个 Rahdar 副本到备库保持的连接数 |
| `rahdar.database.read.max-lag` | `30s` | 备库最多可落后主库多久仍能处理读取。由它返回的响应会注明数据可能滞后 |

Postgres 保存配置、用户和审计日志。来自 Broker 的数据表（`subscription_snapshot`、`metric_sample`）是**可丢弃的缓存**：丢失它们只会损失历史，不会影响事实。

## 反向代理 {#reverse-proxy}

实时界面的数据流是 Server-Sent Events，地址为 `GET /api/v1/stream`，Rahdar 前面的 Broker**不能缓冲它**：

- nginx：在该路径上设置 `proxy_buffering off;`
- Apache：在该路径上关闭输出缓冲
- Traefik：默认即可

不这样做，拓扑图和队列表格只会按 5 秒一次的轮询更新，看起来就像产品几乎没在运行。

资源在 URL 中用它的 id 作为一个路径段，所以包含斜杠或百分号的名称会以 `%2F` 或 `%25` 的形式到达（`/api/v1/clusters/…/resources/artemis.queue/orders%252Feu`）。Broker 必须原样转发，否则这样的资源无法访问：

- nginx：`proxy_pass` **不要**带 URI 部分（写 `proxy_pass http://rahdar:8080;`，不要写 `http://rahdar:8080/`），这样请求行会原样转发
- Apache：`AllowEncodedSlashes NoDecode` 和 `ProxyPass … nocanon`
- HAProxy 和 Traefik：默认即可

## 监控 {#monitoring}

`/actuator/prometheus` 导出 Rahdar 自身的健康状况和它对每个 Broker 造成的负载，用标准的 `OTEL_*` 变量即可开启 OTLP 导出。指标、Grafana 仪表盘和告警规则见[可观测性](/zh/guide/observability)。

## Broker 连接 {#broker-connections}

通过界面注册，不用环境变量（[快速开始](/zh/guide/quickstart#register-a-cluster)）。一个连接保存哪些内容，取决于集群所属的系统。所有密钥都加密存储，API 不会返回，也不会写入审计日志。

| 系统 | 连接保存的内容 |
| --- | --- |
| Apache Kafka | Bootstrap 服务器、安全协议、SASL 机制、账户（用户名和密码、OAuth 客户端，或令牌）、证书和客户端 id。 |
| RabbitMQ | 管理地址、可选的 AMQP 端点、两者共用的账户（用户名和密码，或令牌）、证书、事件交换机所在的虚拟主机和监听间隔。 |
| Apache Artemis | 起始管理端点、为其他每个节点生成各自地址的管理 URL 模板、管理和 Core 凭据，以及 证书。 |

所有这些都可以在集群自己的 **Settings → Connection** 中修改，页面会显示该集群所属系统的字段。**Check connection** 执行与注册时相同的检查，不保存任何内容；只有对这些确切的值检查通过之后，才会出现 **Save connection**。密钥留空表示沿用已存储的密钥，但已存储的密钥绝不会发往它原本没有授权的地方：修改 Bootstrap 服务器、协议、机制或用户名时，会要求重新输入密钥。修改账户需要按住按钮来确认。

在 Artemis 上，Jolokia HTTP 是主要传输通道；Artemis Core 客户端是第二条通道，用于通知和原样保真的消息读写，需要它的功能取决于它是否可达，并且会明确显示出来，同时给出能启用它的 `broker.xml`。在 Kafka 上，Rahdar 使用你提供的账户，通过 Kafka 的 Admin 和 Consumer 协议访问；账户无权执行的操作会显示为不可用，并附上 Broker 给出的原因。

参见 [ADR-0002](/reference/adr/0002-broker-transport-and-capability-model)（英文）。

### 证书 {#certificates}

连接默认信任 Java 所信任的颁发机构。如果 broker 使用私有颁发机构的证书，或者要求客户端证书，请在 **Administration → Certificates** 中添加一个证书，然后在连接里选择它。内容是 PEM 文本或文件：要信任的颁发机构、带私钥的客户端证书，或两者都有。PKCS#12 文件可以用 `openssl pkcs12 -in client.p12 -nodes` 转成 PEM；同时包含证书和私钥的文件可以原样放进 **Client certificate**。

- **续期时直接替换。** 使用它的集群会用新证书重新连接，无需重启任何东西。正在运行的捕获或传输会保留原连接，直到链路断开。
- 私钥加密存储，之后不再显示。页面会显示每个证书的到期时间。
- 集群正在使用的证书不能删除。
- 添加、替换和删除需要对所有集群拥有 `cluster:write`。

Rahdar 自身配置中的 SSL bundle（`SPRING_SSL_BUNDLE_*`）也可以选择，但只能通过配置修改。请等所有副本都运行带有此页面的版本后，再上传第一个证书或轮换加密密钥：旧版本无法使用已上传的证书，回滚后使用它们的连接会一直失败，直到再次升级。

## 在文件中声明集群 {#clusters-file}

将 `RAHDAR_CLUSTERS_FILE` 设为一个 YAML 文件，Rahdar 就会注册其中列出的集群，并让它们始终与文件一致。每个条目就是
[`POST /api/v1/clusters`](./api.md) 的请求体，但不含 `adopt`，环境用名称表示。直接写在文件中的密码请加引号：

```yaml
clusters:
  - name: eu-west-kafka
    system: kafka
    environment: Production        # 不存在时会自动创建
    connection:
      bootstrapServers: ["kafka-1.example.com:9093"]
      securityProtocol: SASL_SSL
      saslMechanism: SCRAM-SHA-512
      credentials:
        username: rahdar
        password: ${file:/etc/rahdar/secrets/eu-west-kafka}   # 从文件读取
  - name: eu-west-artemis
    system: artemis
    connection:
      seedUrls: ["https://artemis-1.example.com:8161/console/jolokia"]
      credentials:
        username: rahdar
        password: ${env:EU_WEST_ARTEMIS_PASSWORD}
```

- **每分钟**由一个副本读取该文件及其引用的密钥，并应用变更。每个副本都需要同一份文件。
- **名称和系统都相同的已注册集群**会由文件接管，其历史记录和授权保持不变。
- **控制台会显示这些集群的连接，但不能修改**，也不能移除集群。单个 Artemis 节点的地址仍可在控制台中设置，文件不会改动它。
- **从文件中删除条目不会移除集群。**之后可以重新在控制台中编辑或移除它。
- **重命名集群**时，先从文件中删除条目，在控制台中改名，再以新名称加回文件。
- **某个条目失败时**，其他条目不受影响。日志会说明原因，一分钟后重试，之后间隔逐渐延长，最长 30 分钟。修正后的条目会在下次读取文件时立即重试。

这些变更在审计记录中的操作者为 `system`，且无需等待审批：能写入该文件的人即有权决定。

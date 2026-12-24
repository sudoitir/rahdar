---
title: "审计目标"
seoTitle: "把审计记录发送到 syslog、Splunk 或 Elasticsearch | Rahdar"
description: "把每条审计记录发送到您的安全工具：基于 TLS 的 syslog、带签名的 Webhook、Splunk 或 Elasticsearch。了解如何设置、查看落后多少，并在丢失之前处理。"
---

# 审计目标 {#audit-destinations}

审计目标（audit destination）接收每条新的审计记录：基于 TLS 的 syslog、Webhook、Splunk 或 Elasticsearch。这份副本所在的位置，本安装的任何管理员都无法改动。

入口在 **Administration → Destinations**。最多可以有 20 个。

## 谁可以操作 {#who-may}

本页的所有操作都需要在整个安装范围内拥有 `audit:forward`。没有任何内置角色单独列出这项权限，请在 **Administration → Roles** 中把它加入某个角色。授予时请谨慎：拥有它的人可以把所有审计记录发送到自己选择的地方。

只要存在任何[审批策略](./approvals.md)，修改、暂停、删除、略过条目以及重新发送都必须由第二个人批准。

## 添加 {#add}

升级之后，请等所有实例都运行新版本。然后点击 **Add a destination** 并选择类型。表单旁边会显示该工具自身需要做的设置。

- **它接收从此刻起记录的内容。** 更早的记录不会发送。
- **它会开启[审计链](./audit-integrity.md)，** 因为目标接收的是链的条目。只要还有目标，包括已暂停的，就不能关闭审计链。
- **会立即发送一条测试记录，** 页面会说明是否送达。之后可以用 **Send a test** 再次测试。

连接使用 TLS，并且始终检查证书。如果证书由私有机构签发，请粘贴该机构的证书。那里不接受私钥。允许使用您自己网络中的地址。不允许环回、链路本地和组播地址。不使用代理，也不跟随重定向。

### 基于 TLS 的 syslog {#syslog}

消息遵循 RFC 5424，前面带有长度（RFC 5425）。常用端口是 6514。请让接收端接受 64 KiB 的消息：许多接收端会在 8 KiB 处截断。不会发送客户端证书。表单中的 rsyslog 示例需要安装 `rsyslog-gnutls` 软件包。

Syslog 没有确认机制。因此对 syslog 来说，**最新的含义是已写入连接**。接收端此后丢失的内容，没有人会知道。

### Webhook {#webhook}

每个请求都是一个 POST，内容是最多 200 个条目的 JSON 数组。请在存储之后、30 秒之内以 2xx 应答。

| 请求头 | 内容 |
| --- | --- |
| `X-Audit-Delivery` | 第一个和最后一个条目的编号，例如 `4711-4750` |
| `X-Audit-Signature` | `t=<unix seconds>,v1=<hex>`，其中 `v1` 是用签名密钥对 `t`、一个点和正文计算的 HMAC-SHA256 |

请对收到的原始正文计算签名，用恒定时间比较，并拒绝过旧的 `t`。只有当某个条目因其内容而永远无法接受时，才以 400、413 或 422 应答；签名错误时请以 401 应答。

### Splunk {#splunk}

1. 打开 **Settings → Data inputs → HTTP Event Collector**。在 **Global Settings** 中启用所有令牌和 SSL。
2. 用 **New Token** 创建令牌并选择索引。保持 indexer acknowledgment 关闭。
3. 输入服务器的地址和端口（通常是 8088）以及令牌。

用 `sourcetype="rahdar:audit"` 查找记录。如果您的搜索需要其他 source type，请在 **How events look** 中输入。每个目标的页面会显示它使用的值。

### Elasticsearch {#elasticsearch}

请使用一个不接收其他内容的新索引或数据流，并在**收到第一条记录之前**完成以下步骤：

1. 用您的索引名称创建索引模板：

   ```json
   PUT /_index_template/audit-trail
   {
     "index_patterns": ["audit-trail"],
     "priority": 500,
     "template": {
       "mappings": {
         "properties": {
           "body": {
             "properties": {
               "params": { "type": "flattened", "ignore_above": 1024 },
               "outcomeDetail": { "type": "object", "enabled": false }
             }
           }
         }
       }
     }
   }
   ```

   如果是数据流，请在 `"priority"` 旁边加上 `"data_stream": {}`。
2. 创建对该索引拥有 `create_doc` 的 API 密钥。如果要在收到第一条记录时自动创建索引，还需要 `auto_configure`。
3. 把名为 `encoded` 的值作为 API 密钥输入。也可以使用用户名和密码。

需要模板是因为每种操作都有自己的参数。没有模板时，Elasticsearch 会根据第一条记录确定字段类型，并拒绝之后参数不同的记录，发送就会停止。

文档的 ID 由条目的编号和哈希组成，因此发送两次的条目只会存储一次。在数据流中，如果两次发送之间发生了滚动更新（rollover），可能会存储两次。

## 送达的内容 {#what-arrives}

| 字段 | 内容 |
| --- | --- |
| `seq` | 条目的编号。编号连续，没有空缺 |
| `kind` | `EVENT` 表示审计记录，`GAP` 表示缺少记录，`ANCHOR` 表示链的起点 |
| `ts` | 记录写入的时间 |
| `eventId` | 审计记录的编号 |
| `hash`、`prevHash` | 此条目和前一个条目的哈希 |
| `body` | 审计记录 |

在 syslog 中，`seq`、`hash` 和 `prev` 是结构化数据，消息内容就是 `body`。JSON 之前有一个字节顺序标记（`EF BB BF`），这是 RFC 5424 对 UTF-8 的要求。解析 JSON 之前请先去掉它。

同一条目可能送达两次，但顺序不会乱。如果 `seq` 和 `hash` 都已存在，请丢弃它：只看编号是不够的，因为每条链都从 1 开始。测试记录和只发给该目标的 `GAP` 的编号是 0。

## 查看是否最新 {#up-to-date}

列表最前面是落后的目标。每个目标都会显示有多少条目在等待、从何时开始、原因，以及其中第一条何时丢失。

不会自动略过任何内容。无法送达的会重试，其后的条目会等待。

### 记录何时丢失 {#loss}

等待中的条目会一直保留，直到以下两个期限都已过去：

- 审计链的保留期，默认 90 天，在 **Administration → Data** 中设置
- **Longest an unacknowledged event is kept**，默认 30 天，在设置的 **Audit delivery** 中

此后它们可能被删除。目标会收到一条 `GAP` 消息，说明缺少哪段时间的记录，本地的审计记录也会记下这件事。您会提前得知：每个安装自带的告警规则 **Audit delivery** 会在目标落后超过一小时时触发。请把它发送到[通知渠道](./alert-delivery.md)。

### 拒绝某个条目时 {#refused}

工具因内容而拒绝某个条目时，页面会给出它的编号。请先检查工具本身：映射不匹配或大小限制也会拒绝其他条目。

令牌错误、请求过多或工具停机与某个条目无关。这时页面会说明该怎么做，所有内容都会重试，也不能略过任何条目。

如果工具永远无法接受这个条目，请点击 **Leave entry … out…** 并按住按钮。目标会收到一条 `GAP` 消息代替它，之后的条目都会送达。该记录仍保留在本地的审计记录中。

## 修改、暂停、删除 {#change}

- **机密不会再次显示，** 地址中的路径也一样，因为它往往就是机密。留空会保留已存储的值。
- **更换主机、端口、路径或证书时需要重新输入，** 这样就没有人能把自己不知道的机密发送到自己的地方。您输入的任何路径都算作新路径，包括已存储的那个，用 `/` 删除路径也一样。要保留路径，请不要填写它。
- **暂停的目标** 不会收到任何内容，系统会像对待故障的目标一样等它。记录同样可能丢失。
- **删除的目标** 不再收到记录，包括正在等待的记录。它已有的内容仍留在那里。

## 重新发送记录 {#send-again}

如果工具在自己那一侧丢失了记录，例如从备份恢复之后，请打开该目标，在 **Delivery** 下选择 **Send again from a date…**。输入从何时起缺少记录。确认之前，对话框会说明将发送多少条目，以及第一条的时间。然后按住按钮。

- **它们带着相同的编号和哈希送达。** 同时比较两者的工具只保留一份，例如没有发生滚动更新时的 Elasticsearch。不比较的工具会有两份。
- **新记录会等到旧记录全部送达。** 如果时间很早，可能需要一段时间，在此之前告警 **Audit delivery** 可能会触发。
- **最早只能追溯到审计链的起点。** 如果可能还有更早的记录，对话框会说明：它们已因保留期从链中删除，或者审计链的起点晚于您选择的时间。审计记录本身可能追溯到更早。
- **只重新发送目标已经收到过的内容。** 仍在等待的内容本来就会送达。

## 出现问题时 {#when-something-goes-wrong}

**“The certificate is not trusted, or is for another host”。** 证书必须包含您输入的主机名。请把私有机构的证书添加到目标中。

**“The receiver could not be reached”。** 请从运行控制台的机器上检查主机、端口和防火墙。

**“The receiver answered 401” 或 “403”。** 令牌、密钥或密码错误，或无权写入。

**来自 Elasticsearch 的 “An entry was refused with status 400”。** 索引的映射不匹配。已有的索引会保留原来的映射，所以请换用新索引：为新名称创建[索引模板](#elasticsearch)和有权写入的密钥，然后在 **Edit** 中输入两者。已经送达的内容仍留在旧索引中。

**“The upgrade is not finished”。** 仍有实例在运行旧版本。请先升级它。

**“Waiting for the audit chain”。** 新记录还没有条目。请查看 **Administration → Integrity**。

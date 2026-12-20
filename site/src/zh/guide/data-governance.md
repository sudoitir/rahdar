---
title: "数据治理"
seoTitle: "Kafka、RabbitMQ 与 Artemis 消息的敏感数据脱敏 | Rahdar"
description: "Rahdar 如何在展示和存储消息的每个位置对敏感值脱敏、识别个人数据，并让获得授权的角色查看原文，每一次明文查看都会写入审计。"
---

# 数据治理 {#data-governance}

Rahdar 会读取 broker 中的消息，并把它们展示给用户、API 客户端和 AI 助手。它还会保存消息的副本：消息索引、捕获（capture）以及 request-reply 的 payload 里都有。数据治理是唯一的一套策略：对每个 header、属性和 body 值，它决定上述各类对象能看到什么，以及 Rahdar 能保留什么。

数据治理对每个安装都默认开启，且无法关闭。默认设置偏保守：凭据永远不会展示或存储，可识别的个人数据会被脱敏，直到有权查看的人提出请求。

## 哪些内容会被脱敏，怎么脱敏 {#what-is-masked-and-how}

每个敏感值都属于一个**数据类别**。除非有规则另行指定，否则由类别决定如何处理。

| 类别 | 识别方式 | 展示内容 |
|---|---|---|
| Credential（凭据） | 内置规则，以及 bearer token / JWT 检测器 | `[dropped credential]`：对任何人都不展示、不存储 |
| Payment card number（银行卡号） | 13 到 19 位数字，且通过 Luhn 校验 | `[payment card number ending 4242]` |
| IBAN | 国家代码、校验位、mod-97 校验 | `[IBAN ending 3000]` |
| Email（邮箱） | 地址格式匹配 | `[redacted email]` |
| Phone number（电话号码） | 国际格式 `+…`，或按组书写的十位数字 | `[redacted phone number]` |
| National identifier（国民身份标识） | 仅靠规则，各国格式不同 | `[redacted national identifier]` |
| Personal data（个人数据） | 仅靠规则 | `[redacted personal data]` |

被脱敏的值在界面上始终用文字标明“已脱敏”，不会被误当成真实值。凡是出现消息内容的地方，包括消息详情、SQL 结果和 request-reply 流程，每个值都带有它的类别。

### 内置凭据规则 {#built-in-credential-rules}

这些规则默认启用，匹配时不区分大小写：

- 名为 `Authorization`、`Proxy-Authorization`、`Cookie`、`Set-Cookie` 的属性；
- 名称中含有 `password`、`secret`、`token`、`api-key` 或 `api_key` 的任何属性；
- 任何字段中，凡是 bearer token 或形如 JSON Web Token 的值。

内置规则可以停用，但不能删除。停用会写入审计。停用之前请先想清楚：消息里的凭据是通往另一个系统的有效密钥，不只是个人数据。

## 规则 {#rules}

一条规则可以脱敏一个 **header**、一个**属性**（名称，`*` 匹配任意一段字符）或一个 **JSON body 路径**（用点号分隔，数组元素用 `[*]`，例如 `items[*].email`）。规则要指定一个类别，还可以指定覆盖类别默认行为的动作，以及把规则限定在部分地址上的**地址模式**（`orders.#`、`orders.*`）。

规则在 **Administration → Masking rules** 中管理：查看需要 `governance:read`，修改需要 `governance:write`。每次修改都会写入审计，并让策略升到新版本。

## 检测与发现项 {#detection-and-findings}

无论有没有规则指向某个字段，Rahdar 都会对它能读取的每个属性值和 body 值运行检测器。检测器识别出的值会**立即脱敏**，策略不会等人来审核。

在没有规则覆盖的字段里，每一次这样的检测都会记录为一条**发现项**（finding）：包括地址、字段、类别、首次和最近一次出现的时间，以及出现的次数。发现项不会记录值本身。发现项按批写入，而不是每条消息写一次。

## 无法检查的内容 {#content-that-cannot-be-inspected}

二进制 body，或格式 Rahdar 无法读取的 body，无法分类，因此对没有明文访问权限的人一律**不予展示**，原位置会显示原因。超出扫描上限 `governance.scan-limit`（默认 256 KiB，在 **Settings** 中设置）的那部分 body 同样如此，提示中会指出这项设置。

## 明文访问 {#clear-access}

`message:clear` 权限可以在被授予的范围内以明文显示敏感值，范围可以是全局、某个环境或某一个集群。即便如此，凭据仍会被丢弃。以明文显示的值依然带有敏感标记，让读者清楚这是敏感数据。

每个以明文返回过敏感值的响应，都会写入一条 `VIEW_CLEAR` 审计事件，记录调用者、集群、目标，以及返回的类别和数量，不包含值本身。Message search 的查询则把同样的信息记在它自己审计事件的 `clearFields` 中。

通配符授权也包含 `message:clear`：持有 `*` 的角色（内置的 ADMIN）或持有 `message:*` 的角色，看到的是明文。

### 职责分离 {#separating-duties}

如果管理 Rahdar 的人不应看到个人数据，就不要给他们 `*`。创建一个自定义角色，只包含他们需要的管理权限，比如 `user:admin`、`settings:write`、`cluster:write`、`governance:write` 等。`message:clear` 只授予工作确实需要的人所在的角色，并限定在他们需要的集群上。

## Message search {#message-search}

- 结果行、实时 tail 以及 CSV/JSON 导出，带的都是与界面所示完全一致的脱敏值。
- 如果查询按某个被脱敏规则覆盖的字段过滤或排序，而调用者没有 `message:clear`，查询会被**拒绝**，拒绝信息会指出该字段。谓词本身就是一个“预言机”：对它求值会泄露策略要隐藏的值。
- 没有明文访问权限的调用者做 body 搜索时，匹配对象是**脱敏后**的 body，所以无法借此确认一个它本来只能看到脱敏结果的值。
- 与分类字段比较的字面值，在被审计的查询文本中会被脱敏。

## Rahdar 存储什么 {#what-rahdar-stores}

消息索引、捕获和 request-reply 的 payload 存的都是**脱敏后**的形式。因此对索引做全文搜索和 `LIKE` 搜索，看到的始终只有脱敏文本：在索引里搜索一个已存储的邮箱地址，什么也搜不到。

被脱敏值的原文（凭据除外，凭据从不保留）会**密封**在对应行旁边，用 Rahdar 的密钥加密，并与该行绑定。只有响应拥有 `message:clear` 的调用者时才会打开。密钥一旦丢失，原文无法恢复，脱敏后的行仍可读取。

如果索引查询涉及一个以脱敏形式存储的字段，系统会明确提示：谓词比较的是脱敏文本，原文在线上的 broker 里。

### 策略变更时 {#when-the-policy-changes}

新增或修改的规则会立即作用于每一次读取，包括更早存储的行。在后台，重新脱敏任务会按有限的批次，用新策略重写已存储的行，并把新脱敏的原文密封起来。**Masking rules** 页面会显示还有多少条已存储消息仍按旧版本脱敏。

## 升级 {#upgrading}

- 本版本之前存储的行，每次读取时都会立即脱敏；随后重新脱敏任务会让存储的副本与策略一致。在它报告为零之前，较早的行在磁盘上仍保存着原始值。
- 以前凭 `message:read` 就能读到完整消息内容的用户，现在看到的敏感值是脱敏的。需要原文的角色，请授予 `message:clear`。
- 查看 request-reply 的 payload 需要 `message:read`；只有 `cluster:read` 时，只能看到流程，看不到 payload。
- 无效的浏览过滤器会被报告，但不会重复其文本。

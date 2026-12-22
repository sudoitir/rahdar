---
title: "告警投递"
seoTitle: "告警投递到 Slack、Teams、PagerDuty 和邮件 | Rahdar"
description: "把 broker 告警发送到 Slack、Microsoft Teams、PagerDuty、邮件或带签名的 webhook，失败自动重试，投递日志会说明失败原因。"
---

# 告警投递 {#alert-delivery}

没人收到的告警只是一行日志。**Alerts** 中的每条规则都可以把触发和恢复通知发送到任意数量的**通知渠道**，渠道在 **Settings → Notification channels** 中管理。渠道是全局的，一个渠道通常服务多个集群。

| 类型 | 发送到哪里 | 需要什么 |
|---|---|---|
| **Slack** | Incoming webhook | webhook URL |
| **Microsoft Teams** | Workflows webhook（“When a Teams webhook request is received”），旧版 connector webhook 也可用 | webhook URL |
| **PagerDuty** | Events API v2，支持美国或欧盟区域，或任何兼容的接收端 | 集成的 routing key |
| **Email** | 任意 SMTP 服务器 | 主机、端口、加密方式、发件人、收件人；服务器需要认证时还要密码 |
| **Signed webhook** | 你自己的接收端 | URL 和签名密钥 |

密钥（webhook URL、routing key、SMTP 密码、签名密钥）加密存储，保存后不会再显示。编辑渠道时，密钥留空表示沿用已保存的值。

## 通知包含哪些内容 {#what-a-notification-says}

所有渠道都由同一个格式化器生成，包含相同的信息：

- 用文字写出的严重级别（`CRITICAL`、`WARNING`、`INFO`），以及规则和集群；
- 可读的告警对象，例如 `node primary-1` 或 `queue orders`；
- 观测值和每次状态变化的时间；
- 指向该集群告警页的链接（设置了 `RAHDAR_PUBLIC_URL` 时）。

一次评估触发了 50 个队列，只会发出**一条**列出全部 50 个队列的通知，而不是 50 条通知。

### PagerDuty 事件随告警打开和关闭 {#pagerduty-incidents-open-and-close-with-the-alert}

每个处于触发状态的对象对应一个 PagerDuty 事件（incident）。`dedup_key` 由规则和对象共同生成，因此：

- 对象恢复时，会向同一个 key 发送 `resolve`，事件随之关闭；
- 部分失败后重试的投递不会再开出第二个事件。

测试会同时发送一次 trigger 和对应的 resolve，所以不会留下未关闭的事件。

### 邮件 {#email}

选择 STARTTLS 后，它是**强制**的：服务器不支持 STARTTLS 时投递直接失败，而不会以明文发送告警。你也可以选择隐式 TLS（通常是 465 端口）或普通 SMTP。邮件主题始终是一行，所以规则名称不可能注入邮件头。

### 带签名的 webhook {#signed-webhooks}

投递遵循 [Standard Webhooks](https://www.standardwebhooks.com/)：对原始请求体计算签名，放在 `webhook-id`、`webhook-timestamp` 和 `webhook-signature` 请求头中。同一次投递的多次重试使用相同的 id，可以用它去重。载荷如下：

```json
{
  "event": "alert.transitions",
  "version": 2,
  "ruleId": "…", "ruleName": "Split-brain", "severity": "CRITICAL",
  "clusterId": "…", "clusterName": "prod-eu",
  "rahdarUrl": "https://rahdar.example.com/alerts/9041",
  "firedCount": 1, "resolvedCount": 0,
  "transitions": [
    { "subject": "cluster", "subjectLabel": "cluster prod-eu", "kind": "FIRED", "value": 1, "at": "2026-09-24T10:00:00Z", "url": "https://rahdar.example.com/alerts/9041" }
  ]
}
```

版本 1 的接收端无需改动：之前的字段全部保留，含义不变。

## 审批请求 {#approval-requests}

渠道也可以接收[审批](./approvals.md)请求的通知：请求发起、批准、拒绝、取消或过期，以及最终结果。用 `PUT /api/v1/approval-notice-routes/{channelId}` 为每个渠道设置，渠道 id 可从 `GET /api/v1/channels` 获取：

```json
{ "events": ["REQUESTED", "EXPIRED", "FAILED"], "content": "SUMMARY", "clusterIds": [] }
```

- **`SUMMARY`** 写明请求的内容、发起人、位置和截止时间。**`MINIMAL`** 只说明有一个请求。设置了 `RAHDAR_PUBLIC_URL` 时，两者都带有请求的链接，也都不包含参数或密钥。
- **`events`** 可以是 `REQUESTED`、`APPROVED`、`REJECTED`、`CANCELLED`、`EXPIRED`、`SUCCEEDED`、`FAILED`、`REFUSED`（已批准但没有执行）和 `OUTCOME_UNKNOWN`。
- **`environmentIds` 和 `clusterIds`** 限制渠道能收到哪些请求。如果请求还涉及其他集群，例如复制消息，渠道只会收到简短的通知。针对整个安装的请求只发送到没有限制的渠道。
- 需要 `alert:write`；开启审批后，这项修改本身也要由第二个人批准。
- 维护期间不会暂停这些通知。
- **如果由插件负责审批，并且它自己会通知渠道**，在你设置之前什么都不会变。对于插件最近 30 天内用过的渠道，新的设置会保持静默，直到插件停用。这是根据投递日志判断的，所以如果告警历史保留得更短，请自行检查 `alsoToldBy` 和 `standsAsideFor`。停用插件时它还没有发送的通知会丢失，请先查看它最近的投递。

## 保存前先测试 {#test-before-you-save}

编辑器中的 **Send a test** 会按你当前填写的配置发送一条测试通知，不必先保存。结果会告诉你通知是否送达；没有送达时，会给出接收端或网络返回的信息，以及重试是否可能有帮助。测试会写入审计日志。

## 投递失败时 {#when-delivery-fails}

每个渠道行会显示最近一次投递的结果和时间、最后一次错误，以及最近 24 小时的成功和失败次数。持续失败的渠道不用打开就能看出来。

- 失败的投递会以递增的间隔重试（在 **Settings → Operational configuration → Alerting** 中配置），并遵守接收端返回的 `Retry-After`。
- 重试也无法修复的失败会立即停止，状态为 **failed**，例如 Slack webhook 被撤销、Teams 工作流被删除、routing key 错误、SMTP 凭据被拒绝。
- **delivery log**（历史图标）列出最新的 100 次投递，包括尝试次数、最后一次错误和时间。修复渠道后，点击 **Retry** 会把失败的投递重新放回队列。

删除渠道时，会提示有多少条规则指向它，并要求你输入渠道名称确认。这些规则仍会继续触发并记录历史，也会照常投递到它们的其他渠道。

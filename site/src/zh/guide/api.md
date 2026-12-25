---
title: "REST API"
seoTitle: "REST API：版本管理与约定 | Rahdar"
description: "Rahdar REST API 如何做版本管理，破坏性变更和弃用如何公告，以及每个端点都遵循的分页、错误、限流与幂等约定。"
---

# REST API {#the-rest-api}

Web 界面的所有操作都通过 `/api/v1` 下的 REST API 完成。OpenAPI 文档位于 `/v3/api-docs`，每个发布版本也会附带一份，因此可以按你所连接的版本生成客户端。文档中的 `info.version` 就是提供该文档的 Rahdar 版本。Swagger UI 默认关闭；设置 `RAHDAR_SWAGGER_UI_ENABLED=true` 后可在 `/swagger-ui.html` 访问。

## 版本管理 {#versioning}

版本号是路径的第二段，例如 `/api/v1/clusters`。目前只有 `v1`。其他版本（比如 `/api/v2/clusters`）会返回 `400`，问题类型为 `invalid-api-version`。以后如果出现不兼容的端点，会在新版本下与 `v1` 端点并存，`v1` 端点继续可用，直到按下文的流程被弃用并移除。

插件网关（`/api/v1/p/**` 和 `/api/v1/clusters/*/p/**`）归各个插件所有，不在本文档范围内。

## 破坏性变更 {#breaking-changes}

破坏 OpenAPI 契约的变更，例如删除路径或字段，或把字段改为必填，必须在提交信息中标记：在类型后加 `!`，或写 `BREAKING CHANGE:` 脚注。CI 会把文档与最新发布版本对比，没有标记却破坏契约的 pull request 会失败。同一个标记还会把该变更列入发布说明的 **Breaking** 部分，升级前请先阅读。

## 弃用策略 {#deprecation-policy}

- **稳定版发布之前**，允许破坏性变更，只需带上标记，没有其他要求。
- **稳定版发布之后**，端点必须先经过一段公告过的弃用期，才会被移除。公告同时出现在发布说明和 API 本身：
  - 已弃用端点的响应带有 `Deprecation`（[RFC 9745](https://www.rfc-editor.org/rfc/rfc9745)）、`Sunset`（[RFC 8594](https://www.rfc-editor.org/rfc/rfc8594)）和 `Link: <...>; rel="deprecation"` 响应头；
  - 该操作在 OpenAPI 文档中标记为 `deprecated: true`，描述里写明下线日期。

目前没有任何已弃用的内容。

## 列表 {#lists}

列表端点返回一个包装对象（envelope），而不是裸数组：

```json
{ "data": [], "page": 1, "pageSize": 50, "count": 0, "hasNext": false }
```

`page` 从 1 开始，`size` 默认为 50，最大 500。超出范围的值会返回 `400` `invalid-value`。在总数未知的场景（例如浏览消息），`count` 为 `null`，请用 `hasNext` 判断后面是否还有一页。过滤参数（`q`、`sort` 以及各端点自己的参数）与 `page`、`size` 并列传入。

按游标读取的列表（例如 Kafka 集群的消费者组或你的收件箱）返回 `next`，不返回总数：

```json
{ "data": [], "pageSize": 50, "hasNext": true, "next": "MTc2OjQy" }
```

读取下一页时，把 `next` 作为 `cursor` 传入，过滤参数和 `size` 保持不变。最后一页的 `next` 为 `null`。游标是不透明的，不要自行构造或修改。审计日志、事件和告警历史两种方式都支持：`page` 可到达前 10,000 行，`cursor` 从那里继续读取。有些列表还有自己的字段，例如 `truncated`；数据行始终在 `data` 中。`/gate/operations` 和 `/held-operations` 仍返回 `items`，因为已安装的插件会读取它们，`/held-operations` 使用 `before` 和 `limit`。

## 操作 {#operations}

每次变更都记录为一个操作。变更的响应在 `X-Rahdar-Operation` 中给出它的 id，`GET /api/v1/operations/{id}` 说明改了什么、结果如何以及每一步的情况。响应之后仍在进行的工作（例如批量执行）在结束之前保持 `RUNNING`。

`GET /api/v1/operations` 按时间从新到旧列出操作。取下一页时，把 `next` 作为 `cursor` 传回。`scope` 为 `MINE` 或 `ALL`，`state`、`type` 和 `clusterId` 用来缩小范围。使用 API 令牌时，`MINE` 指用该令牌执行的操作。

有些变更也可以按类型执行，每种类型的方式都相同。`GET /api/v1/operations/types` 列出这些类型及其输入的 JSON Schema：

```bash
curl -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"input": {"clusterId": "…", "group": "billing", "to": "latest"}}' \
  https://rahdar.example.com/api/v1/operations/types/subscription.seek/preview
```

预览说明会改什么、改多少，以及是立即执行还是等待审批。要执行变更，把同样的 `input` 和预览的 `etag` 发送到 `…/run`。如果目标在此期间发生了变化，或者预览是由其他用户生成的，请求会以 `stale-preview` 被拒绝。队列中的消息变多不算变化：把你同意的数量作为 `atMost` 发送，如果现在会改动更多，请求就会被拒绝。请求进入等待审批后，数量最多能增长多少由审批策略决定。

等待审批的变更返回 `202`，并在 `X-Rahdar-Held-Operation` 中给出请求的 id。请求和它的执行共用这个 id。

## 错误 {#errors}

所有错误都是 `application/problem+json`（[RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)），包括 `401`、`403` 以及框架抛出的错误。`type` 是稳定的 URI：`https://rahdar.dev/problems/<slug>`，请根据它而不是错误消息来分支处理。

| 类型 | 状态码 | 含义 |
| --- | --- | --- |
| `unauthenticated` | 401 | 没有凭据，或令牌无效 |
| `forbidden`、`access-denied` | 403 | 已登录，但无权操作 |
| `csrf` | 403 | 浏览器会话发送变更请求时没有带 CSRF 令牌 |
| `bad-request`、`validation`、`invalid-value` | 400 | 请求无法解析，或某个字段无效；`validation` 会列出 `errors` |
| `invalid-api-version` | 400 | 路径中的版本不存在 |
| `not-found` | 404 | 没有该资源或路由 |
| `method-not-allowed`、`not-acceptable`、`unsupported-media-type` | 405、406、415 | 不支持该方法、`Accept` 或 `Content-Type` |
| `rate-limited`、`login-throttled`、`too-many-heavy-requests` | 429 | 请求过多，请等待 `Retry-After` 指定的秒数 |
| `heavy-request-timed-out` | 503 | 历史数据读取达到时间上限，请缩小时间范围或过滤条件 |
| `internal-error` | 500 | 意外错误；响应体只带一个可在反馈时引用的 `requestId`，从不包含错误原因 |

各模块会添加自己的类型，例如 `broker-unreachable`；每个操作可能返回的类型见 OpenAPI 文档。每个类型的状态码和处理方法都有一个页面，位于它自己的 URI，[API 问题类型](/problems/)（英文）列出了全部类型。

## 限流 {#rate-limits}

使用 API 令牌发出的请求按令牌限流。这类响应都带有 `RateLimit-Limit`、`RateLimit-Remaining` 和 `RateLimit-Reset`（距离窗口重置的秒数），被拒绝的请求返回 `429` 并带 `Retry-After`。浏览器会话不受限。API 返回的每个 `429` 都带 `Retry-After`，无论触发的是哪种限制。

## 幂等 {#idempotency}

对任何可能需要重试的 `POST`、`PUT`、`PATCH` 或 `DELETE` 请求，请发送 `Idempotency-Key` 请求头（1 到 255 个可打印 ASCII 字符，每次逻辑尝试使用唯一值）。

- 24 小时内，相同的键加相同的请求（方法、路径、查询参数和请求体）会返回最初的状态码和响应体，并带 `Idempotent-Replayed: true`，不会再次执行任何操作。
- 相同的键搭配不同的请求，返回 `422` `idempotency-key-reused`。
- 第一次请求仍在执行时再次发送，返回 `409` `idempotency-in-progress`，并带 `Retry-After: 1`。
- `5xx` 响应不会被保存，所以重试时请求会重新执行。例外是 `502` `outcome-unknown` 和 `connector-in-doubt`：更改可能已经生效，因此重复请求会返回同一响应，不会再次执行。请先检查资源，再使用新的键。
- 不要自动重试 `502` `messages-partly-done`：请求会重新执行；如果是按筛选条件或针对整个队列，还会包括此后到达的消息。请先查看队列。
- 键归调用用户所有：同一用户的令牌和会话共用，不同用户之间从不共用。
- 上传（`multipart`）不接受键，会返回 `400` `idempotency-unsupported`。

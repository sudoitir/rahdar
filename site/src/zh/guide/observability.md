---
title: "可观测性"
seoTitle: "可观测性：OpenTelemetry、Prometheus 与 Grafana | Rahdar"
description: "通过 OpenTelemetry 导出 Rahdar 的指标、链路追踪和日志，以 JSON 格式读取日志，并导入每个版本随附的 Grafana 仪表盘和 Prometheus 告警规则。"
---

# 可观测性 {#observability}

Rahdar 可以通过 OTLP 导出自身的指标、链路追踪（trace）和日志，也可以把日志写成 JSON，并提供 Prometheus 指标。在你打开导出之前，Rahdar 不会向外发送任何数据。不做任何配置，Settings 里的 **Rahdar health** 部分也能显示作业、broker 节点、数据库连接池和事件流客户端的状态。

## 开启 OTLP 导出 {#turn-on-otlp-export}

导出使用标准的 [OpenTelemetry SDK 环境变量](https://opentelemetry.io/docs/specs/otel/configuration/sdk-environment-variables/)。设置 collector 的地址，再打开需要的信号：

```bash
OTEL_EXPORTER_OTLP_ENDPOINT=http://collector:4318
OTEL_METRICS_EXPORTER=otlp
OTEL_TRACES_EXPORTER=otlp
OTEL_LOGS_EXPORTER=otlp
```

| 变量 | 作用 |
| --- | --- |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | Collector 的基础 URL（基于 HTTP 的 OTLP）。Rahdar 会在后面追加 `/v1/traces`、`/v1/metrics` 和 `/v1/logs`。每种信号也可以单独设置 `OTEL_EXPORTER_OTLP_<SIGNAL>_ENDPOINT`。 |
| `OTEL_METRICS_EXPORTER`、`OTEL_TRACES_EXPORTER`、`OTEL_LOGS_EXPORTER` | 设为 `otlp` 即导出对应的信号。不设置则不导出该信号。 |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | `http/protobuf`（默认）或 `grpc`，作用于追踪和日志。指标始终走 HTTP。 |
| `OTEL_EXPORTER_OTLP_HEADERS` | 每次导出都会带上的请求头，例如 `authorization=Bearer …`。 |
| `OTEL_TRACES_SAMPLER`、`OTEL_TRACES_SAMPLER_ARG` | 采样器，例如 `parentbased_traceidratio` 配 `0.1`。Rahdar 默认采样每一条 trace，因为它是流量很低的管理工具。 |
| `OTEL_SERVICE_NAME` | 所有导出数据上的服务名，默认为 `rahdar`。 |
| `OTEL_RESOURCE_ATTRIBUTES` | 额外的资源属性，例如 `deployment.environment=prod`。 |
| `OTEL_SDK_DISABLED` | 设为 `true` 会完全关闭 OpenTelemetry SDK。 |

使用 compose 文件时，在 `.env` 里设置这些变量：`.env.example` 列出了它们，`compose.prod.yaml` 和 `compose.ha.yaml` 会把它们传给 Rahdar。值为空的变量视为未设置。

压缩、超时以及其他 `OTEL_EXPORTER_OTLP_*` 变量的行为与规范一致。采样概率也可以用 `MANAGEMENT_TRACING_SAMPLING_PROBABILITY` 设置。

## 哪些操作会被追踪 {#what-is-traced}

一条 trace 会跟随一个 HTTP 请求或一次后台作业，覆盖它引发的所有调用：

- HTTP 请求本身；
- 每次 **Jolokia** 管理调用（`jolokia`），标有节点的 `host:port` 和调用结果；
- 每次 **Core** 调用（`core browse`、`core send`，以及排空或转移时的 `core receiver.open`、`core sender.open`、`core receiver.commit` / `core sender.commit`），标有节点和操作；
- 长连接 broker 链路上的每次**消息**操作（插件消费者、捕获、中继）：一次发送、一次接收、一次处理器处理和一次确认，名称和标签遵循 OpenTelemetry 消息约定（`messaging.system`、`messaging.destination.name`、`messaging.operation.type`）；
- 每次**作业**运行（`job <id>`）：一次抓取周期是根 span，它的 Jolokia 调用挂在其下；
- 每条**数据库**查询，记录语句文本，从不记录参数值。

broker 内部的追踪不在范围内：span 只覆盖调用中 Rahdar 这一侧。Rahdar 从不向消息写入追踪上下文（`traceparent`）：它发送、移动、重试或中继的消息，保留的属性与生产者设置的完全一致，生产者自己的追踪上下文也绝不会被覆盖。

## 不会导出任何机密 {#nothing-secret-is-exported}

导出的 span、属性和日志，与 Rahdar 的控制台日志经过同一套脱敏（ADR-0133）。日志行、异常消息或 span 属性中的凭据，导出时都会变成 `[redacted]`。消息正文、消息头、管理调用的参数和数据库参数值一律不记录，broker URL 在成为标签之前会简化为 `host:port`。

## 带 trace id 的 JSON 日志 {#json-logs-with-trace-ids}

设置 `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` 后，控制台日志会变成每行一个 [ECS](https://www.elastic.co/guide/en/ecs/current/) JSON 对象，并且已经脱敏。被追踪请求的每一行日志都带有 `traceId` 和 `spanId`，与导出的 trace 的 id 一致，所以在日志搜索里可以跳到对应的 trace，也可以反向跳回来。Spring Boot 支持的其他格式（`logstash`、`gelf`）用法相同。即使 OTLP 导出是关闭的，trace id 也会写进日志行。

控制台在浏览器中遇到的错误也会由 logger `rahdar.console` 记录，并随其他日志行一起导出（[诊断](./diagnostics.md#errors-in-the-console)）。

## 指标 {#metrics}

下面这些指标由 `/actuator/prometheus` 提供，使用默认名称转换的 OTLP 管道得到的名称与之相同。`node` 始终是 broker 的 `host:port`，从不是它的 URL。

| 指标 | 含义 |
| --- | --- |
| `rahdar_job_lag_seconds{job_id}` | 后台作业自上次完成以来超出其运行间隔的秒数；按计划运行时为 0，在得知间隔之前为 `NaN`。 |
| `rahdar_job_degraded{job_id}` | 在作业的三个运行间隔内都没有完成一次运行时为 1，否则为 0。作业停滞告警使用它。 |
| `rahdar_job_seconds_{count,sum,max}{job_id,feature,error}` | 作业运行情况。运行成功时 `error` 为 `none`。 |
| `rahdar_broker_management_seconds_{count,sum,max}{node,outcome,error}` | Jolokia 管理调用。`outcome` 为 `SUCCESS` 或 `ERROR`。带 `quantile="0.95"` 的序列是第 95 百分位。 |
| `rahdar_broker_requests_total{node}` | Rahdar 放行到某个节点的管理请求数。 |
| `rahdar_broker_calls_total{kind}` | Rahdar 发给 broker 的管理请求数，按类型统计：`single`、`batch`（批量读取）、`core`（Core 客户端）或 `transfer`。 |
| `rahdar_broker_permit_wait_seconds_{count,sum,max}{node}` | 请求等待该节点速率上限的时间。 |
| `rahdar_broker_permit_timeouts_total{node}` | 因速率上限持续占满 5 秒而被拒绝的请求数。 |
| `rahdar_broker_core_seconds_{count,sum,max}{node,operation,error}` | Core 传输调用。 |
| `rahdar_broker_links{state}` | 按状态统计的 broker 链路（插件消费者、捕获、中继）：`open`、`recovering` 或 `failed`。链路一直处于 `recovering`，说明它已经失去了节点。 |
| `rahdar_broker_link_transitions_total{state}` | broker 链路的状态变化次数，按进入的状态统计。`recovering` 的计数持续上升，说明连接在反复抖动。 |
| `rahdar_rr_latency_seconds{cluster,address}` | 请求-应答延迟，含 0.5、0.95 和 0.99 分位。 |
| `rahdar_stream_clients` | 连接到本实例的事件流客户端数。 |
| `hikaricp_connections_{active,idle,max,pending}` | Rahdar 的数据库连接池。 |
| `jvm_threads_live_threads` | Rahdar 中的活动线程数。正常运行时保持平稳。 |

`/actuator/prometheus` 和 `/actuator/metrics` 需要全局的 `settings:read` 权限。这些序列按 id 标出每个集群，按名称标出每个目的地，匿名读取会让调用者看到范围检查判定他们无权查看的内容。抓取器要用一个持有 `settings:read` 的 API 令牌认证：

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

## 仪表盘与告警规则 {#dashboard-and-alert-rules}

每个版本都附带一个 Grafana 仪表盘和 Prometheus 告警规则，CI 会按上面的指标名称检查它们：

- 在仓库中：[`deploy/observability/`](https://github.com/sudoitir/rahdar/tree/main/deploy/observability)；
- 在每个 GitHub release 上：`rahdar-observability-<version>.tar.gz` 及其 `.sha256`。

**仪表盘。** 在 Grafana 中依次点击 *Dashboards*、*New*、*Import*，上传 `grafana/rahdar-overview.json`，再选择你的 Prometheus 数据源。它带有 `node` 和 `job` 过滤器，面板涵盖作业滞后与失败、管理调用速率、延迟和结果、速率限制的等待与超时、Core 延迟、数据库连接池、事件流客户端和线程数。

**告警规则。** 把 `prometheus/rahdar-alerts.yml` 加入 `prometheus.yml` 的 `rule_files`，然后重新加载。规则覆盖这些情况：作业停滞或失败；某个节点超过 10% 的管理调用失败；管理调用变慢（p95 超过 2 秒）；速率许可超时；数据库连接池出现等待或接近耗尽；活动线程数超过 500 并持续 15 分钟（Rahdar 的线程数受配置限制，持续增长说明有泄漏）。修改过的副本可以用 `promtool check rules rahdar-alerts.yml` 检查。

## 升级 {#upgrading}

下面这些指标变更会让现有查询失效：

- `node` 标签现在是 `host:port`，以前是完整的 Jolokia URL；
- `rahdar_rr_latency_seconds` 现在是 `rahdar_rr_latency_seconds`；
- `rahdar_job_seconds` 新增 `error` 标签（运行成功时为 `none`）。

随附的仪表盘和规则已使用新名称。

## 相关文章 {#related-posts}

- [Kafka 仪表盘](/zh/blog/2026-12-kafka-dashboard)：除了你自己的指标，还有哪些数字值得关注。
- [Kafka 消费者 lag](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)：持续增长、居高不变、分布不均，各说明什么。
- [开发 broker 控制台的经验](/zh/blog/2026-12-lessons-building-a-broker-neutral-console)：怎样读取大量 broker 而不给它们增加负担。

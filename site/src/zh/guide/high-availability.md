---
title: "高可用部署"
seoTitle: "Rahdar 高可用部署：多副本与负载均衡 | Rahdar"
description: "在负载均衡器后面运行两个或更多 Rahdar 副本，共用一个 Postgres，并配置探针、优雅排空和故障转移。"
---

# 高可用部署 {#high-availability}

Rahdar 副本是无状态的：多个副本共用一个 Postgres 数据库并放在负载均衡器之后，对外表现就像一个实例。会话、设置、集群归属和进行中的操作都保存在数据库里，流事件也通过数据库送达每个副本，所以负载均衡器不需要会话保持（sticky session）。

## 参考部署 {#the-reference-deployment}

`deploy/compose/compose.ha.yaml` 会启动两个副本、HAProxy 和 Postgres。镜像每次变更，CI 都会在这套环境里杀掉一个副本做验证：

```bash
cp deploy/compose/.env.example .env      # set DB_*, SECRET_KEY
docker compose -f deploy/compose/compose.ha.yaml --env-file .env up -d
```

Postgres 和 HAProxy 以各自的用户读取这套环境挂载的文件（`deploy/postgres/*`、`deploy/compose/ha/haproxy.cfg`）。如果克隆仓库时 umask 很严格（`077`），这些文件只有所有者可读，两者都会因 `Permission denied` 无法启动，于是每个副本的数据库调用都失败，8080 端口没有任何响应。用 `chmod a+r deploy/postgres/* deploy/compose/ha/haproxy.cfg` 让它们可读；`just up` 会替你做这一步。

`just up` 在克隆下来的仓库里运行这套环境，并生成随机密钥。Rahdar 监听 `http://127.0.0.1:8080`（用 `RAHDAR_BIND` 修改），Postgres 不会发布到宿主机。`just ha-failover` 会构建镜像并运行与 CI 相同的故障转移测试：先杀掉拥有某个集群的副本，再优雅停止另一个副本，然后检查优雅停止期间没有请求失败、没有流事件丢失。第二个副本在第一个就绪之后才启动，因此数据库迁移只执行一次。这里的 Postgres 只是单个容器，它的可用性需要你自己保证（托管服务、Patroni 等）。故障转移 URL、所需权限和连接数预算见 [Running Rahdar on an external PostgreSQL](/reference/external-database)（English）。

所有副本必须使用相同的 `RAHDAR_SECRET_KEY` 和同一个数据库。

## 每个副本做什么 {#what-each-replica-does}

- **请求和流**：任何副本都能处理任何请求。在一个副本上产生的流事件会在一秒内送达所有副本的客户端；客户端重连到另一个副本后，会补回错过的 broker 事件。
- **Broker 工作**：每个已注册的集群由一个副本持有，由它负责抓取指标、持有通知订阅、采样并协调抓包（capture）。集群会均匀分配到就绪的副本上，所以增加副本是分担负载，而不是成倍增加负载。
- **全局作业**（日常清理、分区维护、清扫）每个周期只运行一次，由抢到的副本执行。

Settings → **Rahdar health** 列出各副本、状态、最近一次心跳时间，以及每个副本持有的集群。这个页面上的 broker 节点数据，是应答请求的那个副本所看到的。

## 时间参数 {#timings}

| 事件 | 时间 |
| --- | --- |
| 负载均衡器不再把流量发给已宕机的副本 | 约 2 秒（`inter 1s`、`fall 2`） |
| 宕机副本的集群被接管 | 20 秒内 |
| 这些集群的指标抓取和订阅恢复运行 | 25 秒内 |
| 关闭中的副本交出自己的集群 | 1 秒内 |
| 新副本分到自己那份集群 | 就绪后 10 秒内 |
| 在一个副本上修改的设置对所有副本生效 | 2 秒内 |

心跳间隔、租约时长、排空延迟和运行宽限期分别是 `rahdar.ha.heartbeat`（5 秒）、`rahdar.ha.ttl`（15 秒）、`rahdar.ha.drain-delay`（5 秒）和 `rahdar.ha.run-grace`（20 秒）。

## 探针 {#probes}

| 路径 | 返回 200 的条件 | 用途 |
| --- | --- | --- |
| `/livez` | 进程在运行 | 存活探针和启动探针 |
| `/readyz` | 副本已就绪，能连通其他副本，且没有在排空 | 就绪探针和负载均衡器的健康检查 |

两者都不依赖 broker：broker 故障不会导致 Rahdar 被重启或摘除。数据库迁移完成之前，两个探针都不会应答。请给启动探针留出足够时间，让首次启动的迁移跑完。

## 停机与滚动重启 {#shutting-down-and-rolling-restarts}

收到 `SIGTERM` 后，副本会依次：

1. 让 `/readyz` 失败，把自己的集群交给其他副本，并等待 `drain-delay`，好让负载均衡器察觉；
2. 通知流客户端重连（客户端会立刻连到另一个副本，且不丢事件），并停止接受新的流；
3. 给正在运行的批量操作和传输 20 秒收尾，之后将其停止，并连同进度记为已中断；
4. 停止自己的作业，写出缓冲的记录，关闭与 broker 的连接。

`SIGTERM` 和 `SIGKILL` 之间至少留 45 秒（compose 里是 `stop_grace_period`，Kubernetes 里是 `terminationGracePeriodSeconds`）。每次只重启一个副本，等它重新就绪后再重启下一个。

如果副本是意外宕机，它正在运行的操作会在一分钟内被记为已中断，它的集群则按上表所述转移给其他副本。

## 出现故障时 {#when-something-fails}

每次镜像变更，CI 都会用批量操作演练以下各种情况。

| 什么出了故障 | Rahdar 怎么做 | 你要做什么 |
| --- | --- | --- |
| 执行批量操作或消息转移的副本 | 一分钟内把该运行标记为 **Interrupted**，不会自动继续 | 批量操作：检查结果未知的那个队列，然后对其余队列重新执行。转移：消息完好无损，继续执行即可；如果当时正在退回消息，请再次退回 |
| PostgreSQL | 不可用期间请求会失败，恢复后几秒内自动继续工作 | 无需操作。未能记录结束状态的运行会在两分钟内标记为 **Interrupted**，处理方法同上 |
| broker | 保持就绪，把集群显示为无法访问，恢复后重新采集 | 在 Rahdar 中无需操作 |

## 使用你自己的负载均衡器 {#your-own-load-balancer}

任何 HTTP 负载均衡器都可以，只要它满足以下条件：

- 检查 `GET /readyz`，并在一两次失败后摘除该副本；
- 不缓冲 `GET /api/v1/stream`（Server-Sent Events）：nginx 里设置 `proxy_buffering off`，HAProxy 和 Traefik 默认即可；
- 空闲连接保持打开的时间超过 20 秒，即流的 keep-alive 间隔；
- 原样转发路径中的 `%2F` 和 `%25`，因为资源 id 需要它们（见[反向代理 之后](/zh/guide/configuration#reverse-proxy)）；
- 不需要会话亲和。

`deploy/compose/ha/haproxy.cfg` 是一份可用的示例。

## 限制 {#limits}

- 每个副本多占用一个数据库连接，用来监听其他副本。
- 对每个节点的管理调用限流，对运维人员发起的调用按副本分别计算；定时轮询每个集群只有一个持有者。
- 插件的指标序列会随集群归属在副本之间迁移，所以要抓取每个副本的 `/actuator/prometheus`。
- 需要重启的插件，只会重启安装它的那个副本；其他副本会尽量在不重启的情况下加载变更。
- 集群换持有者的几秒钟内，broker 通知（即 Events 历史中的条目）可能漏记或重复记录。抓取到的状态，例如队列深度和拓扑，不受影响。

## Topology 中的 broker 对 {#broker-pairs-in-topology}

以上说的都是 Rahdar 自己的副本。对于 Rahdar 管理的 broker，**Topology** 会显示每一对的高可用状态，每种状态都用文字表达，颜色只作强调。一对 broker 共用一个 NodeID。页面把它显示为以主节点命名的一个分组（“alpha pair”），两个节点按固定顺序排列，复制状态用文字写在两者之间。

| 页面显示 | 含义 |
| --- | --- |
| Serving | 节点有应答，并报告自己是活动节点 |
| Replicating, in sync | 备份节点正在跟随主节点 |
| Not caught up | 复制落后；此时发生故障转移可能丢消息 |
| Standby | 被动待命，没有报告复制状态 |
| Split brain | 同一对中有两个节点都在提供服务。这是严重告警：两个图块都带有脑裂标记，分组的标题变为危险级别 |
| Stopped | broker 没有启动 |
| Unreachable | Rahdar 连不上它；错误信息显示在该词旁边 |
| Not polled | 找到了该节点，但它没有管理 URL。选中它，然后使用 **Add a management URL** |

选中一个节点，可以看到它的角色、所在的对、版本（如果该版本超出 Rahdar 支持或测试的范围，会有提示）、NodeID、URL、最近一次应答的时间，以及 Rahdar 是怎么发现它的。**Show as** 可以把图示切换成包含相同信息的表格。超过 24 个节点时，图块会缩小，页面会标明这一点，健康的对默认折叠；表格始终列出每个节点。

## 相关文章 {#related-posts}

- [Artemis 高可用与脑裂](/zh/blog/2026-12-artemis-high-availability-live-backup-split-brain)：一对 broker 怎么会出现两个 live。
- [acks=all 与 min.insync.replicas](/zh/blog/2026-12-kafka-durability-acks-min-insync-replicas)：broker 故障时，靠什么保住 Kafka 记录。
- [ActiveMQ Artemis 仪表盘](/zh/blog/2026-12-artemis-dashboard)：在一个页面上看清 live、backup 和脑裂。

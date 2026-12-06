---
title: 快速开始
description: 用已发布的镜像运行 Rahdar 与它的 Postgres，登录，并注册第一个 Kafka、RabbitMQ 或 Artemis 集群。
---

# 快速开始

Rahdar 需要两样东西：一个 PostgreSQL 数据库，以及能够访问你的 Broker 管理端点的网络连通性。你的 Kafka、RabbitMQ 与 Artemis 集群本来就存在，通过界面注册即可，这里没有任何东西会启动一个 Broker。

## 运行

用已发布的镜像运行 Rahdar 与它的 Postgres：

```bash
base=https://raw.githubusercontent.com/sudoitir/rahdar/main/deploy/compose
mkdir -p rahdar/compose rahdar/postgres && cd rahdar/compose   # the compose file mounts ../postgres
curl -sO "$base/compose.prod.yaml"
for f in postgresql.conf 10-pg-stat-statements.sql; do curl -s "${base%/compose}/postgres/$f" -o "../postgres/$f"; done
curl -s "$base/.env.example" | sed \
  -e "s|^SECRET_KEY=.*|SECRET_KEY=$(openssl rand -base64 32)|" \
  -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|" > .env
docker compose -f compose.prod.yaml --env-file .env up -d
docker compose -f compose.prod.yaml logs rahdar | grep -A4 'Created administrator'
```

打开 <http://localhost:8080>，以 `admin` 登录，密码就是最后一行打印出来的那个。它只显示一次：首次登录时你会自己设置密码，并设置两步验证（admin 角色要求）。

Postgres 以它自己的用户而不是你的用户读取 `postgresql.conf` 与 SQL 文件。如果你的 umask 让新文件只有所有者可读（`077`），它会以 `could not open configuration file … Permission denied` 停止：运行 `chmod a+r ../postgres/*` 后重新启动即可。`just up` 会替你做这件事。

<details>
<summary>从克隆的仓库用 <code>just</code>，或针对你自己的 Postgres 直接跑一个容器</summary>

[`just`](https://github.com/casey/just#packages) 是本仓库使用的任务运行器。单独执行 `just` 会分组列出全部任务。

```bash
git clone https://github.com/sudoitir/rahdar && cd rahdar
just up
```

`just up` 会先执行 `just setup`：在干净的检出上，它会写入 `deploy/compose/.env`，其中包含随机生成的 `SECRET_KEY` 与 `DB_PASSWORD`，并把 `RAHDAR_IMAGE` 固定到最新的发布标签。随后启动两个 Rahdar 副本、HAProxy 与 Postgres 并等待其就绪（`just up-single` 只启动一个副本，不含负载均衡）。之后再次运行 `just setup` 即可把版本固定向前推进。

针对你已有的 Postgres 直接跑一个容器：

```bash
docker run -p 8080:8080 \
  -e RAHDAR_DB_URL=jdbc:postgresql://db:5432/rahdar \
  -e RAHDAR_DB_USER=rahdar \
  -e RAHDAR_DB_PASSWORD=... \
  -e RAHDAR_SECRET_KEY="$(openssl rand -base64 32)" \
  sudoit1/rahdar:latest
```

</details>

## 首次登录

用户名是 `admin`。针对空数据库的首次运行会生成密码，并**仅打印一次**到容器日志。再运行一次上面代码块的最后一条命令就能读到它。

首次登录时会强制你设置新密码。如果在修改之前弄丢了这个初始密码，唯一的恢复办法是直接在 Postgres 中重置对应行，目前还没有找回密码的流程。

内置的 **ADMIN** 角色要求两步验证，所以设置好新密码后，Rahdar 会马上让你设置验证器应用（扫描二维码，再输入一个验证码确认）或通行密钥（passkey），并**仅显示一次**十个一次性恢复码。请妥善保存：设备丢失时，它们是你重新登录的办法。之后每次登录都会先要密码，再要一个验证码。

脚本或 `curl` 的登录方式相同。对已有验证方式的账户，`POST /api/v1/auth/login` 返回 `{"status": "SECOND_FACTOR_REQUIRED", …}`，随后用 `POST /api/v1/auth/second-factor` 提交 `{"totpCode": "123456"}`。尚未设置的账户用 `POST /api/v1/auth/mfa/totp` 开始设置（返回 `secret` 和 `otpauthUri`），再用 `POST /api/v1/auth/mfa/totp/confirm` 提交 `{"code": "123456"}` 确认，响应中包含恢复码。API 密钥不需要验证码。

## 注册一个集群

登录后进入 **Clusters → Register cluster**（或空概览页上的按钮）。注册是一个独立的页面，地址为 `/clusters/new`，可以直接链接：`/clusters/new?system=kafka` 会直接打开 Apache Kafka。先选择 Broker 系统：Rahdar 列出它拥有驱动的系统，之后只询问该系统的连接信息。**Check connection** 对你填写的这组信息通过之后，再填写集群的名称、描述与环境，**Register cluster** 才会可用。在此之前它保持禁用，并在旁边写明原因；检查之后只要有任何一项改动，它会再次禁用。

凭据以 `RAHDAR_SECRET_KEY` 加密存储，之后不会再显示。

### Apache Kafka

填写一个或多个 **bootstrap servers**，格式为 `host:port`，可用逗号、空格或换行分隔。端口默认为 9092，每个地址在输入框下方各显示为一项；带协议（`PLAINTEXT://k1:9092`）或带账号的地址会被拒绝，并说明要去掉什么。一个地址就够了：Rahdar 会向它询问其余的 Broker。

选择**安全协议**：明文、TLS、明文 SASL 或 TLS 上的 SASL。SASL 协议还要求选择**机制**：`PLAIN`、`SCRAM-SHA-256`、`SCRAM-SHA-512` 需要用户名与密码（要么都填，要么都不填），`OAUTHBEARER` 需要令牌。明文 SASL 会以明文传输凭据，表单会发出警告，但仍允许注册。TLS 协议可以指定 **TLS bundle**（Spring SSL bundle），用于信任库与客户端证书。主机名校验始终开启：证书没有写明其所通告地址的 Broker 会被拒绝。客户端 id 在 *Advanced* 中。

**Check connection** 报告 Kafka 版本（Broker 无法给出更多信息时显示为下限）与模式、每个 Broker 及其**通告**的地址和 Rahdar 是否在该地址连上了它、控制器仲裁（或其不可用的原因），以及该账号能做什么。检查失败时会写明原因与下一步：域名无法解析、连接被拒绝、连接超时、证书不受信任或与主机名不符、认证失败、账号已通过认证但无权描述集群（这与密码被拒绝不同），以及 Kafka 版本不受支持（低于 2.8）。

Bootstrap 服务器可能已经应答，而某个 Broker 通告了 Rahdar 无法到达的地址，例如只在集群内网才能解析的名称。此时检查会把该 Broker 及其通告地址列为未连上：Broker 的**通告监听器（advertised listeners）**必须能从 Rahdar 访问。如果只连上了部分 Broker，你仍可在看到警告（集群将显示为降级）后注册。

Kafka 集群只能注册一次，以其 Broker 报告的集群 id 为准。如果检查发现该集群已经注册（即使名称不同），会给出指向它的链接，且 **Register cluster** 保持禁用。

### RabbitMQ

管理 URL、可选的 AMQP 端点与账号见 [RabbitMQ](/guide/rabbitmq#register-a-cluster)（英文）。

### Apache Artemis

只需提供一个 Broker 的管理 URL。注册方式，以及首次启动时报告的能力缺口，见 [Apache Artemis](/guide/artemis#register-a-cluster)（英文）。

## 先拿一次性的 Broker 试试

如果你想在把它接到任何真实系统之前先看看效果，仓库自带一套开发栈。它**从源码构建 Rahdar**，并且**只启动 Artemis 主备节点对**：两对真实的主备节点，灌入看起来像真实生产环境的流量，包括一个没有消费者、堆积持续增长的地址，一份真实的死信积压，以及一个被停掉的节点。它不会启动 Kafka 或 RabbitMQ 集群。

```bash
just dev-up                          # Postgres + 一对 Artemis + Rahdar
ADMIN_PASSWORD=… just demo           # 第二对节点，加上真实流量
```

`just dev-up` 打印的密码是一次性的。第一次运行时，种子脚本需要 `NEW_ADMIN_PASSWORD=…`（你选的新密码），它会替你改掉密码，并为 `admin` 设置其角色所要求的验证器应用，然后打印 `ADMIN_TOTP_SECRET`。之后再运行（包括 `just shots`）需要把 `ADMIN_PASSWORD` 设为新密码，并把 `ADMIN_TOTP_SECRET` 设为该密钥。

这套种子脚本不会直接写 `metric_sample` 或 `subscription_snapshot`：流量是通过 Broker 自带的 CLI 真实生产与消费的，所以图表是测量结果，而不是编造的。

## 接下来

- [配置](/guide/configuration)（英文）：它读取的每一个变量，以及反向代理需要什么
- [Broker 配置](/guide/broker-configuration)（英文）：声明 Artemis 集群应当运行什么，并关闭首次启动时报告的能力缺口
- [SQL 控制台](/guide/sql-console)（英文）：提出一个跨队列的问题
- [MCP 服务器](/guide/mcp)（英文）：把同样的能力交给助手

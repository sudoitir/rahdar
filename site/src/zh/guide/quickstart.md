---
title: "快速开始"
seoTitle: "快速开始：用 Docker Compose 安装并注册集群 | Rahdar"
description: "用已发布的镜像启动 Rahdar 和 PostgreSQL，登录后注册第一个 Kafka、RabbitMQ 或 Artemis 集群。"
---

# 快速开始 {#quickstart}

## 试用 {#try-it}

一条命令启动 Rahdar 和小型的 Kafka、RabbitMQ、Artemis broker，它们已经注册好，并且有消息在流动：

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up
```

就绪后，它会打印地址、用户名和密码。首次运行约需下载 900 MB，之后约一分钟即可就绪。

- **所需环境**：带 Compose 2.23.1 或更高版本的 Docker，以及约 3 GB 内存。要换端口，在 `docker compose` 前加上 `RAHDAR_TRY_PORT=9090`。
- **里面特意留了问题**：一个 Kafka 消费者组越落越远，RabbitMQ 放弃了一些发票消息。
- **也可以注册你自己的 broker**。从里面访问本机上的 broker，地址是 `host.docker.internal`。在 Linux 上，broker 还必须监听 Docker 网桥的地址；Kafka broker 通告的地址也必须能从 Rahdar 访问。
- **不保留任何数据。** 它只在你的电脑上响应；Docker Engine 低于 28 时，同一网络中的其他人也可能访问到登录页。按 Ctrl+C 停止，用 `docker compose -p rahdar-try down -v` 删除。

## 让编程助手来安装 {#let-your-coding-agent-install-it}

把这一行粘贴到 Claude Code、Codex、Cursor 或其他能执行命令的助手中：

```text
Read and follow https://rahdar.dev/deploy/SKILL.md
```

它会询问你的需要（试用、Docker 还是 Kubernetes，新建数据库还是用已有的），说明将要做什么，然后安装。密码和密钥写入你机器上的文件，不经过对话。[助手读到的内容](https://rahdar.dev/deploy/SKILL.md)。

在 Claude Code 中也可以作为插件安装：先运行 `/plugin marketplace add sudoitir/rahdar`，再运行 `/plugin install rahdar@rahdar`。

## 安装 {#install-it}

Rahdar 需要一个 PostgreSQL 数据库，以及能访问你的 broker 的网络。你的 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis 集群保持原样：在界面里注册即可，这里不会启动任何 broker。

用已发布的镜像启动 Rahdar 和它的 Postgres：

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

打开 <http://localhost:8080>，以 `admin` 登录，密码是最后一条命令打印出的那一行。密码只显示一次：首次登录时你要设置自己的密码，并启用两步验证（admin 角色必须启用）。

Postgres 以它自己的用户而不是你的用户读取 `postgresql.conf` 和那个 SQL 文件。如果你的 umask 让新文件只有所有者可读（`077`），它会报 `could not open configuration file … Permission denied` 并退出：运行 `chmod a+r ../postgres/*` 后重新启动即可。`just up` 会替你做这一步。

<details>
<summary>从克隆的仓库用 <code>just</code> 启动，或用裸容器连接你自己的 Postgres</summary>

[`just`](https://github.com/casey/just#packages) 是本仓库使用的任务运行器。单独运行 `just` 会按分组列出所有任务。

```bash
git clone https://github.com/sudoitir/rahdar && cd rahdar
just up
```

`just up` 会先运行 `just setup`：在全新的检出目录里，它会写入 `deploy/compose/.env`，其中包含随机生成的 `SECRET_KEY` 和 `DB_PASSWORD`，并把 `RAHDAR_IMAGE` 固定到最新发布的版本标签。随后它在 HAProxy 后面启动两个 Rahdar 副本，共用一个 Postgres，并等待它们开始响应（`just up-single` 只启动一个副本，不带负载均衡器）。以后再次运行 `just setup` 即可把固定的版本更新到最新发布版。

用裸容器连接你已有的 Postgres：

```bash
docker run -p 8080:8080 \
  -e RAHDAR_DB_URL=jdbc:postgresql://db:5432/rahdar \
  -e RAHDAR_DB_USER=rahdar \
  -e RAHDAR_DB_PASSWORD=... \
  -e RAHDAR_SECRET_KEY="$(openssl rand -base64 32)" \
  sudoit1/rahdar:latest
```

</details>

## 首次登录 {#first-login}

用户名是 `admin`。对空数据库首次启动时，Rahdar 会生成密码，并只在容器日志里打印**一次**。再运行一遍上面代码块的最后一条命令即可读到它。

首次登录时必须设置新密码。如果在修改之前丢了初始密码，唯一的恢复办法是直接在 Postgres 里重置那一行，目前还没有密码重置流程。

内置的 **ADMIN** 角色要求两步验证。所以你设好密码后，Rahdar 会让你设置验证器应用（扫描二维码，再输入验证码确认）或通行密钥（passkey），并一次性显示十个一次性恢复码。请保存好：设备丢失时，它们是找回账号的唯一途径。之后每次登录都要先输入密码，再输入验证码。

脚本或 `curl` 的登录方式相同。对已设置验证因素的账号，`POST /api/v1/auth/login` 返回 `{"status": "SECOND_FACTOR_REQUIRED", …}`，然后用 `POST /api/v1/auth/second-factor` 提交 `{"totpCode": "123456"}`。还没有验证因素的账号，先调用 `POST /api/v1/auth/mfa/totp` 设置（返回 `secret` 和 `otpauthUri`），再用 `POST /api/v1/auth/mfa/totp/confirm` 和 `{"code": "123456"}` 确认，这一步会返回恢复码。API 密钥不需要验证码。

## 注册集群 {#register-a-cluster}

登录后，进入 **Clusters → Register cluster**（或点击空白全局视图上的按钮）。注册是一个独立页面，地址为 `/clusters/new`，可以直接分享链接：`/clusters/new?system=kafka` 会直接打开 Apache Kafka 的注册页。先选择 broker 系统，Rahdar 会列出它有驱动的系统，然后只询问该系统的连接信息。**Check connection** 在你填写的这组信息上通过后，再填写集群的名称、描述和环境，**Register cluster** 才会启用。在此之前它保持禁用，旁边会写明原因；检查通过后只要改动任何一项信息，它又会变回禁用。

凭据用 `RAHDAR_SECRET_KEY` 加密存储，之后不再显示。

### Apache Kafka {#apache-kafka}

填写一个或多个 **bootstrap servers**，格式为 `host:port`，可以用逗号、空格或换行分隔。端口默认为 9092，每个服务器会在输入框下方显示为单独一项。带协议前缀（`PLAINTEXT://k1:9092`）或带账号的写法会被拒绝，并提示需要删掉什么。一个服务器就够了：Rahdar 会向它询问其余 broker。

选择 **security protocol**：明文、TLS、明文 SASL 或 TLS 上的 SASL。选 SASL 协议时还要选 **mechanism**：`PLAIN`、`SCRAM-SHA-256` 和 `SCRAM-SHA-512` 需要用户名和密码（要么都填，要么都不填），`OAUTHBEARER` 需要令牌。明文 SASL 会以未加密方式发送凭据，所以表单会给出警告，但仍允许注册。TLS 协议可以指定一个**证书**：信任哪些颁发机构，以及向要求客户端证书的 broker 出示什么。请先在 **Administration → Certificates** 中添加。主机名校验始终开启：broker 证书中不包含其所通告地址的，会被拒绝。client id 在 *Advanced* 下。

**Check connection** 会报告 Kafka 版本（broker 无法给出更多信息时，给出的是下限）和运行模式，列出每个 broker 的 **advertised** 地址以及 Rahdar 能否通过该地址连上，同时报告控制器仲裁（quorum）的状态或不可用的原因，以及该账号被允许做什么。检查失败时，会指出原因和下一步该做什么：

| 原因 | 含义 | 下一步 |
| --- | --- | --- |
| 名称无法解析 | DNS 对某个服务器没有应答。 | 检查拼写，并确认 Rahdar 所在网络能解析它。 |
| 连接被拒绝 | 该端口上没有进程在监听。 | 检查端口和 listener。 |
| 连接超时 | 防火墙或路由丢弃了流量。 | 检查从 Rahdar 出发的网络路径。 |
| 证书不受信任，或与主机名不匹配 | TLS 失败。 | 选择一个信任 broker 证书的证书条目，并确认证书包含所通告的地址。 |
| 认证失败 | broker 拒绝了凭据。 | 检查 mechanism、用户名和密钥。 |
| 该账号无权描述集群 | 凭据已被接受，但账号缺少权限。 | 授予集群上的 `Describe` 权限。这与密码被拒绝是两回事。 |
| 不支持此 Kafka 版本 | 集群版本低于 2.1。 | 参见 [支持的 broker 版本](/zh/guide/supported-versions)。 |

bootstrap server 可能有应答，而某个 broker 通告的却是 Rahdar 连不上的地址，例如只能在集群内部网络中解析的名称。此时检查结果会列出该 broker 及其通告地址，并标为未连通：broker 的 **advertised listeners** 必须能从 Rahdar 访问。如果一部分 broker 连上了，另一部分没有，你仍可以在确认警告后注册，该集群会显示为降级状态。

一个 Kafka 集群只能注册一次，以其 broker 上报的集群 id 为准。如果检查发现该集群已经注册（即使名称不同），会给出指向那个集群的链接，**Register cluster** 保持禁用。

### RabbitMQ {#rabbitmq}

管理 URL、可选的 AMQP 端点和账号，参见 [RabbitMQ](/zh/guide/rabbitmq#register-a-cluster)。

### Apache Artemis {#apache-artemis}

填一个 broker 的管理 URL 就够了。注册方式，以及首次启动时报告的能力缺口，参见 [Apache Artemis](/zh/guide/artemis#register-a-cluster)。

## 下一步 {#next}

- [配置](/zh/guide/configuration)：Rahdar 读取的全部变量，以及反向代理 需要什么
- [Broker 配置](/zh/guide/broker-configuration)：声明 Artemis 集群应当运行的配置，并补上首次启动时报告的能力缺口
- [Message search](/zh/guide/message-search)：跨队列查询
- [MCP 服务器](/zh/guide/mcp)：为助手提供同样的能力

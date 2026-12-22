---
title: "Kafka MCP 服务器：让 Claude 和 Cursor 安全接入"
description: "通过 Rahdar 的 MCP 服务器，把 Claude Code、Claude Desktop 或 Cursor 接入 Kafka、RabbitMQ 与 Artemis：限定范围的密钥、先预览、审批关卡和完整审计。"
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-mcp-server-for-claude-and-cursor/offset-reset-light.webp
tags:
  - mcp
  - ai-assistants
  - kafka
  - rabbitmq
  - security
---

# Kafka MCP 服务器：让 Claude 和 Cursor 安全地接入你的 broker {#kafka-mcp-server-give-claude-and-cursor-safe-access-to-your-brokers}

迟早会有同事把 bootstrap 地址和管理员密码贴进 AI 对话框。原因很简单：助手读 consumer group 的输出很在行，而他已经很累了。这样做确实管用，问题恰恰也在这里。助手现在拿着和你最资深的运维一样的权限，它从不紧张，而在“把 `payments` 的 offset 重置一下”和 broker 真正执行之间，什么也没有。

本文介绍如何通过开源运维控制台 Rahdar 内置的 MCP 服务器，把 Claude Code、Claude Desktop 和 Cursor 接入 Apache Kafka、RabbitMQ 与 Apache ActiveMQ Artemis。这样助手可以回答关于真实集群的真实问题，而每一次变更都要经过和人一样的刹车。

**要点速览**

- Rahdar 在 `POST /mcp` 上提供 Model Context Protocol，与界面同源。助手用个人 API 密钥认证，以 bearer token 发送。
- 密钥的权限永远不会超过创建它的人，可以限定为指定的工具，会过期，而且它的每一次调用（包括只读调用）都会写入审计记录。
- 通过 MCP 对 Kafka 做的变更会先预览，只能凭预览返回的 `etag` 执行，`confirm` 必须写出 group 或 topic 的名字；在开启审批关卡的地方，还要等第二个人批准。
- 下文给出三种客户端可直接复制的配置。Claude Desktop 需要多做一个决定，因为它的 connector 是从 Anthropic 的云端调用你的服务器的。

## 为什么不直接给助手一个 shell？ {#why-not-just-hand-the-assistant-a-shell}

最快的办法是给助手一个 shell 工具和 `kafka-consumer-groups.sh`。看起来很顺手，出事时却很难看。命令行工具并不知道调用者是语言模型，所以没有什么能把“提问”和“变更”区分开，没有一份可以在变更发生前给人看的预览，除了那台机器的 shell 历史，也没有记录说明是谁要求的。

你真正需要的是这样一个接口：

1. 读取简单又便宜，助手才会真的去查数据，而不是去猜；
2. 变更是另一条更慢的路径，执行前总是先给出影响；
3. 权限属于人，而不是某个服务账号，人的权限收紧时它也随之收紧；
4. 重要的变更可以把人放进回路，而且助手没法靠“说服”绕过去。

Rahdar 的 MCP 服务器就是这样设计的。工具按意图划分（`diagnose`、`kafka_describe_group`、`kafka_preview_offset_reset`），而不是把 REST API 照搬一遍，这样模型的上下文花在问题本身，而不是管道上。完整目录见 [MCP 指南](/zh/guide/mcp)。

## 第 1 步：运行 Rahdar 并注册集群 {#step-1-run-rahdar-and-register-a-cluster}

Rahdar 就是一个容器加一个 PostgreSQL。[快速开始](/zh/guide/quickstart)用 Docker Compose 把两者拉起来，并把首个管理员密码打印到日志里。在 **Clusters → Register cluster** 注册你的 Kafka、RabbitMQ 或 Artemis 集群。MCP 不需要额外开启：Rahdar 一运行，这个端点就在。

## 第 2 步：为助手创建密钥 {#step-2-mint-a-key-for-the-assistant}

登录后打开头像菜单，依次进入 **Account → API keys → New key**。对助手来说，有三项选择很关键：

- **有效期。** 每个密钥都会过期。安装实例设定最长有效期（默认 90 天），调低它会立即缩短现有密钥的有效期。
- **权限。** 只给助手需要的权限。只有读权限的密钥就是一个只读助手，不管它提出什么要求。
- **MCP 工具。** 可以把密钥限定为指定的工具。其他工具根本不会列给它，调用它们得到的回答和调用一个不存在的工具完全一样。

密钥以 `as_` 开头，只显示一次。把它放在环境变量里，不要写进会提交的文件：

~~~bash
export RAHDAR_TOKEN='as_...'
~~~

每个密钥每分钟最多 600 个请求、同时最多 8 个；每个响应都带 `RateLimit-*` 头。失控的 agent 循环会撞上这堵墙，而不是撞上你的 broker。

## 第 3 步：连接你的客户端 {#step-3-connect-your-client}

下面三份配置都在本文写作当天对照过各厂商的最新文档。把 `rahdar.example.com` 换成你自己的地址。

### Claude Code {#claude-code}

一条命令，使用 HTTP 传输和 bearer 头：

~~~bash
claude mcp add --transport http rahdar https://rahdar.example.com/mcp \
  --header "Authorization: Bearer ${RAHDAR_TOKEN}"
~~~

如果要和团队共享，可以在项目根目录提交一个 `.mcp.json`。Claude Code 会展开 `url` 和 `headers` 里的环境变量，所以令牌不会出现在文件里。注意 `type`：只有 `url` 而没有 `type` 的条目会被跳过。

~~~json
{
  "mcpServers": {
    "rahdar": {
      "type": "http",
      "url": "https://rahdar.example.com/mcp",
      "headers": { "Authorization": "Bearer ${RAHDAR_TOKEN}" }
    }
  }
}
~~~

用 `claude mcp get rahdar` 检查连接。

### Cursor {#cursor}

把下面内容放进项目里的 `.cursor/mcp.json`，或者放进 `~/.cursor/mcp.json` 对所有项目生效。Cursor 的变量插值语法是 `${env:NAME}`：

~~~json
{
  "mcpServers": {
    "rahdar": {
      "url": "https://rahdar.example.com/mcp",
      "headers": { "Authorization": "Bearer ${env:RAHDAR_TOKEN}" }
    }
  }
}
~~~

### Claude Desktop {#claude-desktop}

Claude Desktop 有两种接入方式，选哪种取决于 Rahdar 部署在哪里。

**Rahdar 可以从公网访问。** 在 **Settings → Connectors** 中添加一个 custom connector，登录方式选 **API key**，粘贴密钥，并选择以 **Authorization: Bearer** 发送。先看网络说明：custom connector 是从 Anthropic 的云端调用的，而不是从你的电脑，所以服务器必须能从公网通过 443 端口访问。放在内网里的控制台无法这样连接，大概也不应该这样连接。

**Rahdar 在内网。** 改为运行一个本地小桥接程序。[mcp-remote](https://github.com/geelen/mcp-remote) 是一个 stdio 服务器，由 Claude Desktop 在你的机器上启动，再把请求转发到远端端点，所以流量和其他请求一样从你的电脑发出。编辑 `claude_desktop_config.json`（macOS 上在 `~/Library/Application Support/Claude/`，Windows 上在 `%APPDATA%\Claude\`）：

~~~json
{
  "mcpServers": {
    "rahdar": {
      "command": "npx",
      "args": [
        "mcp-remote",
        "https://rahdar.example.com/mcp",
        "--header",
        "Authorization:${AUTH_HEADER}"
      ],
      "env": { "AUTH_HEADER": "Bearer as_..." }
    }
  }
}
~~~

头部写成冒号后不带空格，空格放在环境变量里，因为有些客户端不会转义 `args` 里的空格；这个写法来自 mcp-remote 自己的 README。改完文件后重启 Claude Desktop。

### 不用客户端的冒烟测试 {#smoke-test-without-a-client}

如果客户端给不出有用的信息，直接问服务器：

~~~bash
curl -s https://rahdar.example.com/mcp \
  -H "Authorization: Bearer $RAHDAR_TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
~~~

返回一份工具列表，说明密钥可用。每次会话都可以从 `rahdar_help` 工具开始：它返回工具目录、每个工具的性质和参数，与 schema 出自同一来源，所以不会互相矛盾。

## 一次真实的会话 {#what-a-session-looks-like}

假设 `orders` topic 上的一个 consumer group 昨晚落后了，你想让它跳过积压。你用平常的话告诉助手。它在幕后先读：用 `diagnose` 看集群，用 `kafka_list_groups` 找到 group，用 `kafka_describe_group` 看每个分区的 lag 和成员。这些调用很便宜，什么也不改。

然后它请求预览。这是实际发出的调用：

~~~json
{
  "jsonrpc": "2.0", "id": 7, "method": "tools/call",
  "params": {
    "name": "kafka_preview_offset_reset",
    "arguments": {
      "clusterId": "<cluster id>",
      "group": "orders-billing",
      "to": "latest",
      "topics": "orders"
    }
  }
}
~~~

回答按分区列出 group 现在在哪里、会移到哪里、会跳过多少条记录，还有谁仍占着这个 group，以及一个 `etag`。如果 group 还有成员，预览会说明并列出它们的名字：Kafka 只允许修改空 group 的 offset，Rahdar 不会假装不是这样。人在该 group 的 **Reset offsets…** 页面上看到的是同一份预览：

![Rahdar 中的 offset 重置预览：每个分区当前和新的 offset、将跳过的记录数，以及写明分区数、需要长按的确认按钮](/blog/2026-12-kafka-mcp-server-for-claude-and-cursor/offset-reset-light.webp)

只有到这一步，助手才能调用 `kafka_reset_offsets`，而且三件事必须对得上：

- 与预览相同的 `to`、`value` 和 `topics`，再加上预览的 `etag`；如果期间有成员加入或 offset 有变化，调用会被判定为过时并拒绝，助手必须重新预览；
- `confirm` 等于 group 的名字，模型不可能碰巧满足；
- 在开启审批关卡的地方，还要通过关卡。

关卡开启时，工具并不会执行重置，而是回答：

~~~text
Held for approval: <what the reset does> (request <id>). A second person must
approve it in Rahdar: /operations/<id>
~~~

助手可以告诉你它在等，除此之外什么也做不了。另一个人批准后，重置按被批准时的状态执行，执行前还会再检查一次 group。审计记录保存了重置前后的 offset，需要时可以改回去。

## 关于审批关卡，实话实说 {#the-approval-gate-honestly}

Rahdar 在服务层拦住受关卡控制的操作，界面、REST API 和 MCP 一视同仁。哪些操作需要第二个人，由**审批策略**决定。策略是 Rahdar 自带的，没有策略时什么都不会挂起；如何开启见[审批](/zh/guide/approvals)。也可以由插件代替它们做决定，[插件指南](/zh/guide/plugins#approval-providers)讲了如何编写。无论哪种方式，有三条规则始终成立：

- **没人能批准自己的请求。** 每个请求都需要请求者以外的人，所以只要有变更可能被挂起，Rahdar 就会拒绝让审批人少于两个的权限变更。
- **关卡失败时是关闭的。** 策略无法读取，或者负责决定的插件在安装中、出错或不兼容时，受控操作都不会执行，调用方会被告知审批暂不可用。要绕过它，只能使用 break-glass 设置：只有管理部署的人才能开启，每一项由此绕过的变更都会记入审计。
- **助手永远是助手。** 每个 MCP 调用到达关卡时都标记为 agent，不管用的是哪个令牌，而且助手永远不能批准。Rahdar 自带的策略对人和助手一视同仁；插件则可以拦下助手，同时允许人直接执行同样的操作。

没有策略时，其他保护仍然有效：预览、`etag` 校验、`confirm`、密钥自身的权限和审计。

## 一切都有记录 {#everything-is-on-the-record}

每个 MCP 调用都以 `MCP_TOOL_CALL` 记入审计，记在密钥所有者名下并附上密钥名，例如 `ada [token: laptop-agent]`，写明工具、集群和结果。只读调用也会记录。变更写下的记录（包括 dry run）都挂在这次调用下面，所以“助手周二做了什么”在 **Activity** 里一个筛选就能查到。

还有两个开关值得了解：

- **Settings → MCP server → Read-only** 会对所有密钥隐藏所有变更类工具，即使被调用也会拒绝。
- 拥有相应权限的管理员可以在 **Admin → API keys** 看到所有密钥，未使用的会被标出，任何一个都可以吊销。

## 它不做什么 {#what-it-does-not-do}

说清楚，免得意外：

- **RabbitMQ 自身的设置通过 MCP 只读。** `rabbitmq_*` 工具列出 virtual host、binding、policy、permission 和 shovel；修改它们仍在界面和 API 里完成。通用工具对所有系统都可用，包括 RabbitMQ：读取类如 `describe_topology`、`list_resources`、`browse_messages`，变更类如 `message_action`（清空）和 `resource_lifecycle`，默认 dry run，并需要 `confirm`。
- **Kafka 记录不可修改。** 在 Kafka 上移动或删除单条记录会被拒绝并说明原因，MCP 也一样。
- **它不是代码审查。** 关卡确保变更执行前有人看过，但不保证这个变更是个好主意。

## 试一试 {#try-it}

Rahdar 以 Apache-2.0 协议开源，构建在 [OpenBroker](/zh/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis) 之上，一个 compose 文件就能跑起来。从[快速开始](/zh/guide/quickstart)入手，创建一个只读密钥，然后问问助手你最大的 consumer group 为什么落后。想看看助手真要改东西时会遇到什么，可以读[安全重置 consumer group offset](/zh/blog/2026-12-reset-kafka-consumer-group-offsets-safely) 和[安全删除 Kafka topic](/zh/blog/2026-12-delete-kafka-topic-safely)。

觉得有用的话，在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star，能帮更多运维找到它。

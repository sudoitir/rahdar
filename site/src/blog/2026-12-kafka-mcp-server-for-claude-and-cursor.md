---
title: "Kafka MCP server: give Claude and Cursor safe access"
description: "Connect Claude Code, Claude Desktop or Cursor to Kafka, RabbitMQ and Artemis through Rahdar's MCP server, with scoped keys, previews, approvals and audit."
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

# Kafka MCP server: give Claude and Cursor safe access to your brokers

Sooner or later someone on your team pastes a bootstrap server and an admin password into an AI chat, because the assistant is good at reading consumer group output and they are tired. It works, and that is the problem. The assistant now holds the same credentials as your most senior operator, it never gets nervous, and nothing stands between "reset the offsets of `payments`" and the broker doing it.

This post shows how to connect Claude Code, Claude Desktop and Cursor to Apache Kafka, RabbitMQ and Apache ActiveMQ Artemis through the MCP server built into Rahdar, an open-source operations console, so that the assistant can answer real questions about real clusters while every change goes through the same brakes a person gets.

**TL;DR**

- Rahdar serves the Model Context Protocol at `POST /mcp`, on the same origin as its UI. An assistant authenticates with a personal API key sent as a bearer token.
- A key never has more rights than the person who minted it, it can be limited to named tools, it expires, and every call it makes is in the audit trail, reads included.
- A Kafka change made through MCP is previewed first, runs only against the preview's `etag`, needs `confirm` to name the group or topic, and waits for a second person wherever the approval gate is on.
- Copy-paste configs for all three clients are below. Claude Desktop needs one extra decision, because its connectors call your server from Anthropic's cloud.

## Why not just hand the assistant a shell? {#why-not-just-hand-the-assistant-a-shell}

The quick way to give an assistant a Kafka cluster is a shell tool and `kafka-consumer-groups.sh`. It reads well and it fails badly. The CLI has no idea that the caller is a language model, so there is nothing to tell a question from a change, no preview that a person can read before the change happens, and no record of who asked for it beyond the shell history of whatever machine ran it.

What you want instead is a surface where:

1. reading is easy and cheap, so the assistant actually uses data instead of guessing;
2. changing something is a separate, slower path that always shows its effect first;
3. the rights are the person's, not a service account's, and shrink when the person's do;
4. a human can be put in the loop for the changes that matter, without the assistant being able to talk its way around it.

That is the shape of Rahdar's MCP server. The tools are intent-shaped (`diagnose`, `kafka_describe_group`, `kafka_preview_offset_reset`) rather than a mirror of the REST API, so the model spends its context on the problem and not on plumbing. The full catalogue is in the [MCP guide](/guide/mcp).

## Step 1: run Rahdar and register a cluster {#step-1-run-rahdar-and-register-a-cluster}

Rahdar is one container plus PostgreSQL. The [quickstart](/guide/quickstart) starts both with Docker Compose and prints the first admin password to the log. Register your Kafka, RabbitMQ or Artemis cluster from **Clusters → Register cluster**. Nothing about MCP needs to be switched on: the endpoint is there as soon as Rahdar runs.

## Step 2: mint a key for the assistant {#step-2-mint-a-key-for-the-assistant}

Sign in, open the avatar menu, then **Account → API keys → New key**. Three choices matter for an assistant:

- **Expiry.** Every key expires. The installation sets a maximum lifetime (90 days by default), and lowering it shortens existing keys at once.
- **Permissions.** Give the key only what the assistant needs. A key that holds only read permissions is a read-only assistant, whatever it asks for.
- **MCP tools.** You can restrict the key to named tools. The others are not listed to it at all, and calling one answers exactly as a tool that does not exist.

The value starts with `as_` and is shown once. Keep it in an environment variable, not in a file you commit:

~~~bash
export RAHDAR_TOKEN='as_...'
~~~

Each key is limited to 600 requests a minute with 8 in flight, and each response carries `RateLimit-*` headers, so a runaway agent loop hits a wall instead of your brokers.

## Step 3: connect your client {#step-3-connect-your-client}

All three configs below were checked against the vendors' current documentation on the day this post was written. Replace `rahdar.example.com` with your own host.

### Claude Code {#claude-code}

One command, using the HTTP transport and a bearer header:

~~~bash
claude mcp add --transport http rahdar https://rahdar.example.com/mcp \
  --header "Authorization: Bearer ${RAHDAR_TOKEN}"
~~~

To share it with your team, commit a `.mcp.json` at the project root instead. Claude Code expands environment variables in `url` and `headers`, so the token stays out of the file. Note the `type`: an entry with a `url` and no `type` is skipped.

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

Check it with `claude mcp get rahdar`.

### Cursor {#cursor}

Put this in `.cursor/mcp.json` in the project, or in `~/.cursor/mcp.json` for every project. Cursor's interpolation syntax is `${env:NAME}`:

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

Claude Desktop has two ways in, and the right one depends on where Rahdar runs.

**Rahdar reachable from the internet.** Add a custom connector under **Settings → Connectors**, choose the **API key** sign-in method, paste the key and send it as **Authorization: Bearer**. Read the network note first: a custom connector is called from Anthropic's cloud, not from your laptop, so the server must be reachable from the public internet on port 443. A console that sits on a private network will not connect this way, and it probably should not.

**Rahdar on a private network.** Run a small local bridge instead. [mcp-remote](https://github.com/geelen/mcp-remote) is a stdio server that Claude Desktop starts on your machine and that forwards to the remote endpoint, so the traffic leaves from your laptop like any other request. Edit `claude_desktop_config.json` (on macOS in `~/Library/Application Support/Claude/`, on Windows in `%APPDATA%\Claude\`):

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

The header is written without a space after the colon, and the space lives in the environment variable, because some clients do not escape spaces inside `args`; that workaround comes from mcp-remote's own README. Restart Claude Desktop after editing the file.

### Smoke test without a client {#smoke-test-without-a-client}

If a client says nothing useful, ask the server directly:

~~~bash
curl -s https://rahdar.example.com/mcp \
  -H "Authorization: Bearer $RAHDAR_TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
~~~

A list of tools means the key works. Start any session with the `rahdar_help` tool: it returns the catalogue, each tool's posture and its parameters, generated from the same source as the schemas, so they cannot disagree.

## What a session looks like {#what-a-session-looks-like}

Say a consumer group on the `orders` topic fell behind overnight and you want it to skip the backlog. You ask the assistant, in plain words. Under the hood it reads first: `diagnose` for the cluster, `kafka_list_groups` to find the group, `kafka_describe_group` for lag per partition and the members. Those calls are cheap and change nothing.

Then it asks for a preview. This is the call, as it travels:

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

The answer lists, partition by partition, where the group is now, where it would move and how many records it would skip, who still holds the group, and an `etag`. If the group still has members, the preview says so and names them: Kafka only lets an empty group's offsets be changed, and Rahdar does not pretend otherwise. A person sees the same preview on the group's **Reset offsets…** page:

![The reset-offsets preview in Rahdar: each partition's current and new offset and the records skipped, with a press-and-hold button that names the partition count](/blog/2026-12-kafka-mcp-server-for-claude-and-cursor/offset-reset-light.webp)

Only then can the assistant call `kafka_reset_offsets`, and three things must line up:

- the same `to`, `value` and `topics` as the preview, plus its `etag`; if a member joined or an offset moved in between, the call is refused as stale and the assistant has to preview again;
- `confirm` equal to the group's name, which a model cannot satisfy by accident;
- the approval gate, where it is on.

With the gate on, the tool does not run the reset. It answers:

~~~text
Held for approval: <what the reset does> (request <id>). A second person must
approve it in Rahdar: /operations/<id>
~~~

The assistant can tell you it is waiting, and that is all it can do. When someone else approves, the reset runs against the state it was approved for and checks the group again first. The audit trail keeps the offsets before and after, so you can put it back.

## The approval gate, honestly {#the-approval-gate-honestly}

Rahdar holds gated operations in its service layer, for the UI, the REST API and MCP alike. **Approval policies** say which operations need a second person. They are part of Rahdar, and with none nothing is held: [Approvals](/guide/approvals) shows how to turn them on. A plugin can decide in their place, and the [plugin guide](/guide/plugins#approval-providers) shows how to write one. Three rules hold either way:

- **Nobody approves their own request.** A request needs someone other than the requester, so Rahdar refuses an access change that would leave fewer than two approvers while anything can be held.
- **The gate fails closed.** While the policies cannot be read, or a plugin that decides is installing, failed or incompatible, gated operations do not run and the caller is told approvals are unavailable. The way around it is a break-glass setting that only whoever runs the deployment can turn on, and every change that passes by it is audited.
- **An assistant is always an assistant.** Every MCP call reaches the gate marked as an agent's, whatever token sent it, and an assistant can never approve. Rahdar's own policies hold people and assistants alike; a plugin can hold assistants for operations it lets people run directly.

Without a policy, the other protections still apply: previews, `etag` checks, `confirm`, the key's own permissions and the audit trail.

## Everything is on the record {#everything-is-on-the-record}

Every MCP call is audited as `MCP_TOOL_CALL` under the person who owns the key, with the key's name attached, for example `ada [token: laptop-agent]`, naming the tool, the cluster and the outcome. Reads are audited too. The rows a change writes, dry runs included, hang under that call, so "what did the assistant do on Tuesday" is one filter in **Activity**.

Two more switches are worth knowing:

- **Settings → MCP server → Read-only** hides every mutating tool from every key and refuses them if called anyway.
- An administrator with the right permission sees every key under **Admin → API keys**, with unused ones flagged, and can revoke any of them.

## What it does not do {#what-it-does-not-do}

Fair warnings, so nobody is surprised:

- **RabbitMQ's own settings are read-only over MCP.** The `rabbitmq_*` tools list virtual hosts, bindings, policies, permissions and shovels; changing those stays in the UI and the API. The shared tools work on every system, RabbitMQ included: reads such as `describe_topology`, `list_resources` and `browse_messages`, and changes such as `message_action` (purge) and `resource_lifecycle`, which dry-run by default and need `confirm`.
- **Kafka records are immutable.** Moving or deleting one record is refused on Kafka with the reason, through MCP as everywhere else.
- **It is not a reviewer.** The gate makes sure a person sees a change before it runs. It does not make the change a good idea.

## Try it {#try-it}

Rahdar is Apache-2.0, built on [OpenBroker](/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis), and runs from one compose file. Start with the [quickstart](/guide/quickstart), mint a read-only key, and ask your assistant why your biggest consumer group is behind. If you want to see what the assistant is up against when it does want to change something, read [how to reset consumer group offsets safely](/blog/2026-12-reset-kafka-consumer-group-offsets-safely) and [how to delete a Kafka topic safely](/blog/2026-12-delete-kafka-topic-safely).

If this was useful, a star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators find it.

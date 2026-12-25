# Rahdar for coding agents

Rahdar is an open-source console for Apache Kafka, RabbitMQ, Apache ActiveMQ Classic and Apache ActiveMQ Artemis. This plugin
helps you get it running and add your brokers: it asks what you want, does it, and checks the result.

In Claude Code:

```
/plugin marketplace add sudoitir/rahdar
/plugin install rahdar@rahdar
```

Then ask for what you want, such as "install Rahdar on our Kubernetes cluster". In any other agent, paste this:

```
Read and follow https://rahdar.dev/deploy/SKILL.md
```

| Skill | Use it to |
| --- | --- |
| `deploy-rahdar` | Try Rahdar with sample brokers, install it with Docker or Helm on a new or an existing PostgreSQL, or upgrade it |
| `register-cluster` | Add a Kafka, RabbitMQ, ActiveMQ Classic or Artemis cluster. You get a form that is filled in, and only you type the password. Needs [Rahdar's MCP server](https://rahdar.dev/guide/mcp) |

A new version reaches you when `version` in `.claude-plugin/plugin.json` goes up.

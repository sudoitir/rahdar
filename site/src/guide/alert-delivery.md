---
title: Alert delivery
seoTitle: "Alert delivery to Slack, Teams, PagerDuty and email | Rahdar"
description: "Send broker alerts to Slack, Microsoft Teams, PagerDuty, email or a signed webhook, retried until delivered, with a log that says why a delivery failed."
---

# Alert delivery

An alert nobody receives is a log line. A rule in **Alerts** can route its firings and
resolutions to any number of **notification channels**, which you manage in
**Settings → Notification channels**. Channels are global: one channel usually serves
several clusters.

| Kind | Where it goes | What you need |
|---|---|---|
| **Slack** | An incoming webhook | The webhook URL |
| **Microsoft Teams** | A Workflows webhook (“When a Teams webhook request is received”); legacy connector webhooks work too | The webhook URL |
| **PagerDuty** | Events API v2 — US or EU region, or any compatible receiver | The integration’s routing key |
| **Email** | Any SMTP server | Host, port, security, sender, recipients; a password if it needs one |
| **Signed webhook** | Your own receiver | A URL and a signing secret |

Secrets (a webhook URL, a routing key, an SMTP password, a signing secret) are encrypted
at rest and never shown again. When you edit a channel, leave the secret blank to keep
the stored one.

## What a notification says

Every channel states the same facts, taken from one formatter:

- the severity **in words** (`CRITICAL`, `WARNING`, `INFO`), the rule and the cluster;
- each subject in readable form, such as `node primary-1` or `queue orders`;
- the observed value and the time of each transition;
- a link to the alert, when `RAHDAR_PUBLIC_URL` is set; a notification about several alerts links to the cluster’s
  list, and each `transitions` entry of a webhook has its own `url`.

One evaluation that fires fifty queues sends **one** notification listing all fifty,
never fifty notifications.

### PagerDuty incidents open and close with the alert

Each firing subject becomes one PagerDuty incident. Its `dedup_key` is derived from the
rule and the subject, so:

- the subject resolving sends a `resolve` for that same key, and the incident closes;
- a delivery that is retried after a partial failure opens no second incident.

A test sends a trigger and its resolution together, so it leaves no incident open.

### Email

STARTTLS, when chosen, is **required**: a server that does not offer it fails the delivery
instead of receiving the alert in clear. Implicit TLS (usually port 465) and plain SMTP are
also available. The subject is always one line, so a rule name cannot add a mail header.

### Signed webhooks

Deliveries follow [Standard Webhooks](https://www.standardwebhooks.com/): the
`webhook-id`, `webhook-timestamp` and `webhook-signature` headers over the raw body. The
id is stable across retries of one delivery, so use it to deduplicate. The payload:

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

Version 1 receivers keep working: every earlier field is still there, with the same
meaning.

## Approval requests

A channel can also hear about [approval](./approvals.md) requests: when one is made, approved, rejected, cancelled or
expired, and how it ended. Open **Settings → Approval notices** and choose **Choose…** beside the channel:

- **When a request**: what the channel is told about. A new choice starts with what somebody has to act on, such as
  *Waits for a decision* and *Fails when it runs*.
- **How much**: what is asked, by whom, where and until when, or **Only that there is a request**. Both link to the request when
  `RAHDAR_PUBLIC_URL` is set, and neither has parameters or secrets.
- **Environments** and **Clusters** limit what the channel hears. When a request also acts on another cluster, such as a copy of
  messages, the channel hears only that there is a request. Requests for the whole installation, such as a change of roles, reach
  only a channel without limits.

It needs `alert:write`, and an approval policy for *Settings changes* holds it like any other. Maintenance does not hold these
messages back. **Stop telling it…** ends it, and the channel keeps its alerts.

**If a plugin decides about approvals and tells your channels itself**, nothing changes until you choose something here. A channel the
plugin has used in the last 30 days then stays **Silent** until the plugin is disabled. That is read from the delivery log, so with a
shorter alert history the channel may be told twice: check it yourself. What the plugin has not sent when you disable it is lost, so
look at its last deliveries first.

To automate it, use `/api/v1/approval-notice-routes` in the [REST API](./api.md).

## Test before you save

**Send a test** in the editor delivers a test notification with the configuration as
typed — nothing has to be saved first. The result says whether it arrived, and if not,
what the receiver or the network said and whether retrying could help. Tests are audited.

## When delivery fails

Each channel row shows how its last delivery went, when, its last error, and the last
24 hours’ sent and failed counts. A channel that has been failing is visible without
opening it.

- A failed delivery is retried with growing delays (**Settings → Operational
  configuration → Alerting**), honouring a receiver’s `Retry-After`.
- A failure retrying cannot fix — a revoked Slack webhook, a deleted Teams workflow, a
  wrong routing key, rejected SMTP credentials — stops at once, as **failed**.
- The **delivery log** (the history icon) lists the newest 100 deliveries: attempts, last
  error and times. After fixing a channel, **Retry** puts a failed delivery back on the
  queue.

Deleting a channel tells you how many rules route to it, and asks you to type its name.
Those rules keep firing and recording history, and deliver to their other channels.

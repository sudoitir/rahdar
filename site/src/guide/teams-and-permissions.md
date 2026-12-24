---
title: Teams and permissions
seoTitle: "Teams and permissions (RBAC) for brokers | Rahdar"
description: "Grant roles for the installation, an environment or one cluster, and let teams own destinations by name, so several teams share a cluster safely."
---

# Teams and permissions

Rahdar decides who may see and do what with roles, granted for the whole installation, one
environment or one cluster, and with **teams**, which own subscriptions and destinations by name. Several
teams can share one broker cluster, and each sees and operates only what it owns.

## Roles and where a permission acts

A role is a set of permissions such as `subscription:read`, `message:send` or `subscription:purge`. Each
permission acts at one of three levels, shown as a badge in the role editor:

- **Global**: only a grant for the whole installation gives it (managing users, environments,
  settings).
- **Cluster**: a grant for the installation, the cluster's environment, or the cluster itself
  (broker configuration, closing connections, alerts).
- **Resource**: one subscription or destination. A grant gives it on every resource the grant covers; a team
  role or a share gives it only on the names the team owns or receives.

Kafka clusters add permissions of their own, which work like the rest: `subscription:seek` (reset a
group's offsets) and `destination:update` and `destination:truncate` (change and truncate a topic) act on
resources; `access-rule:read` and `access-rule:write` (ACLs) and `transaction:read` and `transaction:abort`
(transactions) act on the cluster. **Operator** gains `subscription:seek`, `destination:update`,
`destination:truncate`, `transaction:read`, `transaction:abort` and `access-rule:read`; **Administrator** also
`access-rule:write`; **Viewer** gains `transaction:read` and `access-rule:read`. What each does is on
[Apache Kafka](/guide/kafka#permissions).

Two permissions are about [approvals](./approvals.md). Of the built-in roles only **Administrator** has them:

- `approval:decide`: approve or reject changes that wait for a second person. It can be granted for the installation, an
  environment or a cluster, and approving a change needs it on every cluster the change acts on.
- `approval:manage`: choose which changes wait. It is global.

At least two people need `approval:decide` for the whole installation before the first policy can be created.

Some permissions need others: `subscription:purge` needs `subscription:read`, `message:send` and `message:produce`
need `destination:read`. The role editor adds what is required and says so, and Rahdar refuses a role that
lacks it.

Grant roles to users or directory groups under **Settings → Access → Users** or **Group mapping**,
choosing the whole installation, an environment or a cluster. A change applies on the user's next
request, without signing in again.

Rahdar ships **Administrator**, **Operator** and **Viewer**, and three team roles: **Team Viewer**
(see and browse), **Team Operator** (send, move, delete, purge, pause, create inside the team's
names) and **Team Admin** (also manages the team's user members).

## Service accounts

An API key acts as the person who made it, so it stops when they leave and are disabled. Give a pipeline or a script an
account of its own instead, under **Settings → Access → Service accounts**. It needs `user:admin`.

1. **New service account**: a name, which the audit trail shows for everything the account does.
2. **Grant a role**, for the installation, an environment or a cluster. A new account may do nothing.
3. **API keys → New key**: choose what the key may do out of what the account may do. The value is shown once.

Nobody can sign in to a service account. It is not in the list of users, does not count as an administrator or as somebody
who can approve, and gets no notices. When one of its roles requires two-step verification, whoever creates or rotates a key
must have verified theirs.

A change it asks for can wait for [approval](./approvals.md) like anybody's. Whoever created the account, or was ever shown
one of its keys, cannot approve it, because they could have asked for it themselves. Have one person look after the account
and leave at least two others who can approve.

Disabling the account refuses all its keys at once; enabling it restores them. During an upgrade of several replicas, new
accounts can be created once every replica runs the new release. Before you go back to a release without service accounts,
disable them: it would take each for a person who may approve.

## Teams

Create teams under **Settings → Access → Teams**. A team has:

- **Patterns**: the subscription and destination names it owns on each cluster, in the broker's wildcard
  syntax: `.` separates words, `*` matches exactly one word, `#` any number. `orders.#` owns
  `orders.in` and `orders.eu.retry`. Two teams' patterns may not overlap on a cluster; the editor
  says which team and pattern a new one collides with, and shows how many subscriptions and destinations it
  matches today before you save.
- **Members**: users and directory groups, each with a team role. Adding a directory group can
  admit its users to Rahdar, so it needs `user:admin`; a team admin manages user members only, and
  never gives anyone more than they hold themselves.
- **Shares**: part of what a team owns, given to another team at a chosen team role, for example
  Orders sharing `orders.events.#` with Billing as Team Viewer. An admin of the owning team can end a share, and can
  give one on a single name by answering a [request](#requests), at a role that holds no more than they do. Any other
  share needs `user:admin`.
- **Unowned**: the subscriptions and destinations on a cluster no team owns yet, with an action to assign
  them.

## What a team member sees

- Lists, counts and totals contain only what the member may read; another team's subscription answers
  "not found", exactly like a subscription that does not exist.
- Each subscription and destination shows the team that owns it.
- An action the member may not take on something they can see is shown disabled, with the missing
  permission and whom to ask. Target pickers offer only destinations they may send to; creating a
  subscription shows the names they may create under.
- Moving or transferring messages needs the right on both ends.
- Live updates, the audit trail, metrics, alerts, Message search (which needs `message:read` on each cluster it reads), captures, API tokens and the MCP
  tools follow the same rules.

## Rules for new names and topics

Under **Settings → Clusters → Creation rules** an administrator sets what a new resource must keep to. Nothing is limited
until a rule is set.

| Rule | Checked when |
| --- | --- |
| **Allowed names**: patterns such as `*.*.#` | a queue, topic, address or exchange is created |
| **Lower-case names only** | the same |
| **Most partitions of a topic** | a topic is created, or gets more partitions |
| **Fewest replicas of a topic** | a topic is created |
| **Longest retention of a topic** | a topic is created, or its `retention.ms` or `cleanup.policy` changes |

The rules hold for everyone, administrators included, in the console, the API and MCP alike, and again when an approved
change runs. The broker is not asked until they pass. While a topic limit is set, the topic has to name that value itself,
because the cluster's default could be over it. A topic that is only compacted has no retention limit.

**Exempt environments** leaves clusters alone by their environment's name, such as `development`. If the environment is
renamed, the rules apply to it until the setting is changed too.

What exists already is left as it is. The rules do not cover what applications create themselves, an
address the broker creates when a message first reaches it, or what a
[declared broker configuration](./broker-configuration.md) applies.

## Requests

**New request** asks for something new, or for access to a topic or queue that is there already.

### Something new

Whoever may not create a topic or a queue can ask for it, with **Request** on the cluster's list or **New request** on the
**Requests** page. The naming rules above are checked first.

The members of the team that owns the name are told in their inbox. If no such member may create it, everyone who may
create it on the whole cluster is told instead. On RabbitMQ that is always the case, because creating a queue or an exchange
needs the permission on the whole cluster.

**Create it** opens the cluster's own form with the name filled in, and the resource is created with the rights of the
person who does it, not of the one who asked. Creating it through Rahdar, there or anywhere else, closes every open request
for that name. **Mark as created** closes one for a resource made outside Rahdar, and **Decline** needs a reason. The person
who asked is told each time. Asking grants nothing.

### Access to an existing one

Access is given to a team, so the person who asks must be in one. They name one topic or queue, without wildcards. The admins
of the team that owns it are told, or the user administrators when no team owns it. Rahdar never says whether the name exists
or who owns it.

**Give access** shares that one name with the asking team at the team role you choose, and closes the request. An approval
policy can hold it like any other share; the request then stays open until it is approved. Withdrawing or
declining the request does not take back a share that waits for approval; reject it there. A name no team owns must be
assigned to a team first.

### Who sees a request

Others do not see a request, though the audit trail shows who asked for which name. An API key can answer requests but
not make them. A closed one is kept for a year, which **Settings → Data** changes.

## Explaining access

**Access check** (on a user, under Users) answers, for a cluster and optionally one subscription or
destination, every permission the user holds there and where it comes from: a role grant, a team role
or a share. A subscription's **Access** panel shows its owner and who may act on it.

Every refused request is recorded in the audit trail, naming who, which permission and which
resource.

## For plugin authors

Plugin permissions declare their level too, and a plugin checks a subscription or destination through the
same resolver; see [Plugins](./plugins.md).

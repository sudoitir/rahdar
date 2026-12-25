---
title: Approvals
seoTitle: "Require a second person for broker changes | Rahdar"
description: "Make a second person approve purges, offset resets, access changes and more: turn approvals on, choose what they hold, and recover when nobody can approve."
---

# Approvals

Rahdar can hold a change until a second person approves it: a purge in production, an offset reset, a new
administrator. You say which changes with **approval policies**. They are part of Rahdar and need no plugin. With no
policy, nothing is held.

A change is held wherever it comes from: the console, the REST API or an [assistant](/guide/mcp).

## Turn it on {#turn-it-on}

1. **Have two people who can approve.** Both need `approval:decide` for the whole installation. The **Administrator**
   role has it. For anybody else, add it to a role under **Administration → Roles** and grant that role.
2. Open **Administration → Approvals**. While something is missing, the page says what.
3. Choose **What to hold first**, such as *Everything destructive in production*. Beside it stands how many of the changes of
   the last 30 days it would have held, with examples. Then choose **Review the policy**, or **Write your own**.
4. Choose **Create policy**. The first one takes effect at once.

![Approvals while they are off: two people who can approve, three policies to start from with how many of the last 30 days' changes each would have held, and beside them those changes by day with examples](/img/readme/approvals-setup-light.webp)

Creating and changing policies needs `approval:manage`, which **Administrator** has too. From the second change on, a policy
is itself held for a second person, and so is deleting one.

## See what is covered {#what-is-covered}

![The Approvals page: three changes that wait and who can decide each, which kinds of change are held in production, in staging and for the whole installation, who can approve, and how many changes waited in the last 30 days](/img/readme/approvals-light.webp)

**Administration → Approvals** starts with what waits now and who can decide it. **Nobody** or a single name there means that
the request may expire unless you act.

**What waits for a second person** shows each kind of change in each environment. **Held** means that every change of that
kind waits there, except the few that are [never held](#never-held). **Runs at once** does not wait, and **Partly held** says what
limits it, such as a size or a cluster. A policy that names clusters is always **Partly held**, also when it names every one:
registering a cluster in that environment does not wait for it. *Whole installation* is for changes that belong to no
environment, such as those of roles. While a plugin decides or break-glass is on, the table is not shown.

The counts go back 30 days, or to the day named when the records start later or there were more than 5,000 changes. They
include changes on clusters you may not see; the examples do not. The size of a change is recorded only while approvals are on. A
policy with a minimum therefore says **Unknown** at first, and not 0. Changes to approvals that a policy does not cover are
counted apart, because any policy makes them wait. The roles of the approvers are shown only with `user:admin`.

## What happens to a held change {#what-happens}

- Whoever asked sees that it was sent for approval, and follows it under **Operations → Mine**. Its page names who may decide
  it, and is where they can cancel it.
- Approvers get it in their inbox and under **Operations → Waiting for me**. The request shows what will change, how much,
  who asked and which policy holds it.
- A request for a new, changed or deleted policy also says how many of the changes of the last 30 days that policy covers, with
  examples. Changes recorded by an earlier release, or while there was no policy, lack their size, kind or clusters: those the
  policy cannot be tried on are counted apart. The totals include changes on clusters you may not see; the examples do not.
- **Approve** runs it once, as the person who asked. A result only they may see, such as a new API key, they collect
  themselves, within 15 minutes unless you change that.
- **Reject** needs a reason, which the requester reads.
- Before it runs, Rahdar checks again: the requester's permission, the state that was previewed, and how much it affects now.
  If that no longer fits, it does not run and has to be asked for again.
- A request nobody decides expires.

## What a policy can say {#what-a-policy-can-say}

![A new policy for destructive changes in production, with how many changes of each kind there were beside the kinds, and in the panel what the policy would have held](/img/readme/approvals-policy-light.webp)

| Field | Meaning |
| --- | --- |
| **What to hold** | **Kinds of change**, listed below, or **Single actions**, such as *Purge a queue or subscription* or *Reset the offsets of a group* |
| **Environments**, **Clusters** | Where. Empty means everywhere. With both set, the cluster has to be in one of the environments |
| **From this many messages** | Smaller changes run at once. It counts messages and records only: a bulk run counts queues, so it is always held |
| **May affect more than approved** | By how much, when it runs. With 10%, a purge approved at 10,000 messages runs up to 11,000 |
| **Waits at most** | When the request expires, from a minute to 30 days |
| **Approving needs a second factor** | Only somebody who signed in to Rahdar with one can approve |
| **Name** | Approvers see it on each request |

The kinds:

- **Destructive changes**: purging or deleting a queue or topic, moving messages, resetting offsets.
- **Access changes**: users, roles, teams, API keys, plugins, cluster connections, Kafka ACLs and RabbitMQ permissions.
- **Settings changes**: settings, alert rules, notification channels and broker configuration, Kafka broker settings included.
- **Bulk changes**: bulk runs, and closing many connections at once.
- **Changes to approvals**: always held once there is a policy, for a day at most, and they may not grow. Choose it only to ask
  for more: a shorter wait or a second factor. A policy cannot loosen this.

Three examples:

| You want | Policy |
| --- | --- |
| Nobody purges a production queue alone | *Destructive changes*, environment *production* |
| Large purges and moves need a second look anywhere | *Purge a queue or subscription* and *Move messages*, from 1,000 messages |
| Nobody makes an administrator alone | *Access changes*, everywhere |

Rules worth knowing:

- **Several policies can cover one change.** Then the shortest wait and the smallest margin apply, and a second factor if any
  of them asks for one.
- **An unknown size is held**, and so is anything not counted in messages. A bulk run over 50 queues is held whatever the
  minimum says.
- **A change on two clusters**, such as moving messages from one to another, is covered by a policy for either.
- **A policy for a cluster or an environment does not cover users and roles.** They belong to the whole installation, so they
  need a policy without a place.
- **A policy keeps its history.** Each change adds a version, and a request keeps the version that held it.

## Who may approve {#who-may-approve}

Somebody who

- holds `approval:decide` on **every** cluster the change acts on. It can be granted for the installation, an environment or a
  cluster;
- is not the person who asked;
- had an account before the request was made;
- decides in the console. An API key or an assistant cannot approve, and after a while you have to sign in again to do it.

A request can no longer be approved once its requester has changed somebody else's access after asking. The
same goes for the [service accounts](./teams-and-permissions.md#service-accounts) they know a key of, and, when a service account asks, for whoever knows its keys.

Rahdar refuses an access change that would leave fewer than two approvers while a policy is in force.

## What is never held {#never-held}

Reading and previewing are never held. Neither are the few actions that only take access away or lift a block, because
waiting for them does harm:

- ending somebody's sessions;
- revoking somebody's API key;
- **Check again**, which asks the broker once more what it allows.

They need their permission and are recorded as always. Disabling a user can be held, because it can take an approver away: in
an emergency end the sessions and revoke the keys first.

## When something goes wrong {#when-something-goes-wrong}

**"Approvals need a second approver".** Fewer than two people can approve, for example because an account was deleted.
Granting `approval:decide` may itself be held. If nobody can approve it, use break-glass.

**A request was refused at once.** Nobody may approve on all the clusters it acts on. Grant `approval:decide` there.

**Break-glass.** It runs every change without approval. Only whoever runs the deployment can turn it on:

1. Set `RAHDAR_GATE_BREAK_GLASS` to your reason in the environment of every Rahdar instance, and restart. With the compose files,
   write it in `.env` and run `docker compose up -d`. A compose file from an earlier release needs the line added under
   `environment` first.
2. Repair what was wrong: grant `approval:decide`, or change the policy.
3. Remove it and restart.

Every page shows a banner while it is on, and each change that passes by it is audited. Requests that were waiting go on waiting.

**"1 instance runs changes without approval".** An instance of an older release does not know the policies: it runs what it is
asked to and cancels open requests. Upgrade or stop it. The first policy cannot be created while one runs. See
[Upgrading](./upgrading.md#approvals).

**"The policies cannot be read now".** Changes that may need approval are refused until the database answers.

## Tell a channel {#tell-a-channel}

Approvers always get an inbox item. To tell Slack, Teams, email or a webhook too, open
**Settings → Approval notices**: see [Alert delivery](./alert-delivery.md#approval-requests).

## Move from an approval plugin {#move-from-a-plugin}

While a plugin decides about approvals, Rahdar's own policies hold nothing. The plugin's policies are handed over first and
wait, and Rahdar decides from the moment the plugin is disabled. At no moment is nobody deciding.

1. Upgrade every Rahdar instance.
2. Get the policies across. A plugin that supports it hands them over itself: update it and follow its documentation. Otherwise
   write them into a [policy file](https://github.com/sudoitir/rahdar/blob/main/docs/approval-policies-file.md). Then open
   **Administration → Approvals**, choose **Import from a file** and choose the file. The page shows what happens to each policy, role and
   channel, and nothing changes until you confirm. The policies then wait under **Waiting to take over**.
3. Decide the open requests. Those still open at the switch are cancelled, and their requesters are told.
4. Open the plugin under **Administration → Plugins** and choose **Disable**. The dialog names the policies that decide afterwards,
   those that were not taken over, and what is in the way. It also says how many roles gain or lose the right to approve, and which
   channels hear about requests from then on. **Let changes run without approval** appears when something that is held
   today would not be: read why before you tick it. Disabling the plugin can itself need a second person.
5. Check **Administration → Approvals**.

The import needs `approval:manage`. It needs `user:admin` too when it changes roles: those that let people approve in the plugin get
`approval:decide`. Policies keep their history. What you change in the plugin after the hand-over is not taken, unless it
hands over again.

To give up before the switch, choose **Withdraw…** beside **Waiting to take over**. The policies that waited are forgotten, and roles
lose what they got for them.

## Go back {#go-back}

**To the plugin:** enable it again. It decides at once, by the policies it had. Rahdar's own stay and wait. What you changed in Rahdar is
not passed to the plugin.

**To an older Rahdar release:** enable the plugin **before** you go back. An older release does not know the built-in policies, so without
a plugin it runs every change without approval.

**To no approvals:** delete the last policy. A second person approves that, and open requests are cancelled.

## Copy policies or automate {#copy-or-automate}

**Export** under **Administration → Approvals** saves every policy with its history, and **Import from a file** reads it, also in another
installation. A policy names environments and clusters by their ids, so check **Where** there. Once there is a policy, a second
person approves the import.

Scripts can do the same through the [REST API](./api.md): `GET /api/v1/approval-policies/export` and
`POST /api/v1/approval-policies/import`, which says what would happen with `?dryRun=true`. The
[file format](https://github.com/sudoitir/rahdar/blob/main/docs/approval-policies-file.md) has every field.

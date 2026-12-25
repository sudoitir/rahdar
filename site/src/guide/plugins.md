---
title: Plugins
seoTitle: "Plugins: extend the broker console | Rahdar"
description: "Install, update and remove plugins from the UI (screens, API, assistant tools and data of their own, mostly without a restart) or build one from the template."
---

# Plugins

A plugin adds to Rahdar what Rahdar does not do itself: screens, an API, assistant tools, settings,
background jobs and data of its own. It is **one `.jar`**, installed from **Administration → Plugins**.
You see everything it will be able to do before anything is installed, and most plugins start
**without a restart**.

::: warning A plugin is trusted code
A plugin runs inside Rahdar, with Rahdar's access to your brokers and database, and its screens act
with the rights of whoever views them. Rahdar checks every jar thoroughly before installing it, but
those checks stop accidents and misuse of the contract, not a determined attacker. Install plugins
you would run as part of Rahdar itself.
:::

## Install a plugin

Drop the `.jar` anywhere on **Administration → Plugins**, or choose **Install plugin**. Four steps
follow, and nothing is installed until the third:

1. **Inspect.** Rahdar reads the jar without running any of its code. It checks the descriptor,
   every class, and every database change. If Rahdar would refuse the jar, you see every reason at
   once, each with what its author must change, and **Copy report** gives it to them. Nothing is
   stored.
2. **Review: what this plugin will be able to do.** Each capability is stated as a sentence:
   - screens, assistant tools (read-only or changing things), permissions and settings
   - the database changes, with **Show the SQL**
   - what it depends on
   - for an update, what changes: permissions added or removed, and how many roles lose one
3. **Confirm.** The review says who is affected and for how long. You confirm it is you (below)
   and type the plugin's id. The button names the exact action, for example "Update Notes to 1.5.0
   (3 database changes)".
4. **Progress.** A timeline follows the activation as it runs. You can close the dialog: the
   activation carries on, and the plugin's row shows where it has got to.

A plugin's screens appear after you reload Rahdar. Anyone else who has Rahdar open is told that
plugins changed and offered a reload; nothing reloads on its own.

### Confirming it is you

Anything that changes a plugin runs code on the server, so it needs a sign-in within the last
**five minutes**:

- **Password accounts** re-enter their password. After five wrong attempts, the session ends.
- **Single sign-on accounts** sign in again at their identity provider, which asks for a fresh
  login. You return to where you were, with nothing you reviewed lost. The provider must report
  when you signed in (`auth_time`). If it does not, the step-up is refused.

Uploading and reviewing need no confirmation, because nothing runs until you activate.

## What needs a restart

Every change is classified before you confirm it, and does no more than it says:

| Class | When | What happens | Downtime |
| --- | --- | --- | --- |
| **Instant** | No database change is pending | The new version starts while the old one keeps serving. Requests switch over once it is ready, and the old version finishes its work and stops. If the new version fails to start, the old one keeps serving. | None |
| **Brief maintenance** | The update changes the plugin's database | For a few seconds that plugin alone answers "updating", while its work drains, its schema changes and the new version starts. | Seconds, that plugin only |
| **Restart** | The plugin says it needs one, or a version did not stop cleanly | The version to start is recorded and starts with Rahdar. | All of Rahdar, briefly |

**When a restart is needed, Rahdar restarts itself if something will start it again.** It stops
gracefully: every plugin is closed and the stop is recorded as clean. Then it exits for its
supervisor to restart it. That works:

- **with the compose files**, which set `RAHDAR_PLUGINS_RESTART_SUPERVISED=true` next to
  `restart: unless-stopped`. Keep those two together: remove one and you must remove the other.
- **on Kubernetes**, which Rahdar detects.
- **anywhere else**, once you set `rahdar.plugins.restart.supervised=true`, if your process
  manager restarts Rahdar when it exits.

Otherwise Rahdar does not stop itself. Exiting would leave it down, so it shows the command to run
instead (`docker compose restart rahdar`). The review tells you in advance which of the two will
happen.

Installers can also restart Rahdar from the Plugins tab, for example after a plugin that did not
stop cleanly. That needs the same confirmation as any plugin change, and it is refused within two
minutes of a start, so nothing can hold Rahdar in a restart loop.

## Update and roll back

- **Upload the new version** the same way as a new plugin. The review shows the difference from
  the version installed. A plugin can only be updated by a jar from the **same vendor**, and never
  to an **older** version: use Roll back for that.
- **Check for updates** asks each plugin's update URL, if it names one, for a newer version. The
  check happens only when you ask; Rahdar never contacts anything on its own. An update is
  downloaded over https only, without following redirects, and must match the checksum its vendor
  published. Then it goes through the same inspection and review as an upload.
- **Roll back** reactivates the version that ran before, instantly, as long as the current version
  **changed no database**. A database change can't be undone reliably once data has been written
  under it, so after one, Roll back is unavailable and says why. The review warns about this
  before you confirm, and flags every change that has no rollback of its own: take a backup first.

## Disable, uninstall, purge

| | Its screens, API, tools, jobs | Its data |
| --- | --- | --- |
| **Disable** | Stop; Enable brings them back | Kept |
| **Uninstall** | Removed | Kept, so installing it again picks the data up |
| **Purge** (after Uninstall) | — | **Deleted for good**: its schema, the roles' grants of its permissions, its saved settings, its stored jars |

Purge shows its reach first: each table with its approximate rows and size. You then type the
plugin's id. If another plugin requires the one you are disabling, Rahdar says which and offers to
disable them together.

### A plugin that keeps the audit trail {#a-plugin-that-keeps-the-audit-trail}

Some plugins keep a chain of audit records, legal holds and the destinations they are sent to. Such a plugin can hand
that over, and Rahdar goes on with it.

1. **Back up the database.** There is no way back after step 3 except this backup.
2. **Start the hand-over** in Administration → **Plugins** → the plugin → **Actions**. The plugin goes on as before. Its
   holds are legal holds of Rahdar from now on, and its chain is copied in the background. During that time the
   database has the chain twice.
3. **Disable the plugin.** The dialog says what moves, which destinations arrive paused and why, who gains or loses a permission,
   and what is in the way. Each destination goes on with the next number, so its receiver sees no gap, unless the plugin
   removed entries before they were sent. Those are lost to it, and the dialog says how many.
   Elasticsearch may get the last batch twice, under other document ids.

While it copies, Rahdar verifies the plugin's chain against the audit trail. What does not match is no obstacle, because it
can be evidence of tampering: the dialog says how many findings there are and which entry is the first, you accept them with
the switch, and the audit record of the switch names them. The chain is kept as it is, so every later verification reports
them again. Older records are compared once, not again at the switch: a record that somebody changes or deletes after that may
be found only by a verification afterwards, so run one.

A hold without any limit is kept as a legal hold on everything from 1970 on, with no end. One that ends before it begins
covers nothing: it is left out, and the dialog names it.

If the plugin's chain began less than seven days ago and older audit records have no entry in it, Rahdar does not take it yet.
Wait until then, or give up the hand-over and uninstall the plugin: its holds stay, and its chain ends.

If Rahdar has an audit chain of its own, the plugin's takes its place. No record loses its entry: Rahdar refuses the
switch when one is neither in the plugin's chain nor still in the audit trail. A backup that is running stops the switch too;
the message says what it waited for.

Afterwards:

- The plugin cannot be enabled again until its data is purged, also not after going back to an older Rahdar release: the
  same numbers would be given out twice.
- Channels that the plugin alerted hear nothing any more. Add a route for the alert on audit delivery.
- API tokens lose the plugin's permissions. Give them `audit:forward`, `audit:chain` or `audit:hold` where they need it.

You can give up before step 3. The copy is deleted; the holds stay until you release each of them.

If you uninstall it without a hand-over, its holds become legal holds, and its chain and destinations end. If it is not
running and cannot say what it holds, everything written until then is held until you release that hold.

## Who can install plugins

Installing a plugin runs its code, so this is **not a role permission**. No role and no wildcard
permission lets anyone install, not even one that can edit every role. Instead a short list of
**installers** can. It is checked on every request, so removing someone takes effect on their next
click.

- The **administrator Rahdar creates on first start** is the first installer.
- Or name them in `rahdar.plugins.initial-installers`, as a username, or
  `<registration-id>:<subject>` for a single sign-on user. This list is used only while nobody is an
  installer; after that, installers manage installers.
- An installer adds or removes others under **Who can install** on the Plugins tab, after
  confirming it is them. The last installer cannot be removed.
- Administrators who are not installers see everything, with the actions disabled and the reason
  beside them.

Plugins are only ever changed **from a browser session**. API tokens and the MCP endpoint are
refused, even an installer's.

## Licenses

A plugin that is sold can say it **needs a license**. Rahdar then shows its license state on the Plugins
tab, and a **License** tab in the plugin's drawer. Rahdar stores the file you upload, but it does not read
it: the plugin decides whether it accepts the file, and tells Rahdar. A plugin that does not need a license
shows none.

| State | Meaning |
| --- | --- |
| No license | The plugin needs one and none is uploaded. |
| Not checked yet | A file is stored and the plugin has not said what it makes of it. |
| Licensed | The plugin accepted it. |
| License expiring | Accepted, and it ends within 30 days. |
| License expired | It has ended. |
| Over its license limit | The plugin is used beyond what the license allows. |
| License not accepted | The plugin did not accept the file; its note says why. |

- **Upload, replace or remove** a license on the plugin's License tab. Like any change to a plugin, it needs
  an installer who has signed in within the last five minutes. A license file is at most 64 KB.
- **What a plugin does** without a license, or once one expires, is its own rule; the plugin's documentation
  says. Nothing else in Rahdar is affected, and a plugin that fails while checking its license affects no
  other plugin.
- **Health.** While a running plugin that needs a license has none, has one it did not accept, or has one that
  ends within 30 days, `/actuator/health/rahdar` reports `pluginLicenses` as `DEGRADED` and names the plugin. It
  is never part of readiness.
- **Audit.** Every upload, replacement and removal is recorded with who did it, the plugin, and the file's
  SHA-256 and size. The content of the file is never recorded.
- The file is signed by whoever issued it, not secret, so it is stored as is. Anyone who can read Rahdar's
  database can read it.

## Signing and trust

A plugin runs with Rahdar's own access, so Rahdar checks **who built it** before anything runs. Every plugin
jar is signed by its publisher with a key, and Rahdar installs a jar only if it is signed by a key an
installer has trusted. The signature also proves the jar was not changed afterwards: a file altered, added or
removed after signing is refused before anything is stored.

- **Trusted keys.** Under **Trusted keys** on the Plugins tab, installers add the publishers' keys (a PEM
  certificate or public key, which the publisher publishes) and remove them. Each key shows its
  **fingerprint**, the name you gave it, and the plugins it signed. Adding or removing a key needs a fresh
  sign-in, like any plugin change, and is audited.
- **Keys from configuration.** An installation that is built from files, such as an air-gapped one or one
  managed by GitOps, pins its publishers' keys in `rahdar.plugins.trusted-keys` instead. See
  [Pin keys by configuration](#pin-keys-by-configuration).
- **Trust this key.** Upload a plugin from a publisher you have not trusted yet and the review names its key
  by fingerprint and certificate subject. Compare that fingerprint with the one the publisher publishes (on
  their site, in their release notes), tick that you did, and choose **Trust this key**. Rahdar takes the key
  from the uploaded jar itself, adds it and re-checks the review. Never trust a fingerprint you only read in
  the same place you got the jar.
- **Signer changes.** An update may be signed by a different trusted key than the installed version. The
  review then shows the old and the new fingerprint, and you must confirm the change before activating.
  Likewise, an update that asks for a **new permission** highlights it and needs your confirmation. Rahdar
  enforces both on the server; a client that skips the confirmation is refused.
- **Unverified plugins.** By default a plugin that is unsigned, or signed by a key nobody trusts, cannot be
  installed, updated, rolled back to or enabled. An installer can switch on **Allow unverified plugins** in
  Trusted keys. It is **off by default**, changing it needs a fresh sign-in and is audited, and every
  activation it allows records `trust=unverified` and the fingerprint in the audit log. Such a plugin shows an
  **Unverified** badge, and needs the same confirmation on activation.
- **Sign-in plugins.** A plugin that offers a sign-in receives users' passwords, so **Allow unverified
  plugins** never covers it: it needs a trusted key, and its install or update needs a separate
  confirmation. See [Sign-in providers](#sign-in-providers).
- **Removing a key.** Plugins the key signed keep running, so removing a key never takes a plugin down, but
  they show the **Unverified** badge at once, and their next update is refused unless a trusted key signed it.
- **Health.** While any installed plugin is unverified, the `rahdar` health group in
  `/actuator/health/rahdar` reports **DEGRADED** and names the plugins, so a monitor notices. It returns to
  `UP` when the plugin is updated by a trusted key, its key is trusted again, or it is removed.

### Pin keys by configuration

Each item of `rahdar.plugins.trusted-keys` has a `name`, which the Trusted keys dialog shows, and a
`pem`: the publisher's PEM certificate or public key, the same text you would paste into the dialog.

```yaml
rahdar:
  plugins:
    trusted-keys:
      - name: Example Publisher
        pem: |
          -----BEGIN CERTIFICATE-----
          MIIB...
          -----END CERTIFICATE-----
```

As environment variables, with the item's number between underscores, for example in a compose file:

```yaml
environment:
  RAHDAR_PLUGINS_TRUSTED_KEYS_0_NAME: Example Publisher
  RAHDAR_PLUGINS_TRUSTED_KEYS_0_PEM: |
    -----BEGIN CERTIFICATE-----
    MIIB...
    -----END CERTIFICATE-----
```

Rahdar makes the trusted keys agree with the list every time it starts, **before any installed plugin is
started**, so a plugin signed by a configured key is trusted on the first boot with it.

- A configured key is added and shows **From configuration**. A key an installer added by hand with the same
  fingerprint becomes a configured one.
- **Its Remove is disabled**, and the API refuses with 409 (`configured-key`): change the configuration and
  restart.
- Remove a key from the list and restart, and it is no longer trusted. The plugins it signed keep running, show
  the **Unverified** badge, and the `rahdar` health group reports **DEGRADED**, as for any removed key. Keys an
  installer added by hand are never touched.
- **A bad entry stops Rahdar from starting**: a missing `name` or `pem`, a key that is not a PEM certificate
  or public key, or the same key twice. The message names the entry's number (`trusted-keys[1]`) and the
  reason.
- Every key it adds or removes is audited as `PLUGIN_KEY_ADD` or `PLUGIN_KEY_REMOVE` by the actor
  `configuration`, with the fingerprint.

Whoever can change Rahdar's configuration can trust a publisher this way, without a fresh sign-in. They could
already run anything in Rahdar, but treat the list like the rest of your deployment's secrets.

Trust is the key, not the certificate: a publisher who re-issues their certificate for the same key needs
nothing done. There are no certificate chains, expiry dates or revocation lists, so if a publisher's key is
compromised, remove it. Plugin authors: see [Sign your plugin](https://github.com/sudoitir/rahdar/tree/main/examples/plugin-template#sign-your-plugin).

## Security, in short

- **Checked before it is stored.** Rahdar reads the whole jar's bytecode without loading it.
  - **Refused shapes:** unexpected files; archive tricks such as duplicate or escaping entries,
    oversized entries and extreme compression ratios; and manifest attributes that change how the
    JVM loads code.
  - **Confinement:** classes outside the plugin's own package, and names outside its namespace.
  - **Refused calls:** `System.exit`, starting processes, `@Scheduled`, `@Async`, and database
    changes that run a command or a Java class.
- **Its data is its own.** Each plugin has its own database schema and a pool of 3 connections. It
  may not create anything in Rahdar's schema or reference Rahdar's tables. Activation fails if it
  tries, and the previous version resumes.
- **It uses Rahdar's permissions.** A plugin's API sits behind Rahdar's sign-in, and its
  permissions are granted through roles like any built-in's.
- **Everything is audited.** Every upload, activation, change and removal is in the audit log with
  who, from where, the jar's checksum and the outcome. Each step is also written to Rahdar's log,
  because a plugin shares Rahdar's database role and could, in principle, change the audit table.
- **The kill switch.** `rahdar.plugins.upload.enabled=false` switches installing and
  updating off. Installed plugins keep running, and can still be disabled and removed.

## Capacity

Each active plugin takes up to 3 database connections, next to Rahdar's own 16 (the pool size, `RAHDAR_DB_POOL_SIZE`). Activation is
refused, with the reason, once that would exceed 80% of Postgres' `max_connections`. The Plugins tab
shows the current count.

When a plugin stops, its classes should leave memory. If a stopped version is still in memory a
minute later, the Plugins tab says so and recommends a restart. The compose files cap metaspace at
384 MB (`-XX:MaxMetaspaceSize=384m`), so a plugin that does not unload cleanly fails loudly rather
than growing without limit.

## Configuration

| Property (environment variable) | Default | |
| --- | --- | --- |
| `rahdar.plugins.upload.enabled` (`RAHDAR_PLUGINS_UPLOAD_ENABLED`) | `true` | `false` switches installing and updating off |
| `rahdar.plugins.initial-installers` | — | Who can install while nobody can: usernames or `registration-id:subject` |
| `rahdar.plugins.restart.supervised` (`RAHDAR_PLUGINS_RESTART_SUPERVISED`) | unset: `true` on Kubernetes | Something starts Rahdar again after it exits |
| `rahdar.plugins.trusted-keys` (`RAHDAR_PLUGINS_TRUSTED_KEYS_0_NAME`, `..._0_PEM`) | none | Publisher keys to trust, each a `name` and a `pem`; see [Pin keys by configuration](#pin-keys-by-configuration) |
| `rahdar.plugins.safe-mode` (`RAHDAR_PLUGINS_SAFE_MODE`) | `false` | Start without any plugin |
| `rahdar.plugins.start-timeout-seconds` | `60` | How long a plugin gets to start |
| `rahdar.features.plugins.enabled` | `true` | `false` removes the Plugins tab and its API; installed plugins still run |

## When something goes wrong

A plugin can never stop Rahdar from starting. Rahdar is already serving before any plugin starts,
and each plugin starts on its own, within a time limit.

| What you see | Why, and what to do |
| --- | --- |
| **"This jar cannot be installed"**, with a list | Rahdar would refuse it. Nothing was stored. **Copy report** for the plugin's author. |
| **Failed**, with a reason | It did not start. If an update failed, the previous version kept serving. Retry, upload a fixed version, or uninstall. |
| **Failed: "schema at version X"** | The update changed its database, the new version then failed to start, and the change could not be undone. Upload a fixed version, or restore from backup. |
| **Incompatible** | It does not support this version of Rahdar (its `since`/`until`). Update the plugin, or uninstall it. It becomes active again by itself if Rahdar moves back into its range. |
| **Restart required** | See [What needs a restart](#what-needs-a-restart). |
| **Refused: "another plugin operation is in progress"** | One change at a time, across all plugins. Wait for it to finish. |
| **Refused: connection budget** | Disable another plugin, or raise Postgres' `max_connections`. |
| **A plugin's page says it could not show its screens** | The plugin is running, but its UI failed to load in this browser. The rest of Rahdar is unaffected. Reload, then check the plugin's row. |
| **Safe mode: no plugin is running** | Rahdar stopped uncleanly three times in 15 minutes, so it started without plugins. Or `safe-mode` is set. Fix or remove the plugin that failed, then restart normally. |

## Build a plugin

Start from the template:
[`examples/plugin-template`](https://github.com/sudoitir/rahdar/tree/main/examples/plugin-template).
It is a complete plugin, **Notes**, notes operators leave on subscriptions, with every kind of contribution:

- an entity in its own schema, with a reversible changelog
- an audited service
- an API behind Rahdar's permissions
- an assistant tool
- a setting and a background job
- a metric with a default alert rule
- a page in every cluster, a navigation entry, a panel in every subscription's details, and live updates

```bash
mvn verify
```

That builds the plugin into one jar: descriptor, classes, database changes and UI. Then it checks the
jar **exactly as Rahdar will on upload**, so a refusal shows up in your build, not in front of an
operator.

**What a plugin builds against:**

- **Java.** `io.github.sudoitir:rahdar` from Maven Central, `provided`. Use only the types
  marked `@PluginApi`: anything else can change in any release. Rahdar checks a plugin's code, not
  only its number: every type and member of Rahdar that your classes name must exist. The check runs in
  your build, at upload and before each start, and names what is missing.
- **The API number.** With `"schemaVersion": 2`, `plugin.json` names an `api`, now `1`, instead of a
  `contract`. It is raised only when something keeps its shape and changes its meaning. A plugin with
  `"schemaVersion": 1` and contract 21 keeps running. While a replica of an older release runs, Rahdar
  refuses to install a plugin with the second version.
- **UI.** [`@rahdar/plugin-sdk`](https://www.npmjs.com/package/@rahdar/plugin-sdk)
  from npm. Its Vite preset, `rahdarPlugin({ id })`, builds a Module Federation bundle that takes
  React, Mantine and TanStack from Rahdar, so one bundle is small and matches Rahdar's look.
- **Versions.** Build against the Rahdar and SDK version of the **oldest** Rahdar you support. It
  becomes your `rahdar.since`, and Rahdar refuses the plugin on anything older.

**The rules Rahdar enforces** (the template's README explains each):

- **Its namespace.** One id, lowercase kebab-case with your organisation first (`acme-notes`),
  prefixes everything the plugin adds:
  - its API: `/api/v1/p/<id>` and `/api/v1/clusters/{clusterId}/p/<id>`
  - its routes: `p/<id>/…`
  - its permissions (`<id>:…`), settings (`<id>.…`), live topics and assistant tools
    (`<id_in_snake_case>_…`)
- **Its own package.** Classes live only under its `basePackage`. A library it bundles must be
  shaded and relocated under it.
- **Rahdar runs its threads.** No `@Scheduled`, `@Async` or threads of its own: contribute a
  `ScheduledJob`, and Rahdar runs it and stops it with the plugin. A job's scope says where it runs
  when several Rahdar instances share one database: `INSTALLATION` jobs (pruning, housekeeping,
  anything on shared rows) run on one instance per tick, and `INSTANCE` jobs (flushing a buffer,
  refreshing a cache) run on every instance.
- **Changes are audited.** Audit every change with `AuditService`, like Rahdar's own features do.
- **Its data is its own.** Its tables live in its own schema, with no foreign keys to Rahdar's. Give
  every changeset a rollback, or updates that apply it cannot be rolled back.

### Assistant tools

A plugin's `@McpTool` beans join Rahdar's MCP endpoint while it runs. Declare each one in
`plugin.json`, and **Rahdar checks its permission before your code runs**:

```json
"mcpTools": [
  {
    "name": "acme_notes_list",
    "posture": "read",
    "scope": "cluster",
    "permission": "acme-notes:read",
    "description": "Lists the notes on a subscription.",
    "params": [{ "name": "order", "values": ["newest", "oldest"], "note": "Defaults to newest." }]
  }
]
```

- **`permission`** is one of the plugin's own permissions. It is checked against the API key's
  owner, as it is for every other call.
- **`scope`** is the scope of the permission, and Rahdar refuses a tool whose scope differs.
  **`scope: resource`** checks it on the subscription or destination named by the argument `resourceArg` (a
  required string the tool takes), of the kind `resourceType` (`subscription` or `destination`), on the cluster
  named by the required string `clusterId`. A caller who may not read that subscription or destination is told
  *No such subscription or destination, or this key has no grant on it*, whether or not it exists, and one who
  may read it and may not use it is told which permission is missing.
  **`scope: cluster`** checks it on the cluster named by the tool's `clusterId` argument, which the
  tool must take as a required string. A caller without the grant is told *No such cluster, or this
  key has no grant on it*, exactly as for Rahdar's own tools, so the cluster's existence stays hidden.
  **`scope: global`** checks it globally, and a denial names the permission.
- **`posture`** is `read` or `write`. Annotate a `read` tool
  `@McpTool.McpAnnotations(readOnlyHint = true)`, and a `write` tool not: hosts decide from that
  annotation whether to ask the operator first.
- **`params`** are the accepted values, body shapes and notes your schema leaves out. `rahdar_help`
  shows them, with the permission and scope, to any model that asks.

Rahdar refuses to activate a plugin whose registered tools and declared tools differ, whose
cluster or resource tool takes no `clusterId` (or a resource tool no `resourceArg`), or whose annotations contradict its posture. Check finer rules
(such as a second permission for sensitive fields) inside the tool as usual.

#### Tools that name several clusters

A tool that reads one cluster and acts on another, or counts across many, declares `clusters` instead of
`scope` and `permission`. Each entry names an argument that holds a cluster id, or an array of them, and
the permission needed on each of those clusters:

```json
{
  "name": "acme_notes_copy",
  "posture": "write",
  "clusters": [
    { "arg": "sourceClusterId", "permission": "acme-notes:read" },
    { "arg": "targetClusterId", "permission": "acme-notes:write" }
  ],
  "description": "Copies the notes of one cluster to another."
}
```

- **Every cluster is checked before your code runs**, each with its entry's permission. An entry whose
  permission has scope `resource` also names `resourceArg` and `resourceType`, and the permission is
  checked on that subscription or destination on each of its clusters. A permission with scope `global`
  cannot be an entry's.
- **A denied cluster stays hidden.** When the call names one cluster, the answer is the one a one-cluster
  tool gives. When it names several, the answer is *A cluster, subscription or destination named in the
  call does not exist, or this key has no grant on it*, and does not say which. The audit of refusals
  names it.
- **The arguments are checked.** An entry's argument is a required string or array of strings in the
  tool's schema. A call with an empty array, a value that is not a cluster id, or more than 16 distinct
  clusters is a malformed call (-32602). A tool declares at most four entries.
- `rahdar_help` lists each entry's argument and permission.

### Messages and secrets

A plugin can react to messages, send them and keep credentials without a client, thread or store of
its own. Inject the two beans Rahdar puts into every plugin's context; each is bound to that plugin
and acts only on its own data.

**`PluginMessaging`** registers what the plugin wants delivered, and Rahdar makes it true on every
serving node, after every restart and failover, and undoes it when the registration is removed or
the plugin stops running:

```java
@Component
class Orders implements PluginMessageHandler {

    Orders(PluginMessaging messaging, ...) { ... }

    void watch(UUID clusterId, UUID operatorId) {
        messaging.register(new RegistrationSpec(
                "orders", clusterId, SubscriptionId.of("artemis.queue", "ORDERS.IN"),
                RegistrationMode.TAP, 1, operatorId));
    }

    @Override
    public Disposition onMessage(PluginMessage message) {
        // message.body(), .headers(), .properties(), .deliveryCount()
        return Disposition.ACCEPT;
    }
}
```

- **`TAP`** delivers a copy of every message routed to the subscription. Existing consumers and producers
  are untouched. If the plugin falls behind, the oldest copies are dropped, and
  `registration(key).droppedCopies()` says how many. It needs the acting user to hold
  `message:read` on the subscription, and Rahdar's broker role to be set
  (`rahdar.capture.broker-role`, as for capture).
- **`CONSUME`** makes the plugin one of the subscription's consumers. `ACCEPT` removes the message.
  `REJECT`, an exception, or the plugin stopping first leaves it for redelivery, within the broker's
  `max-delivery-attempts`. `RELEASE` also leaves it on the subscription, but without spending a delivery
  attempt: return it when the message is not the problem (the service your handler calls is down)
  and you are stopping the registration until it recovers. The broker offers a released message
  again at once, so releasing in a loop that keeps receiving only spins. It needs `message:read`
  and `subscription:purge` on the subscription. `MessageRegistration.releasesCounted()` says
  whether the system counts a release as an attempt anyway, as a Kafka share group does; a Kafka
  consumer group counts only rejections, retries them in place, and then writes the record to its
  dead-letter topic.

The subscription is named by its `SubscriptionId`, the shared API's id: `SubscriptionId.of("artemis.queue", "ORDERS.IN")`
for an Artemis queue, `SubscriptionId.of("kafka.group", "billing")` for a Kafka consumer group. An
Artemis queue lives on each serving node, so Rahdar delivers it on every one of them. A Kafka group is
one partitioned log, so Rahdar delivers it once for the whole cluster, from one Rahdar instance: its
`MessageRef.nodeId` is `null` and its registration has one node state, named `whole cluster`. Messages
with one key stay in order within a partition. `TAP` needs the broker to copy traffic, which Kafka
cannot do: register in `CONSUME` mode there, or Rahdar refuses the registration.
- **`send(OutboundMessage)`** sends a body, headers and properties to an address. It needs
  `message:send` on the address. When the connection to the broker is lost after the message left and
  before the broker confirmed it, `send` throws `MessageInDoubtException`: the message may or may not be
  on the broker, and sending it again may deliver it twice. Give messages an id your consumers
  recognise, or look for the message before sending it again.
- **`checkSend(clusterId, address, actingUserId)`** answers why such a send would be refused (a
  reserved address, an unknown cluster, a missing `message:send`) without sending, so a plugin can
  reject a bad target when a user configures it. `send` still checks every message.
- **Every registration acts for a user**, whose rights on the subscription or destination (through a role, a
  team or a share) are checked when it is made and on every pass after
  (`rahdar.plugins.messaging.reconcile-interval`, 10 s by default). If the user loses
  a permission, the registration is `SUSPENDED` and says why. It resumes when the permission
  returns.
- **Concurrency.** A registration's `concurrency` is how many messages the handler gets at once on
  each serving node: 1 to 32 for `CONSUME`, exactly 1 for `TAP`. Rahdar runs the registration as one
  OpenBroker processor per node with that many lanes, each its own consumer. Any other value is refused,
  with the reason.
- **Flow control.** A `CONSUME` registration's lanes read nothing ahead and hold one unsettled message
  each: the broker hands a lane its next message only once the last one is settled. At most `concurrency` messages per node are delivered and unsettled, the rest stay on the
  subscription for any other consumer, and a slow handler is simply handed fewer messages. Nothing
  buffers in Rahdar or in the plugin.
- **Order.** With a concurrency above 1, messages are handled in parallel, so their order is not
  kept, except within a message group. Producers that set the same `JMSXGroupID` (`_AMQ_GROUP_ID`
  in Core) on related messages get them handled one at a time, in order, on each node: the broker
  hands every group to one consumer. For an order across a broker cluster's nodes, configure the
  broker's grouping handler. A concurrency of 1 keeps the subscription's order on each node.
- **Threads.** Rahdar calls the handler on a virtual thread of its own for each unit of the
  registration's `concurrency` on each node. A handler that blocks holds only that thread and its
  own consumer, never a thread message capture or an operator's session needs. Keep it bounded all
  the same: a blocked handler takes no further message on its lane. A handler may unregister its own
  registration; the stop does not wait for the handler that asked for it.
- **A lost connection.** When the connection to a node is lost, Rahdar reconnects on its own, to the
  node or to the member of its HA pair now serving it, and delivery goes on. A message the handler had
  not settled when the connection was lost is delivered again, so handlers may see a message twice.
  Diagnostics shows each consumer's link, its state and the node serving it.
- Subscriptions under Rahdar's own prefixes and the broker's management addresses are refused.

**`PluginSecrets`** stores named values encrypted with Rahdar's secret key: `put`, `get`, `delete`
and `list` (names and dates only). No Rahdar interface returns a value, and a plugin should keep it
that way: accept secrets, never echo them. Purging the plugin deletes them.

### Metrics and alerts

A plugin publishes numbers an operator watches through Rahdar's own metrics: the time series, its
charts, Prometheus and the alert rules. Nothing parallel is needed on either side.

**Declare** each metric in `plugin.json`, with the permission that reads its series:

```json
"metrics": [
  { "name": "acme-notes:notes", "description": "Notes per subscription.", "unit": "count",
    "subject": "subscription", "permission": "acme-notes:read" }
],
"alertRules": [
  { "key": "many-notes", "name": "Many notes on a subscription", "metric": "acme-notes:notes",
    "comparator": "GT", "threshold": 50, "forSeconds": 0, "severity": "INFO" }
]
```

**Answer for it** with a `PluginMetricSource` bean, which returns the current value per subject:

```java
@Component
class NoteCounts implements PluginMetricSource {
    public String metric() { return "acme-notes:notes"; }
    public Map<String, Double> sample(UUID clusterId) { return counts.perQueue(clusterId); }
}
```

- **When.** Rahdar asks on every tier-B scrape of a cluster (every 15 s by default). A call that
  throws or takes longer than two seconds is skipped for that scrape, so answer from what the
  plugin already holds rather than from a slow query.
- **Where it goes.**
  - The values are stored with the subscription metrics and share their retention.
  - Prometheus shows them as `rahdar_plugin_metric{plugin, metric, cluster, subject}`.
  - Each value is per Rahdar instance.
- **Rules.** Threshold rules can watch the metric, with Rahdar's comparators, durations,
  severities and channels. A scope's `subjectPattern` narrows a rule to some subjects.
  - `alertRules` are created once on every broker cluster, when the plugin first runs and for clusters
    registered later. An operator's edit or deletion is never undone.
  - While the plugin is not running, its rules show "source unavailable" and do not fire.
- **Charts.** `MetricChart` from the SDK draws Rahdar's own chart of one subject:
  `<MetricChart clusterId={id} metric="acme-notes:notes" subject="orders" title="Notes" />`. The
  reader needs the permission the metric declares. `usePluginSeries` returns the same series as
  data.
- A source for a metric `plugin.json` does not declare refuses activation, and a metric read with a
  permission the plugin does not declare refuses the upload.

**Offer updates** by naming an `updateUrl` (https) in `plugin.json` that answers:

```json
{ "version": "1.5.0", "url": "https://acme.example/acme-notes-1.5.0.jar", "sha256": "…", "changeNotes": "…" }
```

Rahdar asks only when an installer chooses **Check for updates**. It downloads the jar without
following redirects, and refuses it unless it hashes to that `sha256`.

### Licensing

A plugin that needs a license says so in `plugin.json`, and Rahdar stores the file an administrator uploads
and shows the plugin's verdict. Rahdar never reads the file and knows no license scheme: reading it,
checking it and deciding what an invalid one means are the plugin's.

```json
"requiresLicense": true
```

Inject **`PluginLicense`**, which Rahdar binds to the plugin like `PluginSecrets`:

```java
@Component
class Licensing {

    private final PluginLicense license;

    Licensing(PluginLicense license) { this.license = license; }

    /** Runs when the file is uploaded, replaced or removed, on every Rahdar instance. */
    @EventListener
    void onChanged(PluginLicenseChanged changed) {
        if (!changed.pluginId().equals("acme-notes")) {
            return;
        }
        license.file().ifPresentOrElse(
                file -> license.report(file.sha256(), judge(file.content())),
                () -> { /* no license: act as your own rules say */ });
    }
}
```

- **`file()`** is the plugin's own stored file: its `content()`, its `sha256()` and when it was
  uploaded. It is empty when there is none. A plugin can read only its own file.
- **`report(sha256, verdict)`** says what the plugin made of that file: a status (`VALID`, `EXPIRED`,
  `OVER_LIMIT` or `INVALID`), when it ends, who it was issued to, and a short detail for the administrator
  (such as why a file is invalid). The licensee is cut at 200 characters and the detail at 500. Rahdar ignores a
  report whose `sha256` is not the stored file's, so a late report never marks a replaced file valid. Never put the file's content in the
  detail.
- **`PluginLicenseChanged`** reaches the plugin on every Rahdar instance when its file is uploaded,
  replaced or removed. Every plugin receives it, so compare `pluginId()` with your own. Check your
  license when the plugin starts and on a timer as well: an expiry is a moment, not an event.
- Rahdar shows `Not checked yet` until the plugin reports, and its health degrades after five minutes, so
  report every file you are given, including one you reject.
- **`RahdarInfo.brokerInstances()`** is the number of broker nodes registered in the installation, a count
  with no names, for a license that is sized by it.
- Rahdar is not affected by a plugin's verdict, and a listener that throws is logged and isolated.
  Keep a license check cheap and never block on it.

### Sign-in providers

A plugin can offer a username-and-password sign-in, for a corporate directory for example. It answers
**who the credentials belong to**; everything else on the sign-in path stays Rahdar's: the login
throttle, the account lockout, second factors, the session, the audit trail and the group mappings.

**Declare** each provider in `plugin.json`, with the label the login screen shows:

```json
"identityProviders": [
  { "id": "acme-notes:corp", "label": "Corporate directory" }
]
```

**Answer for it** with one `PluginCredentialProvider` bean per declared id:

```java
@Component
class CorporateDirectory implements PluginCredentialProvider {
    public String id() { return "acme-notes:corp"; }

    public Optional<VerifiedIdentity> authenticate(String username, String password) {
        return directory.bind(username, password)
                .map(u -> new VerifiedIdentity(u.uid(), u.login(), u.mail(), u.groups()));
    }

    // Optional: which of these users has the directory lost? Called about every five minutes.
    public Set<String> noLongerValid(Set<String> subjects) { return directory.missing(subjects); }
}
```

- **What Rahdar does with the answer.** An account is keyed by the provider id and `subject`, so it
  must not change for a user. The first sign-in creates the account with `username`; a name another
  account already has is stored as `name@<provider id>`, and the provider is still asked about plain
  `name`. Grants come only from **Group mappings** on the provider's groups (or its default role): a
  provider cannot hand back a user id or grants, and a user matching no mapping is refused.
- **A wrong password is an empty answer.** It is answered, throttled and counted toward the lockout
  exactly like a wrong local password. A throw, an answer that is not valid (a blank subject or
  username, a field over 255 characters, more than 1,000 groups) or no answer within 5 seconds is
  treated the same, and `/actuator/health/rahdar` reports **DEGRADED**, naming the provider and the reason,
  until a call succeeds. Local sign-in never waits on a plugin.
- **Only a verified plugin may sign users in.** A plugin that declares a provider is installed only
  when a trusted key signed it, even with **Allow unverified plugins** on. Installing it, or updating
  it to add a provider, needs a confirmation (`signin-added`) and the review says the plugin will
  receive the passwords users type. If its key is later removed, the plugin keeps running but its
  providers stop signing anyone in at once.
- **Revoking access.** When the provider implements `noLongerValid`, Rahdar asks it about the enabled
  accounts of the provider and, for every subject it returns, ends the user's sessions, revokes their
  API tokens and trusted devices and audits `IDENTITY_REVOKED`. The account stays enabled, so a user
  restored in the directory signs in again. This pauses while the plugin is stopped, and stopping or
  updating a plugin does not sign anyone out.
- **Second factors.** A role that requires a second factor applies to these users like local ones: they
  enrol at their first sign-in and then give a code after the password. Their password is changed
  where the directory keeps it, not in Rahdar.
- Redirect (OIDC-like) providers, bearer providers and changing Rahdar's throttling, lockout or
  session rules are not available to plugins.

### Approval providers

Rahdar has [approval policies](./approvals.md) of its own, so nobody needs a plugin to require a second person. A plugin
can decide in their place, by rules they cannot express: while it is enabled, Rahdar's policies hold nothing. **Declare** it in `plugin.json`, naming the permission the people who approve
hold, which must be one the plugin declares under `permissions`:

```json
"approvalProvider": { "approverPermission": "acme-notes:approve" }
```

Then expose **one** `ApprovalProvider` bean. A plugin that declares the block without the bean fails
its activation. A plugin may also contribute `GatedOperation` beans for its own operations; each type is
named `<plugin id>:<name>`, and no two operations share a type or a parameters record.

- **Only one provider.** Activating a second plugin that declares `approvalProvider` while another is
  meant to be active is refused (`approval-provider-exists`), naming the first. Disable or uninstall it first.
- **The gate follows what is meant to be active, not what is running.** From the moment the provider is
  being installed, and while it is starting, has failed, needs a restart or is incompatible with this
  Rahdar, gated operations are not run and the caller is told approvals are unavailable. Only disabling
  or uninstalling the provider disarms the gate. Updating or rolling back the provider keeps it armed, and is refused
  (`approval-provider-leaves`) when that version is not a provider.
- **Removal is announced.** Disabling or uninstalling the provider publishes a `PluginStatusChanged`
  event inside the same transaction, so what depended on it is cancelled together with its removal.
- **Its policies can move to Rahdar's own.** Inject `ApprovalHandOver` and call `stage` with every policy, all its versions,
  and what your operation types are called in Rahdar; call it again after each change. They wait, and decide from the moment
  the plugin is disabled. Roles that hold your approver permission get `approval:decide`. `preview` says what would happen,
  and `withdraw` takes it back. `preview` and `stage` also say what is in the way of disabling the plugin, and what roles got
  so far. Call them from a job or a request, never while the plugin starts. What an operator does is under
  [Move from an approval plugin](./approvals.md#move-from-a-plugin).
- **Its notices can move too.** Pass `noticeRoutes` when your plugin tells notification channels about requests: Rahdar goes on
  with it from the moment the plugin is disabled, and drops what the plugin queues after that. What it had not sent yet is
  lost, so do not fall behind. If the plugin is enabled again later, start from the newest event, or it repeats old ones.
- **Disabling a provider that holds something** needs `acceptUnheld=true` when it handed no policy over since it was enabled, because
  Rahdar cannot tell what would run unheld. `GET /api/v1/admin/plugins/{id}/removal` says what follows.
- Rahdar logs `approval-gate` at INFO when it boots and whenever the gate arms or disarms.

**The approver's page.** Rahdar's own Approve and Reject sit on every request's page. A provider that
needs more of the approver, such as its own checks or a second signature, contributes to the
`approval.decision` slot, which renders above them with the request (`heldOperation`) and a `refresh`
to call once the provider changed it. A vote needs a fresh sign-in, and `StepUpPrompt` asks for one
when the plugin's endpoint refused for that reason:

```tsx
import { useMutation } from '@tanstack/react-query';
import { Button, Stack } from '@mantine/core';
import { pluginApi, request, StepUpPrompt, type SlotProps } from '@rahdar/plugin-sdk';

function SecondSignature({ heldOperation, refresh }: SlotProps['approval.decision']) {
  const sign = useMutation({
    mutationFn: () => request(pluginApi(ID, `requests/${heldOperation.operation.id}/sign`), { method: 'POST' }),
    onSuccess: refresh,
  });
  if (!heldOperation.canDecide) return null;
  return (
    <Stack gap="xs">
      <Button onClick={() => sign.mutate()} loading={sign.isPending}>
        Add my signature
      </Button>
      <StepUpPrompt error={sign.error} returnTo={location.pathname} />
    </Stack>
  );
}

// in definePlugin({ … }):
slots: {
  'approval.decision': [{ id: `${ID}.signature`, order: 10, title: 'Second signature', Component: SecondSignature }],
},
```

A mutation anywhere in a plugin's UI can be held too: its error is then an `OperationHeldError`, and
`notify.settle(error, …)` turns it into the "sent for approval" toast with a link to the request
instead of a failure. Queries under `heldOperationsKey` refresh by themselves: the shell holds the
user's own stream open on every page. `useUserStream()` shares that connection and returns its status,
so a view can poll while it is not `live`.

### Audit access

A plugin that works with the audit log declares what it needs in `plugin.json`. Both flags default to
`false`, and no other key is accepted:

```json
"audit": { "receive": true, "retentionHold": true }
```

- `receive`: the plugin is handed every audit event, unfiltered.
- `retentionHold`: the plugin may hold audit records back from retention. While it is disabled, no audit
  record is deleted, because Rahdar cannot ask it. Uninstalling it ends its holds.

The administrator sees each flag in the install review, and a plugin that newly declares one, on install
or in an update, is activated only after they acknowledge `audit-access-added`.

#### Hand the audit records over {#hand-the-audit-records-over}

A plugin that keeps a chain, holds or destinations of its own may provide one `AuditKeeper` bean besides its
`AuditReceiver`. It answers questions and never starts anything:

- `keeping()`, `entries(after, limit)`, `holds()` and `destinations()` are asked again and again while the chain is copied.
  Numbers are dense, and a hash is SHA-256 of the hash before, a line feed and the canonical JSON. What the JSON has
  to contain is in the Javadoc of `AuditKeeper.Entry`; the copy stops at an entry whose number, link or
  hash is wrong. Any other difference from the audit trail is shown to whoever switches, who has to accept it.
- `stop(atMost)` takes the plugin's own locks in one transaction with a time limit, so that every replica stands still, and
  returns how things are. Closing it lets the plugin go on. Its `chain()` is asked again right before the switch and must
  fail once the transaction has ended.
- Inject `AuditHandOver` and ask `handedOver()` after taking the lock of the chain, before adding an entry and before
  sending one. When it says yes, do neither.

Set `rahdar.since` in the manifest to the first Rahdar release with `AuditKeeper`: an older one runs the plugin but
cannot hand anything over.

None of it may depend on a licence. The release that adds it should change nothing in the plugin's schema, so that the
one before can still be activated again.

### Reading metric history

A plugin that wants the history of Rahdar's subscription metrics, or of metrics plugins publish, injects
**`MetricHistory`** and names the user it acts for. The read runs as that user's account as it stands
now, so the cluster check, the permission a plugin metric declares, the retention limit and the
point cap are exactly those of the metrics API:

```java
@Component
class SubscriptionTrend {
    private final ObjectProvider<MetricHistory> history;

    MetricSeriesResponse depth(UUID actingUserId, UUID clusterId, String subscription) {
        MetricHistory metrics = history.getIfAvailable();
        if (metrics == null) return null; // the metrics feature is switched off
        Instant now = Instant.now();
        return metrics.read(actingUserId, clusterId, new MetricQuery(
                List.of("openbroker.backlog"), ResourceRef.subscription(subscription), now.minus(Duration.ofHours(6)), now,
                null, null));
    }
}
```

- **Acting user.** Background work keeps the id of the user who configured it, as message
  registrations do. `readPluginMetric(actingUserId, clusterId, metric, subject, from, to, step)` reads a
  plugin metric, including another plugin's when the user holds the permission it declares.
- **One not-found answer.** A user who is unknown, disabled or without access to the cluster gets the
  same `NotFoundException` as a cluster that does not exist, so a plugin cannot learn which clusters
  exist. A grant removed between two reads turns the second into that answer.
- **Clamped, and says so.** A range older than retention, or a step finer than the data allows, is
  clamped, and the response has `truncated` set to `true`.
- `MetricHistory` is absent when the metrics feature is switched off: inject an `ObjectProvider`.

### Rahdar facts and shared UI

**`RahdarInfo`** (Java) tells a plugin which Rahdar it runs on, for example to head a file it
exports:

- `version()` is the running version, such as `2026.10.1`, and is empty for a development build.
- `clusterName(clusterId)` is the cluster's display name. It is empty when the current caller holds
  no `cluster:read` on that cluster, exactly as for an id that does not exist.
- `brokerInstances()` is how many broker nodes the installation manages, backups included. See Licensing above.
- `clusters()` maps the id of every cluster the current caller holds `cluster:read` on to its
  display name, ordered by name. Use it to let a document name clusters and store their ids. Names
  are not unique, so say so when a name matches more than one.
- `clustersHolding(permission)` maps the id of every cluster on which the current caller holds the
  permission to its display name, ordered by name. Use it for a page or a call about the whole estate,
  so you never filter the cluster list yourself. For a permission with scope `resource` it counts grants
  that reach the whole cluster, not a team's rights on some of its queues, so every cluster it lists may
  be acted on as a whole.

**The SDK's UI components** are the ones Rahdar's own screens use:

- **`CodeEditor`** edits YAML or JSON.
  - It highlights keys, values, comments and punctuation. It folds, matches brackets and searches
    (Ctrl-F).
  - Tab indents. Escape then Tab leaves the editor.
  - Pass `maxHeight` to make it scroll inside itself, or `lineWrapping` to wrap long lines.
  - It validates nothing itself: pass your server's diagnostics by line and column.
- **`DataTable`** is Rahdar's one table. Describe each column once (`id`, a required `header`, an
  `accessor` for its plain value, an optional `cell` renderer, a `kind` and a `priority`) and pass a
  required `label` that names the table and an `empty` state.
  - **Columns size themselves.** There are no pixel widths. A `kind` (`text`, `identifier`, `code`,
    `number`, `time` or `status`) sets a column's bounds and font, and `min`, `max` (in `ch`) and
    `grow` adjust them. When the columns do not fit, the longest values are shortened first, then
    `low` and `high` priority columns are hidden (the Columns control says how many), and an
    `essential` column is never hidden.
  - **Two renderers.** The default is an interactive grid, always virtualised, with one tab stop and
    arrow-key movement, selection, a `rowMenu` and resizable columns. `variant="static"` is a native
    `<table>` for a small read-only set, and becomes the grid above 200 rows.
  - **States and size.** Pass `loading`, and an `ErrorState` as `error`. `height` is `'fill'` or
    `{ maxRows }` to be as tall as its rows, up to that many.
  - **The viewer's choices** (widths, hidden columns, order) are kept when you pass a `storageKey`
    prefixed with your plugin id (`acme-notes.notes`). The URL owns the sort: pass `sort` and
    `onSortChange`.
- **The page parts** are what every Rahdar page is built from.
  - `Page` is the frame, and `PageHeader` is the page's one h1, with a description, meta and
    actions. `Section` is a titled block, plain or as a card, and `Toolbar` is the row of controls
    above a view.
  - `EmptyState` is one of three kinds: `empty` (what the resource is, why there is none, and the
    action that creates one), `filtered` (needs `onClearFilters`) and `unreachable` (needs the
    `nodes`). `ErrorState` reads an `ApiError` and names the cause and the next step. `LoadingState`
    holds the space of what it stands for.
  - `StatusBadge` shows a state in words. `Stat` shows a figure, and `null` reads "Unavailable",
    never 0. `DescriptionList` shows terms and values.
  - `FieldRow` puts fields on one line, such as a name and a value, or a field and the button that
    submits it. Every input box stays on the same line whatever its label, description or message
    holds, and the row wraps when the window is narrow. Use it, not your own flex row, so your
    forms line up with Rahdar's.
  - `Notice` states something the operator should know about the whole page, such as a licence in
    its grace period: a title in words, a tone (`neutral`, `info`, `warning`, `danger`) and the
    text. A `danger` notice is announced as an alert, every other tone as a status. Use it, not
    Mantine's `Alert`, so a plugin's notices read and contrast like Rahdar's.
  - `ConfirmDialog` confirms an action, and a `danger` one is confirmed by pressing and holding its
    button (`HoldToConfirm` is the same control outside a dialog). `notify` shows a toast for the outcomes of an action: pending, succeeded, failed and
    partial.
- **`DiagramView`** draws boxes and arrows, laid out for you, for example the steps of a workflow.
  - It is read-only. Pass `nodes` (`id`, `label`, optional `kind`, `detail`) and `edges`
    (`source`, `target`, optional `label`, and `dashed` for a secondary path).
  - `selectedId` and `onSelect` tie it to a detail pane beside it.
  - Mark a node that has a problem with `state: 'error'` (or `'warning'`) and a `reason`. It
    shows the word and reads the reason out.
  - The diagram is one tab stop: arrow keys move between nodes, and Enter selects one.
  - `height` takes pixels or a CSS length: `'100%'` fills a sized parent, such as a resizable panel.
    Zoom in, zoom out and fit controls sit in its corner.
  - To let people change the structure from the diagram, offer choices and apply them yourself.
    The diagram never changes the nodes:
    - Mark an edge `insertable` and pass `insertChoices` (`value`, `label`, optional `group`) with
      `onInsert(edgeId, value)`. The edge shows a "+", and Insert on the box it leads to offers the
      same choices from the keyboard.
    - Pass `nodeActions(node)` (`id`, `label`, optional `danger` and `disabledReason`) with
      `onNodeAction(nodeId, actionId)`. A box's actions open from its "⋯", a right-click or
      Shift+F10. Give an action that does not apply a `disabledReason` rather than leaving it out.

### Estate pages and the estate stream

A page outside any cluster is listed in the estate sidebar with `estateNav`. It names `'plugins'` or
`'messaging'` as its `group`: an entry under Messaging sits with the estate's own messaging pages, which
suits a page about queues and topics across clusters. Any other heading is moved to Plugins. An
estate entry is still gated by a global permission.

A page can stay live without a connection of its own. Add `estateStreamTopics` to the plugin, a handler per
stream topic the plugin declares in `plugin.json`:

```ts
// in definePlugin({ … }):
estateStreamTopics: {
  [ID]: ({ clusterId, invalidate }) => invalidate([ID, 'estate']),
},
```

- **One stream per tab.** While an estate page is shown, the console opens one stream over the topics of every
  enabled plugin, `GET /api/v1/estate/stream?topics=<csv>`, and closes it on entering a cluster. A frame comes
  from any cluster the viewer may see, and `clusterId` names it. What the viewer may see of a frame is decided
  per cluster when it is sent, as on a cluster's own stream, so a revoked grant applies to the next frame.
- **Your topics only.** The stream carries topics that active plugins declare and none of Rahdar's own. A
  request naming no such topic is refused with 400 and the problem type `stream-topics-unknown`. A user may
  hold five estate streams per replica; a sixth ends the oldest.
- **No replay.** After a gap (the server asked the client to reconnect, the connection dropped, or events were
  lost) the console invalidates every query whose key starts with the plugin's id. Start the key of every
  estate query with `ID`, as `[ID, 'estate']` does, and the page refetches by itself.

### What the browser allows a plugin's UI

A plugin's UI runs in Rahdar's page, under the page's Content-Security-Policy. Beyond keeping scripts,
connections and workers on Rahdar's own origin, the policy has the browser refuse code that turns a
string into markup or script (Trusted Types):

- Assigning a string with markup to `innerHTML`, `outerHTML`, `insertAdjacentHTML` or `document.write`
  throws. Render with React, or build elements with `createElement` and `textContent`. Text without
  any `<` in it is still accepted.
- A script `src`, `new Worker(url)` and `eval` throw. Bundle what you need into your own files.
- An inline event-handler attribute such as `onclick="…"` never runs. Use React's `onClick`.
- `javascript:` addresses are not links. Rahdar's own links to a plugin's vendor, icon and start
  paths go through a check that allows only `http:`, `https:`, `mailto:` and Rahdar's own address.

React, Mantine and the SDK's components work as they are. A library of your own that sets `innerHTML`
(a rich-text editor, a Markdown renderer) is what to check: it stops working here. Pick one that renders
through React, or show the text as text.

### Moving a plugin from contract 20 to 21

Contract 21 gives every cluster one ledger of what it can do (ADR-0258), and a screen shows only what the
connected cluster can do. Rahdar refuses a plugin built for contract 20, so rebuild it and set
`<rahdar.contract>21</rahdar.contract>` in its `pom.xml`:

- **Navigation and slots name a feature, not a system.** `system`, `view` and `resourceClass` on a nav entry
  or a slot contribution are gone; `feature` names the cluster feature the entry needs. An entry without
  `feature` is always listed. A built-in id such as `sql` or `system.kafka` gates on what Rahdar already knows.
- **Capability gates are permission gates.** `CapabilityGate` is `PermissionGate`, `gateFor` is
  `permissionGate`, and `CapabilityReason` is gone. A control the cluster cannot use is not shown; one the
  person may not use stays visible and disabled with its reason. Use `useClusterFeature(clusterId, id)` for the
  first and `RemedyBlock` to show how to turn a feature on.
- **A feature the broker refuses the connection's account** has the state `REFUSED`. It is offered: `visible` is
  true, `refusal` holds a blocked verdict with the reason and a link to the grant, and `featureGate` returns that
  verdict. A plugin that reads `entry.state` itself must handle the value.
- **The cluster API.** `capabilities`, `views` and `versionGates` are gone from a cluster; `features` holds
  every entry with its state, reason and remedy, and `GET /api/v1/clusters/{id}/features` returns the same.
  `GET /api/v1/clusters/{id}/capabilities` is removed.

### Moving a plugin from contract 19 to 20

Contract 20 lets a plugin act on several clusters at once. Rahdar refuses a plugin built for contract 19,
so rebuild it and set `<rahdar.contract>20</rahdar.contract>` in its `pom.xml`:

- **Assistant tools** may declare `clusters` instead of `scope` and `permission` (see *Tools that name
  several clusters*). A tool of one cluster, or a global one, is unchanged.
- **Estate pages** are gated by global permissions only. An `estateNav` entry whose `access` names a
  permission with scope `cluster` or `resource`, or one the installation does not know, is refused, and
  the plugin's screens do not load. Declare a permission with `"scope": "global"` for the page, or name
  one of Rahdar's.
- **New in the Java API:** `RahdarInfo.clustersHolding(permission)` and
  `ClusterAccessGuard.requireClusters` with `ClusterRequirement`.
- **The manifest** lists each permission's `scope` in `permissionCatalogue`.

### Moving a plugin from contract 18 to 19

Contract 19 gives the estate, the level above the clusters, its own sidebar and Settings page. Rahdar
refuses a plugin built for contract 18, so rebuild it and set `<rahdar.contract>19</rahdar.contract>` in its
`pom.xml`:

- **Settings sections.** `settings.sections` is a cluster's Settings only, and receives the cluster's id. A
  section about the whole installation moves to `estate.settings.sections`, which receives no props and
  may not name a `system`. Either is listed under Plugins.
- **Headings.** `SETTINGS_GROUPS` is gone: a cluster's sections are under `CLUSTER_SETTINGS_GROUPS`
  (`cluster`, `plugins`) and the estate's under `ESTATE_SETTINGS_GROUPS` (`rahdar`, `plugins`).
- **The landing page.** The `home.estate` slot is now `estate.dashboard`.
- **Estate pages.** A plugin may list a page under `p/<id>/` in the estate sidebar with `estateNav`
  (`group`, `order`, `label`, `icon`, `path`, and optionally `access` and `Badge`). It is listed under
  Plugins, or under Messaging when it names that heading (see *Estate pages and the estate stream*), and takes
  no keyboard letter:

```ts
estateNav: [{ group: 'plugins', order: 10, label: 'Notes', icon: IconNotes, path: 'p/acme-notes/notes' }],
```

### Moving a plugin from contract 17 to 18

Contract 18 lets a plugin read a Kafka consumer group. Rahdar refuses a plugin built for contract 17, so
rebuild it and set `<rahdar.contract>18</rahdar.contract>` in its `pom.xml`:

- **Messaging.** `RegistrationSpec.source`, `MessageRegistration.source` and `PluginMessage.source` are a
  `SubscriptionId(kind, path)` instead of a `ResourceRef`. Replace `ResourceRef.subscription(queue)` with
  `SubscriptionId.of("artemis.queue", queue)`. `ResourceRef` stays the key of a permission check and
  the target of a send. `MessageRef.nodeId` is `null` for a subscription read for the whole cluster, and
  `MessageRegistration` gained `releasesCounted`.

### Moving a plugin from contract 16 to 17

Contract 17 names what a plugin reads, writes and guards by the role it plays (destination,
subscription, route, channel) instead of by Artemis words. Rahdar refuses a plugin built for contract 16,
so rebuild it and set `<rahdar.contract>17</rahdar.contract>` in its `pom.xml`:

- **Messaging.** `RegistrationSpec.queue` and `MessageRegistration.queue` are `source`, a `ResourceRef`
  naming a subscription. `PluginMessage.queue` is `source` too, and `PluginMessage.nodeId` moved into
  `message`, a `MessageRef(nodeId, position)`. `OutboundMessage.address` is `target`, a `ResourceRef`: a
  destination routes the message, a subscription receives it directly where the system supports that.
  The `address::queue` form is gone.
- **The approval gate.** `Effect.stateKey` is `Effect.etag`.
- **Resource types.** `ResourceKind` is `ResourceType`. In `plugin.json`, `resourceKinds` is
  `resourceTypes` and a tool's `resourceKind` is `resourceType`.
- **Permission ids.** `queue:*` is `subscription:*`, `address:*` is `destination:*` and `divert:write` is
  `route:write`. Update the permissions a manifest or a tool names, and any team pattern.
- **Gate types.** Held operations are typed `subscription.delete`, `destination.delete` and
  `subscription.purge`.
- **TypeScript.** `ActionTargets` is keyed by role, and every target carries the resource's `id`, `kind`
  and `name`. Use `DestinationTarget`, `SubscriptionTarget`, `RouteTarget`, `ChannelTarget` and
  `ResourceRef` in place of `AddressTarget`, `QueueTarget`, `DivertTarget` and `SessionTarget`. The slots
  follow: `subscription.actions`, `subscription.link`, `subscription.detail.panels`,
  `subscriptions.selection`, `destination.actions`, `destination.link`, `route.actions`,
  `channel.actions`, `channel.link` and `routes.tabs`. Live topics are named by role as well:
  `subscriptions` and `channels` replace `queues` and `sessions`.
- **Assistant tools.** Rahdar's own tools were renamed (`queue_lifecycle` is `resource_lifecycle`,
  `divert_lifecycle` is `artemis_divert_lifecycle`, `broker_config` is `artemis_config`) and take
  canonical resource ids such as `artemis.queue/orders`. A plugin's own tool names are its own and do
  not change.

### Moving a plugin from contract 15 to 16

Contract 16 moves Rahdar onto a broker-neutral SDK. Rahdar refuses a plugin built for contract 15, so
rebuild it and set `<rahdar.contract>16</rahdar.contract>` in its `pom.xml`:

- **No broker client.** `BrokerClientFactory` and `BrokerCommands` are no longer part of the plugin API.
  A plugin reaches brokers through the messaging contributions and the services marked `@PluginApi`; it
  never sends management requests of its own.

### Moving a plugin from contract 14 to 15

Contract 15 renames the product to Rahdar. Nothing about how a plugin works changes, but every name it
builds against does, so rebuild it and set `<rahdar.contract>15</rahdar.contract>` in its `pom.xml`:

- **Coordinates.** Depend on `io.github.sudoitir:rahdar` (was `artemis-studio`) and on
  `@rahdar/plugin-sdk` (was `@artemis-studio/plugin-sdk`). The Maven `groupId` is unchanged.
- **Packages.** Every API type moves from `io.github.sudoitir.artemisstudio` to
  `io.github.sudoitir.rahdar`, and types named after the product drop "Studio" for "Rahdar"
  (`StudioPrincipal` is `RahdarPrincipal`). Replace the imports; the members are the same.
- **The manifest.** It moves from `META-INF/artemis-studio/plugin.json` to `META-INF/rahdar/plugin.json`,
  and its `studio` object is now `rahdar` (`"rahdar": { "since": "…" }`). The template's
  `studio.version`, `studio.since`, `studio.contract` and `studio.sdk` properties are `rahdar.version`,
  `rahdar.since`, `rahdar.contract` and `rahdar.sdk`.
- **Configuration and environment.** Keys under `artemis-studio.*` are `rahdar.*`, and variables
  `ARTEMIS_STUDIO_*` are `RAHDAR_*`, including `rahdar.plugins.trusted-keys`.

### Moving a plugin from contract 13 to 14

Contract 14 changes how scheduled jobs are described and run. Rahdar refuses a plugin built for contract 13
with "built for extension contract 13", so rebuild it and set `<rahdar.contract>14</rahdar.contract>` in its
`pom.xml`:

- **A job has a timeout.** `ScheduledJob` gains a `timeout` component. `ScheduledJob.fixedDelay` and
  `ScheduledJob.cron` fill it in (the larger of five minutes and three intervals, or one hour for a cron);
  `withTimeout(...)` sets your own. A run past its timeout is interrupted, so a job must stop when its
  thread is interrupted. A plugin that called the record's constructor directly passes the timeout too.
- **Cron expressions are read in UTC**, not in the server's time zone. Move an hour you chose for local
  time.
- **A run never overlaps itself and an installation-wide run stops when it loses its lock.** A job that
  relied on a second run starting while the first was still busy no longer gets one.
- **`JobStatuses` records runs itself.** Its constructor takes only a `MeterRegistry`, and `instrument(...)`
  is gone: Rahdar's job runner records every run, and `all()` reads the statuses.

### Moving a plugin from contract 12 to 13

Contract 13 changes what an approval provider returns and how a plugin confirms a destructive action.
Rahdar refuses a plugin built for contract 12 with "built for extension contract 12", so rebuild it and set
`<rahdar.contract>13</rahdar.contract>` in its `pom.xml`:

- **The requester's reason is gone.** `GateDecision.Hold` is `Hold(policy, ttl, approverHint)`, with no
  `reasonRequired`; `GateRequest` and `GatePreview` carry no reason; `GateContext.REASON`,
  `REASON_HEADER` and `REASON_ARGUMENT` and `ApprovalReasonRequiredException` are removed, and Rahdar
  ignores the `X-Rahdar-Approval-Reason` header. A policy that needs context for its approvers reads it from
  the operation, its effect and its display rows. An approver still gives a reason when rejecting.
- **A provider can say whether it holds anything.** `ApprovalProvider.enforcing()` defaults to `true`.
  Return `false` while there is no policy (setup mode), so Rahdar does not require two approvers of an
  installation that asks nobody to approve. Inject `ApproverPool` and refuse to start holding while
  `quorate()` is false: a request needs someone other than its requester, so one approver locks the gate.
  While the provider enforces, Rahdar refuses an access change that would take the approvers below
  two (`approver-quorum`, HTTP 409).
- **Destructive confirmations are held, not typed.** `ConfirmByTyping` and `ConfirmDialog`'s `typedName` are
  gone from the SDK. A `ConfirmDialog` with `tone="danger"` is confirmed by pressing and holding its button,
  and `HoldToConfirm` is exported for a confirmation outside a dialog. Name the action and its count in the
  label (`Delete 37 subscriptions`). A UI test holds the button (mouse down, wait the hold, mouse up) instead of
  typing a name.
- **Administration and Settings are links, not tabs.** A section is `role="link"` with
  `aria-current="page"` in a navigation named after the page, and its content is a group named by the
  section; a test that found `role="tab"` finds a link.

### Moving a plugin from contract 11 to 12

Contract 12 adds the approval gate's types (`io.github.sudoitir.rahdar.kernel.gate`): what a
gated operation declares, and the `ApprovalProvider` interface a plugin can implement to decide which
operations need a second person's approval. Rahdar refuses a plugin built for contract 11 with "built for
extension contract 11", so rebuild it and set `<rahdar.contract>12</rahdar.contract>` in its `pom.xml`.

The Administration page now lists its tabs in a vertical navigation under four headings, so a plugin
that adds an Administration tab (`admin.tabs`) names the one it belongs under in `group`:

| `group` | For |
| --- | --- |
| `access` | who can sign in and what they may do |
| `installation` | what is installed and where it runs |
| `governance` | the rules data and changes follow |
| `support` | what helps when something is wrong |

```ts
slots: {
  'admin.tabs': [{ id: 'acme-notes.policy', order: 60, title: 'Note policy', group: 'governance', Component: NotePolicy }],
},
```

The SDK exports the headings as `ADMIN_GROUPS`, and its typings require `group`. Rahdar refuses a plugin
whose Administration tab names no group, or one not in the list, with "names no administration group".
Nothing else in an existing plugin has to change.

### Moving a plugin from contract 10 to 11

Contract 11 lets a plugin decide, filter and guard permissions on one queue or address, and lets its
assistant tools and scheduled work follow. Rahdar refuses a plugin built for contract 10 with "built for
extension contract 10", so rebuild it and set `<rahdar.contract>11</rahdar.contract>` in its `pom.xml`:

- An assistant tool's `scope` must be the scope of its permission (`resource`, `cluster` or `global`),
  and a `resource` tool names `resourceArg`, the string argument that holds the queue or address, and
  `resourceType`. A tool whose scope differs from its permission's, or a resource tool without them, is
  refused when the plugin is activated.
- A permission you check against a queue or address should be `resource`, and be checked with
  `ClusterAccessGuard.requireResource` rather than `@PreAuthorize("@perm.can(#clusterId, …)")`, which
  asks about the cluster as a whole and is never satisfied by a team.
- A message registration (`RegistrationSpec`) is checked on its queue and a send on its address, for the
  acting user, not on the cluster.
- Scheduled work that acts for a user is published as `OwnerWork`, naming the permissions and resources
  it needs. Rahdar refuses the publish naming each missing one, checks again before every run, and
  suspends the work with the reason when the owner loses one.
- In the UI, `useCan().can(permission, { clusterId, type, name })` answers for one subscription or destination, and
  adding the row's `allowedActions` answers with no request.

### Moving a plugin from contract 9 to 10

Contract 10 makes permissions resource-scoped. Rahdar refuses a plugin built for contract 9, so
rebuild it against the new API and set `<rahdar.contract>10</rahdar.contract>` in its `pom.xml`:

- In `plugin.json`, each permission declares `scope` (`global`, `cluster` or `resource`) in place of
  `globalOnly`; a `resource` permission also lists `resourceTypes` (`subscription`, `destination`). A manifest
  that still says `globalOnly` is refused at install.
- `PermissionResolver`'s constructor changed (a plugin receives it as a bean and never builds it),
  and `RahdarPrincipal.grants()` is gone: ask `PermissionResolver.can(...)` instead of reading
  grants. A check on one queue or address passes a `ResourceRef`.
- A plugin's UI runs under Trusted Types: see [what the browser allows a plugin's UI](#what-the-browser-allows-a-plugin-s-ui).

### Moving a plugin from contract 8 to 9

Contract 9 replaces `VirtualTable` with the parts above. Rahdar refuses a plugin built for contract
8 with "built for extension contract 8", so rebuild it against the new SDK and set
`<rahdar.contract>9</rahdar.contract>` in its `pom.xml`:

- `VirtualTable` becomes `DataTable`, and `GridColumn` becomes `Column`.
- A column's `width` is gone. Choose its `kind` and `priority`, and `min` and `max` where the
  defaults do not suit. Every column needs a `kind` and a `priority`.
- `compact` becomes `height={{ maxRows }}`.
- `emptyLabel` becomes `empty={<EmptyState … />}`.
- `label` is required.
- The widths a viewer had stored are not read: they reset once.
- The `pine` colour is gone. Use the theme's primary colour.
- Replace a plugin's own headings, empty states and red alerts with `PageHeader`, `Section`,
  `EmptyState` and `ErrorState`.
- `notify` is no longer Mantine's `notifications`: call its `succeeded`, `failed`, `pending` and
  `partial` instead of `show`.

## Permissions on queues and addresses

A permission declared `"scope": "resource"` acts on one queue or address, so it is held through a
role granted at global, environment or cluster scope, through a team role on the team that owns the
name, or through a share. Check it the way Rahdar does, so your answers are exactly Rahdar's:

- **`ClusterAccessGuard.requireResource(clusterId, ResourceRef.queue(name), "acme-notes:read")`**
  guards one operation. A caller who may not read the queue gets the not-found a missing one gets
  (a `NotFoundException`, HTTP 404), and one who may read it and may not do this is refused naming the
  permission and the queue (HTTP 403, problem `resource-forbidden`). `requireAll` checks several
  resources before anything is done.
- **`ClusterAccessGuard.requireClusters(List.of(ClusterRequirement.onCluster(source, "acme-notes:read"),
  ClusterRequirement.on(target, ResourceRef.address("billing.in"), "message:send")))`** guards an
  operation that names several clusters, such as a call on your estate path `/api/v1/p/<id>/…`. Every
  cluster, queue and address is checked for visibility first, and a hidden one is not found. When the
  operation names several clusters, the not-found does not say which. Only then is a readable resource
  without its permission refused, naming both. Assistant tools that declare `clusters` go through the same
  check.
- **`PermissionResolver.can(clusterId, ResourceRef, action)`** answers for the current user, and
  `can(principal, clusterId, ResourceRef, action)` for another, such as the owner of work that runs later.
- **`PermissionResolver.filter(clusterId, ResourceType.QUEUE)`** returns a `ResourceFilter` for a list: call
  `readable(name)` for each row, and `allowedActions(name)` for the actions the caller holds on it, yours
  included. Filter before you sort, page and count, so a total never counts what the caller cannot see.
  `everything()` is true for a caller who reads the whole cluster, so they pay nothing for it.

In the UI, `useCan().can('acme-notes:write', { clusterId, type: 'subscription', name })` answers for one
subscription or destination, and `allowedActions` on a row you already fetched answers with no request:
`can('acme-notes:write', { clusterId, type: 'subscription', name, allowedActions: row.allowedActions })`.
`can(permission, clusterId)` is about the cluster as a whole, which a team's rights never reach.

### Work that runs later as its owner

Inject **`OwnerWork`** for a schedule, a rule or a sync that runs after the request that created it,
as a user. Declare what the work needs when you publish it, and ask before each run:

```java
work.publish("forward-orders", ownerId, List.of(
        WorkNeed.on(clusterId, ResourceRef.queue("orders.in"), "message:move"),
        WorkNeed.on(clusterId, ResourceRef.address("billing.in"), "message:send")));

// on every run
if (work.beforeRun("forward-orders").runnable()) {
    // ... do the work
}
```

- `publish` is refused, with every need the owner lacks named (`message:send on address billing.in of
  cluster …`), and nothing is stored.
- `beforeRun` checks the needs against the owner's account as it stands now. When they have lost one,
  the work is **suspended** with the reason, which is kept and audited. It stays suspended when the
  rights return, until someone calls `enable`, which is refused while a need is still missing. A
  plugin offers that as an Enable button.
- `status`, `all` and `withdraw` read and remove the plugin's own work. Purging the plugin removes it.
- Work that reads one cluster and acts on another lists a need on each. Losing a right on either cluster
  suspends the work, and the reason names that cluster.

## How it works

Each plugin runs in its own Spring context, with its own class loader, schema and connection pool.
One gateway routes its API, and Rahdar's registries take and drop its contributions at runtime. Its
UI is a Module Federation bundle loaded when Rahdar starts. The design and its trade-offs are in
[ADR-0099](/reference/adr/0099-runtime-plugins-are-child-contexts-installed-from-the-ui) (the
runtime), [ADR-0100](/reference/adr/0100-plugin-uis-are-module-federation-remotes) (the UI),
[ADR-0101](/reference/adr/0101-each-plugin-owns-a-schema-pool-and-entity-manager) (the data),
[ADR-0102](/reference/adr/0102-the-plugin-api-is-published-to-central-and-npm) (the API),
[ADR-0103](/reference/adr/0103-plugin-installer-tier-and-step-up-reauthentication) (who can install),
[ADR-0104](/reference/adr/0104-studio-restarts-itself-for-plugins-when-supervised) (restarts),
[ADR-0111](/reference/adr/0111-plugin-scoped-beans-and-plugin-messaging) (messages and secrets)
[ADR-0112](/reference/adr/0112-plugin-consumers-set-their-concurrency-on-a-thread-pool-of-their-own)
(consumer concurrency) and
[ADR-0153](/reference/adr/0153-plugins-declare-licenses-studio-stores-them-plugins-judge-them) (licenses).

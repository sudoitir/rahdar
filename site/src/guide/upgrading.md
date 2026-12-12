---
title: Upgrading
seoTitle: "Upgrade Rahdar to a new release | Rahdar"
description: Read what changed, back up, then move a compose, high-availability or jar install to a newer Rahdar release.
---

# Upgrading {#upgrading}

A new release is a new image tag and a new jar. Rahdar upgrades its database in place when it starts, so an
upgrade is: read what changed, back up, start the new version.

Admins see a newer release in the console's top bar and under Administration → **Updates**. The check runs in
their browser, not on the server (see [How the update check works](#how-the-update-check-works)).

## 1. Read what changed {#read-what-changed}

<UpgradeRelease show="summary" />

Open the [release notes](https://github.com/sudoitir/rahdar/releases) of **every** release between yours and the
one you move to, not only the newest. Breaking changes are listed first, under **Breaking**, with the step each one
asks of you. CalVer says nothing about compatibility, so this block is the only warning you get. The console's
update notice counts the releases you would skip that have one.

Plugins: a release that changes the plugin contract says so in its notes. Check that each plugin you run supports
the new release (Administration → **Plugins** shows a plugin that does not) before you upgrade.

## 2. Back up the database {#back-up-the-database}

The schema is migrated forward on startup and is not rolled back for you. Take a dump first:

```bash
docker compose -f deploy/compose/compose.prod.yaml --env-file .env exec postgres \
  pg_dump -U rahdar -Fc rahdar > rahdar-$(date +%Y%m%d).dump
```

On an [external PostgreSQL](/reference/external-database), use your usual backup.

## 3. Upgrade {#upgrade}

### One replica (compose) {#one-replica}

Pin the exact version you move to in `.env`, then pull and start it:

<UpgradeRelease show="compose" />

Always pin a CalVer tag, never `:latest`: with `:latest`, an install moves whenever its image is pulled again, to
a release whose notes nobody read, and two replicas restarted at different times can run different releases.

### High availability {#high-availability}

Replace the replicas one at a time. The previous release keeps working on the upgraded schema while you do, so
nothing stops answering:

<UpgradeRelease show="ha" />

The first replica to start migrates the schema; the others wait for it. See
[High availability](./high-availability.md#shutting-down-and-rolling-restarts) for how a replica drains.

### The jar {#the-jar}

Download the jar of the new release and its `.sha256` from the
[GitHub release](https://github.com/sudoitir/rahdar/releases), check it (or
[verify its attestation](./verify-releases.md)), stop the old process, and start the new jar with the same
configuration.

## 4. Check {#check}

Sign in and open Administration → **Updates**: it names the running version. Settings → **Rahdar health** shows
every replica and its jobs.

## Database upgrades {#database-upgrades}

From 2026.12.4 on, every release upgrades a database created by any release since 2026.12.4 in place, and is safe
for a rolling upgrade. An install on 2026.12.3 or older starts with an empty database when it moves to a later
release.

## How the update check works {#how-the-update-check-works}

- Only users who may change settings see it.
- Once a day, their **browser** reads `rahdar.dev/releases.json`, the release list this site publishes after every
  release. The Rahdar server never contacts it, so an installation with no internet access still shows the notice to
  admins whose browser has it.
- When the list cannot be read, a muted chip says so, with the cause, **Try again** and **Hide for 7 days**. It
  asks again after a day, not on every page.
- **How to upgrade** opens this page with the running and the newest version, so the steps above name them.
- Nightly and local builds are not checked.
- **Skip this version** hides the notice in that browser until a newer release appears.
- To turn it off for everyone, open Settings → **Settings** and switch off *Check for new releases*, under Updates.

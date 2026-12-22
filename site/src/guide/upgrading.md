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

### With approvals {#approvals}

A release from before [approval policies](./approvals.md) does not know them. While one of its instances runs, it runs what it is asked to
without approval, and it cancels open requests. So:

- **Finish the upgrade before you turn approvals on.** Rahdar refuses the first policy until no such instance runs.
- **Do not start such a release again afterwards.** If you have to go back to one and still have your approval plugin, enable the plugin
  first. Without a plugin, nothing is held there.

### The jar {#the-jar}

Download the jar of the new release and its `.sha256` from the
[GitHub release](https://github.com/sudoitir/rahdar/releases), check it (or
[verify its attestation](./verify-releases.md)), stop the old process, and start the new jar with the same
configuration.

## 4. Check {#check}

Sign in and open Administration → **Updates**: it names the running version. Settings → **Rahdar health** shows
every replica and its jobs.

## Move the bundled PostgreSQL from 18 to 19 {#postgresql-19}

New installs run PostgreSQL 19. An older install stays on 18, which PostgreSQL supports until November 2030, until you
move it. Rahdar works the same on both, so there is no hurry.

First take the current `compose.prod.yaml` or `compose.ha.yaml` from the repository, then:

```bash
curl -fsSLO https://raw.githubusercontent.com/sudoitir/rahdar/main/scripts/postgres-upgrade.sh
bash postgres-upgrade.sh deploy/compose/compose.prod.yaml .env
```

From a clone, `just postgres-upgrade` does the same for the HA stack and `just postgres-upgrade-single` for one replica.

Rahdar is stopped while the script writes a dump, restores it into 19 and compares every table. If anything fails, it
puts 18 back and starts Rahdar again. If the machine itself goes down half way, run the script with `--rollback`. It needs
free space of one and a half times the database.

To return to 18, without what was stored in the meantime:

```bash
bash postgres-upgrade.sh --rollback deploy/compose/compose.prod.yaml .env
```

The old database and the dump are kept, and each holds everything Rahdar stored. Once you are sure of the upgrade,
delete the dump (`rahdar-postgres-18-*.dump` beside your `.env`) and free the space of the old database. The volume is
`rahdar_pgdata` with one replica and `rahdar-ha_pgdata` with high availability:

```bash
docker run --rm -v rahdar_pgdata:/data --entrypoint sh postgres:19 -c \
  'test -s /data/18/docker/COMPARED && rm -rf /data/18/docker.before-19'
```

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

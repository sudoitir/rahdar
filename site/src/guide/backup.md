---
title: Backup and restore
seoTitle: "Back up and restore Rahdar | Rahdar"
description: What to keep, one command to back Rahdar up, one to restore it into an empty stack, and what to do when the key is lost.
---

# Backup and restore {#backup-and-restore}

Everything Rahdar stores is in PostgreSQL, the plugins and their data included. A backup is two things, kept apart:

- **the database**, in one file;
- **the key** that seals its secrets: `SECRET_KEY` in `.env`, or what your [key provider](./configuration.md#secrets-and-key-rotation) holds.

Without the key, the file brings back everything except broker passwords and the other secrets, among them the originals of masked messages.

## Back up {#back-up}

```bash
scripts/backup.sh deploy/compose/compose.prod.yaml .env
```

Rahdar keeps running. The script writes `rahdar-<date>-<time>.dump`, readable only by you, and checks that it is complete.
For the high-availability stack, name `compose.ha.yaml`.

On your own PostgreSQL, or on [Kubernetes](./kubernetes.md), use what you back up your other databases with, or:

```bash
pg_dump -h <host> -U rahdar -Fc rahdar > rahdar.dump
```

## Restore {#restore}

Stop the Rahdar the backup came from, if it still runs: two of them send every alert twice. Then, with the `SECRET_KEY` of
the backup in `.env`:

```bash
scripts/restore.sh deploy/compose/compose.prod.yaml .env rahdar-20270101-030000.dump
```

It refuses a stack that holds data, restores all or nothing, starts Rahdar and says what came back. The Rahdar version must be
the one of the backup or a newer one, and so must the PostgreSQL version.

On your own PostgreSQL, restore into an empty database and start Rahdar on it:

```bash
pg_restore -h <host> -U rahdar -d rahdar --single-transaction --exit-on-error rahdar.dump
```

CI rehearses this on every change to the image: it removes an install with its volume, restores it, signs in with the same
account and reads a broker with the password from the backup.

## The wrong key {#the-wrong-key}

Rahdar does not start with a key that opens none of the stored secrets, broker passwords among them. Its log says so:

```text
Key version 1 of secret provider 'env' is not the key that the stored secrets were sealed with
```

Set the right key and start it again. Nothing was changed.

### The key is lost {#the-key-is-lost}

The secrets cannot be recovered. What is not sealed can, such as clusters, accounts, teams, alert rules and the audit trail:

1. Make a new key and give it the version the database uses, which is 1 unless the key was ever rotated:
   `SECRET_KEY=1=<new key>`. With another number, the log says which one is missing. Set `SECRETS_START_WITHOUT_STORED=true` in `.env` (the variable `RAHDAR_SECRETS_START_WITHOUT_STORED` outside Compose) and
   start Rahdar.
2. Authenticator apps and recovery codes were sealed with the same key, so nobody gets past the second step. Remove them;
   passwords and passkeys stay, and Rahdar asks each person to set an app up again:

   ```bash
   docker compose -f deploy/compose/compose.prod.yaml --env-file .env exec postgres psql -U rahdar -d rahdar -c \
     'DELETE FROM local_totp; DELETE FROM local_totp_pending; DELETE FROM local_recovery_code; DELETE FROM local_recovery_key'
   ```

3. Sign in, and enter the password of every cluster again, and the secrets of schema registries, Kafka Connect, notification
   channels, audit destinations and plugins. Ask again for what was waiting for approval.
4. Remove the variable and start Rahdar again.

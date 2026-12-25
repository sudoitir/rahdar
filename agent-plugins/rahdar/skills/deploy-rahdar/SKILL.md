---
name: deploy-rahdar
description: Installs Rahdar, the open-source console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis, or starts a trial with sample brokers. Asks a few short questions, then runs it with Docker or Helm, on a new or an existing PostgreSQL, and checks that it answers. Use when somebody wants to try, install, deploy, host or upgrade Rahdar.
---

# Deploy Rahdar

You are helping a person get Rahdar running. Ask what you need, run the commands yourself, and finish with a page they can
sign in to. Rahdar connects to brokers that already run. It never starts, stops or hosts them.

Read this file whole before you begin. If your tool gave you a summary, get the text itself:
`curl -fsSL https://rahdar.dev/deploy/SKILL.md`. Use its commands as they are and do not fill gaps from memory: if something is not
here, look it up in the [guides](#for-experts).

Keep this list and tick it off as you go:

```
- [ ] Asked: purpose, and the machine or cluster Rahdar will run on
- [ ] Looked at what that machine or cluster has
- [ ] Asked: database, address
- [ ] Showed the plan and got a yes
- [ ] Installed, with an exact version
- [ ] Checked that it answers
- [ ] The person signed in and has the secret key safe
- [ ] Went through the practices for production, or it is a trial
```

## How to work

- **Ask one question at a time**, with the choices below. Use your question tool if you have one. Skip what the person already
  told you or what you can check yourself.
- **Recommend one choice in every question.** Put it first, mark it "(recommended)" and give the reason in a few words, from what you
  saw: "recommended: this server has Docker and no Kubernetes". The tables say when each one fits. When it depends on something
  only the person knows, say what decides it, such as "if your team already runs PostgreSQL, use that", and do not guess.
- **You and Rahdar may be on different machines.** Below, "the host" is the machine Rahdar runs on. Checks, files, secrets and
  commands belong there, and `localhost` means the host. See [Another machine](#another-machine).
- **Look before you ask**, on the host once you know it: `docker version`, `docker compose version`, `kubectl config current-context`, `helm version`,
  free memory and disk (4 GB for an install), and whether the port is free. Run each check on its own, so that one missing tool does not hide the rest. Offer only what can work here, and say what is missing.
- **Change nothing before a yes.** Until then only look: no file, no folder, no image pull. When the questions are answered, show the
  plan in a few lines (the version, what starts, where, which files) and wait for a yes, also when the person gave every answer at once. Name the Kubernetes context and namespace every time.
- **Secrets never pass through the chat.** Generate them straight into a file only the person can read. When you need a
  password that exists already, name the file and the line, and let the person fill it in. Do not print, repeat or summarise a
  secret, and do not read those files back. **The first administrator password is one of them**: never run the command that shows it.
- **Never replace or delete** a file, a volume, a namespace, a Secret or a database you did not make in this conversation. If one
  is in the way, stop and ask. An existing `.env` holds the key to an existing install: keep it.
- **If a command fails**, read its output, fix the cause, and say what it was. Do not try random variations.

## Question 1: what is it for?

| Answer | Recommend it when | Go to |
| --- | --- | --- |
| Look around with sample brokers | They have not seen Rahdar yet, or did not say | [Try it](#try-it) |
| Install it for our own brokers | They named brokers, a server, a cluster or a team | Question 2 |
| Upgrade an install we have | Rahdar runs already | [Upgrade](#upgrade) |
| Give me the documentation | Never; offer it last | [For experts](#for-experts) |

## Question 2: where should it run?

| Answer | Recommend it when | Needs |
| --- | --- | --- |
| Docker on another machine, such as a server | Your machine is a laptop or a sandbox, and they have a server | SSH, 2 CPUs and 2 GB for Rahdar, the same for a new PostgreSQL. Read [Another machine](#another-machine) |
| Docker on this machine | You already run on the server, or it is for one person | The same, without SSH |
| Kubernetes with Helm | Their other services run on Kubernetes, or Rahdar must stay up during upgrades | A PostgreSQL that exists |

Ask this even when Docker is here: your machine is often a laptop, a container or a cloud sandbox that will not stay up. Recommend
the place that stays up and reaches the brokers. For a trial, this machine is fine unless Docker is missing or the person cannot
open its `localhost`.

Two replicas on Docker, behind a load balancer: <https://rahdar.dev/guide/high-availability>.

### Another machine

- **With SSH**: check it with `ssh -o BatchMode=yes HOST 'hostname; docker version; docker compose version'` and tell the person the host
  name that answered. Run each block below there, whole, with `ssh HOST 'bash -s' <<'BLOCK'` before it and `BLOCK` after it. The quotes
  keep `$` for the host, so secrets are made there and never come here. Do not use a remote Docker context for the Compose install:
  it mounts files from the host's own disk.
- **Without SSH, or when it asks for a password**: do not ask for the password. Write the commands into one script without secrets in
  it, let the person run it there, and go on from the output they paste. Tell them which output not to paste.
- **To open it before there is an address**: the port answers only on the host. The person runs
  `ssh -N -L 8080:127.0.0.1:8080 HOST` on their own machine and opens <http://localhost:8080>. Do not publish the port instead.
- **The host needs a way out** to Docker Hub, `rahdar.dev` and `raw.githubusercontent.com`, and a way to every broker. Test a broker's
  port from the host, not from here.

If `docker context show` names anything but `default` or Docker Desktop, or `DOCKER_HOST` is set, Docker already works on another machine.
Say which, and ask.

## Question 3: which database?

| Answer | Recommend it when | What it means |
| --- | --- | --- |
| Our own PostgreSQL | Their team or cloud runs one of version 18 or later, with backups. Always on Kubernetes | Reached directly or through a pooler in session mode |
| A new one, beside Rahdar (Docker only) | They have none, or an older one | PostgreSQL 19 in a container, with its data in a Docker volume. Backups are theirs to set up |

For their own, ask for the host, port and database name, never the password. The role needs this, run by whoever administers the
server, with a password of their choice:

```sql
CREATE ROLE rahdar LOGIN PASSWORD '...' NOSUPERUSER;
GRANT CREATE ON DATABASE rahdar TO rahdar;
CREATE SCHEMA rahdar AUTHORIZATION rahdar;
```

The address is then `jdbc:postgresql://HOST:5432/rahdar?currentSchema=rahdar`. Ask whether the server uses TLS; if it does, add
`&sslmode=verify-full`, and `&sslrootcert=/path/in/the/container` for a private certificate authority. All about it:
<https://rahdar.dev/reference/external-database>.

## Question 4: how will people open it?

| Answer | Recommend it when | What to do |
| --- | --- | --- |
| At an address of our own | A team will use it, and they have a host name and a TLS proxy or Ingress | Ask for it, such as `https://rahdar.example.com`. It becomes `RAHDAR_PUBLIC_URL` |
| Only on the host, for now | It is for one person, or the name or certificate is not ready | Keep `127.0.0.1:8080` and set no public address. It can be added later |

Set the public address before people enrol passkeys: they belong to its host. Do not publish the port to a network without TLS.
The proxy must not buffer `/api/v1/stream` and must pass `%2F` in a path unchanged; the settings for nginx, Apache, HAProxy and
Traefik are at <https://rahdar.dev/guide/configuration#reverse-proxy>.

## Try it

It needs Docker with Compose 2.23.1 or later, about 3 GB of memory and a 900 MB download.

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up -d
docker compose -p rahdar-try logs -f rahdar      # until it prints the address, the user name and the password
```

If port 8080 is taken, put `RAHDAR_TRY_PORT=9090` before `docker compose`. These sign-in details are for the sample only, so you may
repeat them. Tell the person what to look for: a Kafka consumer group falls behind and RabbitMQ gives up on invoices, on purpose.
Nothing is kept. Remove it with `docker compose -p rahdar-try down -v`.

## Docker with a new database

Ask for a folder, and recommend one that survives a reboot, such as `~/rahdar`, never one under `/tmp`. Run this in it. Stop if `rahdar/compose/.env` exists, or if `docker volume ls -q -f name=rahdar_pgdata` prints
a volume: an install is there already, and a new password would not open its database.

```bash
version=$(curl -fsSL https://rahdar.dev/releases.json | grep -oE '[0-9]{4}\.[0-9]{2}\.[0-9]+' | head -1); echo "$version"
base=https://raw.githubusercontent.com/sudoitir/rahdar/$version/deploy
mkdir -p rahdar/compose rahdar/postgres && cd rahdar/compose
curl -fsSO "$base/compose/compose.prod.yaml"
for f in postgresql.conf 10-pg-stat-statements.sql; do curl -fsS "$base/postgres/$f" -o "../postgres/$f"; done
chmod a+r ../postgres/*
(umask 077; curl -fsS "$base/compose/.env.example" | sed \
  -e "s|^SECRET_KEY=.*|SECRET_KEY=$(openssl rand -base64 32)|" \
  -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|" \
  -e "s|^RAHDAR_IMAGE=.*|RAHDAR_IMAGE=sudoit1/rahdar:$version|" > .env)
docker compose -f compose.prod.yaml --env-file .env up -d --wait
```

For a public address, write `compose.override.yaml` beside it and add `-f compose.override.yaml` after `-f compose.prod.yaml` in every
command:

```yaml
services:
  rahdar:
    environment:
      RAHDAR_PUBLIC_URL: https://rahdar.example.com
```

Then [check it](#check-it).

## Docker with their own PostgreSQL

Use a folder that survives a reboot, such as `~/rahdar`. Stop if `rahdar.env` exists there.

```bash
version=$(curl -fsSL https://rahdar.dev/releases.json | grep -oE '[0-9]{4}\.[0-9]{2}\.[0-9]+' | head -1); echo "$version"
(umask 077; cat > rahdar.env <<EOF
RAHDAR_DB_URL=jdbc:postgresql://HOST:5432/rahdar?currentSchema=rahdar
RAHDAR_DB_USER=rahdar
RAHDAR_DB_PASSWORD=
RAHDAR_SECRET_KEY=$(openssl rand -base64 32)
RAHDAR_PLUGINS_RESTART_SUPERVISED=true
JAVA_OPTS=-XX:MaxRAMPercentage=50 -XX:MaxMetaspaceSize=384m
EOF
)
```

Fill in the address, add `RAHDAR_PUBLIC_URL=` if they chose one, and ask the person to type the password after `RAHDAR_DB_PASSWORD=`,
without quotes. Wait until they say it is done. Then:

```bash
docker run -d --name rahdar --restart unless-stopped --memory 2g --env-file rahdar.env \
  -p 127.0.0.1:8080:8080 "sudoit1/rahdar:$version"
```

A database on the same machine is `host.docker.internal` from the container. On Linux add `--add-host host.docker.internal:host-gateway`,
and PostgreSQL must listen on that address. Rahdar checks the version and the rights when it starts, and its log names what to fix.

## Kubernetes with Helm

Confirm the context and the namespace first. Then the two Secrets, which the chart does not make. Ask the person to put the
database password into a file `db-password` themselves, without a line break at the end:

```bash
kubectl create namespace rahdar
kubectl -n rahdar create secret generic rahdar-db \
  --from-literal=username=rahdar --from-file=password=db-password
(umask 077; openssl rand -base64 32 | tr -d '\n' > kek-1)
kubectl -n rahdar create secret generic rahdar-keys --from-file=kek-1=kek-1

helm repo add rahdar https://rahdar.dev/charts && helm repo update rahdar
helm install rahdar rahdar/rahdar -n rahdar \
  --set database.url='jdbc:postgresql://HOST:5432/rahdar?currentSchema=rahdar' \
  --set database.existingSecret=rahdar-db \
  --set secretKey.existingSecret=rahdar-keys \
  --set publicUrl=https://rahdar.example.com --wait --timeout 10m
```

Leave `publicUrl` out if they have no address yet. Ask whether they use an Ingress or the Gateway API; `helm show values rahdar/rahdar`
prints the `ingress` and `httpRoute` values. Without either, open it with
`kubectl -n rahdar port-forward svc/rahdar 8080:8080`. Ask the person to delete `db-password` and to move `kek-1` to safety.

## Check it

1. `curl -fsS http://localhost:8080/readyz`, on the host, answers. The first start takes a minute or two.
2. **The person reads the first password themselves.** Give them the command, to run on the host; do not run it. It works once per install, on a new
   database:

   | Install | Command |
   | --- | --- |
   | Docker, new database | `docker compose -f compose.prod.yaml logs rahdar \| grep -A4 'Created administrator'` |
   | Docker, own PostgreSQL | `docker logs rahdar \| grep -A4 'Created administrator'` |
   | Kubernetes | `kubectl -n rahdar logs --prefix -l app.kubernetes.io/name=rahdar --tail=-1 \| grep password:` |

3. They open the address, sign in as `admin`, choose their own password and set up two-step verification.

**Tell them to back up the secret key now**, apart from the database: the `SECRET_KEY` line of `.env`, the `RAHDAR_SECRET_KEY` line of
`rahdar.env`, or `kek-1`. Without it no stored broker password can be read again, whatever backup of the database exists.

If it does not start:

| Sign | Cause |
| --- | --- |
| PostgreSQL stops with `could not open configuration file` | The files in `postgres/` are readable by their owner only: `chmod a+r postgres/*` |
| `port is already allocated` | Set `RAHDAR_BIND=127.0.0.1:9090` in `.env`, or change `-p` |
| The log says which database right or version is missing | Do what it says, then restart |
| The password is not in the log | The database is not new, so an administrator exists |

## For production

Follow these for every install that is not a trial. Do the ones you can, and tell the person plainly which are still open.

- **An exact version**, never `latest`, so that a restart cannot upgrade it. The commands here do that.
- **Verify the image** before the first start, when the GitHub CLI is there and signed in:
  `gh attestation verify "oci://docker.io/sudoit1/rahdar:$version" --repo sudoitir/rahdar --signer-workflow sudoitir/rahdar/.github/workflows/release.yml`.
  Otherwise say that it was not verified: <https://rahdar.dev/guide/verify-releases>.
- **TLS in front**, with the port on `127.0.0.1` or inside the cluster. Never publish PostgreSQL's port.
- **Least privilege**: a database role that is not a superuser, and a broker account with only the rights Rahdar's guide for that
  system lists.
- **Secrets in files** that only their owner reads, or in Kubernetes Secrets. Never in a command line, an image, a chat or a
  repository. If the folder is in Git, add `.env`, `rahdar.env`, `db-password` and `kek-1` to `.gitignore` before you write them.
- **A backup that was restored once**, on a schedule, with the secret key kept somewhere else:
  <https://rahdar.dev/guide/backup>.
- **Limits**: keep the memory limits given here. More clusters need more: <https://rahdar.dev/reference/sizing>.
- **Monitoring**: `/readyz` for the load balancer, `/actuator/prometheus` for metrics:
  <https://rahdar.dev/guide/observability>.
- **Two administrators**, each with a second factor, so that one lost phone does not lock everybody out.
- **Two replicas** when Rahdar must survive a restart: Helm does this by default.

## What next?

Ask which of these they want, and help with it. Recommend the first cluster, unless this was a trial; then recommend installing it for
their own brokers, starting at Question 2.

- **Register the first cluster**, in the UI under **Clusters → Register cluster**. Rahdar tests the connection to every broker
  before it saves. In Claude Code, the skill `register-cluster` of this plugin prepares it. They need an Artemis management URL, Kafka bootstrap servers, or a RabbitMQ management URL. From a container, a broker on the same
  machine is `host.docker.internal`. The person types broker passwords into Rahdar, not into this chat. Guides:
  [Kafka](https://rahdar.dev/guide/kafka), [RabbitMQ](https://rahdar.dev/guide/rabbitmq),
  [ActiveMQ Classic](https://rahdar.dev/guide/activemq), [Artemis](https://rahdar.dev/guide/artemis).
- **Connect an assistant** such as you to it: <https://rahdar.dev/guide/mcp>.
- **Back it up**: <https://rahdar.dev/guide/backup>.
- **Give the team access**: <https://rahdar.dev/guide/teams-and-permissions>.

Finish with three lines: the address and the host it runs on, where the files and the key are, and the command that stops it.

## Upgrade

Read <https://rahdar.dev/guide/upgrading> and the notes of every release in between at <https://github.com/sudoitir/rahdar/releases>.
Tell the person about anything marked Breaking. Make a backup and see that it succeeded. Then change the image version in `.env` or
the `docker run` command, or run `helm upgrade` as in <https://rahdar.dev/guide/kubernetes#upgrade>. An upgrade changes the database in
place, and going back needs the backup.

## For experts

| | |
| --- | --- |
| Docker Compose, a bare container, a clone with `just` | <https://rahdar.dev/guide/quickstart> |
| Helm chart and its values | <https://rahdar.dev/guide/kubernetes> |
| Every setting | <https://rahdar.dev/guide/configuration> |
| Two replicas and load balancers | <https://rahdar.dev/guide/high-availability> |
| Your own PostgreSQL | <https://rahdar.dev/reference/external-database> |
| Verify the signed image | <https://rahdar.dev/guide/verify-releases> |

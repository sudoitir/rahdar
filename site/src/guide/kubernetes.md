---
title: Kubernetes
seoTitle: "Install on Kubernetes with Helm | Rahdar"
description: Install Rahdar on Kubernetes with its Helm chart, two replicas, a locked-down pod, and your own PostgreSQL and encryption key.
---

# Kubernetes {#kubernetes}

The chart runs two replicas that share the work. You bring two things, and the chart creates neither: a PostgreSQL 18 or
later, and the key that seals every stored secret.

## Install {#install}

```bash
kubectl create namespace rahdar
kubectl -n rahdar create secret generic rahdar-db \
  --from-literal=username=rahdar --from-literal=password='<the database password>'

openssl rand -base64 32 > kek-1        # keep a copy apart from the database
kubectl -n rahdar create secret generic rahdar-keys --from-file=kek-1=<(tr -d '\n' < kek-1)

helm repo add rahdar https://rahdar.dev/charts
helm install rahdar rahdar/rahdar -n rahdar \
  --set database.url=jdbc:postgresql://postgres.example.com:5432/rahdar \
  --set database.existingSecret=rahdar-db \
  --set secretKey.existingSecret=rahdar-keys \
  --set publicUrl=https://rahdar.example.com
```

::: warning Back up the key
Without the key no stored broker password can be read again, whatever backup of the database you have.
:::

On a new database, one replica logs a one-time password for the user `admin`:

```bash
kubectl -n rahdar logs --prefix -l app.kubernetes.io/name=rahdar --tail=-1 | grep password:
```

See [Running Rahdar on an external PostgreSQL](/reference/external-database) for the rights the database user needs.

## What the pod may do {#what-the-pod-may-do}

It passes the `restricted` Pod Security Standard: it runs as user 65532, its root file system is read-only, it has no
capabilities, and no service account token is mounted. What it unpacks goes to an `emptyDir`; everything that must last is in
PostgreSQL.

## Values you will want {#values}

| Value | Default | Use it for |
| --- | --- | --- |
| `replicaCount` | `2` | The number of replicas |
| `database.poolSize` | `16` | Connections of each replica. All of them must stay under `max_connections` |
| `secretKey.provider` | `file` | `file` mounts the Secret. `kubernetes` reads it through the API server, with a Role for that one Secret. `vault` needs `RAHDAR_SECRETS_VAULT_*` in `extraEnv` |
| `publicUrl` | none | Links in alerts, and passkeys |
| `ingress`, `httpRoute` | off | An Ingress, or a route of the Gateway API |
| `networkPolicy.enabled` | `false` | Lets in only port 8080, from the peers in `networkPolicy.from` |
| `image.digest` | none | Pins the exact image |
| `extraEnv`, `extraVolumes`, `extraVolumeMounts` | none | Any [setting](./configuration.md), and files such as a truststore |

`helm show values rahdar/rahdar` prints all of them. A value the chart does not know is refused, so a typing error does not
pass unseen.

## Declare the clusters {#declare-the-clusters}

Rahdar can register its clusters from [a file](./configuration.md#clusters-file). Put it in a ConfigMap and the passwords in a
Secret:

```yaml
extraEnv:
  - name: RAHDAR_CLUSTERS_FILE
    value: /etc/rahdar/clusters/clusters.yaml
extraVolumes:
  - name: clusters
    configMap: { name: rahdar-clusters }
  - name: cluster-secrets
    secret: { secretName: rahdar-cluster-secrets }
extraVolumeMounts:
  - { name: clusters, mountPath: /etc/rahdar/clusters, readOnly: true }
  - { name: cluster-secrets, mountPath: /etc/rahdar/secrets, readOnly: true }
```

## Ingress {#ingress}

The proxy in front must not buffer `/api/v1/stream` and must pass `%2F` in a path unchanged. Rahdar needs no session affinity.
See [Your own load balancer](./high-availability.md#your-own-load-balancer).

## Upgrade {#upgrade}

Read the [release notes](https://github.com/sudoitir/rahdar/releases) and back up the database, as for
[every upgrade](./upgrading.md). Then:

```bash
helm repo update
helm upgrade rahdar rahdar/rahdar -n rahdar --reset-then-reuse-values
```

The new version starts beside the old one and migrates the database, and no old replica stops before a new one is ready. CI
installs the published chart on every change to the image, upgrades it under constant requests, and accepts no failed one.
`--version` picks another version than the newest.

A chart has the version of the Rahdar it installs, without leading zeros: release `2027.01.3` is chart `2027.1.3`.

## Rotate the key {#rotate-the-key}

Add `kek-2` to the Secret and keep `kek-1`. The mounted file follows within about a minute; then choose **Rotate key**, as in
[Rotating the key](./configuration.md#rotating-the-key).

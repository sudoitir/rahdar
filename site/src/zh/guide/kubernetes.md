---
title: "Kubernetes"
seoTitle: "用 Helm 在 Kubernetes 上安装 | Rahdar"
description: "用 Helm chart 在 Kubernetes 上安装 Rahdar：两个副本、权限受限的 pod，以及您自己的 PostgreSQL 和加密密钥。"
---

# Kubernetes {#kubernetes}

chart 会运行两个分担工作的副本。有两样东西需要您自己准备，chart 都不会创建：PostgreSQL 18 或更高版本，以及用来封存所有已存储密钥的加密密钥。

## 安装 {#install}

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

::: warning 请备份密钥
没有这个密钥，任何已存储的 broker 密码都无法再读取，无论您有怎样的数据库备份。
:::

在全新的数据库上，其中一个副本会在日志中写出用户 `admin` 的一次性密码：

```bash
kubectl -n rahdar logs --prefix -l app.kubernetes.io/name=rahdar --tail=-1 | grep password:
```

数据库用户所需的权限见 [Running Rahdar on an external PostgreSQL](/reference/external-database)（English）。

## pod 的权限 {#what-the-pod-may-do}

pod 符合 Kubernetes 的 `restricted` 安全标准：以用户 65532 运行，根文件系统只读，没有任何 capability，也不挂载 service account 令牌。解压的内容放在 `emptyDir` 中，需要持久保存的一切都在 PostgreSQL 里。

## 常用的值 {#values}

| 值 | 默认 | 用途 |
| --- | --- | --- |
| `replicaCount` | `2` | 副本数量 |
| `database.poolSize` | `16` | 每个副本的连接数，总和必须低于 `max_connections` |
| `secretKey.provider` | `file` | `file` 挂载该 Secret。`kubernetes` 通过 API server 读取，并创建只针对这一个 Secret 的 Role。`vault` 需要在 `extraEnv` 中设置 `RAHDAR_SECRETS_VAULT_*` |
| `publicUrl` | 无 | 告警中的链接，以及 passkey |
| `ingress`、`httpRoute` | 关闭 | Ingress，或 Gateway API 的路由 |
| `networkPolicy.enabled` | `false` | 只放行 8080 端口，来源为 `networkPolicy.from` 中的 peer |
| `image.digest` | 无 | 固定到确切的镜像 |
| `extraEnv`、`extraVolumes`、`extraVolumeMounts` | 无 | 任何其他[设置](./configuration.md)，以及 truststore 之类的文件 |

`helm show values rahdar/rahdar` 会列出全部的值。chart 不认识的值会被拒绝，因此拼写错误不会被忽略。

## 声明集群 {#declare-the-clusters}

Rahdar 可以从[文件](./configuration.md#clusters-file)注册集群。将文件放入 ConfigMap，密码放入 Secret：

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

前置代理不能缓冲 `/api/v1/stream`，并且必须原样传递路径中的 `%2F`。Rahdar 不需要会话保持。见[使用您自己的负载均衡器](./high-availability.md#your-own-load-balancer)。

## 升级 {#upgrade}

请先阅读[发布说明](https://github.com/sudoitir/rahdar/releases)，并像[每次升级](./upgrading.md)一样备份数据库。然后：

```bash
helm repo update
helm upgrade rahdar rahdar/rahdar -n rahdar --reset-then-reuse-values
```

新版本在旧版本旁边启动并迁移数据库，在新副本就绪之前不会停止任何旧副本。镜像每次变更时，CI 都会安装上一个发布版本，在持续请求下升级它，并且不允许任何请求失败。

chart 的版本就是它所安装的 Rahdar 版本，但没有前导零：发布版本 `2027.01.3` 对应 chart `2027.1.3`。

## 轮换密钥 {#rotate-the-key}

在 Secret 中添加 `kek-2`，并保留 `kek-1`。挂载的文件大约一分钟后更新，然后选择 **Rotate key**，步骤见[轮换密钥](./configuration.md#rotating-the-key)。

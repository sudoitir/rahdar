---
title: "备份与恢复"
seoTitle: "备份与恢复 Rahdar | Rahdar"
description: "备份 Rahdar 需要保留数据库和密钥两样东西。用一条命令备份，用一条命令恢复到空的环境，并说明启动时提示密钥不正确或密钥丢失时应该怎么办。"
---

# 备份与恢复 {#backup-and-restore}

Rahdar 存储的一切都在 PostgreSQL 中，包括插件及其数据。一份备份由两样东西组成，请分开保存：

- **数据库**，一个文件；
- 封存其中机密的**密钥**：`.env` 中的 `SECRET_KEY`，或您的[密钥提供方](./configuration.md#secrets-and-key-rotation)所保存的密钥。

没有密钥，这个文件可以恢复一切，但 broker 密码和其他机密除外，其中包括被遮蔽消息的原文。

## 备份 {#back-up}

```bash
scripts/backup.sh deploy/compose/compose.prod.yaml .env
```

Rahdar 会继续运行。脚本会写出只有您能读取的 `rahdar-<date>-<time>.dump`，并检查它是否完整。高可用环境请改用 `compose.ha.yaml`。

如果使用您自己的 PostgreSQL 或 [Kubernetes](./kubernetes.md)，请使用您备份其他数据库的方式，或者：

```bash
pg_dump -h <host> -U rahdar -Fc rahdar > rahdar.dump
```

## 恢复 {#restore}

如果备份来源的 Rahdar 仍在运行，请先停止它：两个实例会把每条告警发送两次。然后在 `.env` 中填入备份所用的 `SECRET_KEY`，并运行：

```bash
scripts/restore.sh deploy/compose/compose.prod.yaml .env rahdar-20270101-030000.dump
```

脚本会拒绝已有数据的环境，要么全部恢复，要么什么都不改变，随后启动 Rahdar 并报告恢复了什么。Rahdar 的版本必须与备份相同或更新，PostgreSQL 的版本也是如此。

如果使用您自己的 PostgreSQL，请恢复到一个空数据库，再在其上启动 Rahdar：

```bash
pg_restore -h <host> -U rahdar -d rahdar --single-transaction --exit-on-error rahdar.dump
```

镜像每次变更时，CI 都会演练一遍：连同数据卷删除一个安装，恢复它，用同一个账户登录，并用备份中的密码读取一个 broker。

## 密钥不正确 {#the-wrong-key}

如果密钥无法打开任何已存储的机密，Rahdar 不会启动。日志会写明：

```text
Key version 1 of secret provider 'env' is not the key that the stored secrets were sealed with
```

填入正确的密钥后重新启动即可，数据没有任何改动。

### 密钥丢失 {#the-key-is-lost}

机密无法找回。未封存的内容可以恢复，例如集群、账户、团队、告警规则和审计记录：

1. 生成新密钥，并使用数据库所用的版本号。如果从未轮换过密钥，该版本号是 1：`SECRET_KEY=1=<new key>`。如果版本号不对，日志会指出缺少哪一个。在 `.env` 中设置 `SECRETS_START_WITHOUT_STORED=true`（不使用 Compose 时，变量名为 `RAHDAR_SECRETS_START_WITHOUT_STORED`），然后启动 Rahdar。
2. 身份验证器应用和恢复码也由同一个密钥封存，因此没有人能通过第二步验证。请删除它们；密码和 passkey 会保留，Rahdar 会要求每个人重新设置验证器：

   ```bash
   docker compose -f deploy/compose/compose.prod.yaml --env-file .env exec postgres psql -U rahdar -d rahdar -c \
     'DELETE FROM local_totp; DELETE FROM local_totp_pending; DELETE FROM local_recovery_code; DELETE FROM local_recovery_key'
   ```

3. 登录后，重新输入每个集群的密码，以及 schema registry、Kafka Connect、通知渠道、审计目标和插件的机密。等待审批的操作需要重新提交。
4. 移除该变量，然后重新启动 Rahdar。

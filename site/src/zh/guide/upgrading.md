---
title: "升级"
seoTitle: "将 Rahdar 升级到新版本 | Rahdar"
description: "先阅读变更、做好备份，再把 compose、高可用或 jar 部署升级到更新的 Rahdar 版本。"
---

# 升级 {#upgrading}

新版本就是新的镜像标签和新的 jar。Rahdar 启动时会原地升级数据库，所以升级就是：阅读变更、备份、启动新版本。

管理员会在控制台顶栏和 Administration → **Updates** 中看到更新的版本。检查在他们的浏览器中进行，而不是在服务器上（见[更新检查如何工作](#how-the-update-check-works)）。

## 1. 阅读变更 {#read-what-changed}

<UpgradeRelease show="summary" />

阅读从你的版本到目标版本之间**每一个**版本的[发布说明](https://github.com/sudoitir/rahdar/releases)，而不只是最新的一个。不兼容的变更列在最前面的 **Breaking** 下，并写明每一项需要你做什么。CalVer 不表达兼容性，所以这一部分是你得到的唯一警告。控制台的更新提示会统计你将跳过的版本中有几个包含这一部分。

插件：改变插件契约的版本会在说明中写明。升级前确认你运行的每个插件都支持新版本（Administration → **Plugins** 会标出不支持的插件）。

## 2. 备份数据库 {#back-up-the-database}

启动时 schema 只会向前迁移，不会自动回滚。先导出一份：

```bash
docker compose -f deploy/compose/compose.prod.yaml --env-file .env exec postgres \
  pg_dump -U rahdar -Fc rahdar > rahdar-$(date +%Y%m%d).dump
```

如果使用[外部 PostgreSQL](/reference/external-database)，请用你平常的备份方式。

## 3. 升级 {#upgrade}

### 单副本（compose） {#one-replica}

在 `.env` 中固定目标版本号，然后拉取并启动：

<UpgradeRelease show="compose" />

始终固定一个 CalVer 标签，不要使用 `:latest`：使用 `:latest` 时，每次重新拉取镜像都会升级到一个没人读过说明的版本，而且在不同时间重启的两个副本可能运行不同的版本。

### 高可用 {#high-availability}

逐个替换副本。替换期间旧版本仍能在升级后的 schema 上运行，所以服务不会中断：

<UpgradeRelease show="ha" />

第一个启动的副本负责迁移 schema，其他副本会等待它。副本如何交接工作，见[高可用](./high-availability.md#shutting-down-and-rolling-restarts)。

### 使用审批时 {#approvals}

早于[审批策略](./approvals.md)的版本不认识这些策略。只要还有这种版本的实例在运行，它就会不经审批直接执行收到的变更，并取消未处理的请求。因此：

- **先完成升级，再开启审批。** 只要还有这样的实例在运行，Rahdar 就会拒绝创建第一条策略。
- **之后不要再启动这样的版本。** 如果必须退回旧版本，而你仍有原来的审批插件，请先启用插件。没有插件时，旧版本不会挂起任何变更。

### jar {#the-jar}

从 [GitHub 发布页](https://github.com/sudoitir/rahdar/releases)下载新版本的 jar 及其 `.sha256`，进行校验（或[验证其签名证明](./verify-releases.md)），停止旧进程，再用相同配置启动新 jar。

## 4. 检查 {#check}

登录后打开 Administration → **Updates**：它会显示正在运行的版本。Settings → **Rahdar health** 会列出每个副本及其任务。

## 将自带的 PostgreSQL 从 18 升级到 19 {#postgresql-19}

新安装使用 PostgreSQL 19。较早的安装会一直停留在 18，直到你主动升级；PostgreSQL 对 18 的支持持续到 2030 年 11 月。Rahdar 在两个版本上的表现相同，不必着急。

先从仓库获取当前的 `compose.prod.yaml` 或 `compose.ha.yaml`，然后运行：

```bash
curl -fsSLO https://raw.githubusercontent.com/sudoitir/rahdar/main/scripts/postgres-upgrade.sh
bash postgres-upgrade.sh deploy/compose/compose.prod.yaml .env
```

如果使用克隆的仓库，`just postgres-upgrade` 对高可用部署执行同样的操作，`just postgres-upgrade-single` 用于单副本。

脚本会导出数据、恢复到 19 并逐表比较，期间 Rahdar 停止运行。任何一步失败，脚本都会恢复 18 并重新启动 Rahdar。需要的空闲空间为数据库大小的一倍半。如果机器在中途宕机，请用 `--rollback` 运行该脚本。

要退回 18（不包含升级之后存储的内容）：

```bash
bash postgres-upgrade.sh --rollback deploy/compose/compose.prod.yaml .env
```

旧数据库和导出文件都会保留，各自都包含 Rahdar 存储的全部内容。确认升级无误后，删除导出文件（`.env` 旁边的 `rahdar-postgres-18-*.dump`），并释放旧数据库占用的空间。单副本的卷名为 `rahdar_pgdata`，高可用为 `rahdar-ha_pgdata`：

```bash
docker run --rm -v rahdar_pgdata:/data --entrypoint sh postgres:19 -c \
  'test -s /data/18/docker/COMPARED && rm -rf /data/18/docker.before-19'
```

## 数据库升级 {#database-upgrades}

从 2026.12.4 起，每个版本都会原地升级由 2026.12.4 及之后任一版本创建的数据库，并且支持滚动升级。运行 2026.12.3 或更早版本的部署在升级到更新版本时会以空数据库启动。

## 更新检查如何工作 {#how-the-update-check-works}

- 只有可以修改设置的用户才会看到它。
- 他们的**浏览器**每天读取一次 `rahdar.dev/releases.json`，这是本站在每次发布后更新的版本列表。Rahdar 服务器从不访问它，因此即使部署环境无法访问互联网，浏览器能联网的管理员也能看到提示。
- 如果无法读取该列表，会显示一个低调的提示，写明原因，并提供 **Try again** 和 **Hide for 7 days**。之后一天内不会再次检查，而不是每次打开页面都检查。
- **How to upgrade** 会带着当前运行的版本和最新版本打开本页，因此上面的步骤会直接写出这两个版本。
- nightly 和本地构建不做检查。
- **Skip this version** 会在该浏览器中隐藏提示，直到出现更新的版本。
- 要为所有人关闭它，请打开 Settings → **Settings**，在 Updates 下关闭 *Check for new releases*。

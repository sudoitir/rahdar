---
title: "插件"
seoTitle: "插件：扩展消息中间件管理控制台 | Rahdar"
description: "在 Rahdar 界面中安装、更新和移除插件。插件自带页面、API、助手工具和数据，多数无需重启。你也可以用模板开发自己的插件。"
---

# 插件 {#plugins}

插件用来补充 Rahdar 本身没有的能力：页面、API、助手工具、设置、后台任务，以及插件自己的数据。一个插件就是**一个 `.jar`**，在 **Administration → Plugins** 中安装。安装之前，你就能看到它将获得的全部能力，而且大多数插件**无需重启**即可启动。

::: warning 插件是受信任的代码
插件运行在 Rahdar 内部，拥有 Rahdar 对你的 broker 和数据库的访问权限，它的页面则以查看者自己的权限执行操作。Rahdar 会在安装前对每个 jar 做全面检查，但这些检查只能防止误操作和对契约（contract）的误用，挡不住有预谋的攻击者。只安装那些你愿意当作 Rahdar 自身一部分来运行的插件。
:::

## 安装插件 {#install-a-plugin}

把 `.jar` 拖到 **Administration → Plugins** 页面的任意位置，或点击 **Install plugin**。随后是四个步骤，到第三步之前不会安装任何东西：

1. **检查（Inspect）。** Rahdar 在不运行 jar 内任何代码的前提下读取它，检查描述文件、每个类和每项数据库变更。如果 Rahdar 会拒绝这个 jar，你会一次看到全部原因，以及插件作者需要修改什么；点击 **Copy report** 可以把报告交给作者。此时不会保存任何内容。
2. **审阅（Review）：这个插件将能做什么。** 每项能力都用一句话写明：
   - 页面、助手工具（只读的或会修改数据的）、权限和设置
   - 数据库变更，可用 **Show the SQL** 查看
   - 它依赖的内容
   - 如果是更新，则列出变化：新增或移除了哪些权限，以及有多少个角色会因此失去一项权限
3. **确认（Confirm）。** 审阅页会说明谁受影响、影响多久。你需要确认是本人操作（见下文），并输入插件的 id。按钮会写明具体动作，例如“Update Notes to 1.5.0 (3 database changes)”。
4. **进度（Progress）。** 时间线会实时显示激活过程。你可以关掉对话框，激活会继续进行，插件所在的行会显示当前进度。

重新加载 Rahdar 后，插件的页面才会出现。其他正打开着 Rahdar 的用户会收到插件已变化的提示，并可选择重新加载，页面不会自行刷新。

### 确认是你本人 {#confirming-it-is-you}

任何修改插件的操作都会在服务器上运行代码，因此要求你在最近**五分钟**内登录过：

- **密码账号**重新输入密码。连续输错五次，会话即结束。
- **单点登录账号**要回到身份提供方重新登录，提供方会要求一次新的登录。完成后你会回到原来的位置，审阅过的内容不会丢失。提供方必须报告你的登录时间（`auth_time`），否则这次 step-up 验证会被拒绝。

上传和审阅不需要确认，因为在你激活之前不会运行任何代码。

## 哪些变更需要重启 {#what-needs-a-restart}

每项变更在你确认之前都已分类，实际影响不会超出说明：

| 类别 | 何时 | 发生什么 | 停机时间 |
| --- | --- | --- | --- |
| **即时（Instant）** | 没有待执行的数据库变更 | 旧版本继续提供服务，新版本同时启动。新版本就绪后请求切换过去，旧版本处理完手头的工作后停止。如果新版本启动失败，旧版本继续服务。 | 无 |
| **短暂维护（Brief maintenance）** | 更新会修改插件的数据库 | 在几秒钟内，只有这个插件会返回“updating”，期间它的任务排空、schema 变更，新版本启动。 | 数秒，仅该插件 |
| **重启（Restart）** | 插件声明需要重启，或某个版本没有正常停止 | 要启动的版本会被记录下来，并随 Rahdar 一起启动。 | 整个 Rahdar，时间很短 |

**需要重启时，只要有东西会把 Rahdar 重新拉起，它就会自行重启。** 它会先正常停止：关闭每个插件，并把这次停止记为正常。然后退出，交给它的守护进程（supervisor）重新启动。以下情况可以做到：

- **使用 compose 文件**：文件中在 `restart: unless-stopped` 旁边设置了 `RAHDAR_PLUGINS_RESTART_SUPERVISED=true`。这两项要一起保留，删掉其中一个，另一个也要删。
- **在 Kubernetes 上**：Rahdar 会自动检测。
- **其他环境**：只要你的进程管理器会在 Rahdar 退出后将其重启，就设置 `rahdar.plugins.restart.supervised=true`。

否则 Rahdar 不会自行停止。退出后没人拉起它就会一直宕机，所以它会显示需要你手动运行的命令（`docker compose restart rahdar`）。审阅页会提前告诉你会是哪一种情况。

安装者也可以在 Plugins 标签页重启 Rahdar，例如某个插件没有正常停止之后。这需要与其他插件变更相同的确认，并且在启动后两分钟内会被拒绝，因此不会让 Rahdar 陷入重启循环。

## 更新与回滚 {#update-and-roll-back}

- **上传新版本**的方式与安装新插件相同。审阅页会显示它与已安装版本的差异。插件只能用**同一发布者**的 jar 更新，也不能更新到**更旧**的版本，要降级请用 Roll back。
- **Check for updates** 会向各插件声明的更新 URL（如果有）询问是否有新版本。只有你点击时才会检查，Rahdar 从不主动联系任何地址。更新只通过 https 下载，不跟随重定向，并且必须与发布者公布的校验和一致。之后它会走与上传相同的检查和审阅流程。
- **Roll back** 会立即重新激活之前运行的版本，前提是当前版本**没有修改过数据库**。数据库变更一旦有数据写入就无法可靠撤销，所以发生过数据库变更后，Roll back 不可用，并会说明原因。审阅页会在你确认之前就提示这一点，并标出每一项没有自带回滚的变更：请先做好备份。

## 停用、卸载与清除 {#disable-uninstall-purge}

| | 它的页面、API、工具、任务 | 它的数据 |
| --- | --- | --- |
| **停用（Disable）** | 停止；点 Enable 即可恢复 | 保留 |
| **卸载（Uninstall）** | 移除 | 保留，所以重新安装后会接上原有数据 |
| **清除（Purge）**（卸载之后） | 无 | **永久删除**：它的 schema、各角色被授予的该插件权限、已保存的设置、已存储的 jar |

Purge 会先显示影响范围：每张表的大致行数和大小。然后你需要输入插件的 id。如果有其他插件依赖你要停用的这个插件，Rahdar 会指出是哪些，并提供一并停用的选项。

### 保存审计记录的插件 {#a-plugin-that-keeps-the-audit-trail}

有些插件自己保存审计记录链、法律保留和发送目标。这样的插件可以把它们移交出来，由 Rahdar 继续。

1. **备份数据库。** 第 3 步之后，只有这份备份能恢复原状。
2. **开始移交：** Administration → **Plugins** → 该插件 → **Actions**。插件照常运行。它的保留从此刻起也是 Rahdar 的法律保留，它的链在后台复制。在此期间，数据库中有两份链。
3. **停用插件。** 对话框会说明移交什么、哪些目标会以暂停状态到达及原因、谁获得或失去权限，以及有什么阻碍。每个目标从下一个编号继续，接收方不会看到缺口，除非插件在发送之前就删除了条目。这些条目不会再到达该目标，对话框会说明数量。Elasticsearch 可能会以另外的文档 ID 再次收到最后一批。

复制时，Rahdar 会把插件的链与审计记录进行核对。不一致不会阻止切换，因为它可能是篡改的证据：对话框会说明发现了多少处、第一处在哪个条目，你在切换时一并确认接受，切换的审计记录也会写明。链会原样保留，所以以后每次验证都会再次报告这些问题。较早的记录只核对一次，切换时不再核对。如果有人在核对之后更改或删除了某条记录，可能要到之后的验证才会发现，所以请在切换后运行一次验证。

没有任何限制的保留会成为从 1970 年起、没有结束时间、覆盖全部记录的法律保留。结束早于开始的保留不覆盖任何记录，不会移交，对话框会列出它。

如果插件的链开始还不到七天，而更早的审计记录在其中没有条目，Rahdar 暂时不会接收它。请等到满七天，或者放弃移交并卸载插件：保留仍然有效，它的链随之结束。

如果 Rahdar 已有自己的审计链，插件的链会取代它。不会有记录失去条目：只要有一条记录既不在插件的链中，也不在审计记录里，Rahdar 就拒绝切换。正在运行的备份也会阻止切换，提示信息会说明它在等待什么。

之后：

- 在清除插件数据之前，不能再启用它，退回较旧的 Rahdar 版本后也不行，否则相同的编号会发出两次。
- 插件原先通知的渠道不再收到消息。请为审计投递告警添加路由。
- API 令牌失去该插件的权限。请在需要的地方授予 `audit:forward`、`audit:chain` 或 `audit:hold`。

第 3 步之前可以放弃。副本会被删除，保留则一直有效，直到你逐个解除。

如果不移交就卸载，它的保留会成为法律保留，它的链和目标随之结束。如果插件没有运行，无法说明它保留了什么，那么到那时为止写入的所有记录都会被保留，直到你解除该保留。

## 谁可以安装插件 {#who-can-install-plugins}

安装插件就是运行它的代码，所以这**不是角色权限**。任何角色和通配符权限都不能让人安装插件，连能编辑所有角色的权限也不行。能安装的是一份简短的**安装者（installers）**名单。名单在每次请求时都会检查，所以移除某人后，他的下一次点击就会失效。

- **Rahdar 首次启动时创建的管理员**是第一位安装者。
- 也可以在 `rahdar.plugins.initial-installers` 中指定：写用户名，单点登录用户则写 `<registration-id>:<subject>`。这份列表只在还没有任何安装者时使用，之后由安装者自己管理安装者。
- 安装者在确认本人身份后，可以在 Plugins 标签页的 **Who can install** 下添加或移除其他人。最后一位安装者不能被移除。
- 不是安装者的管理员能看到所有内容，但操作处于禁用状态，旁边会写明原因。

插件只能**通过浏览器会话**修改。API 令牌和 MCP 端点一律被拒绝，即使属于安装者也一样。

## 许可证 {#licenses}

收费的插件可以声明**需要许可证**。这时 Rahdar 会在 Plugins 标签页显示它的许可证状态，并在插件抽屉里提供 **License** 标签页。Rahdar 会保存你上传的文件，但不会解析它：文件是否有效由插件判断，并告知 Rahdar。不需要许可证的插件不会显示这些内容。

| 状态 | 含义 |
| --- | --- |
| No license | 插件需要许可证，但还没有上传。 |
| Not checked yet | 文件已保存，插件还没有给出判断。 |
| Licensed | 插件已接受许可证。 |
| License expiring | 已接受，将在 30 天内到期。 |
| License expired | 已到期。 |
| Over its license limit | 插件的使用超出了许可证允许的范围。 |
| License not accepted | 插件没有接受这个文件，备注里会说明原因。 |

- 在插件的 License 标签页**上传、替换或移除**许可证。与其他插件变更一样，需要最近五分钟内登录过的安装者来操作。许可证文件最大 64 KB。
- **没有许可证或许可证到期后**插件如何表现，由插件自己决定，请看该插件的文档。Rahdar 的其他部分不受影响，某个插件在检查许可证时出错，也不会影响其他插件。
- **健康检查。** 当一个运行中且需要许可证的插件没有许可证、持有未被接受的许可证，或许可证将在 30 天内到期时，`/actuator/health/rahdar` 会把 `pluginLicenses` 报告为 `DEGRADED` 并指出插件名。它从不计入 readiness。
- **审计。** 每次上传、替换和移除都会记录操作人、插件，以及文件的 SHA-256 和大小。文件内容从不记录。
- 许可证文件由签发方签名，不是机密，所以按原样存储。任何能读取 Rahdar 数据库的人都能读到它。

## 签名与信任 {#signing-and-trust}

插件以 Rahdar 自身的权限运行，所以在运行任何代码之前，Rahdar 会先检查**它是谁构建的**。每个插件 jar 都由发布者用密钥签名，只有当签名密钥已被某位安装者信任时，Rahdar 才会安装这个 jar。签名同时证明 jar 在签名后没有被改动：签名之后被修改、新增或删除过文件的 jar，在存储任何内容之前就会被拒绝。

- **受信任的密钥。** 安装者在 Plugins 标签页的 **Trusted keys** 下添加发布者的密钥（发布者公布的 PEM 证书或公钥），也可以移除。每个密钥会显示它的**指纹**、你给它起的名字，以及它签名过的插件。添加或移除密钥需要重新登录，与其他插件变更相同，并且会写入审计。
- **来自配置的密钥。** 通过文件构建的部署，例如离线环境或用 GitOps 管理的环境，改为在 `rahdar.plugins.trusted-keys` 中固定发布者的密钥。参见[通过配置固定密钥](#pin-keys-by-configuration)。
- **Trust this key。** 上传还没有信任过的发布者的插件时，审阅页会列出它的密钥指纹和证书主体。把这个指纹与发布者公布的指纹（在他们的网站或发布说明里）核对，勾选已核对，再选择 **Trust this key**。Rahdar 会直接从上传的 jar 中取出密钥，添加后重新生成审阅。不要信任一个只在你下载 jar 的同一处看到的指纹。
- **签名者变化。** 更新可能由与已安装版本不同的另一个受信任密钥签名。此时审阅页会同时显示旧指纹和新指纹，你必须先确认这一变化才能激活。同样，如果更新请求了**新权限**，审阅页会高亮显示，并需要你确认。这两项都由服务器强制执行，跳过确认的客户端会被拒绝。
- **未验证的插件。** 默认情况下，未签名或由无人信任的密钥签名的插件，不能被安装、更新、回滚或启用。安装者可以在 Trusted keys 中打开 **Allow unverified plugins**。它**默认关闭**，修改它需要重新登录并会写入审计；由它放行的每次激活，都会在审计日志中记录 `trust=unverified` 和指纹。这类插件会显示 **Unverified** 徽标，激活时需要同样的确认。
- **登录类插件。** 提供登录功能的插件会收到用户的密码，所以 **Allow unverified plugins** 从不适用于它：它必须有受信任的密钥，安装或更新还需要单独确认。参见[登录提供方](#sign-in-providers)。
- **移除密钥。** 该密钥签名过的插件会继续运行，所以移除密钥不会让任何插件下线，但它们会立刻显示 **Unverified** 徽标，下一次更新除非由受信任的密钥签名，否则会被拒绝。
- **健康检查。** 只要有已安装的插件未验证，`/actuator/health/rahdar` 中的 `rahdar` 健康组就会报告 **DEGRADED** 并列出这些插件，监控因此能发现。当插件被受信任的密钥更新、它的密钥重新被信任，或插件被移除后，状态会恢复为 `UP`。

### 通过配置固定密钥 {#pin-keys-by-configuration}

`rahdar.plugins.trusted-keys` 的每一项有一个 `name`（Trusted keys 对话框中显示的名字）和一个 `pem`：发布者的 PEM 证书或公钥，与你会粘贴到对话框里的文本相同。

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

用环境变量表示时，条目的序号放在两个下划线之间，例如在 compose 文件中：

```yaml
environment:
  RAHDAR_PLUGINS_TRUSTED_KEYS_0_NAME: Example Publisher
  RAHDAR_PLUGINS_TRUSTED_KEYS_0_PEM: |
    -----BEGIN CERTIFICATE-----
    MIIB...
    -----END CERTIFICATE-----
```

每次启动时，Rahdar 都会让受信任的密钥与这份列表保持一致，而且是在**任何已安装的插件启动之前**，所以由配置中的密钥签名的插件，在带上该配置的首次启动时就已受信任。

- 增加的密钥会显示 **From configuration**。安装者手动添加过的同指纹密钥，会变成来自配置的密钥。
- **它的 Remove 是禁用的**，API 会以 409（`configured-key`）拒绝：请修改配置并重启。
- 从列表中删掉某个密钥并重启，它就不再受信任。它签名过的插件继续运行，显示 **Unverified** 徽标，`rahdar` 健康组报告 **DEGRADED**，与其他被移除的密钥相同。安装者手动添加的密钥不会被动到。
- **有问题的条目会让 Rahdar 无法启动**：缺少 `name` 或 `pem`、密钥不是 PEM 证书或公钥、同一个密钥出现两次。报错信息会给出条目的序号（`trusted-keys[1]`）和原因。
- 它添加或移除的每个密钥，都会以操作者 `configuration` 的身份记入审计，事件为 `PLUGIN_KEY_ADD` 或 `PLUGIN_KEY_REMOVE`，并带有指纹。

能修改 Rahdar 配置的人，可以用这种方式信任一个发布者，而不必重新登录。他们本来就能在 Rahdar 里运行任何东西，但仍应像对待部署中的其他机密一样对待这份列表。

信任的对象是密钥，而不是证书：发布者用同一个密钥重新签发证书，你什么都不用做。这里没有证书链、有效期和吊销列表，所以如果发布者的密钥泄露，请把它移除。插件作者请看[给插件签名](https://github.com/sudoitir/rahdar/tree/main/examples/plugin-template#sign-your-plugin)。

## 安全要点 {#security-in-short}

- **存储之前先检查。** Rahdar 不加载 jar，直接读取它的全部字节码。
  - **被拒绝的形态：** 意外的文件；重复或越界的条目、超大的条目、极端的压缩比等压缩包花招；以及会改变 JVM 加载代码方式的 manifest 属性。
  - **范围限制：** 插件自身包之外的类，以及它命名空间之外的名称。
  - **被拒绝的调用：** `System.exit`、启动进程、`@Scheduled`、`@Async`，以及会执行命令或 Java 类的数据库变更。
- **数据归插件自己。** 每个插件有独立的数据库 schema 和 3 个连接的连接池。它不能在 Rahdar 的 schema 中创建任何东西，也不能引用 Rahdar 的表。一旦尝试，激活就会失败，之前的版本继续运行。
- **使用 Rahdar 的权限体系。** 插件的 API 位于 Rahdar 的登录之后，它的权限和内置权限一样，通过角色授予。
- **一切都有审计。** 每次上传、激活、变更和移除，都会在审计日志中记录操作人、来源、jar 的校验和以及结果。每一步也会写入 Rahdar 的日志，因为插件与 Rahdar 共用数据库角色，理论上有可能改动审计表。
- **总开关。** `rahdar.plugins.upload.enabled=false` 会关闭安装和更新。已安装的插件继续运行，仍然可以停用和移除。

## 容量 {#capacity}

每个活跃的插件最多占用 3 个数据库连接，与 Rahdar 自己的 16 个（连接池大小，`RAHDAR_DB_POOL_SIZE`）并存。当连接总数将超过 Postgres `max_connections` 的 80% 时，激活会被拒绝并给出原因。Plugins 标签页会显示当前的连接数。

插件停止后，它的类应当从内存中释放。如果已停止的版本一分钟后仍留在内存中，Plugins 标签页会提示，并建议重启。compose 文件把 metaspace 上限设为 384 MB（`-XX:MaxMetaspaceSize=384m`），所以无法干净卸载的插件会直接报错，而不会无限增长。

## 配置 {#configuration}

| 属性（环境变量） | 默认值 | |
| --- | --- | --- |
| `rahdar.plugins.upload.enabled` (`RAHDAR_PLUGINS_UPLOAD_ENABLED`) | `true` | `false` 会关闭安装和更新 |
| `rahdar.plugins.initial-installers` | 无 | 在没有任何人能安装时，谁可以安装：用户名，或 `registration-id:subject` |
| `rahdar.plugins.restart.supervised` (`RAHDAR_PLUGINS_RESTART_SUPERVISED`) | 未设置：在 Kubernetes 上为 `true` | Rahdar 退出后有程序会把它重新拉起 |
| `rahdar.plugins.trusted-keys` (`RAHDAR_PLUGINS_TRUSTED_KEYS_0_NAME`, `..._0_PEM`) | 无 | 要信任的发布者密钥，每个包含 `name` 和 `pem`，参见[通过配置固定密钥](#pin-keys-by-configuration) |
| `rahdar.plugins.safe-mode` (`RAHDAR_PLUGINS_SAFE_MODE`) | `false` | 不加载任何插件地启动 |
| `rahdar.plugins.start-timeout-seconds` | `60` | 插件有多长时间完成启动 |
| `rahdar.features.plugins.enabled` | `true` | `false` 会移除 Plugins 标签页及其 API，已安装的插件仍会运行 |

## 出问题时怎么办 {#when-something-goes-wrong}

插件永远不会让 Rahdar 无法启动。在任何插件启动之前，Rahdar 已经在提供服务，而且每个插件都各自启动，并有时间限制。

| 你看到的现象 | 原因与处理 |
| --- | --- |
| **“This jar cannot be installed”**，并附带一份列表 | Rahdar 会拒绝这个 jar，没有存储任何内容。点 **Copy report**，把报告交给插件作者。 |
| **Failed**，并附带原因 | 它没能启动。如果是更新失败，之前的版本仍在提供服务。可以重试、上传修复后的版本，或卸载。 |
| **Failed: “schema at version X”** | 更新修改了它的数据库，新版本随后启动失败，而且这项变更无法撤销。请上传修复后的版本，或从备份恢复。 |
| **Incompatible** | 它不支持当前版本的 Rahdar（见它的 `since`/`until`）。请更新插件，或卸载。如果 Rahdar 回到它支持的范围内，它会自动恢复为活跃。 |
| **Restart required** | 参见[哪些变更需要重启](#what-needs-a-restart)。 |
| **Refused: “another plugin operation is in progress”** | 所有插件共用，一次只能做一项变更。请等它完成。 |
| **Refused: connection budget** | 停用另一个插件，或调高 Postgres 的 `max_connections`。 |
| **插件页面提示无法显示它的界面** | 插件在运行，但它的 UI 没能在这个浏览器中加载，Rahdar 的其余部分不受影响。重新加载，然后查看插件所在的行。 |
| **Safe mode: no plugin is running** | Rahdar 在 15 分钟内非正常停止了三次，所以不带插件启动；或者设置了 `safe-mode`。请修复或移除出问题的插件，然后正常重启。 |

## 开发插件 {#build-a-plugin}

从模板开始：[`examples/plugin-template`](https://github.com/sudoitir/rahdar/tree/main/examples/plugin-template)。它是一个完整的插件 **Notes**（运维人员留在订阅上的笔记），涵盖了每一种扩展点：

- 位于自己 schema 中的实体，带可回滚的 changelog
- 带审计的服务
- 受 Rahdar 权限保护的 API
- 一个助手工具
- 一项设置和一个后台任务
- 一个带默认告警规则的指标
- 每个集群中的一个页面、一个导航入口、每个订阅详情中的一个面板，以及实时更新

```bash
mvn verify
```

它会把插件构建成一个 jar：描述文件、类、数据库变更和 UI。然后**完全按 Rahdar 上传时的标准**检查这个 jar，所以被拒绝的问题会出现在你的构建里，而不是在运维人员面前。

**插件依赖什么来构建：**

- **Java。** 来自 Maven Central 的 `io.github.sudoitir:rahdar`，范围为 `provided`。只使用标有 `@PluginApi` 的类型：它们在同一个契约版本内保持稳定。其他任何类型都可能在任何版本中改变。
- **UI。** npm 上的 [`@rahdar/plugin-sdk`](https://www.npmjs.com/package/@rahdar/plugin-sdk)。它的 Vite 预设 `rahdarPlugin({ id })` 会构建一个 Module Federation 包，React、Mantine 和 TanStack 都取自 Rahdar，所以一个包体积很小，外观也与 Rahdar 一致。
- **版本。** 针对你支持的**最旧**的 Rahdar，使用与之对应的 Rahdar 和 SDK 版本来构建。它会成为你的 `rahdar.since`，更旧的 Rahdar 会拒绝这个插件。

**Rahdar 强制执行的规则**（模板的 README 对每条都有说明）：

- **它的命名空间。** 一个 id，小写 kebab-case，以你的组织名开头（`acme-notes`），作为插件添加的所有内容的前缀：
  - 它的 API：`/api/v1/p/<id>` 和 `/api/v1/clusters/{clusterId}/p/<id>`
  - 它的路由：`p/<id>/…`
  - 它的权限（`<id>:…`）、设置（`<id>.…`）、实时主题和助手工具（`<id_in_snake_case>_…`）
- **它自己的包。** 类只能放在它的 `basePackage` 下。捆绑的库必须 shade 并重定位到该包下。
- **线程由 Rahdar 运行。** 不要用 `@Scheduled`、`@Async`，也不要自建线程：贡献一个 `ScheduledJob`，Rahdar 会运行它，并在插件停止时一并停止。当多个 Rahdar 实例共用一个数据库时，任务的 scope 决定它在哪里运行：`INSTALLATION` 任务（清理、日常维护，以及任何涉及共享行的工作）每个周期只在一个实例上运行；`INSTANCE` 任务（刷新缓冲区、刷新缓存）在每个实例上都运行。
- **变更要有审计。** 像 Rahdar 自己的功能那样，用 `AuditService` 审计每一项变更。
- **数据归自己。** 它的表位于自己的 schema 中，没有指向 Rahdar 表的外键。每个 changeset 都要写回滚，否则应用了它的更新无法回滚。

### 助手工具 {#assistant-tools}

插件的 `@McpTool` bean 在插件运行期间加入 Rahdar 的 MCP 端点。在 `plugin.json` 中声明每一个，**Rahdar 会在你的代码运行之前检查它的权限**：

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

- **`permission`** 是插件自己的某个权限。它按 API key 所有者的身份检查，与其他每个调用相同。
- **`scope`** 是该权限的 scope，Rahdar 会拒绝 scope 与之不一致的工具。
  **`scope: resource`** 会在参数 `resourceArg`（工具接收的必填字符串）所指的订阅或目的地上检查权限，类型由 `resourceType` 给出（`subscription` 或 `destination`），所在集群由必填字符串 `clusterId` 指定。无权读取该订阅或目的地的调用者，无论它是否存在，都会收到 *No such subscription or destination, or this key has no grant on it*；能读但无权使用的调用者，则会被告知缺少哪个权限。
  **`scope: cluster`** 会在工具的 `clusterId` 参数所指的集群上检查权限，工具必须把它声明为必填字符串。没有授权的调用者会收到 *No such cluster, or this key has no grant on it*，与 Rahdar 自带的工具完全一样，所以集群是否存在不会泄露。
  **`scope: global`** 会做全局检查，被拒绝时会指出权限名。
- **`posture`** 是 `read` 或 `write`。`read` 工具要加注解 `@McpTool.McpAnnotations(readOnlyHint = true)`，`write` 工具则不加：宿主根据这个注解决定是否先询问运维人员。
- **`params`** 是你的 schema 没有表达的可接受值、请求体形状和备注。任何模型来问，`rahdar_help` 都会把它们连同权限和 scope 一起展示出来。

如果注册的工具与声明的工具不一致，集群或资源类工具没有 `clusterId`（资源类工具没有 `resourceArg`），或注解与 posture 矛盾，Rahdar 会拒绝激活这个插件。更细的规则（比如敏感字段需要第二个权限）照常在工具内部检查。

#### 涉及多个集群的工具 {#tools-that-name-several-clusters}

读取一个集群、写入另一个集群，或跨多个集群统计的工具，要声明 `clusters`，而不是 `scope` 和 `permission`。每一项指明一个存放集群 id（或集群 id 数组）的参数，以及在这些集群上所需的权限：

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

- **每个集群都在你的代码运行之前检查**，使用各自条目的权限。权限 scope 为 `resource` 的条目还要指明 `resourceArg` 和 `resourceType`，权限会在它每个集群上的那个订阅或目的地上检查。scope 为 `global` 的权限不能用作条目的权限。
- **被拒绝的集群保持隐藏。** 调用只涉及一个集群时，返回的是单集群工具给出的那个答复。涉及多个集群时，答复是 *A cluster, subscription or destination named in the call does not exist, or this key has no grant on it*，不会说明是哪一个。拒绝记录的审计里会写明。
- **参数会被检查。** 条目的参数在工具 schema 中是必填字符串或字符串数组。数组为空、值不是集群 id，或涉及的不同集群超过 16 个，都属于格式错误的调用（-32602）。一个工具最多声明四个条目。
- `rahdar_help` 会列出每个条目的参数和权限。

### 消息与机密 {#messages-and-secrets}

插件可以响应消息、发送消息和保管凭据，而不需要自己的客户端、线程或存储。注入 Rahdar 放进每个插件 context 的两个 bean，每个都绑定到该插件，只操作它自己的数据。

**`PluginMessaging`** 注册插件想要接收的内容，Rahdar 会在每个提供服务的节点上，在每次重启和故障转移之后让它成立，并在注册被移除或插件停止运行时撤销它：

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

- **`TAP`** 会交付路由到该订阅的每条消息的一份副本，现有的消费者和生产者不受影响。如果插件处理不过来，最旧的副本会被丢弃，`registration(key).droppedCopies()` 会告诉你丢了多少。它要求执行操作的用户在该订阅上拥有 `message:read`，并且已设置 Rahdar 的 broker 角色（`rahdar.capture.broker-role`，与抓取功能相同）。
- **`CONSUME`** 让插件成为该订阅的消费者之一。`ACCEPT` 会删除消息。`REJECT`、抛出异常，或插件先停止，都会把消息留下等待重新投递，次数受 broker 的 `max-delivery-attempts` 限制。`RELEASE` 同样把消息留在订阅上，但不消耗一次投递次数：当问题不在消息本身（例如处理器调用的服务宕机了），而你要暂停这个注册直到服务恢复时，就返回它。broker 会立刻再次提供被释放的消息，所以在不断接收的循环里反复释放只会空转。它要求在该订阅上拥有 `message:read` 和 `subscription:purge`。`MessageRegistration.releasesCounted()` 会告诉你系统是否仍把一次 release 算作一次尝试，Kafka share group 就是这样；Kafka consumer group 只统计 reject，会就地重试，然后把记录写入它的死信 topic。

订阅由它的 `SubscriptionId`（共享 API 的 id）指定：Artemis 队列用 `SubscriptionId.of("artemis.queue", "ORDERS.IN")`，Kafka consumer group 用 `SubscriptionId.of("kafka.group", "billing")`。Artemis 队列存在于每个提供服务的节点上，所以 Rahdar 会在每个节点上都交付。Kafka group 是一个分区的日志，所以 Rahdar 对整个集群只交付一次，由一个 Rahdar 实例负责：它的 `MessageRef.nodeId` 为 `null`，它的注册只有一个节点状态，名为 `whole cluster`。同一个 key 的消息在分区内保持顺序。`TAP` 需要 broker 复制流量，而 Kafka 做不到：在 Kafka 上请用 `CONSUME` 模式注册，否则 Rahdar 会拒绝这个注册。
- **`send(OutboundMessage)`** 向一个地址发送消息体、消息头和属性。它要求在该地址上拥有 `message:send`。如果消息发出之后、broker 确认之前连接断了，`send` 会抛出 `MessageInDoubtException`：消息可能已经到了 broker，也可能没有，再发一次可能会投递两次。请给消息设置消费者能识别的 id，或者在重发前先查找这条消息。
- **`checkSend(clusterId, address, actingUserId)`** 不发送，只回答这样的发送为什么会被拒绝（保留地址、未知集群、缺少 `message:send`），所以插件可以在用户配置目标时就拒绝错误的目标。`send` 仍会检查每条消息。
- **每个注册都代表一个用户**行事。该用户在订阅或目的地上的权限（通过角色、团队或共享获得）会在创建时检查，之后每一轮也会检查（`rahdar.plugins.messaging.reconcile-interval`，默认 10 秒）。如果用户失去了某项权限，这个注册会变为 `SUSPENDED` 并说明原因，权限恢复后它会继续。
- **并发。** 注册的 `concurrency` 是处理器在每个提供服务的节点上同时收到的消息数：`CONSUME` 为 1 到 32，`TAP` 必须恰好为 1。Rahdar 在每个节点上用一个 OpenBroker processor 运行这个注册，通道数就是这个值，每个通道是各自独立的消费者。其他取值会被拒绝并给出原因。
- **流控。** `CONSUME` 注册的各个通道不会预读，每个通道只持有一条未确认的消息：上一条确认之后，broker 才会给通道下一条。每个节点上最多有 `concurrency` 条消息处于已投递但未确认的状态，其余的留在订阅上供其他消费者使用，处理慢的处理器只会被分到更少的消息。Rahdar 和插件里都不会缓冲任何内容。
- **顺序。** 并发大于 1 时，消息并行处理，所以顺序不会保持，消息组内除外。生产者给相关消息设置相同的 `JMSXGroupID`（Core 中是 `_AMQ_GROUP_ID`）后，这些消息在每个节点上会被逐条按序处理：broker 把每个消息组交给同一个消费者。要在 broker 集群的多个节点之间保持顺序，请配置 broker 的 grouping handler。并发为 1 时，在每个节点上保持订阅的顺序。
- **线程。** 对注册的 `concurrency` 在每个节点上的每一个单元，Rahdar 都在它自己的虚拟线程上调用处理器。阻塞的处理器只占用这一个线程和它自己的消费者，不会占用消息抓取或运维人员会话需要的线程。但仍要让它有界：被阻塞的处理器，其通道不会再接收新消息。处理器可以注销它自己的注册，停止过程不会等待发出请求的那个处理器。
- **连接断开。** 与某个节点的连接断开时，Rahdar 会自动重连，连到该节点或现在提供服务的 HA 配对成员，交付继续。连接断开时处理器尚未确认的消息会被再次投递，所以处理器可能会看到同一条消息两次。Diagnostics 会显示每个消费者的链路、状态和提供服务的节点。
- 位于 Rahdar 自身前缀下的订阅，以及 broker 的管理地址，会被拒绝。

**`PluginSecrets`** 以 Rahdar 的密钥加密保存具名的值：`put`、`get`、`delete` 和 `list`（只返回名称和日期）。Rahdar 的任何接口都不会返回值，插件也应保持这一点：只接收机密，不要回显。清除插件时会删除它们。

### 指标与告警 {#metrics-and-alerts}

插件可以发布运维人员关注的数字，通过 Rahdar 自己的指标来查看：时间序列、图表、Prometheus 和告警规则。两边都不需要另搭一套。

在 `plugin.json` 中**声明**每个指标，以及读取它的序列所需的权限：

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

用一个 `PluginMetricSource` bean **提供数据**，它按 subject 返回当前值：

```java
@Component
class NoteCounts implements PluginMetricSource {
    public String metric() { return "acme-notes:notes"; }
    public Map<String, Double> sample(UUID clusterId) { return counts.perQueue(clusterId); }
}
```

- **何时。** Rahdar 在集群的每次 tier-B 抓取时询问（默认每 15 秒一次）。调用抛出异常或耗时超过两秒，本次抓取就会跳过它，所以请用插件已经掌握的数据回答，不要去跑慢查询。
- **数据去向。**
  - 这些值与订阅指标一起存储，保留期相同。
  - Prometheus 中显示为 `rahdar_plugin_metric{plugin, metric, cluster, subject}`。
  - 每个值按 Rahdar 实例分别记录。
- **规则。** 阈值规则可以监控这个指标，沿用 Rahdar 的比较符、持续时间、严重级别和通知渠道。scope 的 `subjectPattern` 可以把规则限定到部分 subject。
  - `alertRules` 在插件首次运行时，在每个集群上创建一次，之后注册的集群也会创建。运维人员的修改或删除不会被撤销。
  - 插件没有运行时，它的规则显示“source unavailable”，也不会触发。
- **图表。** SDK 的 `MetricChart` 会绘制 Rahdar 自己的单个 subject 图表：`<MetricChart clusterId={id} metric="acme-notes:notes" subject="orders" title="Notes" />`。读者需要拥有该指标声明的权限。`usePluginSeries` 以数据形式返回同一条序列。
- 如果某个指标的数据源在 `plugin.json` 中没有声明，激活会被拒绝；如果读取指标用了插件没有声明的权限，上传会被拒绝。

通过在 `plugin.json` 中写入一个会返回如下内容的 `updateUrl`（https）来**提供更新**：

```json
{ "version": "1.5.0", "url": "https://acme.example/acme-notes-1.5.0.jar", "sha256": "…", "changeNotes": "…" }
```

只有安装者选择 **Check for updates** 时，Rahdar 才会询问。它下载 jar 时不跟随重定向，除非哈希与这个 `sha256` 一致，否则拒绝使用。

### 许可证（开发侧） {#licensing}

需要许可证的插件在 `plugin.json` 中声明，Rahdar 会存储管理员上传的文件，并显示插件给出的判断。Rahdar 从不读取文件，也不了解任何许可证方案：读取、校验，以及无效许可证意味着什么，都由插件决定。

```json
"requiresLicense": true
```

注入 **`PluginLicense`**，Rahdar 会像 `PluginSecrets` 一样把它绑定到插件：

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

- **`file()`** 是插件自己存储的文件：它的 `content()`、`sha256()` 和上传时间。没有文件时为空。插件只能读取自己的文件。
- **`report(sha256, verdict)`** 说明插件如何看待这个文件：状态（`VALID`、`EXPIRED`、`OVER_LIMIT` 或 `INVALID`）、到期时间、签发给谁，以及给管理员看的简短说明（例如文件无效的原因）。被许可方最多保留 200 个字符，说明最多 500 个。如果报告的 `sha256` 与存储的文件不一致，Rahdar 会忽略它，所以迟到的报告不会把已被替换的文件标成有效。不要把文件内容放进说明里。
- **`PluginLicenseChanged`** 会在文件被上传、替换或移除时，送达每个 Rahdar 实例上的插件。所有插件都会收到它，所以要拿 `pluginId()` 和你自己的 id 比较。插件启动时要检查一次许可证，之后也要定时检查：到期是一个时刻，不是一个事件。
- 插件报告之前，Rahdar 会显示 `Not checked yet`，五分钟后健康状态会降级，所以对拿到的每个文件都要报告，包括你拒绝的那个。
- **`RahdarInfo.brokerInstances()`** 是安装中已注册的 broker 节点数，只有数量没有名称，供按规模授权的许可证使用。
- 插件的判断不会影响 Rahdar，抛出异常的监听器会被记录并隔离。许可证检查要保持轻量，不要在上面阻塞。

### 登录提供方 {#sign-in-providers}

插件可以提供用户名加密码的登录方式，例如对接企业目录。它回答的是**这组凭据属于谁**，登录路径上的其他一切仍归 Rahdar：登录限流、账号锁定、第二因素、会话、审计记录和组映射。

在 `plugin.json` 中**声明**每个提供方，并给出登录页显示的标签：

```json
"identityProviders": [
  { "id": "acme-notes:corp", "label": "Corporate directory" }
]
```

为每个声明的 id 各提供一个 `PluginCredentialProvider` bean 来**应答**：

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

- **Rahdar 如何处理应答。** 账号以提供方 id 和 `subject` 作为键，所以同一个用户的 `subject` 不能变。首次登录会用 `username` 创建账号；如果别的账号已经用了这个名字，则存为 `name@<provider id>`，而向提供方查询时仍用原来的 `name`。授权只来自提供方所属组的 **Group mappings**（或它的默认角色）：提供方不能返回用户 id 或授权，没有匹配任何映射的用户会被拒绝。
- **密码错误就是返回空。** 它的应答、限流以及计入锁定的方式，与本地账号密码错误完全相同。抛出异常、应答无效（subject 或用户名为空、字段超过 255 个字符、组超过 1,000 个）或 5 秒内没有应答，都按同样方式处理，并且 `/actuator/health/rahdar` 会报告 **DEGRADED**，指出提供方和原因，直到某次调用成功。本地登录从不等待插件。
- **只有经过验证的插件才能让用户登录。** 声明了提供方的插件，只有在受信任的密钥签名时才能安装，即使打开了 **Allow unverified plugins** 也一样。安装它，或更新它以增加提供方，都需要一次确认（`signin-added`），审阅页会说明该插件将收到用户输入的密码。如果它的密钥后来被移除，插件仍会运行，但它的提供方会立即不再让任何人登录。
- **撤销访问。** 提供方实现了 `noLongerValid` 时，Rahdar 会就该提供方下已启用的账号向它询问，对它返回的每个 subject，结束该用户的会话，撤销其 API 令牌和受信任设备，并记录审计事件 `IDENTITY_REVOKED`。账号本身仍保持启用，所以在目录中恢复的用户可以再次登录。插件停止期间这项检查会暂停，停止或更新插件不会让任何人登出。
- **第二因素。** 要求第二因素的角色对这些用户和本地用户一样生效：他们在首次登录时注册，之后在密码之后输入验证码。他们的密码在目录保存的地方修改，而不是在 Rahdar 里。
- 重定向式（类 OIDC）提供方、bearer 提供方，以及修改 Rahdar 的限流、锁定或会话规则，插件都无法做到。

### 审批提供方 {#approval-providers}

Rahdar 自带[审批策略](./approvals.md)，所以要求第二个人批准并不需要插件。插件可以代替这些策略做决定，用于它们无法表达的规则：插件启用期间，Rahdar 自带的策略不会挂起任何变更。在 `plugin.json` 中**声明**它，写明审批人所持有的权限，这个权限必须是插件在 `permissions` 下声明过的：

```json
"approvalProvider": { "approverPermission": "acme-notes:approve" }
```

然后暴露**一个** `ApprovalProvider` bean。声明了这个块却没有 bean 的插件，激活会失败。插件也可以为自己的操作贡献 `GatedOperation` bean，每个类型命名为 `<plugin id>:<name>`，任何两个操作都不能共用同一个类型或同一个参数 record。

- **只能有一个提供方。** 当另一个插件已被设为活跃时，再激活第二个声明了 `approvalProvider` 的插件会被拒绝（`approval-provider-exists`），并指出第一个。请先停用或卸载它。
- **审批门看的是应当处于活跃的状态，而不是正在运行的状态。** 从提供方开始安装起，以及它正在启动、已失败、需要重启或与当前 Rahdar 不兼容期间，受控操作都不会运行，调用者会被告知审批不可用。只有停用或卸载提供方才会解除审批门；更新或回滚提供方则让它保持生效；如果目标版本不是提供方，更新或回滚会被拒绝（`approval-provider-leaves`）。
- **移除会被通知出去。** 停用或卸载提供方时，会在同一个事务内发布 `PluginStatusChanged` 事件，因此依赖它的内容会随它的移除一起被取消。
- **它的策略可以移交给 Rahdar。** 注入 `ApprovalHandOver`，调用 `stage`，传入所有策略及其全部版本，以及你的操作类型在 Rahdar 中对应的名称；每次修改后再调用一次。这些策略会先等待，插件一停用就开始生效。拥有你的审批权限的角色会得到 `approval:decide`。`preview` 说明会发生什么，`withdraw` 撤回移交。`preview` 和 `stage` 还会说明停用插件有什么阻碍，以及各角色到目前为止得到了什么权限。请在任务或请求中调用，绝不要在插件启动时调用。运维人员需要做的事见[从审批插件迁移过来](./approvals.md#move-from-a-plugin)。
- **它的通知也可以移交。** 如果你的插件会把审批请求通知到渠道，请同时传入 `noticeRoutes`：插件停用后由 Rahdar 继续通知，插件在那之后再放入队列的内容会被丢弃。尚未发送的通知会丢失，所以不要积压。如果之后重新启用插件，请从最新的事件开始，否则会重复旧事件。
- **停用正在挂起变更的提供方**时，如果它自启用以来没有移交过策略，就需要 `acceptUnheld=true`，因为 Rahdar 无法判断哪些变更会不经审批直接执行。`GET /api/v1/admin/plugins/{id}/removal` 会说明后果。
- Rahdar 在启动时，以及审批门每次启用或解除时，都会以 INFO 级别记录 `approval-gate`。

**审批人的页面。** Rahdar 自带的 Approve 和 Reject 位于每个请求的页面上。如果提供方需要审批人做得更多，例如自己的校验或第二个签名，可以向 `approval.decision` slot 贡献内容，它会连同请求（`heldOperation`）渲染在这两个按钮之上，并提供一个 `refresh`，在提供方改动了请求后调用。投票需要刚完成的登录，当插件的端点因此拒绝时，`StepUpPrompt` 会要求用户重新登录：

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

插件 UI 里任何位置的 mutation 也可能被挂起：这时它的错误是 `OperationHeldError`，`notify.settle(error, …)` 会把它变成带请求链接的“已送审”提示，而不是失败提示。`heldOperationsKey` 下的查询会自动刷新：外壳在每个页面上都保持着用户自己的 stream 连接。`useUserStream()` 共享这个连接并返回它的状态，所以视图可以在它不是 `live` 时轮询。

### 审计访问 {#audit-access}

处理审计日志的插件在 `plugin.json` 中声明它需要什么。两个标志默认都是 `false`，不接受其他任何键：

```json
"audit": { "receive": true, "retentionHold": true }
```

- `receive`：插件会收到每一条审计事件，不做过滤。
- `retentionHold`：插件可以让审计记录不被保留期清理。插件被禁用期间，Rahdar 无法询问它，因此不会删除任何审计记录。卸载插件后，这些保留随之结束。

管理员会在安装审阅页看到每个标志。新声明了其中一项的插件（无论是安装时还是更新时），只有在管理员确认 `audit-access-added` 后才会激活。

#### 移交审计记录 {#hand-the-audit-records-over}

自己保存链、保留或目标的插件，可以在 `AuditReceiver` 之外提供一个 `AuditKeeper` bean。它只回答问题，从不主动开始任何事：

- 复制期间会反复询问 `keeping()`、`entries(after, limit)`、`holds()` 和 `destinations()`。编号连续，哈希是前一个哈希、一个换行符和规范 JSON 的 SHA-256。该 JSON 必须包含的内容见 `AuditKeeper.Entry` 的 Javadoc；编号、链接或哈希有误时，复制会停在该条目。与审计记录的其他差异不会被拒绝，而是显示给执行切换的人，由其确认接受。
- `stop(atMost)` 在一个有时限的事务中获取插件自己的锁，让所有副本停下。关闭它，插件就继续运行。它的 `chain()` 会在切换前再询问一次，事务已结束时必须报错。
- 注入 `AuditHandOver`，在获得链的锁之后、添加或发送条目之前询问 `handedOver()`。如果回答为是，两者都不要做。

请把清单中的 `rahdar.since` 设为第一个带有 `AuditKeeper` 的 Rahdar 版本：更旧的版本能运行插件，但无法接收移交。

这些都不能依赖许可证。加入此功能的版本不应改动插件的 schema，这样之前的版本仍可重新激活。

### 读取指标历史 {#reading-metric-history}

想读取 Rahdar 订阅指标历史、或插件所发布指标历史的插件，注入 **`MetricHistory`** 并指明代表哪个用户操作。读取以该用户账号当前的状态执行，所以集群检查、插件指标声明的权限、保留期限制和数据点上限，都与指标 API 完全一致：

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

- **代表的用户。** 后台工作会保留配置它的用户的 id，与消息注册相同。`readPluginMetric(actingUserId, clusterId, metric, subject, from, to, step)` 读取插件指标，当用户拥有它声明的权限时，也可以读取其他插件的指标。
- **只有一种 not-found 应答。** 未知、已禁用或无权访问该集群的用户，得到的 `NotFoundException` 与集群不存在时相同，所以插件无法由此得知哪些集群存在。两次读取之间被撤销的授权，会让第二次读取得到同样的应答。
- **会被截断，并且会说明。** 早于保留期的范围，或比数据允许的更细的步长，会被截断，响应中 `truncated` 为 `true`。
- 指标功能关闭时 `MetricHistory` 不存在：请注入 `ObjectProvider`。

### Rahdar 信息与共享 UI {#rahdar-facts-and-shared-ui}

**`RahdarInfo`**（Java）告诉插件它运行在哪个 Rahdar 上，例如用来给导出的文件加标题：

- `version()` 是正在运行的版本，例如 `2026.10.1`，开发构建则为空。
- `clusterName(clusterId)` 是集群的显示名称。当前调用者在该集群上没有 `cluster:read` 时它为空，与 id 不存在时完全一样。
- `brokerInstances()` 是安装所管理的 broker 节点数，包括备份节点。参见上文的许可证部分。
- `clusters()` 把当前调用者拥有 `cluster:read` 的每个集群的 id 映射到它的显示名称，按名称排序。可以用它让文档写出集群名并存下它们的 id。名称不保证唯一，名称匹配多个集群时要说明这一点。
- `clustersHolding(permission)` 把当前调用者拥有该权限的每个集群的 id 映射到它的显示名称，按名称排序。用于针对整个全局视图的页面或调用，这样你就不必自己过滤集群列表。对于 scope 为 `resource` 的权限，它只统计覆盖整个集群的授权，不统计团队对其中部分队列的权限，所以它列出的每个集群都可以作为一个整体来操作。

**SDK 的 UI 组件**就是 Rahdar 自己的页面所用的那些：

- **`CodeEditor`** 用于编辑 YAML 或 JSON。
  - 它会高亮键、值、注释和标点，支持折叠、括号匹配和搜索（Ctrl-F）。
  - Tab 键缩进。先按 Escape 再按 Tab 可离开编辑器。
  - 传入 `maxHeight` 可以让它在内部滚动，传入 `lineWrapping` 可以让长行换行。
  - 它自己不做任何校验：请按行和列传入你服务器的诊断信息。
- **`DataTable`** 是 Rahdar 唯一的表格。每一列只描述一次（`id`、必填的 `header`、取纯值的 `accessor`、可选的 `cell` 渲染器、`kind` 和 `priority`），再传入给表格命名的必填 `label` 和一个 `empty` 状态。
  - **列自己决定宽度。** 没有像素宽度。`kind`（`text`、`identifier`、`code`、`number`、`time` 或 `status`）决定列的范围和字体，`min`、`max`（单位 `ch`）和 `grow` 可以调整。列放不下时，先缩短最长的值，再隐藏 `low` 和 `high` 优先级的列（Columns 控件会显示隐藏了几列），`essential` 列永远不会被隐藏。
  - **两种渲染器。** 默认是交互式网格，始终虚拟化，只有一个 tab 停靠点，支持方向键移动、选择、`rowMenu` 和可调整宽度的列。`variant="static"` 是原生的 `<table>`，适合小规模只读数据，超过 200 行时会变成上述网格。
  - **状态与尺寸。** 传入 `loading`，以及作为 `error` 的 `ErrorState`。`height` 可以是 `'fill'`，或 `{ maxRows }`，表示随行数增高，最多到这个行数。
  - **查看者的选择**（宽度、隐藏的列、顺序）在你传入以插件 id 为前缀的 `storageKey`（`acme-notes.notes`）时会被保存。排序归 URL 所有：请传入 `sort` 和 `onSortChange`。
- **页面部件**是每个 Rahdar 页面的组成部分。
  - `Page` 是外框，`PageHeader` 是页面唯一的 h1，带有描述、元信息和操作。`Section` 是带标题的区块，可以是平铺的，也可以是卡片，`Toolbar` 是视图上方的一排控件。
  - `EmptyState` 有三种：`empty`（资源是什么、为什么没有，以及创建它的操作）、`filtered`（需要 `onClearFilters`）和 `unreachable`（需要 `nodes`）。`ErrorState` 读取 `ApiError`，写明原因和下一步。`LoadingState` 占住它所代表内容的空间。
  - `StatusBadge` 用文字表示状态。`Stat` 显示一个数字，`null` 显示为“Unavailable”，绝不会是 0。`DescriptionList` 显示名称和对应的值。
  - `FieldRow` 把字段放在同一行，例如名称和值，或一个字段和提交它的按钮。无论标签、说明或消息有多长，所有输入框都保持在同一行，窗口变窄时整行会换行。请用它，而不是自己写 flex 行，这样你的表单才能与 Rahdar 的对齐。
  - `Notice` 说明运维人员应当知道的、关于整个页面的事情，例如处于宽限期的许可证：一个用文字写成的标题、一种 tone（`neutral`、`info`、`warning`、`danger`）和正文。`danger` 的 notice 会作为 alert 播报，其他 tone 作为 status 播报。请用它，而不是 Mantine 的 `Alert`，这样插件的提示在阅读和对比度上与 Rahdar 的一致。
  - `ConfirmDialog` 用来确认一个操作，`danger` 的需要按住按钮来确认（`HoldToConfirm` 是对话框之外的同一个控件）。`notify` 针对一次操作的各种结果弹出提示：pending、succeeded、failed 和 partial。
- **`DiagramView`** 绘制方框和箭头，并自动布局，例如工作流的各个步骤。
  - 它是只读的。传入 `nodes`（`id`、`label`，可选 `kind`、`detail`）和 `edges`（`source`、`target`，可选 `label`，次要路径用 `dashed`）。
  - `selectedId` 和 `onSelect` 把它与旁边的详情面板联动起来。
  - 用 `state: 'error'`（或 `'warning'`）和 `reason` 标记有问题的节点。它会显示这个词，并把原因读出来。
  - 图是一个 tab 停靠点：方向键在节点之间移动，Enter 选中一个。
  - `height` 接受像素或 CSS 长度：`'100%'` 会填满有尺寸的父元素，例如可调整大小的面板。放大、缩小和适应窗口的控件位于它的角落。
  - 如果想让用户通过这张图修改结构，请提供选项并自己应用它们。图本身从不改动节点：
    - 把边标记为 `insertable`，并传入 `insertChoices`（`value`、`label`，可选 `group`）和 `onInsert(edgeId, value)`。这条边会显示一个“+”，边所指向的方框上的 Insert 也会通过键盘提供同样的选项。
    - 传入 `nodeActions(node)`（`id`、`label`，可选 `danger` 和 `disabledReason`）和 `onNodeAction(nodeId, actionId)`。方框的操作可以通过它的“⋯”、右键或 Shift+F10 打开。不适用的操作请给出 `disabledReason`，不要省略它。

### Estate 页面与 estate 流 {#estate-pages-and-the-estate-stream}

不属于任何集群的页面通过 `estateNav` 列在 estate 侧边栏中。其 `group` 取 `'plugins'` 或 `'messaging'`：位于 Messaging 下的条目与 estate 自身的消息页面放在一起，适合跨集群查看队列和主题的页面。其他任何标题都会被移到 Plugins 下。estate 条目仍由一个全局权限控制。

页面无需自己的连接也能保持实时。为插件添加 `estateStreamTopics`，为插件在 `plugin.json` 中声明的每个流主题提供一个处理函数：

```ts
// in definePlugin({ … }):
estateStreamTopics: {
  [ID]: ({ clusterId, invalidate }) => invalidate([ID, 'estate']),
},
```

- **每个标签页一个流。** 显示 estate 页面时，控制台会针对所有已启用插件的主题打开一个流，`GET /api/v1/estate/stream?topics=<csv>`，进入某个集群时将其关闭。帧可以来自查看者有权查看的任何集群，由 `clusterId` 标明。查看者能看到帧的哪些内容在发送时按集群判定，与集群自身的流相同，因此被撤销的授权从下一帧起生效。
- **只有你的主题。** 该流只承载活动插件声明的主题，不承载 Rahdar 自身的任何主题。未列出任何此类主题的请求会以 400 和问题类型 `stream-topics-unknown` 被拒绝。每个用户在每个副本上最多持有五个 estate 流；第六个会结束最早的那个。
- **不重放。** 出现中断后（服务器要求客户端重连、连接断开或丢失了事件），控制台会使键以插件 id 开头的所有查询失效。让每个 estate 查询的键以 `ID` 开头，就像 `[ID, 'estate']` 那样，页面就会自行重新获取。

### 浏览器对插件 UI 的限制 {#what-the-browser-allows-a-plugin-s-ui}

插件的 UI 运行在 Rahdar 的页面中，受页面的 Content-Security-Policy 约束。除了把脚本、连接和 worker 限制在 Rahdar 自己的源之内，这项策略还让浏览器拒绝把字符串变成标记或脚本的代码（Trusted Types）：

- 把含有标记的字符串赋给 `innerHTML`、`outerHTML`、`insertAdjacentHTML` 或 `document.write` 会抛出异常。请用 React 渲染，或用 `createElement` 和 `textContent` 构建元素。不含任何 `<` 的文本仍然可以接受。
- 脚本的 `src`、`new Worker(url)` 和 `eval` 会抛出异常。请把需要的内容打包进你自己的文件。
- 内联事件处理属性，例如 `onclick="…"`，永远不会执行。请使用 React 的 `onClick`。
- `javascript:` 地址不算链接。Rahdar 自己指向插件的发布者、图标和起始路径的链接，都要经过一道检查，只允许 `http:`、`https:`、`mailto:` 和 Rahdar 自己的地址。

React、Mantine 和 SDK 的组件可以直接使用。需要检查的是你自己引入的、会设置 `innerHTML` 的库（富文本编辑器、Markdown 渲染器）：它们在这里无法工作。请选择通过 React 渲染的库，或者把文本当作文本来显示。

### 从契约 20 迁移到 21 {#moving-a-plugin-from-contract-20-to-21}

契约 21 为每个集群提供一份"能做什么"的清单（ADR-0258），界面只显示所连接集群能做的事。Rahdar 会拒绝为契约 20 构建的插件，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>21</rahdar.contract>`：

- **导航和插槽声明的是功能，而不是系统。** 导航项或插槽贡献上的 `system`、`view`、`resourceClass` 已移除；`feature` 指明该项所需的集群功能。没有 `feature` 的项始终显示。内置 id（如 `sql`、`system.kafka`）按 Rahdar 已知的情况判断。
- **能力门变成权限门。** `CapabilityGate` 改为 `PermissionGate`，`gateFor` 改为 `permissionGate`，`CapabilityReason` 已移除。集群不能用的控件不再显示；当前用户无权使用的控件仍然可见但禁用，并说明原因。用 `useClusterFeature(clusterId, id)` 判断前者，用 `RemedyBlock` 展示如何启用某项功能。
- **broker 拒绝连接账号使用的功能**，状态为 `REFUSED`。它仍会显示：`visible` 为 true，`refusal` 是一个 blocked 结果，带有原因和所需授权的链接，`featureGate` 会返回这个结果。自行读取 `entry.state` 的插件必须处理这个值。
- **集群 API。** 集群上的 `capabilities`、`views`、`versionGates` 已移除；`features` 列出每一项的状态、原因和补救办法，`GET /api/v1/clusters/{id}/features` 返回相同内容。`GET /api/v1/clusters/{id}/capabilities` 已移除。

### 从契约 19 迁移到 20 {#moving-a-plugin-from-contract-19-to-20}

契约 20 允许插件同时作用于多个集群。Rahdar 会拒绝为契约 19 构建的插件，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>20</rahdar.contract>`：

- **助手工具**可以声明 `clusters`，代替 `scope` 和 `permission`（见*涉及多个集群的工具*）。针对单个集群的工具或全局工具不变。
- **全局视图页面**只能用全局权限控制。`estateNav` 条目的 `access` 如果指向 scope 为 `cluster` 或 `resource` 的权限，或指向安装中不存在的权限，就会被拒绝，插件的页面也不会加载。请为页面声明一个 `"scope": "global"` 的权限，或者使用 Rahdar 自带的权限。
- **Java API 的新增内容：** `RahdarInfo.clustersHolding(permission)`，以及 `ClusterAccessGuard.requireClusters` 和 `ClusterRequirement`。
- **清单**在 `permissionCatalogue` 中列出每个权限的 `scope`。

### 从契约 18 迁移到 19 {#moving-a-plugin-from-contract-18-to-19}

契约 19 为全局视图（位于集群之上的层级）提供了自己的侧边栏和 Settings 页面。Rahdar 会拒绝为契约 18 构建的插件，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>19</rahdar.contract>`：

- **Settings 分区。** `settings.sections` 现在只属于集群的 Settings，并会收到集群的 id。针对整个安装的分区要移到 `estate.settings.sections`，它不接收任何 props，也不能指定 `system`。两者都列在 Plugins 标题之下。
- **标题。** `SETTINGS_GROUPS` 已移除：集群的分区归在 `CLUSTER_SETTINGS_GROUPS`（`cluster`、`plugins`）之下，全局视图的归在 `ESTATE_SETTINGS_GROUPS`（`rahdar`、`plugins`）之下。
- **着陆页。** `home.estate` slot 现在是 `estate.dashboard`。
- **全局视图页面。** 插件可以通过 `estateNav`（`group`、`order`、`label`、`icon`、`path`，以及可选的 `access` 和 `Badge`），在全局视图侧边栏中列出 `p/<id>/` 下的一个页面。它始终列在 Plugins 之下，也不占用键盘字母：

```ts
estateNav: [{ group: 'plugins', order: 10, label: 'Notes', icon: IconNotes, path: 'p/acme-notes/notes' }],
```

### 从契约 17 迁移到 18 {#moving-a-plugin-from-contract-17-to-18}

契约 18 允许插件读取 Kafka consumer group。Rahdar 会拒绝为契约 17 构建的插件，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>18</rahdar.contract>`：

- **消息。** `RegistrationSpec.source`、`MessageRegistration.source` 和 `PluginMessage.source` 现在是 `SubscriptionId(kind, path)`，不再是 `ResourceRef`。请把 `ResourceRef.subscription(queue)` 换成 `SubscriptionId.of("artemis.queue", queue)`。`ResourceRef` 仍然是权限检查的键和发送的目标。对整个集群读取的订阅，`MessageRef.nodeId` 为 `null`，`MessageRegistration` 新增了 `releasesCounted`。

### 从契约 16 迁移到 17 {#moving-a-plugin-from-contract-16-to-17}

契约 17 按角色（destination、subscription、route、channel）来命名插件读取、写入和保护的对象，不再使用 Artemis 的术语。Rahdar 会拒绝为契约 16 构建的插件，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>17</rahdar.contract>`：

- **消息。** `RegistrationSpec.queue` 和 `MessageRegistration.queue` 变成了 `source`，是指向某个订阅的 `ResourceRef`。`PluginMessage.queue` 同样变成 `source`，`PluginMessage.nodeId` 移入了 `message`，即 `MessageRef(nodeId, position)`。`OutboundMessage.address` 变成了 `target`，也是一个 `ResourceRef`：destination 负责路由消息，在系统支持的情况下，subscription 则直接接收消息。`address::queue` 的写法已移除。
- **审批门。** `Effect.stateKey` 现在是 `Effect.etag`。
- **资源类型。** `ResourceKind` 现在是 `ResourceType`。在 `plugin.json` 中，`resourceKinds` 变成 `resourceTypes`，工具的 `resourceKind` 变成 `resourceType`。
- **权限 id。** `queue:*` 变成 `subscription:*`，`address:*` 变成 `destination:*`，`divert:write` 变成 `route:write`。请更新清单或工具中引用的权限，以及所有团队模式。
- **审批门类型。** 被挂起的操作类型是 `subscription.delete`、`destination.delete` 和 `subscription.purge`。
- **TypeScript。** `ActionTargets` 以角色为键，每个目标都带有资源的 `id`、`kind` 和 `name`。请用 `DestinationTarget`、`SubscriptionTarget`、`RouteTarget`、`ChannelTarget` 和 `ResourceRef`，代替 `AddressTarget`、`QueueTarget`、`DivertTarget` 和 `SessionTarget`。slot 也随之变化：`subscription.actions`、`subscription.link`、`subscription.detail.panels`、`subscriptions.selection`、`destination.actions`、`destination.link`、`route.actions`、`channel.actions`、`channel.link` 和 `routes.tabs`。实时主题同样按角色命名：`subscriptions` 和 `channels` 取代了 `queues` 和 `sessions`。
- **助手工具。** Rahdar 自带的工具已改名（`queue_lifecycle` 变成 `resource_lifecycle`，`divert_lifecycle` 变成 `artemis_divert_lifecycle`，`broker_config` 变成 `artemis_config`），并接受规范的资源 id，例如 `artemis.queue/orders`。插件自己的工具名归插件所有，不会改变。

### 从契约 15 迁移到 16 {#moving-a-plugin-from-contract-15-to-16}

契约 16 让 Rahdar 迁移到与 broker 无关的 SDK 上。Rahdar 会拒绝为契约 15 构建的插件，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>16</rahdar.contract>`：

- **没有 broker 客户端。** `BrokerClientFactory` 和 `BrokerCommands` 不再属于插件 API。插件通过消息扩展点和标有 `@PluginApi` 的服务访问 broker，自己从不发送管理请求。

### 从契约 14 迁移到 15 {#moving-a-plugin-from-contract-14-to-15}

契约 15 把产品改名为 Rahdar。插件的工作方式没有任何变化，但它所依赖的每个名称都变了，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>15</rahdar.contract>`：

- **坐标。** 依赖 `io.github.sudoitir:rahdar`（原为 `artemis-studio`）和 `@rahdar/plugin-sdk`（原为 `@artemis-studio/plugin-sdk`）。Maven 的 `groupId` 不变。
- **包名。** 每个 API 类型都从 `io.github.sudoitir.artemisstudio` 移到 `io.github.sudoitir.rahdar`，以产品命名的类型把“Studio”换成“Rahdar”（`StudioPrincipal` 变成 `RahdarPrincipal`）。请替换 import，成员保持不变。
- **清单。** 它从 `META-INF/artemis-studio/plugin.json` 移到 `META-INF/rahdar/plugin.json`，其中的 `studio` 对象现在叫 `rahdar`（`"rahdar": { "since": "…" }`）。模板里的 `studio.version`、`studio.since`、`studio.contract` 和 `studio.sdk` 属性变成 `rahdar.version`、`rahdar.since`、`rahdar.contract` 和 `rahdar.sdk`。
- **配置与环境变量。** `artemis-studio.*` 下的键变成 `rahdar.*`，`ARTEMIS_STUDIO_*` 变量变成 `RAHDAR_*`，包括 `rahdar.plugins.trusted-keys`。

### 从契约 13 迁移到 14 {#moving-a-plugin-from-contract-13-to-14}

契约 14 改变了定时任务的描述和运行方式。Rahdar 会拒绝为契约 13 构建的插件，并报 “built for extension contract 13”，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>14</rahdar.contract>`：

- **任务有超时。** `ScheduledJob` 新增了 `timeout` 组件。`ScheduledJob.fixedDelay` 和 `ScheduledJob.cron` 会填入默认值（五分钟与三个间隔中较大者；cron 任务则为一小时），`withTimeout(...)` 可以设置你自己的值。超过超时的运行会被中断，所以任务必须在线程被中断时停止。直接调用该 record 构造函数的插件也要传入超时。
- **cron 表达式按 UTC 解析**，而不是服务器所在的时区。请调整你按本地时间选定的整点。
- **同一个任务的运行不会重叠，全安装范围的运行在失去锁时会停止。** 依赖“上一次还没跑完就启动下一次”的任务，现在不会再有这种情况。
- **`JobStatuses` 自己记录运行情况。** 它的构造函数只接收一个 `MeterRegistry`，`instrument(...)` 已移除：Rahdar 的任务运行器会记录每一次运行，`all()` 用来读取这些状态。

### 从契约 12 迁移到 13 {#moving-a-plugin-from-contract-12-to-13}

契约 13 改变了审批提供方的返回值，也改变了插件确认破坏性操作的方式。Rahdar 会拒绝为契约 12 构建的插件，并报 “built for extension contract 12”，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>13</rahdar.contract>`：

- **请求人填写的理由已移除。** `GateDecision.Hold` 现在是 `Hold(policy, ttl, approverHint)`，没有 `reasonRequired`；`GateRequest` 和 `GatePreview` 不再带理由；`GateContext.REASON`、`REASON_HEADER`、`REASON_ARGUMENT` 和 `ApprovalReasonRequiredException` 都已移除，Rahdar 也会忽略 `X-Rahdar-Approval-Reason` 请求头。如果某个策略需要给审批人提供上下文，请从操作、它的 effect 和它的显示行中读取。审批人拒绝时仍然要填写理由。
- **提供方可以声明自己是否真的在挂起操作。** `ApprovalProvider.enforcing()` 默认为 `true`。没有策略时（设置模式）请返回 `false`，这样 Rahdar 就不会要求一个没有人需要审批的安装去配备两名审批人。请注入 `ApproverPool`，并在 `quorate()` 为 false 时拒绝开始挂起：请求需要请求人之外的人来审批，所以只有一名审批人会把审批门锁死。提供方生效期间，Rahdar 会拒绝会让审批人数低于两人的访问权限变更（`approver-quorum`，HTTP 409）。
- **破坏性操作改为按住确认，不再输入文字。** `ConfirmByTyping` 和 `ConfirmDialog` 的 `typedName` 已从 SDK 中移除。`tone="danger"` 的 `ConfirmDialog` 通过按住它的按钮来确认，`HoldToConfirm` 则导出供对话框之外的确认使用。请在标签中写明操作及其数量（`Delete 37 subscriptions`）。UI 测试要按住按钮（鼠标按下、等待按住时长、鼠标松开），而不是输入名称。
- **Administration 和 Settings 是链接，不是标签页。** 每个分区是 `role="link"` 并带有 `aria-current="page"`，位于以页面命名的导航中，它的内容是一个以分区命名的组；原来查找 `role="tab"` 的测试，现在要找 link。

### 从契约 11 迁移到 12 {#moving-a-plugin-from-contract-11-to-12}

契约 12 加入了审批门的类型（`io.github.sudoitir.rahdar.kernel.gate`）：受控操作要声明的内容，以及插件可以实现的 `ApprovalProvider` 接口，用来决定哪些操作需要第二个人的批准。Rahdar 会拒绝为契约 11 构建的插件，并报 “built for extension contract 11”，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>12</rahdar.contract>`。

Administration 页面现在把它的标签页放在纵向导航的四个标题之下，所以添加 Administration 标签页（`admin.tabs`）的插件，要在 `group` 中写明它属于哪一个：

| `group` | 用途 |
| --- | --- |
| `access` | 谁可以登录，以及他们能做什么 |
| `installation` | 安装了什么，以及它在哪里运行 |
| `governance` | 数据和变更要遵守的规则 |
| `support` | 出问题时有帮助的内容 |

```ts
slots: {
  'admin.tabs': [{ id: 'acme-notes.policy', order: 60, title: 'Note policy', group: 'governance', Component: NotePolicy }],
},
```

SDK 把这些标题导出为 `ADMIN_GROUPS`，它的类型定义要求必须提供 `group`。如果插件的 Administration 标签页没有写 group，或写了不在列表中的值，Rahdar 会拒绝它，并报 “names no administration group”。现有插件的其他部分无需修改。

### 从契约 10 迁移到 11 {#moving-a-plugin-from-contract-10-to-11}

契约 11 让插件可以对某个队列或地址的权限做决定、过滤和保护，并让它的助手工具和定时任务随之跟进。Rahdar 会拒绝为契约 10 构建的插件，并报 “built for extension contract 10”，所以请重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>11</rahdar.contract>`：

- 助手工具的 `scope` 必须与它的权限的 scope 一致（`resource`、`cluster` 或 `global`），`resource` 工具要指明 `resourceArg`（存放队列或地址的字符串参数）和 `resourceType`。工具的 scope 与其权限的不一致，或 resource 工具缺少这两项，激活插件时会被拒绝。
- 针对队列或地址检查的权限应当是 `resource`，并用 `ClusterAccessGuard.requireResource` 检查，而不是 `@PreAuthorize("@perm.can(#clusterId, …)")`，后者询问的是整个集群，团队永远无法满足它。
- 消息注册（`RegistrationSpec`）在它的队列上检查，发送在它的地址上检查，针对的是执行操作的用户，而不是集群。
- 代表用户执行的定时任务以 `OwnerWork` 发布，并写明它需要的权限和资源。如果发布时有缺失的权限，Rahdar 会拒绝并逐一指出，在每次运行之前再次检查，并在所有者失去其中一项时挂起这项任务并写明原因。
- 在 UI 中，`useCan().can(permission, { clusterId, type, name })` 针对单个订阅或目的地给出答案，再加上该行的 `allowedActions`，就可以不发请求直接得到答案。

### 从契约 9 迁移到 10 {#moving-a-plugin-from-contract-9-to-10}

契约 10 让权限具有资源级的 scope。Rahdar 会拒绝为契约 9 构建的插件，所以请针对新的 API 重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>10</rahdar.contract>`：

- 在 `plugin.json` 中，每个权限用 `scope`（`global`、`cluster` 或 `resource`）取代 `globalOnly`；`resource` 权限还要列出 `resourceTypes`（`subscription`、`destination`）。仍然写着 `globalOnly` 的清单，安装时会被拒绝。
- `PermissionResolver` 的构造函数变了（插件以 bean 的形式接收它，从不自己构建），`RahdarPrincipal.grants()` 已移除：请调用 `PermissionResolver.can(...)`，不要再读取 grants。针对单个队列或地址的检查要传入 `ResourceRef`。
- 插件的 UI 运行在 Trusted Types 之下：参见[浏览器对插件 UI 的限制](#what-the-browser-allows-a-plugin-s-ui)。

### 从契约 8 迁移到 9 {#moving-a-plugin-from-contract-8-to-9}

契约 9 用上文介绍的各个部件取代了 `VirtualTable`。Rahdar 会拒绝为契约 8 构建的插件，并报 “built for extension contract 8”，所以请针对新的 SDK 重新构建，并在它的 `pom.xml` 中设置 `<rahdar.contract>9</rahdar.contract>`：

- `VirtualTable` 变成 `DataTable`，`GridColumn` 变成 `Column`。
- 列的 `width` 已移除。请选择它的 `kind` 和 `priority`，默认值不合适时再设置 `min` 和 `max`。每一列都需要 `kind` 和 `priority`。
- `compact` 变成 `height={{ maxRows }}`。
- `emptyLabel` 变成 `empty={<EmptyState … />}`。
- `label` 是必填项。
- 查看者之前保存的宽度不会再被读取：会重置一次。
- `pine` 颜色已移除。请使用主题的主色。
- 把插件自己写的标题、空状态和红色警告，换成 `PageHeader`、`Section`、`EmptyState` 和 `ErrorState`。
- `notify` 不再是 Mantine 的 `notifications`：请调用它的 `succeeded`、`failed`、`pending` 和 `partial`，不要再用 `show`。

## 队列与地址上的权限 {#permissions-on-queues-and-addresses}

声明为 `"scope": "resource"` 的权限作用于单个队列或地址，所以它可以通过以下方式持有：在全局、环境或集群范围授予的角色；拥有该名称的团队上的团队角色；或者一次共享。请按 Rahdar 的方式检查它，这样你的结果与 Rahdar 的完全一致：

- **`ClusterAccessGuard.requireResource(clusterId, ResourceRef.queue(name), "acme-notes:read")`** 保护单个操作。无权读取该队列的调用者，得到的是队列不存在时的 not-found 应答（`NotFoundException`，HTTP 404）；能读但无权执行此操作的调用者会被拒绝，并写明权限和队列（HTTP 403，问题类型 `resource-forbidden`）。`requireAll` 会在执行任何操作之前检查多个资源。
- **`ClusterAccessGuard.requireClusters(List.of(ClusterRequirement.onCluster(source, "acme-notes:read"),
  ClusterRequirement.on(target, ResourceRef.address("billing.in"), "message:send")))`** 保护涉及多个集群的操作，例如对你的全局视图路径 `/api/v1/p/<id>/…` 的调用。每个集群、队列和地址都会先检查可见性，不可见的会被当作不存在。当操作涉及多个集群时，not-found 应答不会说明是哪一个。只有这之后，才会拒绝“可读但缺少权限”的资源，并同时写明两者。声明了 `clusters` 的助手工具走同样的检查。
- **`PermissionResolver.can(clusterId, ResourceRef, action)`** 针对当前用户给出答案，`can(principal, clusterId, ResourceRef, action)` 针对另一个用户，例如稍后运行的任务的所有者。
- **`PermissionResolver.filter(clusterId, ResourceType.QUEUE)`** 返回用于列表的 `ResourceFilter`：对每一行调用 `readable(name)`，用 `allowedActions(name)` 得到调用者在它上面持有的操作，其中也包括你自己的操作。请在排序、分页和计数之前过滤，这样总数就不会统计调用者看不到的内容。对于能读取整个集群的调用者，`everything()` 为 true，所以他们不需要为此付出任何代价。

在 UI 中，`useCan().can('acme-notes:write', { clusterId, type: 'subscription', name })` 针对单个订阅或目的地给出答案，对已经取到的行使用 `allowedActions`，则不需要请求：`can('acme-notes:write', { clusterId, type: 'subscription', name, allowedActions: row.allowedActions })`。`can(permission, clusterId)` 针对的是整个集群，团队的权限永远覆盖不到它。

### 以所有者身份稍后运行的任务 {#work-that-runs-later-as-its-owner}

对于在创建它的请求结束之后、以某个用户的身份运行的计划、规则或同步，请注入 **`OwnerWork`**。发布时声明这项工作需要什么，每次运行之前再询问：

```java
work.publish("forward-orders", ownerId, List.of(
        WorkNeed.on(clusterId, ResourceRef.queue("orders.in"), "message:move"),
        WorkNeed.on(clusterId, ResourceRef.address("billing.in"), "message:send")));

// on every run
if (work.beforeRun("forward-orders").runnable()) {
    // ... do the work
}
```

- 如果所有者缺少某些需求，`publish` 会被拒绝，并逐一指出缺少的每一项（`message:send on address billing.in of cluster …`），不会存储任何内容。
- `beforeRun` 会按所有者账号当前的状态检查这些需求。当他们失去其中一项时，这项工作会被**挂起**并记录原因，原因会被保存并审计。即使权限恢复，它也保持挂起，直到有人调用 `enable`；如果仍有需求缺失，`enable` 会被拒绝。插件可以把它做成 Enable 按钮。
- `status`、`all` 和 `withdraw` 用来读取和移除插件自己的任务。清除插件时会移除它们。
- 读取一个集群、又在另一个集群上操作的任务，要在每个集群上各列一项需求。任何一个集群上失去权限，都会挂起这项工作，原因里会写明是哪个集群。

## 工作原理 {#how-it-works}

每个插件运行在它自己的 Spring context 中，有独立的类加载器、schema 和连接池。一个网关负责路由它的 API，Rahdar 的各个注册表在运行时接收和撤回它的贡献。它的 UI 是在 Rahdar 启动时加载的 Module Federation 包。设计及其取舍见这些 ADR（英文）：[ADR-0099](/reference/adr/0099-runtime-plugins-are-child-contexts-installed-from-the-ui)（运行时）、[ADR-0100](/reference/adr/0100-plugin-uis-are-module-federation-remotes)（UI）、[ADR-0101](/reference/adr/0101-each-plugin-owns-a-schema-pool-and-entity-manager)（数据）、[ADR-0102](/reference/adr/0102-the-plugin-api-is-published-to-central-and-npm)（API）、[ADR-0103](/reference/adr/0103-plugin-installer-tier-and-step-up-reauthentication)（谁可以安装）、[ADR-0104](/reference/adr/0104-studio-restarts-itself-for-plugins-when-supervised)（重启）、[ADR-0111](/reference/adr/0111-plugin-scoped-beans-and-plugin-messaging)（消息与机密）、[ADR-0112](/reference/adr/0112-plugin-consumers-set-their-concurrency-on-a-thread-pool-of-their-own)（消费者并发）和 [ADR-0153](/reference/adr/0153-plugins-declare-licenses-studio-stores-them-plugins-judge-them)（许可证）。

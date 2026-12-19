---
title: "诊断信息与 Bug 反馈"
description: "反馈 Bug 时自动带上版本和环境信息，或先审阅再下载已脱敏的支持包。在你主动发送之前，没有任何数据会离开你的部署。"
---

# 诊断信息与 Bug 反馈 {#diagnostics-and-bug-reports}

出问题时，维护者最先问的永远是这几件事：什么版本，什么环境，日志里有什么？Rahdar 替你把这些答案准备好，而且在你决定发送之前，没有任何数据会离开你的部署。

## 反馈 Bug {#report-a-bug}

打开**用户菜单**（右上角你的姓名首字母），选择 **Report a bug…**。任何已登录的用户都可以使用。

1. 填写 issue 标题，然后描述发生了什么、你期望什么，以及如何复现。
2. 展开 **Environment (included)**，查看 Rahdar 自动附加的内容：Rahdar 版本和插件契约（plugin contract）、Java、操作系统、数据库、登录提供方、已安装的插件及其版本，以及你的浏览器。密钥和凭据不会包含在内。
3. 选择其中一种方式：
   - **Open on GitHub** 会在 github.com 上打开一个新 issue，所有内容已填好。只有你在 GitHub 上提交之后才会真正发送。报告太长时无法放进链接，此时 issue 只带标题打开，正文已复制到剪贴板，粘贴即可。
   - **Copy as Markdown** 复制完整的报告。无法访问互联网的部署用这个方式，再用你习惯的渠道把文本发出去。

## 下载支持包 {#download-a-support-bundle}

**Administration → Diagnostics** 会生成支持包：一个 zip 文件，包含维护者需要的全部信息。生成支持包需要权限 **Create support bundles**（`diagnostics:bundle`），内置的 Admin 角色拥有该权限。

| 部分 | 文件 | 内容 |
| --- | --- | --- |
| About | `about.json` | Rahdar 版本、插件契约、Java、操作系统、CPU、内存、运行时间、数据库，以及已注册的集群（名称、健康状态、节点数） |
| Settings | `settings.json` | 所有生效的设置，以及密钥状态（提供方、版本）。绝不包含密钥的值 |
| Health | `health.json` | 每项健康检查及其详情，其中 `brokerLinks` 列出所有未处于打开状态的 broker 连接（插件 consumer、捕获、中继），包括所在节点、当前提供服务的节点、断开原因，以及最近 100 次连接状态变化 |
| Features and plugins | `plugins.json` | 内置功能（是否启用）和已安装的插件，含版本、状态和签名 |
| Thread dump | `threads.txt` | 每个线程当前在做什么 |
| Logs | `logs.txt` | Rahdar 启动以来最近的日志行，最多 5 000 行。更早的日志在容器日志中（`docker logs`） |

1. 点击 **Prepare bundle**。Rahdar 在服务器端收集所有部分，不需要联网。
2. **审阅。** 选中某个部分，就能看到它写入文件时的原样内容。每个 `[redacted]` 标记都会高亮，每个部分还会显示有多少个值被移除。可以用搜索框查找某一行。
3. **裁剪。** 取消勾选你不想分享的部分。
4. 点击 **Download bundle**。文件只包含你保留的部分，内容与预览一致，即使期间又写入了新的日志行也不受影响。

准备好的支持包保留十分钟，并且只对准备它的管理员可见。过期后，点击 **Prepare again** 重新生成。

## 控制台中的错误 {#errors-in-the-console}

控制台中的某个视图出错时，你会在浏览器中看到它，服务器日志也会记录下来，因此无需索要截图就能诊断问题。这包括加载失败的视图、未捕获的异常和未处理的 promise 拒绝。失败的 API 调用不会上报，因为服务器已经记录了它。

每个错误是 logger `rahdar.console` 输出的一行 `WARN`，位于接收它的副本上：

```text
WARN … rahdar.console : Console error in /clusters/…/queues: TypeError: x is undefined (user 01a2…, build 2026.12.8, Firefox 140, 3 repeats)
    at QueueTable (src/features/resources/QueueTable.tsx:88:14)
```

- **包含的内容：**
  - 错误消息；
  - 映射回控制台源文件的堆栈；
  - 页面路径；
  - 浏览器的构建版本和服务器的构建版本，两者不同时附带说明（升级期间一直打开的标签页）；
  - 浏览器和时间；
  - 已登录用户的 id。
- **绝不包含的内容：**
  - 查询字符串，筛选条件和搜索文本都在其中；
  - 用户名；
  - 任何表单值或消息内容。

  消息按浏览器写出的样子记录，并经过与其他日志行相同的脱敏处理。
- **在哪里查看：**
  - 容器日志（`docker logs`），或 JSON 日志，其中各字段是独立的键；
  - 开启时的 OpenTelemetry 日志导出（[可观测性](./observability.md)）；
  - 支持包中的 `logs.txt`。
- **限制。** 这些限制避免大量错误塞满日志：
  - 每份报告最多 32 KB；
  - 每个会话每分钟最多发送 10 份报告，每个副本最多接受 120 份，因此两个副本时翻倍；
  - 浏览器会把同一错误的重复合并为一份带计数的报告；
  - 每次页面加载最多发送 25 个不同的错误；
  - 超出限制的报告会被丢弃，每分钟有一行日志说明丢弃了多少。
- **Source map** 随镜像一起发布，供服务器映射堆栈，但从不提供给浏览器。来自其他构建或插件的帧按浏览器发送的原样记录，并附上原因。

这些报告不会记入审计日志，因为它们不改变任何东西。

## 绝不会包含的内容 {#what-is-never-included}

- **凭据。** 每个部分都会经过与 Rahdar 日志和审计记录相同的脱敏处理：名称类似 password、secret、token、API key 或 credential 的键的值，bearer 和 basic 授权值，URL 中的用户信息，私钥，以及 Rahdar API 令牌，都会被替换为 `[redacted]`。
- **消息内容。** 没有任何部分会读取消息，因此不含消息体和属性值，无论你的数据治理策略允许什么。
- **不会自动发送任何内容。** Rahdar 不发送遥测数据，也不上传支持包。在你自己发出之前，它一直留在你的机器上。

每次下载都会在审计日志中记录为 `CREATE_DIAGNOSTICS_BUNDLE`，包括谁下载、何时下载，以及包含了哪些部分。

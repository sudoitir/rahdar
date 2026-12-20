---
title: "键盘快捷键"
description: "Rahdar 的全部键盘快捷键：用 ⌘ K 搜索，用 g 加字母切换视图，在表格、Message search、Topology 和 Flow 中不用鼠标操作，单键快捷键也可以关闭。"
---

# 键盘快捷键 {#keyboard-shortcuts}

Rahdar 的所有功能都能用键盘操作。在任意页面按 **?**，或点击页眉里的键盘按钮，即可列出快捷键。列表根据已启用的视图生成，因此始终是最新的。

## 全局快捷键 {#everywhere}

| 按键 | 作用 |
|---|---|
| **⌘ K** / **Ctrl K** | 打开搜索：视图、集群、最近访问的页面，输入时实时匹配订阅，也可搜索连接、消费者等其他内容 |
| **⌘ B** / **Ctrl B** | 折叠或展开侧边栏 |
| **?** | 列出快捷键 |
| **/** | 聚焦当前视图的筛选框 |
| 先按 **g**，再按 **e** | 在任意页面跳转到全局视图的 Dashboard |
| 先按 **g**，再按一个字母 | 跳转到当前集群的某个视图；在全局视图页面上则跳转到全局视图的某个页面 |

**g** 后面的字母：

| 字母 | 视图 | 字母 | 视图 |
|---|---|---|---|
| g | Overview | | |
| t | Topology | a | Destinations |
| f | Flow | c | Consumers |
| h | Consumer health | n | Connections |
| m | Metrics | p | Producers |
| l | Alerts | o | Routes |
| r | Requests | k | Configuration (Artemis) |
| q | Subscriptions | v | Events |
| d | Dead letters | b | Bulk runs |
| x | Transfers | u | Audit |
| w | Message search | i | Channels |

在集群之外的页面（全局视图）上，**g** 加字母打开的是全局视图的页面：

| 字母 | 页面 |
|---|---|
| c | Clusters |
| l | Alerts |
| i | Inbox |

对应功能未启用的视图没有字母。插件不能占用字母。

## 表格 {#grids}

每个表格在 Tab 顺序里只占一个位置。进入表格后，按键的用法与电子表格类似：

| 按键 | 作用 |
|---|---|
| **↑ ↓ ← →** | 在单元格之间移动，包括表头 |
| **Home** / **End** | 跳到当前行的第一个或最后一个单元格 |
| **Ctrl Home** / **Ctrl End** | 跳到第一行或最后一行 |
| **Enter** | 打开该行 |
| **Space** | 选中该行（仅限可选中行的表格） |
| **Shift F10** 或菜单键 | 打开该行的操作菜单 |
| **Ctrl C** / **⌘ C** | 复制当前单元格的完整内容，即使界面上被截断也一样 |

行的操作菜单与右键菜单、行内的 **Actions** 按钮打开的是同一个菜单。菜单项分为 Open、Copy、Operate 和 Destroy 四组。当前无法使用的菜单项仍保留在菜单里，并附上原因。选中它，Rahdar 会解释原因，并给出启用它所需的 `broker.xml`。破坏性菜单项会先打开常规的预览，再要求你按住确认：在按钮上按住 Space 或 Enter，直到按钮被填满。

## Message search {#message-search}

| 按键 | 位置 | 作用 |
|---|---|---|
| **Ctrl Enter** / **⌘ Enter** | 编辑器 | 运行查询 |
| **Ctrl .** / **⌘ .** | 编辑器或页面 | 取消正在运行的查询，或停止 tail |
| **Ctrl Space** | 编辑器 | 补全列名或队列名 |
| **Escape** | 编辑器 | 依次关闭补全、折叠选区，再把焦点移到 Query 工具栏。它不会取消查询 |
| **F8**、**Ctrl Shift M** | 编辑器 | 跳到下一条诊断，或列出所有诊断 |
| **↑ ↓**（5%，按住 **Shift** 为 10%）、**Home** / **End** | 分隔条 | 调整编辑器和结果区的大小 |
| **Tab**、**Space**、**Enter** | Columns 菜单 | 显示或隐藏列，把列前移或后移 |

结果区是一个表格，所以表格的按键同样适用，按 **Enter** 可打开消息。

## Topology {#topology}

关系图在 Tab 顺序里只占一个位置。按 **Tab** 会落在你选中的节点上，没有选中则落在第一个节点上。每个节点是一个按钮，用一句话命名：名称、角色和状态。

| 按键 | 作用 |
|---|---|
| **← →** | 在列之间移动：一对节点算一列，提供服务的节点在上，备份节点在下 |
| **↑ ↓** | 在列内移动 |
| **Home** / **End** | 跳到第一个或最后一个节点 |
| **Enter** / **Space** | 选中节点，在面板中显示，并由屏幕阅读器播报 |
| **Escape** | 清除选择，焦点仍留在该节点上 |

获得焦点的节点会保持在可见范围内；只有节点没有完全可见时，视图才会移动。选中的节点以及 Graph 或 Table 视图都记录在页面地址里，所以用链接可以重新打开同样的状态。表格列出相同的节点和信息，在表格里按 **Enter** 即可选中该行对应的节点。

## Flow {#flow}

图中的节点按 **Enter** 打开详情，按 **Escape** 关闭详情，按 **Shift F10** 或菜单键打开节点菜单。在 Split 布局中，先聚焦图与面板之间的分隔条：**方向键**调整面板大小，**Enter** 收起或重新展开面板。

## 单键快捷键碍事时 {#when-single-keys-get-in-the-way}

使用屏幕阅读器或语音输入的用户，可能会误触单键快捷键。可以在 **Settings → Display → Single-key shortcuts** 中关闭，也可以用快捷键列表里的开关关闭。这个开关控制 **g**、**?** 和 **/**。带修饰键的快捷键保持开启，仍然可以通过页眉的键盘按钮打开快捷键列表。

在输入框中打字、对话框或菜单打开时，以及输入法正在组字时，快捷键都不会触发。在非拉丁字母的键盘布局下，字母对应的是物理按键，所以先按 **g** 再按 **q** 仍然会进入 Subscriptions。

设计记录在 [ADR-0108](/reference/adr/0108-the-data-grid-is-one-tab-stop-with-roving-cell-focus) 和 [ADR-0109](/reference/adr/0109-navigation-aids-and-single-key-shortcuts)（英文）中。

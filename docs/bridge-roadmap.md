# MC Bridge 扩展可行性方案

## 背景

当前 `mcbridge` 是 NeoForge 1.21.1 进程内本地 HTTP/JSON 桥接：

- 模组侧内嵌 HTTP 服务，提供 `/health`、`/info`、`/state`、`/players`、`/screenshot`、`/action`。
- AOH 插件侧通过 `fetch` 调用模组端点，再把动作注册成 AI 工具。
- 鉴权当前是单一全局 Bearer Token；空 Token 时只允许回环地址。
- 插件配置保存在插件私有 VFS，不写入宿主 `cfg`，也不修改宿主 `index.html`。

本方案只讨论扩展方向、可行性、风险与建议顺序，不直接落地代码。

> 第 1 项已按确认口径细化为配对认证与 AI Key 传输设计，见 [auth-pairing-flow.md](auth-pairing-flow.md)：模组生成一次性配对码，会话 Token 存活到游戏进程终止，重启后需重新配对。

## 笔记拆解

### 1. URL 深链：`plugins=mc-bridge&token=...`

#### 目标

主页面通过类似下面的链接进入：

```text
https://<host>/?plugins=mc-bridge&token=<bridge-token>
```

页面询问用户后安装/启用对应插件；先用完整 Token 验证桥接身份，再把桥接配置保存到本地，最后重定向回无参数页面，避免 Token 长期留在地址栏。

#### 可行性：中高，但必须改宿主页面

插件本身在安装完成后才会执行，所以“根据 URL 自动安装插件”不能只靠插件库里的 `.js` 完成；需要宿主启动流程里增加一个 URL 参数解析步骤。

建议流程：

1. VFS 初始化完成、插件批量启动之前，解析 `location.search`。
2. 读取 `plugins` 列表（逗号分隔或空格分隔）和 `token`、可选 `base_url`。
3. 拉取插件库清单，找到对应插件。
4. 若未安装，按现有插件安装流程弹窗展示来源与代码摘录；用户确认后保存插件元数据和代码。
5. 用 Token 调用模组验证端点，例如 `/health` 或新增 `/auth/verify`。
6. 验证通过后，把端点、Token、超时等写入插件私有 VFS 配置。
7. 用 `history.replaceState` 跳到无参数 URL，清除地址栏中的敏感信息。

#### 安全注意

- URL 中的 Token 可能进入浏览器历史、截图、代理日志或浏览器同步记录；优先使用短生命周期 Token 或一次性交换凭证。
- 不要在响应、toast、聊天记录或 AI 上下文中回显 Token。
- 自动安装前必须保留用户确认；不能凭 URL 静默执行第三方插件代码。
- HTTPS 页面访问本机 HTTP 桥接时要验证浏览器混合内容策略；`127.0.0.1` 通常按可信来源处理，但仍需实测。
- 模组侧应限制每个 Token 可调用的动作范围，避免一个泄露 Token 拥有完整客户端控制能力。

#### 主要改动位置

- 宿主仓库：`Agent-On-HTML` 的启动初始化、插件安装流程、URL 参数解析。
- 插件仓库：`mcbridge.js` 可补充读取 VFS 配置、验证端点和错误提示。
- 模组仓库：如需要，新增独立验证端点与按插件/按能力的鉴权模型。

---

### 2. 模组侧多插件、手动配置与 AOH 同步

#### 目标

模组不只支持一个固定调用方，而是支持多个插件身份：

- 手动在模组配置里登记插件；
- 从 AOH 同步插件身份或密钥；
- 多个插件可同时连接，但各自有独立 Token、能力范围和审计记录。

#### 现状差距

当前模组只有一个全局 Token，没有“插件身份”“能力清单”“来源”“最后在线时间”等概念。HTTP 执行线程池已有 4 个线程，但动作调用目前直接转发到客户端/服务端桥接。

#### 建议数据模型

可使用 JSON 配置或 NeoForge `ConfigSpec` 列表，每个插件条目包含：

| 字段 | 说明 |
|---|---|
| `id` | 插件稳定标识，如 `mcbridge` |
| `name` | 显示名称 |
| `source` | `manual` 或 `aoh_sync` |
| `token` | 该插件专属 Bearer Token；可为空，由全局 Token 兜底 |
| `enabled` | 是否允许该身份调用 |
| `capabilities` | 允许的动作/端点清单，例如 `chat`、`command`、`look`、`state` |
| `trusted` | 是否信任来源；未信任插件只能使用只读能力 |
| `lastSeen` | 最后一次成功调用时间 |
| `note` | 备注 |

#### 鉴权与同步方向

建议先实现本地手动登记，再做 AOH 同步：

1. 全局 Token 作为主 Token 或应急 Token。
2. 每个插件可配置独立 Token；请求可携带 `Authorization: Bearer <plugin-token>` 和可选 `X-Plugin-Id`。
3. 校验通过后，模组记录插件身份、来源和调用时间。
4. AOH 同步可以采用“插件主动注册”：插件向模组发送自身标识、公钥或短周期 Token，模组写入允许清单并设置 TTL。
5. 不建议模组主动轮询 AOH 页面清单；网页环境无法被 Minecraft 服务端稳定反向访问。

#### 可行性

- 手动多插件配置：高。
- 按能力限制动作：中高，需要先梳理客户端/服务端动作白名单。
- AOH 双向同步密钥：中，涉及信任边界、Token 轮换、过期清理和并发写入。

#### 风险与约束

- 多个动作并发时，不能共享可变玩家状态；每个动作必须在对应游戏线程上排队执行。
- LAN 暴露时，多 Token 不能替代网络层防护；未配置 Token 的回环开发模式应在 README 中明确风险。
- 插件清单和 Token 文件需要排除在构建产物之外。
- 审计日志要记录插件 ID、动作、参数摘要和时间，避免直接记录完整聊天或敏感坐标。

#### 建议实施顺序

1. 定义插件条目配置结构和默认值。
2. 改造鉴权：全局 Token → 插件 Token → 能力检查。
3. `/info` 返回当前模组支持的能力和已登记插件摘要。
4. 增加 AOH 插件注册/同步端点与 TTL 清理。
5. 在 AOH 插件侧展示连接身份和可用能力。

---

### 3. MaliLib / NeoForge 移植前置

#### 笔记含义

笔记记录为 “Malilib 前置（NeoForge 移植版名为 Matglib）”。现有资料显示，1.21.1 NeoForge 下的非官方 MaliLib 移植项目名称更接近 **MaFgLib**，而不是 `Matglib`；正式依赖坐标仍需在 Modrinth/CurseForge/Maven 上核对后再写入构建脚本。

参考：

- [MaFgLib Modrinth 1.21.1 版本](https://modrinth.com/mod/mafglib/version/0.2.2-mc1.21.1)
- [MaFgLib CurseForge 页面](https://www.curseforge.com/minecraft/mc-mods/mafglib/files/6351111)
- [MaLiLib 官网说明](https://malibmod.com/)

#### 可行性：当前不急需

`mcbridge` 目前是零依赖模组：配置走 NeoForge `ConfigSpec`，界面和按键映射还没有使用 MaliLib 组件。引入 MaliLib/MaFgLib 只有在需要以下能力时才有价值：

- 复刻 Tweakeroo/MiniHUD 风格的配置 GUI；
- 共享按键绑定、颜色选择、滚动列表、选项开关；
- 与其他 masa 系移植模组做界面或配置互通。

#### 风险

- 非官方移植版本在 1.21.1 NeoForge 上仍可能有兼容边界；客户端侧库不能误加载到专用服务端。
- LGPL 许可证需要保留源码声明和许可证说明。
- 新增外部依赖会增加离线构建、依赖解析和版本对齐成本。
- 若只是 HTTP 桥接和动作调度，引入该前置会成为额外维护负担。

#### 建议

暂不把 MaliLib/MaFgLib 作为 `mcbridge` 的必需前置。等后续确实要做配置界面、按键绑定或 HUD 组件时，再单独评估依赖坐标、客户端隔离和许可证声明。

---

### 4. ScriptRunner `/sr execute <action> <arguments>`

#### 目标

在现有 Lua 脚本模组中增加一个可直接调用的子命令：

```text
/sr execute <action> <arguments>
```

用途：不运行完整 `.lua` 脚本文件，也能从聊天命令、桥接端点或其他模组直接触发一个动作，甚至调用一个 Lua 导出函数。

#### 现状

现有 ScriptRunner 工程已有：

- LuaJ 3.0.1 纯 Java Lua 运行时；
- 协程驱动的动作队列；
- 动作类型：命令、聊天、视角、槽位、按键、左右键、移动、跳跃、GUI 操作等；
- `/sr run <file>`、`/sr stop`、`/sr status`、`/sr list`、`/sr help` 命令。

动作执行模型已经比较完整，缺少的是“单动作/单函数直接调用”入口。

#### 建议实现

1. **动作名映射**
   - 将命令里的 action 映射到现有 `ScriptAction.Type`。
   - 例如 `chat`、`command`、`look`、`slot`、`left`、`right`、`key`。

2. **参数解析**
   - 第一版建议采用 JSON 参数，避免位置参数歧义：
     ```text
     /sr execute chat {"message":"hello"}
     /sr execute look {"yaw":120,"pitch":30}
     ```
   - 可选第二版再支持简单位置参数。

3. **一次性执行引擎**
   - 为单次调用创建短生命周期 Lua 引擎或直接构造 `ScriptAction`。
   - 若调用的是 Lua 函数，则保留全局函数环境；函数返回动作后交给 runner 执行。
   - 若脚本正在运行，需要明确拒绝、排队还是中止当前脚本；建议第一版拒绝并提示已有脚本运行。

4. **查询结果返回**
   - 动作类调用返回执行状态。
   - 查询类调用（如 `player()`、`findBlocks()`）需要把 Lua 返回值转成 Java 对象或 JSON 字符串。
   - 异步等待动作完成时，不能阻塞客户端线程。

5. **桥接对接**
   - `mcbridge` 的 `/action` 可在检测到 ScriptRunner 已加载后，把 `execute` 动作转发给 ScriptRunner。
   - 两个模组之间建议用可选的事件/接口桥接，而不是硬编码类引用，避免缺依赖时报错。

#### 可行性

高。LuaJ 已内嵌，动作类型和客户端线程模型已存在；主要工作是命令参数解析、一次性引擎实例和返回值转换。

#### 风险

- Brigadier 命令参数对 JSON 引号、空格和转义处理较敏感。
- 同时运行脚本与单次执行可能争抢按键、输入对象和 GUI 焦点。
- Lua 函数调用如果保留全局状态，需要防止上一次执行残留变量。
- 查询动作与动作执行有时序差：查询读到的是当时状态，动作之后世界可能已变化。

#### 建议实施顺序

1. 先实现 `/sr execute <action> <json-args>`，复用现有动作构造器。
2. 增加执行状态、错误信息和帮助文本。
3. 再支持调用 Lua 导出函数与查询返回值。
4. 最后由 `mcbridge` 桥接端点转发执行请求。

### 5. 内嵌网页与真机工具桥接

#### 已确认设计

- 网页默认隐藏，通过快捷键或 `/ai web` 在游戏内打开；不切换外部浏览器。
- 模组打开的 URL 携带 `mcbridge=1`、`real_host=1`、`side=client`、`layout`、非敏感 `session` 等参数；API Key 和插件 Token 不进入 URL。
- 插件先请求 `/agent/environment` 握手，再按环境快照注册游戏工具与条件性本机文件/CMD 工具；握手完成后重载一次插件以刷新工具清单。
- 本机文件/CMD 工具复用游戏 Agent 的工作区、FS 模式、CMD 白名单/黑名单、超时和输出截断策略。
- 内嵌网页依赖 MCEF/JCEF 客户端前置；MCEF 首次启动需下载 Chromium/JCEF 原生二进制。

#### HTTP 边界

- `GET /agent/environment`：返回端侧、操作系统、FS/CMD 模式、工作区根目录和可用本机工具清单，不返回 Key/Token。
- `POST /agent/tool`：分发文件工具（`host_fs` 能力）和 `run_cmd`（`host_cmd` 能力）；未授权身份返回 `403`。
- 游戏动作继续走现有 `/action`，不混入 `/agent/tool`。

#### 后续复测项

- MCEF 浏览器在 NeoForge 1.21.1 客户端内的纹理释放、窗口缩放、输入焦点和原生二进制下载。
- HTTPS 远端页面调用回环 HTTP 桥接是否受混合内容/CORS 拦截；必要时改用 MCEF 消息路由或模组本地静态资源入口。
- 插件重载后不得重复注册工具、重复挂载监听器或残留旧浏览器引用。

## 推荐总体顺序

1. **先定后端多插件模型**：配置结构、鉴权、能力清单。
2. **再做 ScriptRunner execute**：改动相对独立，不涉及宿主页面。
3. **然后做 URL 深链**：等后端 Token 与插件身份模型稳定后，再接入宿主自动安装流程。
4. **最后评估 MaliLib/MaFgLib**：只有在需要共享 GUI、按键绑定或 HUD 组件时再引入。

## 待确认问题

- Token 是否需要一次性使用或短 TTL？
- AOH 同步是“插件主动向模组注册”，还是“模组从 AOH 清单拉取可信身份”？
- 每个插件是否需要独立动作白名单？
- `/sr execute` 第一版采用 JSON 参数，还是位置参数？
- 深链安装插件时，默认启用还是安装后等待用户手动启用？

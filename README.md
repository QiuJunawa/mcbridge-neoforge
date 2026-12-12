# MC Bridge — NeoForge 1.21.1 插件/模组桥接

本模组在 Minecraft 进程内嵌一个本地 JSON HTTP 服务，供外部插件、自动化工具或 AI 客户端查询游戏状态、执行动作并读取客户端截图；同时可在游戏内通过 MCEF 打开一个配置好的 AOH 网页 URL。模组自身不生成或修改 HTML 前端页面，调用方通过 HTTP/JSON 与模组通信。

配套 AOH 插件仓库：[`QiuJunawa/AOH_Plugins`](https://github.com/QiuJunawa/AOH_Plugins) 中的 `mcbridge` 插件。

## 版本与构建要求

- Minecraft 1.21.1
- NeoForge 21.1.x（工程默认 `21.1.176`）
- ModDevGradle 2.0.148
- Gradle Wrapper 8.14.2
- Java 21（不要用 JDK 25 编译/运行 1.21.1）

常用任务：

```bash
./gradlew createMinecraftArtifacts
./gradlew compileJava
./gradlew runClient
./gradlew runServer
```

> 低内存备注：工程已开启 MDG `disableRecompilation = true`，跳过反编译/重编译流水线以避免 4GB 以下无 swap 环境 OOM；编译、运行不受影响。专用服务端冒烟测试已通过；客户端仅验证到主菜单桥接注册与未进入世界时的 501 语义，真实世界内动作与截图像素内容需在客户端会话中复测。

## 配置

配置文件位于运行目录下 `config/mcbridge-common.toml`。

| 配置项 | 默认值 | 说明 |
|---|---:|---|
| `enabled` | `true` | 是否启动桥接 HTTP 服务。 |
| `bind_mode` | `LOOPBACK` | `LOOPBACK` 仅绑定 `127.0.0.1`；`LAN` 绑定 `0.0.0.0`，允许局域网设备访问。 |
| `port` | `25580` | 桥接服务端口。 |
| `token` | 空 | 全局主 Token。为空时只允许回环地址；配置 Token 后，主 Token 拥有全部动作权限，插件独立 Token 按能力清单授权。 |
| `allow_cors` | `true` | 是否允许浏览器跨域调用。 |
| `max_body_kb` | `64` | JSON 请求体大小上限。 |
| `agent_enabled` | `true` | 游戏内 Agent 总开关。 |
| `overlay_visible` | `true` | 右半边 HUD 叠加层默认显示，可按键或命令切换。 |
| `workspace_root` | `config/mcbridge/agent-workspace` | Agent 本机文件工作区根目录；相对路径基于 Minecraft 目录解析。 |
| `fs_mode` | `WORKSPACE` | `WORKSPACE` 工作区内可写；`READ_OUTSIDE` 目录外只读；`ABSOLUTE` 允许主机绝对路径读写。 |
| `cmd_mode` | `BLOCKLIST` | `BLOCKLIST` 拦截危险命令；`WHITELIST` 只允许白名单；`UNRESTRICTED` 不拦截但记录日志。 |
| `cmd_whitelist` | 空 | 逗号分隔的命令/前缀白名单，仅 `WHITELIST` 模式生效。 |
| `cmd_timeout_sec` | `30` | 单次 CMD 超时秒数，硬上限 `120`。 |
| `cmd_max_output_chars` | `20000` | 单次文件/CMD 工具结果截断字符数。 |
| `agent_max_loops` | `20` | 单次 Agent 任务最大模型循环轮次。 |
| `agent_max_tool_calls` | `60` | 单次 Agent 任务最大工具调用次数。 |
| `agent_base_url` | 空 | 本地兜底 OpenAI 兼容 Base URL；AOH 推送预设优先。 |
| `agent_api_key` | 空 | 本地兜底 API Key；不写入日志、HUD 正文或工具结果。 |
| `agent_model` | 空 | 本地兜底模型名。 |
| `agent_temperature` | `0.3` | 本地兜底采样温度。 |
| `webview_enabled` | `true` | 内嵌网页总开关。 |
| `webview_url` | 空（内嵌离线页） | 留空或 `local` 时打开模组内打包的 AOH v2 离线页面；可填远程 URL 覆盖。 |
| `webview_layout` | `PANEL` | `FULL` 全屏覆盖；`PANEL` 右侧分栏。窄屏自动回退全屏。 |
| `webview_panel_width` | `640` | 分栏浏览器宽度；窄屏阈值以下自动按全屏处理。 |
| `webview_transparent` | `false` | 浏览器背景是否透明；默认不透明以保证可读性。 |
| `webview_narrow_threshold` | `768` | 窗口宽度低于该值时，分栏自动切换为全屏。 |
| `webview_reload_on_ready` | `true` | 内嵌环境握手完成后是否重载插件以刷新工具清单。 |

> 局域网模式建议必须配置 Token，否则同一网络内的设备可以直接调用桥接动作。

插件身份清单保存在运行目录下 `config/mcbridge-plugins.json`，支持手动条目和 AOH 同步条目。每个插件可配置独立 Token、启用状态、可信标记和动作能力清单；清单响应不回写 Token 原文。

## 端点

### `GET /health`

健康检查。

```bash
curl http://127.0.0.1:25580/health
```

返回：

```json
{"ok": true, "status": "up"}
```

### `GET /info`

返回当前桥接端、版本、监听模式、可用工具列表和当前调用方身份。

### `GET /plugins`

返回已登记插件的摘要，不包含 Token 原文。

```bash
curl http://127.0.0.1:25580/plugins
```

### `POST /plugins/register`

登记或更新一个 AOH 同步插件身份。请求体：

```json
{
  "id": "aoh-mcbridge",
  "name": "AOH mcbridge",
  "token": "plugin-secret",
  "trusted": true,
  "capabilities": ["state", "players", "nearby_entities", "block_at"],
  "note": "synced from AOH"
}
```

成功响应包含插件 ID、来源、可信标记和已授权能力清单；不会回显 Token 原文。

### `GET /agent/status`

返回游戏内 Agent 状态、模型来源、消息/工具计数、当前 FS/CMD 模式；响应不包含 API Key 原文。

### `POST /agent/run`

向当前游戏内 Agent 会话提交一条消息，等价于游戏内 `/ai <message>`。请求体：

```json
{ "message": "List files in the current workspace." }
```

Agent 未运行且消息非空时返回 `{ "ok": true, "started": true }`；重复提交、消息空白或 Agent 已运行时返回 `409`。

### 配对鉴权

配对流程在内存中完成：待配对请求 10 分钟过期，会话 Token 存活到游戏进程退出；游戏重启后旧 Token 立即失效。完整配对码和会话 Token 不写入 URL、日志或对话存档。

`POST /auth/start` 发起配对或刷新已有配对请求。请求体：

```json
{
  "id": "aoh-mcbridge",
  "name": "AOH mcbridge",
  "capabilities": ["host_fs", "host_cmd", "state"]
}
```

响应返回 `pairId`、`nonce`、申请能力和过期时间；不返回审批码。

`POST /auth/verify` 用游戏内审批得到的 6 位配对码换取会话 Token。请求体：

```json
{ "pairId": "由 /auth/start 返回", "nonce": "由 /auth/start 返回", "code": "游戏内显示的配对码" }
```

成功后返回会话 Token、插件 ID、名称和能力清单。后续请求把会话 Token 放入 `Authorization: Bearer <token>`。

`GET /auth/pending` 与 `GET /auth/sessions` 返回脱敏后的待配对请求和会话摘要，不回显 Token 原文。

### `POST /ai/credential`

把 AOH 当前激活的 LLM 预设推送到模组，供游戏内 `/ai` Agent 使用。请求体：

```json
{
  "baseUrl": "https://api.example.com/v1",
  "apiKey": "local-or-aoh-key",
  "model": "example-model",
  "temperature": 0.3
}
```

成功响应只返回 `{ "ok": true, "stored": true }`，不回传 Key。

### `GET /agent/environment`

返回内嵌网页可见的真机环境快照：端侧、操作系统、当前 FS/CMD 模式、工作区根目录和可用本机工具清单；不返回 API Key、Token 或浏览器存储内容。

可选 query 参数 `layout=full|panel`，仅用于回传当前布局标记。

### `POST /agent/tool`

调用已注册的本机文件/CMD 工具。请求体：

```json
{
  "tool": "read_file",
  "args": { "path": "notes/a.md" }
}
```

成功响应：

```json
{"ok": true, "tool": "read_file", "result": "{...}"}
```

文件工具需要 `host_fs` 能力，`run_cmd` 需要 `host_cmd` 能力；全局主 Token 或回环开发身份默认通过校验。工具参数仍受现有工作区、FS 模式、CMD 策略、超时和输出截断约束。

### `GET /state`

返回玩家、世界、背包、准星目标等状态快照。客户端与专用服务端返回的字段按所在端能力有所不同。

### `GET /players`

返回在线玩家列表。

### `GET /screenshot`

客户端返回 PNG 截图；专用服务端没有帧缓冲，返回 `501`。

### `POST /action`

执行一个桥接动作。请求体：

```json
{
  "action": "动作名",
  "args": {
    "参数名": "参数值"
  }
}
```

成功响应：

```json
{"ok": true, "action": "动作名", "result": {}}
```

失败响应：

```json
{"ok": false, "error": "错误信息"}
```

## 客户端动作

| 动作 | 参数 | 说明 |
|---|---|---|
| `state` | 无 | 返回客户端状态快照。 |
| `players` | 无 | 返回客户端可见玩家。 |
| `chat` | `message` | 发送聊天消息。 |
| `command` | `command` | 以本地玩家身份发送命令，可省略开头 `/`。 |
| `look` | `yaw`、`pitch` | 设置玩家视角。 |
| `jump` | 无 | 触发一次跳跃。 |
| `attack` | `radius`（可选） | 攻击准星目标；未命中时按距离寻找最近实体。 |
| `break_block` | `x`、`y`、`z`（可选） | 挖掘准星方块或指定坐标方块；未挖完时结果会标记 `retry=true`，可再次调用继续挖掘。 |
| `use` | 无 | 使用主手物品，或交互准星指向的方块/实体。 |
| `hotbar_slot` | `slot`（0–8） | 切换快捷栏槽位。 |
| `nearby_entities` | `radius` | 查询附近实体及生命值。 |
| `block_at` | `x`、`y`、`z`；或留空读取准星方块 | 查询方块状态。 |

示例：发送聊天消息。

```bash
curl -X POST http://127.0.0.1:25580/action \
  -H 'Content-Type: application/json' \
  -d '{"action":"chat","args":{"message":"hello bridge"}}'
```

示例：切换到快捷栏第 3 格。

```bash
curl -X POST http://127.0.0.1:25580/action \
  -H 'Content-Type: application/json' \
  -d '{"action":"hotbar_slot","args":{"slot":2}}'
```

## 专用服务端动作

| 动作 | 参数 | 说明 |
|---|---|---|
| `state` | 无 | 返回服务端状态、玩家数量和世界信息。 |
| `players` | 无 | 返回在线玩家。 |
| `command` | `command`、`player`（可选） | 以控制台或指定玩家身份执行命令。 |
| `say` | `message` | 向全服广播一条消息。 |
| `nearby_entities` | `player` 或 `x/y/z`、`radius` | 查询指定中心附近实体。 |
| `block_at` | `x`、`y`、`z` | 查询主世界指定坐标方块。 |

示例：控制台执行命令。

```bash
curl -X POST http://127.0.0.1:25580/action \
  -H 'Content-Type: application/json' \
  -d '{"action":"command","args":{"command":"list"}}'
```

## 游戏内 Agent

模组内置一个客户端侧 Agent：不打开全屏 `Screen`，而是在屏幕右半边绘制常驻 HUD 叠加层。本地玩家通过聊天命令提交任务；其他玩家聊天不会触发 Agent。

### 命令

| 命令 | 作用 |
|---|---|
| `/ai <消息>` | 提交用户消息给游戏内 Agent。 |
| `/ai stop` | 请求中止当前运行。 |
| `/ai status` | 查看运行状态、模型来源、消息/工具计数和模式。 |
| `/ai clear` | 清空当前会话历史。 |
| `/ai toggle` | 显示/隐藏叠加层。 |
| `/ai web` | 打开/关闭内嵌网页浏览器。 |
| `/ai web open\|close\|toggle` | 打开、关闭或切换 WebView。 |
| `/ai web full\|panel` | 本次切换全屏或右侧分栏布局。 |
| `/ai web refresh` | 重新加载当前网页。 |
| `/ai pair` | 创建待配对请求并打开内嵌网页；审批后再在网页侧输入配对码。 |
| `/ai pair list` | 查看待配对请求、审批状态和过期时间。 |
| `/ai pair approve <pairId>` | 批准请求并在聊天中显示 6 位配对码。 |
| `/ai pair reject <pairId>` | 拒绝并作废请求。 |
| `/ai fs-mode workspace\|read-outside\|absolute` | 切换文件访问模式。 |
| `/ai cmd-mode blocklist\|whitelist\|unrestricted` | 切换 CMD 策略模式。 |

默认 Agent 叠加层快捷键为 `G`，内嵌网页快捷键为 `B`，均可在原版控制选项中修改；`/mcai` 为预留别名。

### 文件工具

`list_files`、`read_file`、`write_file`、`append_file`、`edit_file`、`create_dir`、`move_path`、`delete_path`、`search_files`。路径默认相对工作区；`abs:` 前缀可引用主机绝对路径，但仅在 `ABSOLUTE` 模式下允许写入。

### 终端命令工具

`run_cmd` 参数：`command`、`cwd`（可选）、`timeout_sec`（可选）。Windows 使用 `cmd.exe /c`；macOS 优先 `/bin/zsh -c`，Linux 优先 `/bin/bash -c`，不可用时回退 `/bin/sh -c`。`BLOCKLIST` 拦截格式化、递归删除、关机、账户/防火墙/注册表修改等危险命令；`WHITELIST` 只执行配置前缀；`UNRESTRICTED` 跳过拦截但仍受超时和输出截断约束。

### 游戏工具

`game_state`、`game_players`、`game_chat`、`game_command`、`game_look`、`game_jump`、`game_attack`、`game_break_block`、`game_use`、`game_hotbar_slot`、`game_nearby_entities`、`game_block_at`。所有游戏动作都调度回客户端线程执行。

### 边界

- 内嵌网页 AI 可通过 `/agent/tool` 调用本机文件/CMD 工具，但沿用游戏 Agent 的工作区、FS 模式、CMD 策略、超时和输出截断边界；未授权身份返回 `403`。
- 网页前端 AI 通过现有 `/action` 触达游戏，包括发送聊天和执行命令；其他玩家聊天不会作为 Agent 输入。
- 第一版只支持标准 OpenAI `tool_calls`，不解析文本标签式工具调用；流式输出、对话持久化和消息裁剪作为后续优化。

## 鉴权

- 未配置全局 Token：只有 `127.0.0.1` / `::1` 来源可匿名调用；已登记插件也可携带独立 Token。
- 全局主 Token：拥有全部动作权限。
- 插件独立 Token：只允许读取类动作和 `capabilities` 清单中列出的动作；未授权动作返回 `403`。

请求头格式：

```http
Authorization: Bearer <主Token或插件Token>
```

Token 比较使用常量时间比较，避免时序侧信道。

## 线程模型

HTTP 工作线程不会直接读写游戏世界。客户端查询和动作会提交到 Minecraft 游戏线程执行；专用服务端会提交到服务器线程执行。单次桥接调用默认等待 5 秒，超时会返回错误。

## 工程结构

```text
src/main/java/com/qiujunawa/mcbridge/
├── McBridge.java              # 模组入口与配置注册
├── config/BridgeConfig.java    # 桥接配置定义
├── http/BridgeApi.java        # 桥接端能力接口
├── http/BridgeServer.java      # 内嵌 HTTP 服务、路由、鉴权、CORS
├── http/BridgePluginRegistry.java # 插件身份、独立 Token、能力清单与持久化
├── http/Json.java             # 零依赖 JSON 读取/序列化工具
├── agent/                    # 会话、LLM 客户端、运行时与工具注册
├── agent/tool/               # 本机文件、CMD 与游戏动作工具
├── client/ClientBridge.java    # 客户端状态、动作、截图实现
├── client/AgentCommands.java    # /ai 命令注册
├── client/AgentOverlay.java     # 右半边 HUD 叠加层
├── client/webview/              # MCEF 浏览器生命周期、Screen 布局与 URL 参数
└── server/ServerBridge.java    # 专用服务端状态、命令、查询实现
```

## 安全注意事项

- 不要在公网暴露桥接端口。
- 局域网模式必须配置强 Token。
- `command`、`chat`、`attack`、`use` 等动作会影响游戏内状态或角色行为，应只授权给可信调用方。
- 内嵌 AOH v2 页面、KaTeX 静态资源与 mcbridge 插件已打包进模组 JAR，本地页面不依赖 GitHub Pages；访问 LLM 服务仍按用户配置需要联网，本地模型除外。
- 内嵌网页依赖 MCEF/JCEF 客户端前置；MCEF 首次启动会下载 Chromium/JCEF 原生二进制，离线或缺少对应平台二进制时 WebView 不可用。
- 游戏内 Agent 的文件读写与 CMD 执行属于高能力边界；`ABSOLUTE` 文件模式、`UNRESTRICTED` CMD 模式和命令白名单都应由本机用户显式选择。
- API Key、Token 和密码不得写入工作区文件、聊天消息、HUD 正文或工具结果；本地配置文件仍受本机账号保护。

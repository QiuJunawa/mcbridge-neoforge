# MC Bridge 2.2.0 — NeoForge 1.21.1 外部插件桥接

本模组在 Minecraft 进程内提供一个本地 JSON HTTP 服务，供外部 AOH 插件、自动化工具或 AI 客户端查询游戏状态、读取聊天历史、按逐条或缓冲打包模式处理入站玩家消息、读取独立的客户端界面元素快照、发送带前缀的 AI 回复，并在授权后执行有限游戏动作。

2.0.0 重制版移除了内嵌网页、MCEF/JCEF 浏览器、游戏内 HUD 覆盖层和旧版 `/ai` 命令体系；模组自身不生成或承载 HTML 前端。2.1.0 新增入站消息待打包缓冲、阈值/按键/面板手动 flush 和批量历史字段。2.2.0 将 Actionbar、标题/字幕、Toast 和本地聊天条目拆到独立的 `/ui/state` 快照与插件工具，不再混入聊天历史；截图工具仅在宿主/模型声明视觉输入支持时可被 AI 直接查看。AI 侧的连接、聊天行为、前缀、过滤名单、打包模式和历史上限都在 AOH 的 `mcbridge` 插件 Bridge 面板中配置。

配套 AOH 插件仓库：[`QiuJunawa/AOH_Plugins`](https://github.com/QiuJunawa/AOH_Plugins) 中的 `mcbridge` 插件。

## 版本与构建要求

- Minecraft 1.21.1
- NeoForge 21.1.x（工程默认 `21.1.176`）
- ModDevGradle 2.0.148
- Gradle Wrapper 8.14.2
- Java 21（不要用 JDK 25 编译或运行 1.21.1）

常用任务：

```bash
./gradlew createMinecraftArtifacts
./gradlew compileJava
./gradlew runClient
./gradlew runServer
```

> 低内存备注：工程已开启 MDG `disableRecompilation = true`，跳过反编译/重编译流水线以避免 4GB 以下无 swap 环境 OOM。

## 快速使用

1. 将 `mcbridge-2.2.0.jar` 放入 Minecraft `mods` 目录。
2. 启动游戏，外部 AOH 页面加载 `mcbridge` 插件。
3. 在 Bridge 面板填写本地地址；默认回环地址为 `http://127.0.0.1:25580`。
4. 需要局域网其他设备访问时，在面板切换到 LAN 绑定，并配置主 Token 或插件 Token。
5. 插件可读取聊天历史、保存聊天行为配置，并通过 `/chat/reply` 发送 AI 回复。

## 配置文件

配置文件位于运行目录下 `config/mcbridge-common.toml`。

### 连接与鉴权

| 配置项 | 默认值 | 说明 |
|---|---:|---|
| `enabled` | `true` | 是否启动桥接 HTTP 服务。 |
| `bind_mode` | `LOOPBACK` | `LOOPBACK` 仅绑定 `127.0.0.1`；`LAN` 绑定 `0.0.0.0`，允许局域网设备访问。 |
| `port` | `25580` | 桥接服务端口。 |
| `token` | 空 | 全局主 Token。为空时只允许回环地址；配置 Token 后，主 Token 拥有全部动作权限，插件独立 Token 按能力清单授权。 |
| `allow_cors` | `true` | 是否允许浏览器跨域调用。 |
| `max_body_kb` | `64` | JSON 请求体大小上限。 |

### 聊天行为

| 配置项 | 默认值 | 说明 |
|---|---:|---|
| `chat_enabled` | `true` | 是否采集聊天历史。 |
| `watch_other_players` | `true` | 是否记录其他玩家消息。 |
| `ignore_self` | `true` | 客户端侧是否忽略本地玩家自己发送的消息。 |
| `include_system_messages` | `false` | 是否记录普通网络系统消息。 |
| `chat_capture_actionbar` | `true` | 是否采集 Actionbar 覆盖层提示，写入独立 UI 快照。 |
| `chat_capture_titles` | `true` | 是否采集标题与字幕，写入独立 UI 快照。 |
| `chat_capture_toasts` | `false` | 是否采集 Toast 通知，写入独立 UI 快照。 |
| `chat_capture_local_chat` | `true` | 是否采集直接写入客户端聊天框的本地条目，写入独立 UI 快照。 |
| `reply_prefix` | `[AI]` | AI 回复前缀，用于区分玩家消息和 AI 消息。 |
| `reply_style` | `PREFIX` | `PREFIX` 输出 `[前缀] 消息`；`PREFIX_AND_TARGET` 输出 `[前缀] 目标: 消息`。 |
| `chat_filter_mode` | `ALL` | `ALL` 全部记录；`WHITELIST` 只记录名单内玩家；`BLACKLIST` 排除名单内玩家。 |
| `filtered_players` | 空 | 白名单或黑名单玩家名，不区分大小写。 |
| `chat_max_history` | `200` | 内存保留消息条数，范围 10–2000；旧消息自动丢弃。 |
| `chat_batch_mode` | `SINGLE` | `SINGLE` 逐条写入历史；`BUFFERED` 先进入待打包缓冲，达到阈值或手动 flush 后写入历史。 |
| `chat_batch_threshold` | `3` | 缓冲模式下自动 flush 的消息条数，范围 1–20。 |
| `chat_batch_include_system` | `false` | 系统消息是否也进入缓冲；默认绕过缓冲直接写入历史。 |
| `chat_batch_pending_limit` | `100` | 待打包缓冲上限，范围 10–500；超出后最旧待打包消息自动 flush。 |

### 保留的 Agent/主机工具配置

旧版内置 Agent 运行时、文件工具和终端命令工具保留，供 `/agent/*` 端点调用；游戏内不再有 HUD 命令入口。

| 配置项 | 默认值 | 说明 |
|---|---:|---|
| `agent_enabled` | `true` | 游戏内 Agent 运行时总开关。 |
| `host_access_enabled` | `true` | 本机文件、CMD、查询和游戏动作工具的总开关。 |
| `game_action_enabled` | `true` | 主机访问总开关下的游戏动作开关。 |
| `disabled_tools` | 空 | 按工具名禁用工具；工具定义仍保留在清单中。 |
| `workspace_root` | `config/mcbridge/agent-workspace` | Agent 本机文件工作区根目录。 |
| `fs_mode` | `WORKSPACE` | `WORKSPACE` 工作区内可写；`READ_OUTSIDE` 目录外只读；`ABSOLUTE` 允许主机绝对路径读写。 |
| `cmd_mode` | `BLOCKLIST` | `BLOCKLIST` 拦截危险命令；`WHITELIST` 只允许白名单；`UNRESTRICTED` 不拦截但记录日志。 |
| `cmd_whitelist` | 空 | 逗号分隔的命令/前缀白名单，仅 `WHITELIST` 模式生效。 |
| `cmd_timeout_sec` | `30` | 单次 CMD 超时秒数，硬上限 120。 |
| `cmd_max_output_chars` | `20000` | 单次文件/CMD 工具结果截断字符数。 |
| `agent_max_loops` | `20` | 单次 Agent 任务最大模型循环轮次。 |
| `agent_max_tool_calls` | `60` | 单次 Agent 任务最大工具调用次数。 |
| `agent_base_url` | 空 | 本地兜底 OpenAI 兼容 Base URL；AOH 推送预设优先。 |
| `agent_api_key` | 空 | 本地兜底 API Key；不写入日志、聊天正文或工具结果。 |
| `agent_model` | 空 | 本地兜底模型名。 |
| `agent_temperature` | `0.3` | 本地兜底采样温度。 |

## 聊天端点

### `GET /chat/messages`

读取内存聊天历史。

Query 参数：

| 参数 | 默认值 | 说明 |
|---|---:|---|
| `since` | `0` | 只返回 ID 大于该值的消息。 |
| `limit` | `200` | 本次返回条数，上限 2000。 |

响应示例：

```json
{
  "ok": true,
  "messages": [
    {
      "id": 1,
      "time": 1765600000000,
      "side": "client",
      "sender": "System",
      "uuid": "",
      "message": "There are 1 of a max of 8 players online: Dev",
      "system": true,
      "target": "",
      "source": "ClientChatReceivedEvent.System",
      "batchId": "",
      "batchIndex": 0,
      "batchSize": 1,
      "batchReason": "single"
    }
  ],
  "count": 1,
  "latestId": 1
}
```

### `GET /chat/pending`

读取缓冲模式下尚未 flush 的待打包消息、条数、阈值和最旧时间。逐条模式下 `pendingCount` 应为 `0`。

### `POST /chat/flush`

手动把当前待打包消息 flush 成一个批量组并写入聊天历史。请求体可选：

```json
{ "reason": "panel" }
```

`reason` 可记录 `panel`、`shortcut`、`script`、`threshold` 或 `limit`；响应包含 `batchId`、`messageCount` 和批量消息列表。游戏内默认快捷键为 `J`，可在原版控制选项中改键；AOH 面板按钮和 `Ctrl+Enter` 也会触发手动 flush。

### `GET /chat/config`

读取当前聊天行为配置快照。

### `POST /chat/config`

保存聊天行为配置。仅回环身份、主 Token 或全局身份可修改。

请求体示例：

```json
{
  "chatEnabled": true,
  "watchOtherPlayers": true,
  "ignoreSelf": false,
  "includeSystemMessages": true,
  "replyPrefix": "[AI]",
  "replyStyle": "PREFIX_AND_TARGET",
  "filterMode": "ALL",
  "filteredPlayers": [],
  "maxHistory": 200,
  "chatBatchMode": "BUFFERED",
  "chatBatchThreshold": 3,
  "chatBatchIncludeSystem": false,
  "chatBatchPendingLimit": 100
}
```

### `POST /chat/reply`

发送一条 AI 回复。客户端侧走聊天消息，专用服务端侧走 `say` 广播。

请求体：

| 字段 | 必填 | 说明 |
|---|---|---|
| `message` | 是 | 回复正文，不能为空。 |
| `target` | 否 | 目标玩家名；`PREFIX_AND_TARGET` 样式会附带该名。 |
| `prefix` | 否 | 覆盖本次回复前缀。 |
| `style` | 否 | 覆盖本次回复样式：`PREFIX` 或 `PREFIX_AND_TARGET`。 |

示例：

```bash
curl -X POST http://127.0.0.1:25580/chat/reply \
  -H 'Content-Type: application/json' \
  -d '{"message":"hello from bridge","target":"RegressionPlayer","prefix":"[AI-TEST]","style":"PREFIX_AND_TARGET"}'
```

### `POST /chat/clear`

清空当前内存聊天历史。仅回环身份、主 Token 或全局身份可调用。

## 通用状态与动作端点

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

返回桥接端、版本、监听模式、可用工具列表和当前调用方身份。

### `GET /state`

返回玩家、世界、背包、准星目标等状态快照。客户端与专用服务端返回字段按所在端能力有所不同。

### `GET /ui/state`

返回不经过聊天网络通道的客户端界面元素快照：Actionbar、标题/字幕、Toast 通知和本地聊天条目。这些内容单独返回，不进入聊天历史；各分类由对应配置开关控制。

### `GET /players`

返回在线玩家列表。

### `GET /screenshot`

客户端返回 PNG 截图；专用服务端没有帧缓冲，返回 `501`。截图只有在宿主/模型声明视觉输入支持时才能被 AI 直接查看；插件会把 Base64 尽量写入 VFS，并在结果中标记 `visionSupported`。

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

### 客户端动作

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

### 专用服务端动作

| 动作 | 参数 | 说明 |
|---|---|---|
| `state` | 无 | 返回服务端状态、玩家数量和世界信息。 |
| `players` | 无 | 返回在线玩家。 |
| `command` | `command`、`player`（可选） | 以控制台或指定玩家身份执行命令。 |
| `say` | `message` | 向全服广播一条消息。 |
| `nearby_entities` | `player` 或 `x/y/z`、`radius` | 查询指定中心附近实体。 |
| `block_at` | `x`、`y`、`z` | 查询主世界指定坐标方块。 |

## 配对与插件鉴权

配对流程在内存中完成：待配对请求 10 分钟过期，会话 Token 存活到游戏进程退出；游戏重启后旧 Token 立即失效。完整配对码和会话 Token 不写入 URL、日志或对话存档。

- `POST /auth/start`：发起配对或刷新已有配对请求。
- `POST /auth/verify`：用游戏内审批得到的 6 位配对码换取会话 Token。
- `GET /auth/pending`：返回脱敏后的待配对请求。
- `GET /auth/sessions`：返回会话摘要，不回显 Token 原文。
- `GET /plugins`：返回已登记插件摘要，不包含 Token 原文。
- `POST /plugins/register`：登记或更新 AOH 同步插件身份。

鉴权规则：

- 未配置全局 Token：只有 `127.0.0.1` / `::1` 来源可匿名调用；已登记插件也可携带独立 Token。
- 全局主 Token：拥有全部动作权限。
- 插件独立 Token：只允许读取类动作和 `capabilities` 清单中列出的动作；未授权动作返回 `403`。
- `chat_reply` 能力：插件清单包含 `chat` 或 `chat_reply` 即可调用 AI 回复端点。

请求头格式：

```http
Authorization: Bearer <主Token或插件Token>
```

Token 比较使用常量时间比较，避免时序侧信道。

## 保留的 Agent 主机工具

### 文件工具

`list_files`、`read_file`、`write_file`、`append_file`、`edit_file`、`create_dir`、`move_path`、`delete_path`、`search_files`。路径默认相对工作区；`abs:` 前缀可引用主机绝对路径，但仅在 `ABSOLUTE` 模式下允许写入。

### 终端命令工具

`run_cmd` 参数：`command`、`cwd`（可选）、`timeout_sec`（可选）。Windows 使用 `cmd.exe /c`；macOS 优先 `/bin/zsh -c`；Linux 优先 `/bin/bash -c`，不可用时回退 `/bin/sh -c`。`BLOCKLIST` 拦截格式化、递归删除、关机、账户/防火墙/注册表修改等危险命令；`WHITELIST` 只执行配置前缀；`UNRESTRICTED` 跳过拦截但仍受超时和输出截断约束。

## 线程模型

HTTP 工作线程不会直接读写游戏世界。客户端查询和动作会提交到 Minecraft 游戏线程执行；专用服务端会提交到服务器线程执行。单次桥接调用默认等待 5 秒，超时会返回错误。

## 工程结构

```text
src/main/java/com/qiujunawa/mcbridge/
├── McBridge.java                  # 模组入口与配置注册
├── config/BridgeConfig.java        # 桥接、聊天、Agent/主机工具配置定义
├── chat/ChatHistory.java           # 有界线程安全聊天历史
├── chat/ChatCaptureClient.java     # 客户端聊天事件采集
├── chat/ChatCaptureServer.java     # 专用服务端聊天事件采集
├── http/BridgeApi.java             # 桥接端能力接口
├── http/BridgeServer.java          # 本地 HTTP 服务、路由、鉴权、CORS
├── http/BridgePluginRegistry.java  # 插件身份、独立 Token、能力清单与持久化
├── http/BridgePairing.java         # 内存配对流程
├── http/Json.java                  # 零依赖 JSON 读取/序列化工具
├── agent/                          # 会话、LLM 客户端、运行时与工具注册
├── agent/tool/                     # 本机文件、CMD 与游戏动作工具
├── client/ClientBridge.java         # 客户端状态、动作、截图实现
├── client/ChatBatchKeyBinding.java   # 待打包消息 flush 按键注册
├── client/ChatBatchKeyHandler.java  # 客户端 tick 消费 flush 按键
├── client/BridgeCommands.java       # 配对审批命令
└── server/ServerBridge.java         # 专用服务端状态、命令、查询实现
```

## 安全注意事项

- 不要在公网暴露桥接端口。
- LAN 模式必须配置强 Token。
- `command`、`chat`、`attack`、`use` 等动作会影响游戏内状态或角色行为，应只授权给可信调用方。
- 桥接本身不要求访问外部 LLM；AI 回复使用哪个模型或 API 由 AOH 插件侧配置决定。
- 游戏内 Agent 的文件读写与 CMD 执行属于高能力边界；`ABSOLUTE` 文件模式、`UNRESTRICTED` CMD 模式和命令白名单都应由本机用户显式选择。
- API Key、Token 和密码不得写入工作区文件、聊天消息、HUD 正文或工具结果；本地配置文件仍受本机账号保护。

## 旧版备份

旧版 1.5.6 完整源码、旧版 JAR 和历史文档保留在同级目录 `mcbridge-legacy-1.5.6`，用于回退旧版内嵌浏览器方案。远端 `mcbridge-neoforge` 历史提交仍可追溯旧实现。

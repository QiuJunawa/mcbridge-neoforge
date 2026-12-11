# MC Bridge — NeoForge 1.21.1 插件/模组桥接

本模组在 Minecraft 进程内嵌一个本地 JSON HTTP 服务，供外部插件、自动化工具或 AI 客户端查询游戏状态、执行动作并读取客户端截图。它不包含、也不修改任何 HTML 前端页面；调用方通过 HTTP/JSON 与模组通信。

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
├── client/ClientBridge.java    # 客户端状态、动作、截图实现
└── server/ServerBridge.java    # 专用服务端状态、命令、查询实现
```

## 安全注意事项

- 不要在公网暴露桥接端口。
- 局域网模式必须配置强 Token。
- `command`、`chat`、`attack`、`use` 等动作会影响游戏内状态或角色行为，应只授权给可信调用方。
- 本模组不内置 Web 面板；如果需要网页调用，应由外部受控前端通过上述 HTTP 接口接入。

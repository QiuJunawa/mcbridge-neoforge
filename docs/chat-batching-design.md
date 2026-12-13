# 玩家消息批量打包设计（mcbridge 2.1.0 已实现）

## 已确认决策

- **打包方向**：入站玩家消息打包。多条玩家发言先进入待处理缓冲，达到阈值、游戏内按键或 AOH 面板触发后，再作为一个批量消息组暴露给外部 AI 插件。
- **触发位置**：游戏内 NeoForge 按键 + AOH 面板按钮/网页快捷键。
- **默认模式**：逐条发送，兼容 2.0.0 现有行为；需要时在 Bridge 面板切换为缓冲打包。
- **不打包出站 AI 回复**：本次不合并 AI 回复消息，`/chat/reply` 仍保持一条回复一次调用。

## 现状

2.0.0 的链路是：

1. 客户端或服务端聊天事件写入内存 `ChatHistory`。
2. 外部 AOH 插件通过 `GET /chat/messages?since=<id>&limit=<n>` 拉取历史。
3. AI 工具判断是否回应；插件再调用 `POST /chat/reply` 发送一条带前缀回复。

现有历史端点已经是批量拉取，但消息在捕获时立即进入历史，没有“暂存待打包”状态。

## 目标行为

### 逐条模式（默认）

`chat_batch_mode = SINGLE`：

- 捕获到符合过滤规则的玩家消息后，立即写入历史。
- 插件调用 `/chat/messages` 即可看到。
- 行为与 2.0.0 完全兼容。

### 缓冲打包模式

`chat_batch_mode = BUFFERED`：

- 符合规则的玩家消息先进入 pending 缓冲，不直接出现在 `/chat/messages`。
- 当 pending 条数达到 `chat_batch_threshold` 时，自动 flush 成一个批量组。
- 游戏内按键、AOH 面板“立即打包”按钮或面板快捷键可手动 flush。
- flush 后，整组消息写入历史，并附带同一个 `batchId`、序号和批量原因。
- 系统消息按现有 `include_system_messages` 配置处理；默认不进入玩家消息缓冲，避免等待打包导致系统反馈丢失。

## 配置项建议

| 配置项 | 默认值 | 范围/枚举 | 说明 |
|---|---:|---|---|
| `chat_batch_mode` | `SINGLE` | `SINGLE`、`BUFFERED` | 入站消息是否先缓冲打包。 |
| `chat_batch_threshold` | `3` | 1–20 | 达到多少条玩家消息后自动 flush。 |
| `chat_batch_include_system` | `false` | 布尔 | 系统消息是否也进入缓冲；默认绕过缓冲。 |
| `chat_batch_pending_limit` | `100` | 10–500 | pending 上限；超出后最旧消息自动 flush，避免无限堆积。 |

快捷键默认绑定建议为 `J`，仅在游戏内生效；玩家可在原版“控制”选项中改键。按键绑定由 NeoForge/原版选项持久化，不写入 mcbridge 配置文件。

## 后端端点

### `GET /chat/pending`

返回当前待打包缓冲状态：

```json
{
  "ok": true,
  "mode": "BUFFERED",
  "threshold": 3,
  "pendingCount": 2,
  "oldestTime": 1765600000000,
  "messages": [
    { "id": 101, "sender": "Steve", "message": "有人在吗", "time": 1765600000000 }
  ]
}
```

### `POST /chat/flush`

手动打包 pending 消息。请求体可选：

```json
{ "reason": "shortcut" | "panel" | "threshold" | "limit" }
```

响应：

```json
{
  "ok": true,
  "flushed": true,
  "reason": "panel",
  "batchId": "b-1765600000000-7",
  "messageCount": 2,
  "messages": []
}
```

### `GET /chat/messages`

保持兼容。flush 后的历史消息新增可选字段：

| 字段 | 说明 |
|---|---|
| `batchId` | 本次 flush 生成的批量组 ID；逐条模式为空。 |
| `batchIndex` | 在批量组内的序号，从 0 开始。 |
| `batchSize` | 该批量组总条数。 |
| `batchReason` | `threshold`、`shortcut`、`panel`、`limit` 或手动调用。 |

### `GET/POST /chat/config`

新增上述批量配置字段。读取返回当前快照；修改仍要求回环身份、主 Token 或全局身份。

## 触发方式

### 游戏内按键

- 在客户端注册 `KeyMapping`，默认 `J`。
- 监听 `ClientTickEvent.Post`，用 `consumeClick()` 消费点击。
- 按键后调用桥接层 flush；客户端缓冲和服务端缓冲分别按所在端处理。
- 不打开 GUI、不注册内嵌网页，也不恢复旧 HUD。

### AOH 面板

- Bridge 面板新增批量模式、阈值、pending 条数和“立即打包”按钮。
- 面板可见时支持 `Ctrl+Enter` 手动 flush。
- 面板定时刷新 pending 计数；不做高频轮询，复用现有刷新节奏。

## 线程与并发

- pending 缓冲使用线程安全队列。
- HTTP 工作线程不直接访问游戏世界；消息入队只复制已采集的文本字段。
- flush 写入历史时按客户端/服务端线程约束执行。
- 插件鉴权：读取 pending 需要 `chat` 能力或全局身份；flush 需要 `chat`/`chat_reply` 能力或全局身份。

## 边界与风险

- 缓冲模式下，AI 在 flush 前看不到未打包消息；面板必须清晰显示 pending 条数。
- 不同玩家、不同目标的消息会进入同一批量组；AI 需按每条消息的 `sender` 区分回复对象。
- 暂不做空闲超时自动 flush；第一版只支持条数阈值、按键和手动按钮。
- 专用服务端的 `ServerChatEvent` 采集链路仍需联机回归。
- 若阈值设为 1，`BUFFERED` 模式退化为接近逐条，但仍会经过一次 flush 包装。

## 实施拆分

1. Java 配置与批量缓冲模型：模式、阈值、pending 上限、批量 ID。
2. 采集器接入缓冲：逐条直接写历史；缓冲模式先入 pending。
3. 新增 pending/flush 端点与配置透传。
4. 客户端按键注册与 tick flush。
5. AOH 插件面板：模式、阈值、pending 列表、flush 按钮和 `Ctrl+Enter`。
6. 回归脚本：逐条模式兼容、缓冲阈值自动 flush、手动 flush、配置保存读取。

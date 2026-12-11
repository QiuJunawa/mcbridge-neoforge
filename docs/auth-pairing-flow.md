# AOH ↔ mcbridge 配对认证与 AI Key 传输方案

## 已确认参数

- 配对身份由模组侧生成一次性配对码。
- 第一版只传输 AOH 当前激活 AI 预设。
- 配对码有效期 10 分钟，验证成功后即作废。
- 会话 Token 不设固定墙钟过期时间，存活到 Minecraft 游戏进程终止；游戏重启后会话 Token 立即失效，需要重新配对。
- 默认只绑定回环地址 `127.0.0.1`；局域网模式必须作为后续单独风险评估项。

## 目标流程

```text
游戏进程
  │ 生成一次性配对码 + 待配对 pairId
  │ 打开带参 AOH URL（URL 不带完整配对码）
  ▼
AOH 主 HTML
  │ 解析 plugins / pair / hint / bridge 参数
  │ 弹窗说明插件权限：可读取当前 AI 预设并发送到本机桥接
  │ 用户确认后安装并启用 mcbridge 插件
  │ 清理地址栏参数
  ▼
mcbridge 插件
  │ 读取待配对残缺信息，弹出输入框
  │ 用户输入游戏中显示的完整配对码
  │ 走 /auth/start → /auth/verify 完成挑战应答
  │ 模组返回进程生命周期内的会话 Token
  │ 读取当前激活 AI 预设，调用 /ai/credential 保存
  ▼
mcbridge 模组
  │ 内存中保存会话 Principal / scope / 最后活跃时间
  │ 退出或停止桥接服务时清空会话表
  │ 凭证摘要可落盘，API Key 不进入日志和响应摘要
```

## 1. URL 深链参数

建议链接形态：

```text
https://<aoh-host>/?plugins=mcbridge&pair=<pair-id>&hint=ab…yz&bridge=127.0.0.1:25580
```

| 参数 | 必填 | 说明 |
|---|---:|---|
| `plugins` | 是 | 插件库插件 id，当前为 `mcbridge`。 |
| `pair` | 是 | 模组生成的待配对会话引用标识，不包含完整配对码。 |
| `hint` | 否 | 配对码首尾残缺提示，例如 `ab…yz`。 |
| `bridge` | 否 | 模组桥接地址；默认 `127.0.0.1:25580`。 |

约束：

- 完整配对码、API Key 都不能出现在 URL。
- 宿主解析参数后必须用 `history.replaceState` 清除查询串，避免进入浏览器历史或截图。
- 深链参数只作为插件待配对状态，不直接授予任何游戏动作权限。

## 2. 模组侧配对模型

### 2.1 两类凭证

| 凭证类型 | 存储位置 | 生命周期 | 用途 |
|---|---|---|---|
| 配对码 | 内存待配对表，不落盘 | 10 分钟、一次性 | 用户在 AOH 弹窗中补全，证明本端与游戏属于同一用户。 |
| 会话 Token | 内存会话表，不落盘 | 到游戏进程终止为止 | 配对成功后代替长期共享密钥，访问后续桥接端点。 |

> 第一版不做“游戏重启后免重新配对”。可信身份元数据可以落盘，但会话表不持久化；下次游戏进程启动后，浏览器侧旧会话 Token 会被判定无效，重新走配对流程。

### 2.2 内存状态

`pendingPairings`：

| 字段 | 说明 |
|---|---|
| `pairId` | 待配对引用标识。 |
| `codeHash` | 配对码哈希或 HMAC 派生指纹，不保存明文配对码。 |
| `hint` | 首尾残缺提示。 |
| `createdAt` | 生成时间。 |
| `expiresAt` | 10 分钟后过期。 |
| `status` | `pending` / `verified` / `rejected` / `expired`。 |
| `scopes` | 拟授予范围，第一版默认 `state`、`ai_credential`；动作范围按需授权。 |

`sessions`：

| 字段 | 说明 |
|---|---|
| `sessionToken` | 随机不透明会话密钥。 |
| `principal` | 插件 id、名称、来源、可信标记、能力清单。 |
| `scopes` | 该会话允许的端点/动作范围。 |
| `createdAt` | 配对成功时间。 |
| `lastSeen` | 最后一次成功调用时间。 |

`BridgeServer.stop()`、模组卸载或 JVM 关闭时，必须清空 `pendingPairings` 与 `sessions`。

### 2.3 配对发起入口

第一版由客户端命令 `/mcbridge pair` 发起：

1. 模组在内存生成 `pairId`、随机配对码和首尾 `hint`。
2. 完整配对码显示在游戏聊天或模组日志中，不写入深链 URL。
3. 模组读取配置项中的 AOH 基础地址，打开：
   ```text
   <aohBase>/?plugins=mcbridge&pair=<pairId>&hint=<hint>&bridge=127.0.0.1:25580
   ```
4. 专用服务端第一版不提供浏览器打开入口；需要配对时在客户端游戏进程内执行该命令。

### 2.4 配对端点

#### `POST /auth/start`

请求体：

```json
{
  "pairId": "pair-xxx",
  "pluginId": "mcbridge",
  "hint": "ab…yz"
}
```

响应：

```json
{
  "ok": true,
  "sessionId": "auth-xxx",
  "challenge": "nonce-xxx",
  "expiresIn": 600
}
```

模组按 `pairId` 找到待配对记录，校验未过期、状态仍为 `pending`，返回一次性服务端 nonce。

#### `POST /auth/verify`

请求体：

```json
{
  "pairId": "pair-xxx",
  "sessionId": "auth-xxx",
  "token": "<用户补全的完整配对码>",
  "timestamp": 1797000000,
  "nonce": "nonce-xxx",
  "signature": "<HMAC-SHA256>"
}
```

签名规范化字符串：

```text
pairId + "\n" + sessionId + "\n" + nonce + "\n" + timestamp + "\n" + pluginId
```

校验项：

- `pairId` 存在且未过期；
- 配对码指纹与 `codeHash` 常量时间比较一致；
- 时间戳在 5 分钟窗口内；
- nonce 未被重放；
- HMAC 签名一致；
- 验证成功后把该配对码标记为 `verified`，不可再次使用。

成功响应：

```json
{
  "ok": true,
  "sessionToken": "sess-xxx",
  "scope": ["state", "ai_credential"],
  "caller": {
    "id": "mcbridge",
    "source": "aoh_pair",
    "trusted": true
  }
}
```

会话 Token 只在内存会话表中保存；不写入模组配置文件。

### 2.5 AI 凭证端点

#### `POST /ai/credential`

必须携带有效会话 Token：

```http
Authorization: Bearer <sessionToken>
```

请求体：

```json
{
  "profileName": "默认",
  "baseUrl": "https://api.example.com/v1",
  "model": "deepseek-chat",
  "apiKey": "<当前激活预设的 API Key>",
  "sourcePluginId": "mcbridge"
}
```

模组保存凭证后只返回脱敏摘要：

```json
{
  "ok": true,
  "storedAt": "2026-12-11T22:00:00Z",
  "profileName": "默认",
  "maskedKey": "sk-…ab12",
  "model": "deepseek-chat"
}
```

约束：

- 未配对会话不能调用该端点。
- API Key 不写入模组日志、`/plugins` 摘要、`/info` 调用者信息或错误消息。
- 第一版凭证落盘仍属于本机本地存储；它不是强加密保险箱，后续如需跨平台安全存储再评估 Keystore / DPAPI / Keychain。

#### `GET /ai/credential`

返回已保存凭证的脱敏元信息，不返回 `apiKey` 原文。

## 3. 宿主 `Agent-On-HTML` 改动

### 3.1 启动期 URL 解析

插入位置：VFS 初始化完成、批量启动已启用插件之前。

流程：

1. 读取 `location.search` 中的 `plugins`、`pair`、`hint`、`bridge`。
2. 按 `plugins` 定位插件库条目，拉取插件代码。
3. 已安装：
   - 未启用：弹启用确认；
   - 已启用：把待配对参数写入插件私有配置后重载。
4. 未安装：走一次合并授权弹窗，确认后安装并直接启用。
5. 写入插件配置后调用 `history.replaceState` 清除查询参数。

### 3.2 合并授权弹窗

深链场景应把“安装”和“启用”合并成一次确认，避免用户看到两次权限弹窗。弹窗必须明确展示：

- 插件来源 URL；
- 代码摘录；
- 插件可读取当前 AI 预设；
- 插件可把 API Key 发送到本机 mcbridge 桥接；
- 只应安装/启用审核过的插件。

### 3.3 插件 API 补充

现有 `AgentAPI` 只暴露 VFS、cfg、toast、defineTool、导航、设置页等入口。配对流程需要补充：

- `AgentAPI.confirm(message, opts)`：包装宿主 `customConfirm`；
- `AgentAPI.prompt(message, opts)`：包装宿主 `customPrompt`，用于输入完整配对码；
- 可选 `AgentAPI.getDeepLinkParams()`：读取本次启动解析出的待配对参数。

## 4. AOH 插件 `mcbridge.js` 改动

### 4.1 本地状态

插件私有 VFS 配置：

```json
{
  "baseUrl": "http://127.0.0.1:25580",
  "pairId": "pair-xxx",
  "hint": "ab…yz",
  "sessionToken": "sess-xxx",
  "pairedAt": 1797000000,
  "timeoutMs": 5000
}
```

说明：

- `sessionToken` 只在浏览器插件侧缓存，用于同一游戏进程内刷新页面后复用；游戏重启后模组侧已清空，插件收到 401 后应清除旧会话并重新配对。
- 配置文件不保存 API Key；AOH 原本的预设配置仍留在宿主 `/config/ai-profiles.json`。

### 4.2 配对流程

1. 插件加载后读取待配对参数。
2. 若存在 `pairId` 且没有有效会话，弹出配对码输入框。
3. 调用 `/auth/start` 获取 nonce。
4. 计算 HMAC 签名并调用 `/auth/verify`。
5. 成功后保存会话 Token，读取当前激活预设。
6. 调用 `/ai/credential` 保存 AI 预设。
7. 后续桥接请求统一携带会话 Token。

### 4.3 工具边界

建议新增或内部使用：

| 工具/内部方法 | 作用 |
|---|---|
| `mcbridge_pair_status` | 返回是否已配对、当前 caller、scope、桥接地址；不返回 Token 原文。 |
| `mcbridge_push_ai_credential` | 把当前激活预设推送到模组；调用前应明确这是敏感凭证传输。 |

现有 `mcbridge_register` 不再作为匿名开放注册入口；后续要么要求主 Token/有效会话，要么替换为配对成功后的身份登记。

## 5. 实施顺序

1. **模组鉴权骨架**：待配对表、内存会话表、`/auth/start`、`/auth/verify`、进程退出清理。
2. **模组凭证端点**：`/ai/credential` 写入与脱敏读取，收敛开放注册接口。
3. **宿主深链安装**：URL 解析、合并授权、安装并启用、参数清理、插件 `confirm/prompt` API。
4. **AOH 插件配对**：待配对状态、输入弹窗、签名验证、会话 Token 缓存、当前预设推送。
5. **联调复测**：本地回环连通性、HTTPS 页面访问 `http://127.0.0.1`、游戏重启后旧会话失效、浏览器刷新后同进程复用会话。

## 6. 已知风险与约束

- 宿主仓库当前本地分支落后远端多个提交；实施宿主改动前必须先快进拉取最新代码。
- HTTPS 页面访问 `http://127.0.0.1` 可能受浏览器混合内容策略影响，需要实测。
- 若 AOH 以 `file://` 打开，浏览器对本地 HTTP 服务的 fetch 行为可能与普通网页不同。
- 已启用插件在页面主作用域运行，运行时本来就能读取已解密的 API Key；弹窗授权不能取消这个运行时风险。
- 模组本地凭证文件不是安全保险箱；LLM Key 应设置额度上限并支持轮换。
- 当前实现尚未验证真实世界内客户端动作、截图像素内容和 LAN 鉴权分支，本次配对改动不覆盖这些遗留复测项。

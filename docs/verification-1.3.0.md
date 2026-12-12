# mcbridge 1.3.0 云端验证记录

- 验证日期：2026-12-12
- 运行环境：Linux 云主机、Xvfb `:99.0`、JDK 21.0.13.1、NeoForge 21.1.176、Minecraft 1.21.1
- 构建命令：`JAVA_HOME=/home/user/jvm/jdk-21.0.13.1+2 ./gradlew build --console=plain`
- 版本元数据：`gradle.properties`、`McBridge.MOD_VERSION` 与 `checkModVersion` 均为 `1.3.0`

## 1. 本轮完成项

### 1.1 配置屏工具列表滚动

第六栏「工具开关」不再把 21 个工具直接展开为不可裁剪的 Widget：

- 工具按文件、终端、游戏查询、游戏动作、其他分组，构建为可滚动行模型。
- 视口使用 `enableScissor` 裁切，底部工具不会被屏幕边界裁掉。
- 鼠标滚轮按 24 像素/格滚动，越界自动钳制；内容超出视口时右侧绘制滚动条。
- 点击命中按当前滚动偏移计算；分组标题行不响应工具开关点击。
- 切换侧边栏分类或工具开关状态变化后，滚动位置与行模型重建。

编译通过；854×480 窗口内的目视滚动、拖到边界时的滚动条比例和真机鼠标滚轮手感仍需到家复测。

### 1.2 模组侧配对鉴权骨架

新增 `BridgePairing` 内存配对与会话存储：

- `POST /auth/start`：创建待配对请求，或按已有 `pairId` 回传 `nonce` 与过期时间。
- `POST /auth/verify`：校验 `pairId`、`nonce` 和 6 位审批码，成功后返回会话 Token。
- `GET /auth/pending`：脱敏列出待配对请求、审批状态与过期时间。
- `GET /auth/sessions`：脱敏列出会话身份、能力与过期时间。
- 待配对请求 10 分钟过期；会话仅存活在游戏进程内，游戏重启后旧 Token 立即失效。
- `BridgeServer.stop()` 清空待配对表和会话表；`/auth/start`、`/auth/verify` 不要求已有 Token。

游戏内命令：

| 命令 | 行为 |
|---|---|
| `/ai pair` | 创建待配对请求并打开内嵌网页。 |
| `/ai pair list` | 查看待配对请求、审批状态和过期时间。 |
| `/ai pair approve <pairId>` | 批准请求并在聊天中显示 6 位配对码。 |
| `/ai pair reject <pairId>` | 拒绝并作废请求。 |

### 1.3 JShell 配对链路复测

在已编译类路径上直接调用配对存储验证：

1. `start` 返回 `pairId`、`nonce`、申请能力与 `expiresAt`。
2. `approve` 返回长度 6 的审批码；错误码 `000000` 被拒绝，返回 `Pairing nonce or code does not match.`。
3. 正确审批码 `verify` 成功，返回会话 Token、插件 ID、名称和能力清单。
4. 用会话 Token 调用 `authenticate` 能解析出 `source=pairing` 的 Principal，能力清单与申请一致。
5. `verify` 成功后待配对记录被消耗；再次使用旧 `pairId` 应视为不存在或已过期。

### 1.4 运行中 HTTP 冒烟复测

通过 `./gradlew runClient` 拉起真实 NeoForge 客户端后，桥接服务已在 `127.0.0.1:25580` 启动：

1. `GET /health` 返回 `{"ok":true,"status":"up"}`；`GET /info` 返回模组版本 `1.3.0`、绑定模式 `LOOPBACK` 与端侧身份。
2. `POST /auth/start` 返回 `pairId`、`nonce`、`pluginId`、`pluginName`、`capabilities` 与 `expiresAt`；重复传入同一 `pairId` 时回传相同 `nonce` 和过期时间。
3. `GET /auth/pending` 只列出脱敏待配对摘要，不回显审批码；`GET /auth/sessions` 初始为空，不回显 Token 原文。
4. 未批准请求调用 `POST /auth/verify` 返回 `400`；携带无效 Bearer Token 访问受保护端点返回 `401`，回环可信身份可按既有策略访问。
5. 响应头包含 `Access-Control-Allow-Origin: *`、允许的方法与 `Authorization, Content-Type` 头。

正确审批码换取会话、会话 Principal 解析与能力清单一致性仍由 1.3 节 JShell 链路覆盖；游戏内审批码到 WebView 的完整闭环留待真机复测。

### 1.5 AOH 宿主与插件配对接入

宿主启动层新增运行时参数：

- `pair`：模组侧待配对请求 ID。
- `hint`：配对提示/过期时间。
- `bridge`：覆盖默认桥接地址，可写成 `127.0.0.1:25580`。

插件 `mcbridge.js`：

- 读取并缓存 `pairId`、`nonce`、`hint`、`sessionToken`、`pairedAt` 到私有 VFS。
- `mcbridge_pair_status`：返回配对状态、桥接地址、能力与会话缓存状态，不回显 Token 原文。
- `mcbridge_pair`：发起/完成配对；未传审批码时通过宿主输入框索取；成功后推送当前 AI 预设到模组。
- 桥接请求优先携带会话 Token；收到 `401` 时清掉失效会话 Token 并持久化。
- 宿主在插件加载完成后通过 `history.replaceState` 清掉地址栏查询参数。

JS 语法检查：`mcbridge.js`、`agent.js`、`plugins.js`、`app.js` 均通过 `node --check`。

## 2. 云端未完成的真机项

1. **配置屏目视复测**：滚动条比例、滚轮方向、窄屏裁切、点击命中、重启后 TOML 保留仍需在已加载世界中打开六栏界面检查。
2. **配对真机闭环**：游戏内 `/ai pair` → WebView 深链 → 插件状态 → 输入审批码 → 会话 Token 访问 `/agent/environment` 的完整链路需到家在真实 MC 客户端复测。
3. **世界内游戏动作边界**：攻击可命中实体、可交互方块/实体使用、权限命令、聊天/查询/截图的真实表现仍需补测。
4. **跨终端真机环境**：Linux 下 `bash`、管道、超时、退出码和黑名单已在前一版验证；真实 Windows `cmd.exe`、macOS `zsh/bash` 的命令语法与输出截断仍需对应主机复测。
5. **内嵌网页视图**：MCEF/Chromium 渲染、面板宽度、窄屏回退、输入焦点、纹理释放和 WebView 拖拽未完成实测。
6. **真实 LLM 往返**：本轮只完成配对骨架与协议接入；真实模型返回、流式输出、长消息裁剪和多轮循环仍需后续复测。
7. **专用服务端隔离**：客户端工厂注册已有端侧保护；专用服务端启动、类隔离和端点行为尚未在本轮完整跑通。

## 3. 版本规则

- 当前版本：`1.3.0`。
- `build.gradle` 的 `checkModVersion` 任务校验 `McBridge.MOD_VERSION` 与 `gradle.properties` 的 `mod_version` 一致；后续功能发布需要同时提升这两处版本号。
- AOH 插件清单版本同步为 `0.4.0`。

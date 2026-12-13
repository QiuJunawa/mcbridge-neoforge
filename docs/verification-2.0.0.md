# MC Bridge 2.0.0 回归记录

## 环境

- Minecraft：1.21.1
- NeoForge：21.1.176 开发客户端
- Java：JDK 21
- 测试世界：`RegressionFlat`，单人创造超平坦世界
- 桥接地址：`http://127.0.0.1:25580`
- 回归脚本：`tools/regression_client.py`
- 产物目录：`tools/regression-artifacts/20261213-121750/`

## 验证范围

- 桥接健康检查、版本信息和连接快照。
- 聊天配置读取、保存与恢复。
- 系统消息捕获、AI 回复格式与聊天历史记录。
- 保留的状态、玩家、附近实体、方块查询和游戏动作。
- 客户端截图与右半裁剪图非空检查。
- 配对待审批列表和插件摘要端点。

## 结果汇总

| 项目 | 结果 |
|---|---|
| 回归结论 | `pass: true` |
| 失败 HTTP 调用 | `[]` |
| 客户端退出码 | `143`（脚本正常 SIGTERM 结束） |
| 系统消息历史 | 1 条 |
| 回复后历史 | 2 条 |
| 方块挖掘动作 | HTTP 200 |
| 攻击动作 | HTTP 400，准星与半径内无可攻击实体 |

### 聊天链路

配置保存后读取到的 AI 回复消息为：

```text
[AI-TEST] RegressionPlayer: mcbridge remaster reply
```

历史中包含 1 条系统消息和 1 条本地玩家发送的 AI 回复消息；回环身份可读取聊天历史并调用回复端点。

### 游戏动作

- `break_block`：视角朝下后挖掘准星方块成功，返回 `broken: true`。
- `attack`：当前测试世界内没有可攻击实体，返回受控错误 `No attackable entity under the crosshair or within radius.`；这不是桥接崩溃。
- 其他查询、视角、跳跃、快捷栏、使用、聊天和命令动作均返回 HTTP 200。

## 日志噪声

云端无头环境中出现 OpenAL / ALSA 音频设备缺失与 `SoundEngine` 关闭提示，属于无音频设备环境噪声；本次回归未发现 FATAL 或未处理 Exception。

## 未覆盖项

- 专用服务端侧的 `ServerChatEvent` 采集尚未在真机专用服务端回归。
- 真实多玩家“读取他人消息并回复”链路尚未联机验证。
- 跨设备 LAN 访问尚未在真实局域网环境验收；当前连通性证据来自 `127.0.0.1`。
- 本次攻击失败仅说明当前视野内无实体；不代表 `attack` 动作在有实体场景下已经完成联机回归。

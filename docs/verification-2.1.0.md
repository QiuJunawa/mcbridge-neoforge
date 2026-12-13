# MC Bridge 2.1.0 回归记录

## 环境

- Minecraft：1.21.1
- NeoForge：21.1.176 开发客户端
- Java：JDK 21
- 测试世界：`RegressionFlat`，单人创造超平坦世界
- 桥接地址：`http://127.0.0.1:25580`
- 回归脚本：`tools/regression_client.py`
- 产物目录：`tools/regression-artifacts/20261213-130430/`

## 验证范围

- 2.0.0 既有健康检查、版本信息、连接快照、聊天配置、AI 回复、状态/玩家/实体/方块查询和保留游戏动作。
- `SINGLE` 逐条模式兼容：默认待打包数为 0。
- `BUFFERED` 阈值自动打包：阈值为 2 时，第一条进入 pending，第二条到达阈值后自动 flush。
- 手动打包：阈值为 10 时，一条消息先留在 pending，调用 `/chat/flush` 后写入历史。
- 批量历史字段：`batchId`、`batchIndex`、`batchSize`、`batchReason`。
- 客户端截图与右半裁剪图非空检查。

## 结果汇总

| 项目 | 结果 |
|---|---|
| 回归结论 | `pass: true` |
| 失败 HTTP 调用 | `[]` |
| 客户端退出码 | `143`（脚本正常 SIGTERM 结束） |
| 模组版本 | `2.1.0` |
| `SINGLE` 初始 pending | `0` |
| 阈值打包后 pending | `0` |
| 阈值批量条数 | `2`，`batchSize=2`，`batchReason=threshold` |
| 手动打包前 pending | `1` |
| 手动打包条数 | `1`，`batchSize=1`，`batchReason=script` |
| 攻击动作 | HTTP 400，准星与半径内无可攻击实体 |

### 批量聊天链路

1. 初始 `SINGLE` 模式下，`/chat/pending` 返回 `pendingCount=0`。
2. 切换到 `BUFFERED`、阈值 `2` 后：
   - 第一条消息进入 pending，`pendingCount=1`。
   - 第二条消息到达阈值后自动 flush，`pendingCount=0`。
   - 历史中两条消息共享同一 `batchId`，`batchSize=2`，`batchReason=threshold`。
3. 切换到阈值 `10` 后，一条消息留在 pending；调用 `/chat/flush` 后响应 `messageCount=1`，历史记录 `batchReason=script`。

### 保留游戏动作

- `break_block`：HTTP 200。
- `attack`：当前测试世界内没有可攻击实体，返回受控错误 `No attackable entity under the crosshair or within radius.`；这不是桥接崩溃。
- 其他查询、视角、跳跃、快捷栏、使用、聊天和命令动作均返回 HTTP 200。

## 构建产物

- JAR：`build/libs/mcbridge-2.1.0.jar`
- 大小：`164059` 字节
- SHA256：`780bd87cbf3881e488d8999eab8ec04211cd5dc7d3096c7ef26691b92c91382f`

## 日志噪声

云端无头环境中出现 OpenAL / ALSA 音频设备缺失与 `SoundEngine` 关闭提示，属于无音频设备环境噪声；本次回归未发现 FATAL 或未处理 Exception。

## 未覆盖项

- 专用服务端侧的 `ServerChatEvent` 采集尚未在真机专用服务端回归。
- 真实多玩家“读取他人消息并回复”链路尚未联机验证。
- 跨设备 LAN 访问尚未在真实局域网环境验收；当前连通性证据来自 `127.0.0.1`。
- 游戏内默认 `J` 快捷键已注册并编译通过，但本次自动化回归未模拟按键按下；面板按钮和 `/chat/flush` 手动链路已通过 HTTP 验证。

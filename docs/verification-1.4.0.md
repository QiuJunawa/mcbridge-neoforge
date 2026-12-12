# mcbridge 1.4.0 云端验证记录

- 验证日期：2026-12-12
- 运行环境：Linux 云主机、Xvfb `:99.0`、JDK 21.0.13.1、NeoForge 21.1.176、Minecraft 1.21.1
- 构建命令：`JAVA_HOME=/home/user/jvm/jdk-21.0.13.1+2 ./gradlew build --console=plain`
- 版本元数据：`gradle.properties`、`McBridge.MOD_VERSION` 与 `checkModVersion` 均为 `1.4.0`
- AOH 插件清单版本：`0.4.1`

## 1. 本轮新增

### 1.1 方块挖掘动作

补齐上一版缺失的挖掘能力：此前 `attack` 只攻击实体，`use` 只触发右键交互，没有左键挖掘方块动作。

- 新增 Agent 工具：`game_break_block`。
- 桥接动作名：`break_block`。
- 目标解析：优先使用请求中的 `x/y/z`；未传坐标时使用准星 `BlockHitResult`。
- 距离边界：目标方块中心与玩家距离超过 5 格时拒绝执行。
- 客户端实现调用 `MultiPlayerGameMode.startDestroyBlock` 与 `continueDestroyBlock`，并回传：
  - `broken`：方块是否已被移除。
  - `destroying`：是否仍在破坏中。
  - `retry`：是否需要再次调用继续挖掘。
  - `stage`：当前破坏阶段。
  - `x/y/z`、`direction`、`block`：目标位置、朝向和方块状态。
- 生存模式下若一次调用尚未挖完，工具结果会标记 `retry=true`；Agent 可再次调用同一动作继续推进破坏阶段。

### 1.2 权限与插件清单同步

- `BridgeConfig.toolList()` 加入 `break_block`。
- 配对能力清单加入 `break_block`：游戏内 `/ai pair` 请求与 AOH 插件 `REQUESTED_CAPABILITIES` 同步更新。
- AOH 插件 `mcbridge_action` 的动作描述补充 `break_block`。
- Mock 游戏链第二轮新增 `game_break_block` 调用，便于后续全量链路复测。

## 2. 云端验证结果

1. `./gradlew compileJava` 通过。
2. `./gradlew build` 与 `checkModVersion` 通过，产物为 `build/libs/mcbridge-1.4.0.jar`。
3. `index.json` JSON 解析通过；`mcbridge.js` 通过 `node --check`。
4. `tools/mock_game_chain_server.py` 通过 `python3 -m py_compile`。

## 3. 尚未真机复测的边界

1. 生存模式下不同硬度方块、工具等级、挖掘速度与重复调用阶段推进是否符合原版行为。
2. 创造模式是否直接移除方块；受保护/不可破坏方块的返回状态是否清晰。
3. 方块掉落物、误伤相邻方块、空手挖掘、袖手/工具切换后的表现。
4. 多人服务器上服务端拒绝非法挖掘时，客户端返回错误与会话状态是否正确。
5. 1.3.0 记录中的配置屏滚动、配对完整闭环、MCEF 焦点/重载、真实 LLM 往返等遗留项仍需到家环境复测。

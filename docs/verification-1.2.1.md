# mcbridge 1.2.1 云端实机冒烟验证记录

- 验证日期：2026-12-12
- 运行环境：Linux 云主机、Xvfb `:99.0`、JDK 21.0.13.1、NeoForge 21.1.176、Minecraft 1.21.1
- 构建命令：`JAVA_HOME=/home/user/jvm/jdk-21.0.13.1+2 ./gradlew build --console=plain`
- 版本元数据：`gradle.properties`、`McBridge.MOD_VERSION`、生成的 NeoForge 元数据、`/info.version` 均为 `1.2.1`

## 1. 已验证项

### 1.1 构建与模组加载

- `./gradlew build` 编译、打包、`checkModVersion` 版本一致性检查全部通过。
- 客户端开发环境启动后，`/info` 返回 `side=client`、`version=1.2.1`，Mods 列表显示 `MC Bridge 1.2.1`。
- 配置工厂在客户端环境注册；选中 `MC Bridge` 后，Mods 页 `Config` 按钮处于启用状态，键盘聚焦后可打开自定义六栏配置界面。侧边栏包含：`1 总开关`、`2 真机权限`、`3 CORS / 桥接`、`4 游戏操作`、`5 悬挂位置`、`6 工具开关`、`返回`；第六栏按文件、CMD、查询、动作、其他分组逐项显示工具。

### 1.2 Mock OpenAI 提供商闭环

本地 `tools/mock_openai_server.py` 监听 `127.0.0.1:25581`，模拟 OpenAI 兼容 `/chat/completions`：

1. 首轮请求角色序列为 `[system, user]`，返回只读 `list_files` 工具调用，参数 `{"path":"."}`。
2. 工具结果作为 `tool` 消息回传后，二轮请求角色序列为 `[system, user, assistant, tool]`，mock 返回纯 assistant 最终回答。
3. `/agent/status` 最终状态为 `DONE`，消息计数 `4`，工具调用计数 `1`，无 `lastError`。

### 1.3 工具定义原样下发

mock 请求日志中两轮均携带 **21 个工具**：

- 文件（9）：`list_files`、`read_file`、`write_file`、`append_file`、`edit_file`、`create_dir`、`move_path`、`delete_path`、`search_files`
- CMD（1）：`run_cmd`
- 查询（4）：`game_state`、`game_players`、`game_nearby_entities`、`game_block_at`
- 动作（7）：`game_chat`、`game_command`、`game_look`、`game_jump`、`game_attack`、`game_use`、`game_hotbar_slot`

抽查 `list_files`、`run_cmd`、`game_jump` 的名称、描述、`parameters.properties` 与 `required` 均未追加禁用标记；禁用状态只通过权限快照和执行拦截表达。

### 1.4 禁用工具保留但禁止执行

临时将 `disabled_tools` 设为 `["run_cmd"]`，等待配置监听重载后：

- `/agent/status` 的 `disabled` 列表包含 `run_cmd`。
- 新请求工具列表仍为 21 个，`run_cmd` 仍在场，定义未改动。
- 直接调用 `POST /agent/tool` 执行 `run_cmd` 返回 HTTP `400`：`Tool is disabled by current permission settings: run_cmd`。

验证完成后已将 `disabled_tools` 恢复为 `[]`，状态快照再次确认禁用列表为空。

### 1.5 新增 HTTP 触发入口

`POST /agent/run` 与游戏内 `/ai <message>` 同源，内部调用 `AgentRuntime.submit(message)`：

- 成功启动：`{ "ok": true, "started": true }`
- 非 POST、消息空白、Agent 已运行分别返回 `405` 或 `409`。

### 1.6 世界内全量游戏工具 Mock 链路

本地 `tools/mock_game_chain_server.py` 监听 `127.0.0.1:25582`，按三轮模拟 OpenAI 兼容提供商：首轮调用 4 个查询工具，二轮调用 7 个动作工具，三轮返回纯 assistant 最终回答。请求留痕在 `/tmp/mcbridge-game-chain-requests.jsonl`。

- 三轮 AI 请求均携带 **21 个工具**；名称、顺序、描述、`parameters.properties` 与 `required` 完全一致，禁用工具未从请求列表删除。
- 链路闭环：Agent 提交任务 → worker 线程请求 Mock → 解析 `tool_calls` → `AgentToolRegistry.execute()` 分发 → 切回游戏线程执行 → 工具结果以 `tool` 消息回传 Mock → 最终 `DONE`，`lastError` 为空。
- 工具调用 ID 与回传消息的 `tool_call_id` 一一匹配；最终状态消息计数 `15`，工具调用计数 `11`。

| 工具 | 链路结果 | 现场观察 |
| --- | --- | --- |
| `game_state` | 成功 | 读到本地玩家 `Dev`、主世界、生命 `20.0`、食物 `20`、当前快捷栏 `0`。 |
| `game_players` | 成功 | 本地玩家 `Dev` 被列出；单人世界无其他玩家。 |
| `game_nearby_entities` | 成功 | 半径 16 格内无其他存活实体，返回空列表。 |
| `game_block_at` | 成功 | 按准星目标读取方块；朝向改变后准星落在空气时返回空气状态。 |
| `game_look` | 成功 | 视角设为 `yaw=180.0`、`pitch=0.0`；`/state` 复查 yaw 已持久化为 `180.0`。 |
| `game_hotbar_slot` | 成功 | 选中快捷栏槽位 `0`；`/state` 复查 `hotbar_slot=0`。 |
| `game_jump` | 成功 | 返回 `jumped=true`；跳跃是瞬时动作，落地后坐标不保留跳跃痕迹。 |
| `game_use` | 成功 | 瞄准方块时调用 `useItemOn`；空手/草方块场景不会产生世界改动。 |
| `game_chat` | 成功 | 聊天消息 `mcbridge mock chain` 出现在集成服务器聊天记录中。 |
| `game_command` | 成功 | 调用可用命令 `help`，客户端聊天区回显命令帮助列表；权限等级不足的命令仍可能被当前生存世界拒绝。 |
| `game_attack` | 受控失败 | 准星与半径 8 格内没有可攻击实体，工具返回 `No attackable entity...`；错误结果正常回传 Mock，Agent 仍正常结束。 |

补充桥接检查：`GET /screenshot` 在已加载世界中返回 `image/png`，尺寸 `854×480`；`/state`、`/players` 可复查玩家状态。

### 1.7 文件与 CMD 工具 Mock 链路

本地 `tools/mock_fs_cmd_chain_server.py` 监听 `127.0.0.1:25582`，首轮按依赖顺序调用 9 个文件工具和 `run_cmd`，二轮返回纯 assistant 最终回答。请求留痕在 `/tmp/mcbridge-fs-cmd-chain-requests.jsonl`。

- 两轮 AI 请求均携带 **21 个工具**；名称、顺序、描述、`parameters.properties` 与 `required` 完全一致。
- Agent 闭环共发出 **10 次工具调用**，最终 `DONE`，`lastError` 为空；工具调用 ID 与结果回传的 `tool_call_id` 一一匹配。
- 文件操作在工作区 `config/mcbridge/agent-workspace` 内执行；链路结束后临时目录已被 `delete_path` 递归删除，工作区恢复为空。

| 工具 | 链路结果 | 现场观察 |
| --- | --- | --- |
| `create_dir` | 成功 | 创建 `mock-chain/src`。 |
| `write_file` | 成功 | 写入 `mock-chain/src/demo.txt`，首行 `original line`。 |
| `append_file` | 成功 | 追加 `appended line`。 |
| `edit_file` | 成功 | 将 `original line` 替换为 `edited line`。 |
| `read_file` | 成功 | 读回 2 行：`edited line`、`appended line`。 |
| `search_files` | 成功 | 按文件名 `demo.txt` 和内容 `edited line` 命中目标文件。 |
| `move_path` | 成功 | 从 `mock-chain/src/demo.txt` 移动到 `mock-chain/demo-moved.txt`。 |
| `list_files` | 成功 | 列出 `demo-moved.txt` 与空目录 `src`。 |
| `delete_path` | 成功 | 递归删除 `mock-chain`，复查工作区无残留。 |
| `run_cmd` | 1.2.1 复测成功 | 旧版曾在 Linux 拒绝 Windows-only 执行；1.2.1 已改为跨终端 shell，结果见 1.8。 |

### 1.8 跨终端命令执行复测

`run_cmd` 移除了 Windows-only 限制，按宿主系统选择终端：

- Windows：`cmd.exe /c <command>`
- macOS：优先 `/bin/zsh -c`，不可用时回退 `/bin/sh -c`
- Linux：优先 `/bin/bash -c`，不可用时回退 `/bin/sh -c`

实测记录：

1. `./gradlew build` 与 `checkModVersion` 通过，客户端重启后 `/info.version=1.2.1`。
2. 直接调用 `POST /agent/tool` 执行 `echo hello-restart`：`exitCode=0`，`shell=/bin/bash`，`os=Linux`，stdout 为 `hello-restart`。
3. Agent Mock 闭环再次执行 9 个文件工具和 `run_cmd`：`run_cmd` 的 `exitCode=0`，stdout 为 `hello`；会话结束状态 `DONE`，`messageCount=13`，`toolCalls=10`，工作区无残留。
4. 管道命令 `printf "a\nb\n" | wc -l` 返回 `2`，确认命令由宿主 shell 解释。
5. 超时命令 `sleep 2` 配 `timeout_sec=1`：约 1.04 秒返回，`timedOut=true`，`exitCode=137`。
6. `rm -rf /tmp/definitely-not-real` 被终端策略拦截，返回 `Command is blocked by terminal policy: rm -rf`。

AI 请求仍携带 21 个工具；除 `run_cmd` 的描述/参数说明按跨终端语义更新外，其余工具定义未改动。

## 2. 未在云端完成的真机项

1. **世界内 HUD**：拖拽、锚点偏移持久化、收起/展开、标题栏命中区域、打开 Screen 后不抢鼠标尚未在已加载世界中目视复测。
2. **六栏配置完整交互**：长工具列表在 854×480 窗口内底部会裁切；当前尚未实现滚动面板、搜索过滤或分页。图形界面修改后的 TOML 落盘与重启保留也未复测。
3. **世界内游戏动作边界**：11 个游戏工具已通过 Mock AI 闭环逐一调用；攻击当时缺少可命中实体，使用动作发生在空手/草方块上，权限命令未在开启作弊/权限的世界复测，可交互方块/实体的真实使用效果仍需后续补测。
4. **跨终端真机环境**：Linux 下 `bash` 命令、管道、超时、退出码和黑名单拦截已验证；真实 Windows `cmd.exe`、macOS `zsh/bash` 的命令语法与输出截断仍需在对应主机复测。
5. **内嵌网页视图**：MCEF/Chromium 页面渲染、面板宽度、窄屏回退、输入焦点、纹理释放和 WebView 拖拽未完成实测；云端日志中的 GPU、DBus、ALSA、证书报错属于无头/离线环境限制。
6. **真实 LLM 往返**：本次只使用本地 mock 验证协议闭环；真实模型返回、流式输出、长消息裁剪和多轮循环仍需后续复测。
7. **专用服务端隔离**：客户端工厂注册已用 `FMLEnvironment.dist == Dist.CLIENT` 做分支保护；专用服务端启动、类隔离和端点行为尚未在本轮完整跑通。

## 3. 版本规则

- 当前版本：`1.2.1`。
- `build.gradle` 的 `checkModVersion` 任务会校验 `McBridge.MOD_VERSION` 与 `gradle.properties` 的 `mod_version` 一致；后续功能发布需要同时提升这两处版本号。

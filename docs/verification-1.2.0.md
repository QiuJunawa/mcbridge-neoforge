# mcbridge 1.2.0 云端实机冒烟验证记录

- 验证日期：2026-12-12
- 运行环境：Linux 云主机、Xvfb `:99.0`、JDK 21.0.13.1、NeoForge 21.1.176、Minecraft 1.21.1
- 构建命令：`JAVA_HOME=/home/user/jvm/jdk-21.0.13.1+2 ./gradlew build --console=plain`
- 版本元数据：`gradle.properties`、`McBridge.MOD_VERSION`、`neoforge.mods.toml`、`/info.version` 均为 `1.2.0`

## 1. 已验证项

### 1.1 构建与模组加载

- `./gradlew build` 编译、打包、`checkModVersion` 版本一致性检查全部通过。
- 客户端开发环境启动后，`/info` 返回 `side=client`、`version=1.2.0`，Mods 列表显示 `MC Bridge 1.2.0`。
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

## 2. 未在云端完成的真机项

1. **世界内 HUD**：拖拽、锚点偏移持久化、收起/展开、标题栏命中区域、打开 Screen 后不抢鼠标尚未在已加载世界中目视复测。
2. **六栏配置完整交互**：长工具列表在 854×480 窗口内底部会裁切；当前尚未实现滚动面板、搜索过滤或分页。图形界面修改后的 TOML 落盘与重启保留也未复测。
3. **世界内游戏动作**：聊天、命令、视角、跳跃、攻击、使用物品、快捷栏、附近实体、准星方块、截图等动作未在已加载世界中逐一调用。
4. **内嵌网页视图**：MCEF/Chromium 页面渲染、面板宽度、窄屏回退、输入焦点、纹理释放和 WebView 拖拽未完成实测；云端日志中的 GPU、DBus、ALSA、证书报错属于无头/离线环境限制。
5. **真实 LLM 往返**：本次只使用本地 mock 验证协议闭环；真实模型返回、流式输出、长消息裁剪和多轮循环仍需后续复测。
6. **专用服务端隔离**：客户端工厂注册已用 `FMLEnvironment.dist == Dist.CLIENT` 做分支保护；专用服务端启动、类隔离和端点行为尚未在本轮完整跑通。

## 3. 版本规则

- 当前版本：`1.2.0`。
- `build.gradle` 的 `checkModVersion` 任务会校验 `McBridge.MOD_VERSION` 与 `gradle.properties` 的 `mod_version` 一致；后续功能发布需要同时提升这两处版本号。

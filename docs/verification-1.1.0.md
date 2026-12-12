# mcbridge 1.1.0 云端实机冒烟验证记录

- 验证日期：2026-12-12
- 运行环境：Linux 云主机、Xvfb `:99.0`、JDK 21.0.13.1、NeoForge 21.1.176、Minecraft 1.21.1
- 构建命令：`JAVA_HOME=/home/user/jvm/jdk-21.0.13.1+2 ./gradlew build --console=plain`
- 版本元数据：`gradle.properties`、`neoforge.mods.toml`、`/info.version`、`/agent/environment.modVersion` 均为 `1.1.0`

## 1. 已验证项

### 1.1 构建与模组加载

- `./gradlew build` 编译、打包、版本一致性检查全部通过。
- 专用服务端开发环境启动后，模组列表显示 `MC Bridge 1.1.0 (mcbridge)`。
- 客户端开发环境启动后，模组列表同样显示 `MC Bridge 1.1.0 (mcbridge)`，MCEF 2.1.6-1.21.1 已被识别并初始化 CEF。

### 1.2 桥接 HTTP 端点

专用服务端冒烟测试通过：

| 端点 | 结果 |
| --- | --- |
| `GET /health` | 200，`ok=true`，状态 `up` |
| `GET /info` | 200，`version=1.1.0`，返回绑定模式、端口、工具清单与调用者身份 |
| `GET /state` | 200，返回在线状态、维度、游戏时间等服务端快照 |
| `GET /players` | 200，返回空玩家列表 |
| `GET /agent/status` | 200，返回 Agent 状态、权限模式、hostAccess 与工具可用性快照 |
| `GET /agent/environment` | 200，返回 `modVersion=1.1.0`、OS、FS/CMD 模式、工作区根目录 |
| `GET /plugins` | 200，返回已登记插件摘要 |

客户端开发环境启动后，`/info` 显示 `side=client`、`version=1.1.0`；`/agent/status` 已注册并列出：

- 文件组：`list_files`、`read_file`、`write_file`、`append_file`、`edit_file`、`create_dir`、`move_path`、`delete_path`、`search_files`
- CMD 组：`run_cmd`
- 查询组：`game_state`、`game_players`、`game_nearby_entities`、`game_block_at`
- 动作组：`game_chat`、`game_command`、`game_look`、`game_jump`、`game_attack`、`game_use`、`game_hotbar_slot`

### 1.3 权限开关与运行时拦截

通过修改 `run/config/mcbridge-common.toml` 并等待 NeoForge 配置监听重载后，实际调用 `/agent/status` 与 `/agent/tool` 验证：

| 配置状态 | 验证结果 |
| --- | --- |
| 真机总权限开启、游戏动作开启、无单项禁用 | 21 个工具均处于可用列表 |
| 单项禁用 `run_cmd` | 状态快照中 `run_cmd` 进入 `disabled`；POST `/agent/tool` 调用 `run_cmd` 返回 400：`Tool is disabled by current permission settings: run_cmd` |
| 真机总权限关闭 | 文件、CMD、查询、游戏动作共 21 个工具全部进入 `disabled` |
| 真机总权限开启、游戏动作关闭 | 7 个游戏动作工具进入 `disabled`；文件、CMD、查询工具保持可用 |

配置重载后，Agent 会话会追加 `system` 可用性通知；消息计数随权限变更增加。

### 1.4 工具定义下发不变性

- 注册表 `specs()` 遍历全部已注册工具，不因禁用而从请求列表移除。
- 禁用工具的名称、描述、参数 schema、必填项均不追加标记或修改；可用性只通过 `system` 消息和执行拦截表达。

## 2. 未在云端完成的真机项

以下项目受离线开发环境、图形/音频/浏览器原生依赖或缺少 LLM 凭证限制，本次未完成实机操作验证：

1. **世界内 HUD**：拖拽、锚点偏移持久化、收起/展开、标题栏命中区域、打开 Screen 后不抢鼠标。
2. **六栏配置界面**：客户端进入 Mods 配置页后，六栏按钮切换、工具逐项开关、偏移步进、窄窗口排版和长工具列表滚动尚未在图形界面中目视确认。
3. **世界内游戏动作**：聊天、命令、视角、跳跃、攻击、使用物品、快捷栏、附近实体、准星方块、截图等动作未在已加载世界中逐一调用。
4. **内嵌网页视图**：MCEF/Chromium 页面渲染、面板宽度、窄屏回退、输入焦点、纹理释放和 WebView 拖拽未完成实测；云端日志中的 GPU、DBus、ALSA、证书报错属于无头/离线环境限制。
5. **LLM 往返**：未配置可用 LLM 凭证，因此未验证模型真实返回、`tool_calls` 解析、工具结果回传和多轮循环。
6. **GUI 配置持久化**：TOML 默认值、文件监听重载和运行时状态已验证；从图形界面修改后重启游戏的落盘保留仍需在本机客户端复测。

## 3. 版本与后续规则

- 当前版本：`1.1.0`。
- `build.gradle` 已注册 `checkModVersion` 任务，构建时校验 `McBridge.MOD_VERSION` 与 `gradle.properties` 的 `mod_version` 一致；后续功能发布需要同时提升这两处版本号。
- 下一阶段真机复测建议优先在本机 Minecraft 客户端进入单人世界，依次检查：HUD 拖拽/收起、配置六栏、游戏动作工具、内嵌网页视图，最后再接入 LLM 做完整工具调用闭环。

# mcbridge 1.4.1 云端验证记录

- 验证日期：2026-12-12
- 运行环境：Linux 云主机、JDK 21.0.13.1、NeoForge 21.1.176、Minecraft 1.21.1
- 构建命令：`JAVA_HOME=/home/user/jvm/jdk-21.0.13.1+2 ./gradlew build checkModVersion`
- 版本元数据：`gradle.properties`、`McBridge.MOD_VERSION` 与 `checkModVersion` 均为 `1.4.1`

## 1. 真机日志线索

用户上传的 `debug.log` 显示：

1. MCEF 2.1.6-1.21.1 已被 NeoForge 正常加载。
2. `java-cef commit` 为 `a78e832f9f13c2c688caea3d04d8b84fcd238d94`。
3. 21:16:35 日志记录 `Chromium Embedded Framework initialized`，原生库路径位于：
   ```text
   mods/mcef-libraries/windows_amd64
   ```
4. 旧版 `mcbridge-1.4.0.jar` 未留下浏览器创建异常或 MCEF 初始化失败记录。

结合代码核对，关闭失效的直接原因是：WebView 按键映射注册在 `IN_GAME` 冲突上下文内。游戏世界中按 B 可以打开 Screen；Screen 打开后，按键事件不再进入世界内的 `consumeClick()` 轮询，而旧 `WebViewScreen` 又没有在 `keyPressed` 中识别 B，因此再次按 B 无法触发关闭。

## 2. 本轮修复

### 2.1 Screen 内识别 WebView 切换键

- `WebViewScreen.keyPressed` 直接通过 `KeyMapping.matches(keyCode, scanCode)` 识别当前绑定的 WebView 切换键。
- 识别命中后清空点击队列并调用 `WebViewManager.close()`。
- 该逻辑不依赖按键映射的世界内轮询，Screen 打开后仍可关闭。

### 2.2 增加右上角关闭按钮

- 面板/全屏布局右上角增加 18×18 关闭区域。
- 鼠标点击该区域时优先关闭浏览器，不把点击转发给 CEF 页面。
- 其余区域继续按本地坐标转发给浏览器。

### 2.3 失败初始化可重试

- `WebViewManager.open()` 若发现旧 Screen 存在但浏览器未就绪，会先关闭旧 Screen，再重新创建浏览器。
- `WebViewScreen.init()` 捕获浏览器创建异常；失败时保留错误日志，不再留下无法恢复的空 Screen。
- 浏览器未就绪时，画面显示明确的重试提示，避免黑屏无反馈。

### 2.4 诊断日志

新增 WebView 生命周期日志：

- Screen 请求打开/替换失败 Screen。
- MCEF 浏览器创建成功、初始化失败或创建异常。
- WebView Screen 关闭与 MCEF 浏览器关闭。

日志不记录完整 URL、会话 Token 或审批码。

## 3. 云端验证结果

1. `./gradlew compileJava` 通过。
2. `./gradlew build` 与 `checkModVersion` 通过。
3. 产物为 `build/libs/mcbridge-1.4.1.jar`，版本元数据为 `1.4.1`。

## 4. 待真机复测

1. 按 B 能正常打开；再次按 B 能关闭。
2. 右上角 `×` 可关闭；Esc 可关闭。
3. 浏览器页面正常渲染，输入框可获得焦点并打字。
4. 面板布局与窄屏自动回退全屏布局均正常。
5. 关闭后 CEF 浏览器被释放，再次打开不残留旧页面或纹理。
6. 若仍黑屏或不渲染，复测时需提供 `latest.log` 中 `WebView`、`MCEF`、`browser`、异常堆栈相关段落。

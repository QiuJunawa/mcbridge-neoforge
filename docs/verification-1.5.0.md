# mcbridge 1.5.0 云端验证记录

- 验证日期：2026-12-12
- 运行环境：Linux 云主机、JDK 21.0.13.1、NeoForge 21.1.176、Minecraft 1.21.1
- 构建命令：`JAVA_HOME=/home/user/jvm/jdk-21.0.13.1+2 ./gradlew build checkModVersion`
- 版本元数据：`gradle.properties`、`McBridge.MOD_VERSION` 与 `checkModVersion` 均为 `1.5.0`

## 1. 本轮改动

### 1.1 内置离线 AOH v2 页面

- 将 AOH v2 HTML、CSS、应用 JS、KaTeX JS/CSS 与字体复制到模组资源目录 `mcbridge-web/`。
- 将 `mcbridge.js` 与本地插件清单复制到 `mcbridge-plugins/`。
- 新增 `StaticWebResources`：
  - `GET /ui/index-v2.html` 与 `/ui/...` 提供内嵌页面资源。
  - `GET /plugin-lib/index.json` 与 `/plugin-lib/mcbridge.js` 提供本地插件库。
  - 做路径规范化，拒绝 `..`、盘符与非法路径；静态资源按扩展名返回 MIME。
- `WebUrlBuilder` 默认把 `webview_url` 空值、`local`、旧版 GitHub Pages 地址解析为 `http://127.0.0.1:<port>/ui/index-v2.html`。
- 内嵌页面在游戏内运行时不加载外部网页字体；KaTeX 与其余应用资源均来自模组 JAR。

### 1.2 WebView 空渲染防护

- 1.4.1 真机崩溃栈显示 `WebViewScreen.render` 调用 `super.render(...)` 后，`Screen.renderBackground` 访问 `this.minecraft.level`，但 `this.minecraft` 为 `null`。
- `WebViewScreen` 新增 `attach(Minecraft)`：在 `setScreen` 前显式完成 Screen 初始化并绑定 Minecraft 实例。
- `render` 增加防护：未绑定 Minecraft 时跳过 `super.render()`，使用本地后备尺寸绘制深色背景；浏览器/字体/宽高均提供运行时后备。
- `WebViewManager.close()` 只在当前 `mc.screen` 仍是目标 Screen 时关闭该 Screen，避免误清其他界面。

## 2. 云端验证结果

1. `./gradlew compileJava` 通过。
2. `./gradlew build` 与 `checkModVersion` 通过。
3. 产物为 `build/libs/mcbridge-1.5.0.jar`，约 666 KiB。
4. JAR 内确认包含：
   - `mcbridge-web/index-v2.html`、`mcbridge-web/js/*.js`、`mcbridge-web/vendor/katex/**`。
   - `mcbridge-plugins/index.json`、`mcbridge-plugins/mcbridge.js`。
5. 内嵌 JS 全部通过 `node --check`；本地插件清单通过 JSON 解析。

## 3. 边界说明

- 页面本身、KaTeX、本地插件库不再依赖 GitHub Pages；LLM 对话仍按用户配置访问模型服务，本地模型除外。
- MCEF/JCEF Chromium 原生二进制仍是 WebView 前置；离线环境必须提前放好对应平台原生库。
- 配对鉴权、浏览器输入焦点、页面纹理释放、窄屏布局和关闭后重开链路仍需真实 MC 客户端复测。

## 4. 待真机复测

1. `/ai web open` 后页面直接从 `127.0.0.1:25580/ui/index-v2.html` 渲染，不出现 GitHub Pages 网络等待。
2. 插件库自动解析到本地 `/plugin-lib/`，`mcbridge` 插件可自动安装并启用。
3. 按 B、右上角 `×` 和命令 `/ai web close` 均可关闭；再次打开不残留旧纹理。
4. 输入框可获得焦点，鼠标滚动、键盘输入与粘贴行为正常。
5. 面板与窄屏全屏布局正常；关闭后切换到其他 Screen 不会被误关闭。
6. 若仍黑屏，保留 `latest.log` 中 `WebView`、`MCEF`、`browser`、`StaticWebResources`、异常堆栈相关段落。

# mcbridge 1.5.1 云端验证记录

- 验证日期：2026-12-12
- 运行环境：Linux 云主机、JDK 21.0.13.1、NeoForge 21.1.176、Minecraft 1.21.1
- 构建命令：`JAVA_HOME=/home/user/jvm/jdk-21.0.13.1+2 ./gradlew build checkModVersion`
- 版本元数据：`gradle.properties`、`McBridge.MOD_VERSION` 与 `checkModVersion` 均为 `1.5.1`

## 1. 空白页排查背景

1.5.0 已把 AOH v2 页面、KaTeX 资源和 `mcbridge` 插件打包进 JAR，默认从 `127.0.0.1:25580/ui/index-v2.html` 打开。真机仍可能只看到 MCEF 面板框架而看不到页面；仅凭黑屏无法区分：

- 远程页面资源加载慢或被网络拦截；
- MCEF 原生库/Chromium 初始化异常；
- 浏览器纹理尚未完成首帧；
- 页面脚本或子资源加载报错；
- Screen 生命周期异常导致浏览器未正常绑定。

## 2. 本轮补充

### 2.1 页面加载状态可见化

`WebViewScreen` 新增 `INIT / LOADING / LOADED / ERROR` 状态：

- 初始化阶段显示“正在初始化浏览器…”；
- 页面加载中显示“正在加载本地页面…”；
- 加载失败显示 CEF 错误码或错误信息；
- 加载完成后不再叠加状态文字，避免遮挡页面。

### 2.2 加载与控制台诊断

- 通过 `MCEFClient.addLoadHandler` 监听 `onLoadingStateChange / onLoadEnd / onLoadError`。
- 通过 `MCEFClient.addDisplayHandler` 记录 CEF 控制台 `WARNING` 和 `ERROR`。
- 浏览器创建异常时记录异常类型，并在画面上显示失败原因。
- 诊断日志不记录完整 URL 中的会话 Token、配对码或审批码。

### 2.3 生命周期防护保留

1.5.0 的防护继续保留：

- `attach(Minecraft)` 在 `setScreen` 前绑定 Screen 实例；
- `render` 在 `this.minecraft == null` 时不走 `super.render()`，避免空指针崩溃；
- `close()` 只关闭当前仍属于本模组的 Screen，不误清其他界面。

## 3. 云端验证结果

1. `./gradlew compileJava` 通过。
2. `./gradlew build` 与 `checkModVersion` 通过。
3. 内嵌 HTML 引用的本地 JS/CSS/字体/KaTeX 资源均在 JAR 内，无缺失引用。
4. 本地插件清单 JSON 解析通过。

## 4. 真机复测要点

1. 打开后应先看到加载状态，随后出现 AOH 页面；若长时间停留在加载状态，优先检查桥接端口与本地静态资源路由。
2. 若显示“页面加载失败”，保留 `latest.log` 中 `MCEF`、`console`、`page load failed`、异常堆栈相关段落。
3. 检查 CEF 控制台是否有 JS 报错、资源 404 或混合内容拦截。
4. 复测关闭后重开：不应残留旧纹理，不应误关游戏其他界面。
5. 本地模型场景下页面与插件应可离线使用；调用 LLM 仍按用户配置联网。

# 灰の搜索助手 · 安卓版

桌面版的安卓实现，功能对齐：无首页搜索、分区关键词降权过滤、LLM 相关性评估（可关）、净化播放、选集、边看边问（截图 / 文字 / 自定义快捷按钮）、前台时间守卫、B站 登录。

技术栈：Kotlin 2.0 · Jetpack Compose (Material3) · 单 Activity + Navigation · MVVM · DataStore · OkHttp(SSE) · Android WebView（复用桌面版注入脚本）。

## 环境要求

- JDK 17
- Android SDK：`platforms;android-35`、`build-tools;35.0.0`、`platform-tools`
- 通过 `local.properties` 的 `sdk.dir` 指定 SDK 位置（不要提交）
- Gradle 8.9（用 `gradlew`，分发地址已指向腾讯镜像；Maven 走 Aliyun 镜像，见 `settings.gradle.kts`）

```bash
gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
gradlew assembleRelease        # 未签名，需要自行配置 signingConfig
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 本机构建注意

- 本机工程目录 `D:\灰の搜素助手\android` 含非 ASCII 字符，AGP 会直接报错拒绝构建。解决办法：建一个 ASCII 路径的目录联接再构建（源码仍在仓库里）：

  ```bat
  mklink /J D:\DevTools\hui-android "D:\灰の搜素助手\android"
  cd /d D:\DevTools\hui-android
  gradle.bat assembleDebug -PinjectDir="D:/灰の搜素助手/src/inject"
  ```

- 工具链位置（本机）：JDK `D:\DevTools\jdk17`、Gradle `D:\DevTools\gradle-8.9`、SDK `D:\Android\Sdk`、Gradle 缓存 `D:\DevTools\gradle-home`
- `syncInject` 需要能访问桌面工程的 `src/inject`；单独构建 `android/` 时用 `-PinjectDir=<路径>` 指定，或把 4 个脚本直接拷到 `app/src/main/assets/inject/`（`adapter.js`、`mobile-player.js` 是安卓专用，已随仓库提供）

## 结构

```
app/src/main/java/com/hui/searchassistant/
├─ App.kt / MainActivity.kt          入口；AppContainer 手写服务定位
├─ model/Models.kt                   Settings / PartitionConfig / SearchItem / GuardState …（字段与桌面 types.ts 对齐）
├─ data/                             SettingsRepository(DataStore+Keystore) · Session(守卫+意图+问答历史) · KeystoreCrypto
├─ domain/                           FilterEngine(降权/折叠/排序) · Prompts(与桌面 llm.ts 一致)
├─ llm/LlmClient.kt                  OpenAI 兼容：非流式 + SSE 流式 + 整页打分
├─ search/                           Sources(B站配置) · SearchScraper(隐藏 WebView 抓取) · VideoApi(view/nav 兜底)
├─ player/                           PlayerViewModel · PlayerWebFactory · Screenshot(PixelCopy)
├─ bridge/LsBridge.kt                @JavascriptInterface（window.__lsAndroid）
└─ ui/                               search · results · player(播放+选集+问答) · settings(含登录) · nav(含守卫弹窗)
app/src/main/assets/inject/          adapter.js · mobile-player.js（安卓专用）；search-extract.js / player.js / picker.js
                                     由 Gradle 任务 syncInject 从 ../../src/inject 同步（单一来源）
```

## 关键设计

- **搜索抓取不可见**：1×1、alpha=0 的 WebView，桌面 UA 加载 `search.bilibili.com`，轮询卡片出现后注入 `search-extract.js`。排序 / 分区参数与桌面一致（`order`、`tids`）。
- **播放页两种模式**（设置 → 播放页）：
  - `mobile`：手机 UA 加载 `m.bilibili.com`，`shouldOverrideUrlLoading` 拦截 `bilibili://` / `intent://` 防止唤起 App；按类名关键字 + 文本启发式隐藏「打开 App / 推荐 / 评论」等。**类名是启发式的，真机验证后可能需要调整 `PlayerWebFactory.MOBILE_CSS` 和 `mobile-player.js`。**
  - `desktop`：桌面 UA 加载 `www.bilibili.com`，复用桌面版 `playerCss / playerHide / player.js`（通过 `adapter.js` 把 `window.__ls` 桥到安卓）。
- **注入时机**：支持时用 `WebViewCompat.addDocumentStartJavaScript/StyleSheet`（页面脚本之前，无闪烁）；否则 `onPageFinished` 兜底。
- **截图问答**：`PixelCopy` 截播放器区域（minSdk 26），长边 1300px、JPEG 85；截不到画面时把 `Screenshot` 换成 MediaProjection。
- **时间守卫只在前台计时**：`deadline` 是绝对时间戳并落盘；回前台 / 重启按真实时间核对；到点弹窗，延长 10 分钟 ×2 后硬停；改预算立即按已用时间重算。
- **API Key**：Android Keystore AES-GCM 加密后存 DataStore，只在内存解密。
- **旧配置迁移**：读取时把 `blacklist / tids` 自动转成 `partitions`。

## P0 真机验证清单

1. `mobile` 模式视频页能否播放、控制条是否可用、`bilibili://` 是否被拦住
2. 未登录 / 登录后的清晰度
3. PixelCopy 能否截到视频帧（问画面）
4. 搜索抽取数量与字段（封面 / 播放量 / 发布时间）
5. 横竖屏切换、全屏进出、返回后无后台声音

## 已知未实现

- 自定义检索源（数据模型已预留，设置页未做）
- 问答历史落盘（目前内存，按视频 key）
- Release 签名

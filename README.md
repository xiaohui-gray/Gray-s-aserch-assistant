# 灰の搜索助手 (Hui Search Assistant)

> 搜你想学的，看完就走。没有推荐流。

一个 Windows 桌面程序，把「搜学习资料」和「刷视频」拆开：在程序里，你只能搜索、只看与你这次学习意图相关的视频、边看边问。没有首页、没有推荐栏、没有「下一个视频」、没有评论和弹幕。

基于 Electron + TypeScript。内置 B站 适配，支持自定义检索源；可选接入任意 OpenAI 兼容的大模型做「边看边问」。

详细产品介绍见 [软件介绍.md](./软件介绍.md)。

维护/交接请看 [技术指南.md](./技术指南.md)（架构、关键不变量、调试方式、发布流程）。

安卓版方案见 [安卓版实现路径.md](./安卓版实现路径.md)。

安卓版源码在 [android/](./android/)（见 [android/README.md](./android/README.md)）。

## 下载

前往 [Releases](https://github.com/xiaohui-gray/Gray-s-aserch-assistant/releases) 下载：

- `hui-search-assistant-setup-0.1.0.exe` —— 安装版（可选是否创建桌面快捷方式）
- `hui-search-assistant-0.1.0-portable.exe` —— 单文件便携版
- `hui-search-assistant-0.1.0-win.zip` —— 免安装压缩包（解压后运行 `hui-search-assistant.exe`）

## 功能

- **无首页搜索**：打开只有一个搜索框；结果统一展示封面、标题、作者、时长、播放量、发布时间、相关度
- **排序**：综合 / 最新发布 / 最多播放
- **净化播放**：隐藏推荐栏、评论、弹幕、UP 主主页、片尾推荐、登录浮条、笔记浮窗；只留播放器；支持全屏；返回搜索结果时自动暂停
- **选集**：搬到右侧面板（不依赖 B站 原生弹窗；原生选集按钮已隐藏）
- **全屏**：播放栏「⛶ 全屏」或播放器自带全屏按钮，Esc 退出
- **过滤**：
  - 关键词过滤**按分区管理**（分区 = 名称 + B站 tids + 关键词标签），可新建自定义分区
  - 命中关键词 → **大幅降权排到后面**（不直接删除）
  - LLM 评估开启时：LLM 判定完全无关（<40 分）才折叠隐藏
  - LLM 评估关闭时：命中 2 个以上关键词（权重 ≤10）才折叠隐藏；关闭可加快搜索
  - 结果页顶部可随时开关「LLM 评估」
- **边看边问（需配置 LLM）**：
  - 「问画面」：截取当前画面发给视觉模型，读板书/PPT/字幕并解释（Alt+Q）
  - 「解释这个概念」「举个例子」：快捷提问，**按钮可在设置里自定义**（按钮文字 / 提示词 / 模式：直接发送、填入输入框、截图提问）
  - 自动附带意图、视频信息、播放进度、最近对话；流式输出
  - 无 Key 时搜索/过滤/播放/选集全部可用，仅问答不可用
- **时间守卫**：预算（默认 30 分钟，可改，改后立即生效）、剩 5 分钟提醒、到点询问、写理由延长（连续 2 次后硬停）、结束复盘
- **自定义检索源**：任意站点填搜索地址 + 选择器；支持「点选卡片推断选择器」
- **手动净化**：「🙈 隐藏此元素」点一下记住规则，可撤销
- **账号**：B站 可选登录（解锁 1080P），Cookie 仅本地保存
- **最近搜索**、设置入口常驻主界面右上角

## 下载 / 构建

需要 Node.js ≥ 22 与 pnpm。

```bash
pnpm install          # Electron 二进制走 npmmirror（见 .npmrc）
pnpm dev              # 开发模式（热更新）
pnpm typecheck        # 全量类型检查
pnpm smoke            # 构建后启动 Electron，真实搜索一次 B站并退出
pnpm dist             # 打包：安装包 + 便携版 + zip → release/
pnpm dist dir portable zip   # 只打部分目标
```

打包说明：
- 安装包（NSIS）带「是否在桌面创建快捷方式」选项页（`build/installer.nsh`）
- 可执行文件名用 ASCII（`hui-search-assistant.exe`），显示名用 `灰の搜索助手`（NSIS 自解压对非 ASCII 路径兼容性差）
- 未配置代码签名证书；首次运行 SmartScreen 可能提示「未知发布者」
- **Electron 固定 44.13.3**：本机实测 45.8.2 启动即崩溃（0x80000003），升级前先在目标机器上 `pnpm smoke` 验证

## 技术栈

- Electron 44 + electron-vite + Vite 7 + TypeScript 5.9
- 受控浏览器内核：每个检索源一个隐藏 `WebContentsView` + 独立 session 分区
- 注入脚本：`src/inject/`（搜索抽取 / 播放净化 / 元素选择器 / 卡片推断）
- 本地存储：`config.json`（非敏感配置）+ `secrets.json`（API Key，经 `safeStorage` 加密）
- 大模型：OpenAI 兼容 `/chat/completions`（实测 DeepSeek `deepseek-flash`，支持视觉输入）

## 目录结构

```
src/
├─ shared/      类型、B站内置配置（entry / 选择器 / 拦截规则 / 净化规则）、黑名单默认值
├─ inject/      注入到平台页面的纯 JS（?raw 引入）：search-extract / player / picker / pick-card
├─ main/        Electron 主进程
│  ├─ sources.ts   受控浏览器内核：视图、URL 策略、请求拦截、注入、搜索、播放、截图、点选
│  ├─ llm.ts       OpenAI 兼容网关、上下文装配、L3 打分
│  ├─ ipc.ts       全部 IPC 通道
│  ├─ store.ts     JSON 存储 + safeStorage
│  ├─ auth.ts      登录窗口 / 登录状态
│  └─ guard.ts     时间守卫
├─ preload/     index.ts（壳窗口桥）、platform.ts（平台页面桥）
└─ renderer/    原生 TS 壳 UI：搜索 / 结果 / 播放+问答 / 视图 / 设置
build/          图标、自定义 NSIS 安装页
scripts/        dev.mjs（统一启动/打包入口）、smoke.mjs（冒烟）
```

调试环境变量：`LS_SMOKE=1` 启动即自动搜索一次并退出；`LS_E2E=1` 自动搜索、打开第一条视频、采样播放器状态并退出；`LS_USER_DATA` 自定义用户数据目录。

## 配置说明

- **分区过滤**：设置 → 关键词过滤（按分区）。每个分区有名称、B站 tids（留空=不限）、关键词标签；「当前搜索分区」决定本次用哪个分区的 tids 和关键词。旧版 blacklist/tids 会自动迁移。
- **LLM**：设置 → 大模型。填 `base_url`、`api_key`、`model`（可用 `model_vision` / `model_filter` 覆盖视觉 / 打分模型）。「测试连接」「测试视觉」可验证。
- **自定义检索源**：设置 → 检索源 → 添加。`{q}` 为搜索词占位符；建议把音频/视频页的 URL 正则填进「内容页链接正则」。

## 隐私

- 所有数据保存在本机（`%APPDATA%\hui-search-assistant`），不上传任何服务器
- API Key 存于系统级加密存储（Windows DPAPI）
- 平台 Cookie 仅保存在本地 WebView 分区中，程序不读取、不导出

## 免责声明

本项目仅供个人学习与研究使用。使用本工具访问第三方网站时，请遵守相应平台的服务条款。本项目与哔哩哔哩等平台无任何关联。

## License

[GPL-3.0](./LICENSE)

本项目以 GNU General Public License v3.0 发布；分发二进制时须同时提供对应源码。

# 更新日志

本文件记录 notable changes，格式参考
[Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循
[语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

### 新增

- **漏服判定**：某条计划今天没有「已完成」的记录，且过了计划时刻 **+60 分钟**
  → 首页那一顿显示「**待确认**」。此前 `unconfirmed` 这个状态全系统只读不写，
  老人漏吃了药 App 一句话都不会说。
  这是**客户端本地派生的显示态**：不落库、不上传，后端契约一个字没改。
  - 「今天没记录」与「只有一条稍后提醒留下的待完成记录」都算漏服；
  - 判定**锚定到今天的日期**再比（拿裸 `HH:mm` 比会在跨零点时误报）；
  - 已知限制：只判「今天」（跨零点的漏服看不见）、只在首页今日列表可见。
- **GitHub Actions CI**：推上去就跑——后端单测（仓库根目录跑）+ 客户端 JVM 单测
  与 debug 构建，触发条件是推到 `main`/`dev` 或开 PR。
  仪器测试要模拟器，慢且容易抖，**不进主 CI**，单独一个说明性 workflow。

### 变更

- **首页与提醒页的「加载失败」接上真正的重试**：此前两处的错误态都是假的——
  首页的 `UiState.Error` 分支永远走不到，那颗「重试」只重算「下一顿」不重读库；
  本地库读盘失败会**崩 App** 而不是显示错误页。
  新增 `UiState.asResult()` 把异常变成值再合并（`catch` 放错位置就产生不了错误态），
  提醒页另立两条不变量：失败态优先于后来的内容、重试要重新订阅记录流。
- **`createPlan` 拿回真正的新计划 id**：此前靠「取全库最大 localId」猜，
  那只是恰好相等（`Reconciler` 也在用同一个计数器发号）。
  现在 `insertPlan` 直接还手它分配的那个 id。
- 清理悬空死代码：`ConfirmResult` 领域模型、两个零引用的 DTO、
  只写不读的 `description` 字段（DTO 层保留，它是后端契约的镜像）。
- 文案：提醒页与首页的错误提示改成给老人看的中文句子，不再显示异常原文或
  给开发者看的话。

### 文档

- `AGENTS.md` 与 `docs/android_client_design.md` 补上漏服判定的语义、
  已知限制与「锚定到今天的日期」这条规矩；订正「`pending` 与 `unconfirmed`
  必须长得一样」那条状态显示约定。
- 补上 CI 那一节：`CONTRIBUTING.md` 写清两个 job 与本地等价命令，
  `android/README.md` 加 CI 徽章与「跑什么、不跑什么」，
  `AGENTS.md` 订正「没有 CI 配置」那句（pre-commit 与 lint/format 仍然没有）。

## [0.1.0] — 2026-11-27

首个可用版本。

### 新增

- **原生 Android 客户端**（Kotlin + Jetpack Compose，Pixel 风格版式）
  - 按计划到点用**精确闹钟 + 系统通知**提醒；开机后自动重建闹钟
  - **本地优先**：服药计划与服药记录存在手机本地，断网可看可改，
    联网时把本地改动同步回后端（本地是权威，后端是镜像）
  - 两个顶层页面（首页 + 设置）；服药记录是首页右上角悬浮按钮打开的底部弹层
  - 面向老人的设计：大字体、64dp 最小按钮高度、状态色明确
- **AI 拍照核对**（`POST /ai/identify` + `POST /verify-image`）
  - 建计划时识别药名与外观；服用前拍照核对参考照片
  - **只做辅助核对**：不改计划、不写记录、不决定该吃什么药
  - 低置信度与「说不准」一律转人工确认，**绝不硬判**
- **后端**（FastAPI + SQLite）：服药计划增删改查、今日计划、确认服用、
  稍后提醒、历史记录、AI 识别与核对接口
- **`android/README.md`**：客户端的构建、测试、后端地址与目录结构说明

### 变更

- **契约文档订正**：`docs/api_design.md` 与实现对齐——补上 422 的失败形状、
  `/records` 的分组结构、各端点的图片上限、`delayed`/`unconfirmed` 的产生路径，
  并新增「部署与鉴权」一节（**后端不做鉴权**，按局域网 / 单机部署设计）
- **后端加日志**：请求记方法 + 路由模板 + 状态码 + 耗时，AI 调用记成败 + 耗时 +
  异常类型。日志级别用 `SMA_LOG_LEVEL` 调。**只记「发生了什么」，不记健康数据**
- **后端健壮性**：`GET /plans` 与 `POST /plans` 补上漏掉的连接释放；
  所有路由的数据库失败统一走业务失败信封（不再有 500）；
  `SMA_DB_PATH` 可以改库文件位置
- **后端收紧 `time` 校验**：`POST/PUT /plans` 的 `time` 必须是补零的 `HH:MM`，
  非法格式回 422——后端挑「下一顿」用的是字符串比较，`"9:00"` 会挑错
- **客户端**：记录弹层与计划列表的错误态那颗「重试」**真的重新读本地库**
  （此前是空回调，点了没反应）
- **客户端**：本地库 `schemaVersion` 对不上时按空库处理——本地库是权威来源，
  读不懂结构时不能猜，猜错了就是给老人显示一份「今天不用吃药」的假数据
- **同步引擎变得可测**：抽出 `LocalDbGateway` 窄接口，`SyncEngine` 不再直接依赖
  起不来的 `LocalStore`；新增整轮同步的集成测试
- 客户端版本号与本文件对齐（`0.1.0`）

### 文档

- 仓库结构与文档整理：删除 Flutter 时代的历史设计文档；`requirements.md`
  归入 `docs/archive/`；补齐 `CONTRIBUTING.md`、`CHANGELOG.md`、`.editorconfig`、
  `.gitattributes` 与 `docs/README.md` 索引；订正 `README.md` 与 `AGENTS.md` 中
  过时的事实陈述（依赖安装、AI 识别路线、backend 改动历史、`SMA_AI_MOCK` 取值）
- 订正各文档里过时的表述：拍照核对不再是「占位」、AI 视觉功能不再是「后续再接入」、
  「上次同步」的显示形态、「每日服用次数」的承载方式、`ai/README.md` 里
  `identify()`/`judge()` 的实现位置

### 维护

- 补上 `backend/` 与 `backend/tests/` 缺失的包声明文件
- 修正 `.gitignore` 的无锚点通配规则，移除 `legacy/flutter-app/` 依赖的
  `!lib/` 反向补丁
- 归一化 `gradlew.bat` 的行尾存储

[Unreleased]: https://example.invalid/compare/0.1.0...HEAD

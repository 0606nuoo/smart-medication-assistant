# 更新日志

本文件记录 notable changes，格式参考
[Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循
[语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

（暂无）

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

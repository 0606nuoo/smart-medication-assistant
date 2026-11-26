# 更新日志

本文件记录 notable changes，格式参考
[Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循
[语义化版本](https://semver.org/lang/zh-CN/)。

项目尚未发布任何版本，故从 `[Unreleased]` 开始。

## [Unreleased]

### 文档

- 仓库结构与文档整理：删除 Flutter 时代的历史设计文档；`requirements.md`
  归入 `docs/archive/`；补齐 `CONTRIBUTING.md`、`CHANGELOG.md`、`.editorconfig`、
  `.gitattributes` 与 `docs/README.md` 索引；订正 `README.md` 与 `AGENTS.md` 中
  过时的事实陈述（依赖安装、AI 识别路线、backend 改动历史、`SMA_AI_MOCK` 取值）
- 修正 `.gitignore` 的无锚点通配规则，移除 `legacy/flutter-app/` 依赖的
  `!lib/` 反向补丁

### 维护

- 补上 `backend/` 与 `backend/tests/` 缺失的包声明文件

## [0.1.0] — 2026-11-25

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

[Unreleased]: https://example.invalid/compare/0.1.0...HEAD

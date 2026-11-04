# smart-medication-assistant

智能服药助手：面向老年人的日常服药辅助系统。

- **客户端** — 原生 Android（Kotlin + Jetpack Compose，Material 3 / Android 17 风格）
  - 按计划到点用**精确闹钟 + 系统通知**提醒
  - 联网读写后端：今日计划、服药记录、计划管理、确认/稍后提醒
- **后端** — FastAPI + SQLite（唯一事实来源）
- **AI 视觉模块** — 计划中（`ai/` 目前是空占位）

## 快速开始

```bash
# 1) 后端
python3 -m venv .venv
.venv/bin/python -m pip install fastapi uvicorn pydantic
.venv/bin/python -m uvicorn backend.main:app --reload     # http://127.0.0.1:8000

# 2) 客户端
cd android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

模拟器访问宿主后端用 `http://10.0.2.2:8000`（默认值）。真机用
`adb reverse tcp:8000 tcp:8000` 并以 `-Psma.apiBaseUrl=http://127.0.0.1:8000` 构建。

详见 [`AGENTS.md`](AGENTS.md) 的「开发命令」与「本机环境注意事项」。

## 文档

| 文档 | 内容 |
|---|---|
| [`docs/requirements.md`](docs/requirements.md) | 第一版需求说明 |
| [`docs/page_design.md`](docs/page_design.md) | 页面设计说明 |
| [`docs/api_design.md`](docs/api_design.md) | 后端接口契约 |
| [`docs/android_client_design.md`](docs/android_client_design.md) | 原生客户端设计（数据流、闹钟、权限） |
| [`legacy/flutter-app/`](legacy/flutter-app/) | 归档的 Flutter 客户端（历史版本，非主线） |

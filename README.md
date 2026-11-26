# smart-medication-assistant

智能服药助手：面向老年人的日常服药辅助系统。

- **客户端** — 原生 Android（Kotlin + Jetpack Compose，Pixel 风格的系统设置版式）
  - 按计划到点用**精确闹钟 + 系统通知**提醒
  - **本地优先**：服药计划与服药记录存在手机本地，断网可看可改；
    联网时把本地改动同步回后端
  - **两个顶层页面**：首页 + 设置。服药记录是首页右上角悬浮按钮打开的底部弹层
- **后端** — FastAPI + SQLite（客户端的**远端镜像** / 多端共享的副本）
- **AI 视觉模块** — 拍照核对药片（`ai/` 是 Python 包）
  - 把本次要吃的药拍下来，识别种类与数量，跟当前服药计划比一遍
  - **只做辅助核对**：不改计划、不写记录、不决定该吃什么药；
    认不出来就交给人工确认，绝不硬判
  - 认的是**药盒上的中文药名**或**散装药片的外观描述**
    （后者靠计划里人工填的「外观描述」来对）

## 架构

```
Compose 界面 ─ ViewModel ─ Repository ─┬─ LocalStore（DataStore）  ← 事实来源
                                         └─ SyncEngine ─ ApiClient ─ FastAPI
                                             (纯函数对账 + 推/拉)     ← 远端镜像
```

界面永远读**本机库**：计划与记录存在手机本地，断网照样能看能改；
联网时把本地改动同步回后端（本地是权威，后端是镜像）。
闹钟的输入也是本机库——`BootReceiver` 只读本地库，开机时没网也能把闹钟排出来。
详见 [`docs/android_client_design.md`](docs/android_client_design.md)。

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
| [`docs/archive/requirements.md`](docs/archive/requirements.md) | 第一版需求说明（已归档） |
| [`docs/page_design.md`](docs/page_design.md) | 页面设计说明 |
| [`docs/api_design.md`](docs/api_design.md) | 后端接口契约 |
| [`docs/android_client_design.md`](docs/android_client_design.md) | 原生客户端设计（本地优先、数据流、闹钟、权限、视觉） |
| [`legacy/flutter-app/`](legacy/flutter-app/) | 归档的 Flutter 客户端（历史版本，非主线） |

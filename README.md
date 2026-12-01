# smart-medication-assistant

智能服药助手：面向老年人的日常服药辅助系统。

- **客户端** — 原生 Android（Kotlin + Jetpack Compose，Pixel 风格的系统设置版式）
  - 按计划到点用**精确闹钟 + 系统通知**提醒
  - **重复规则**：一条计划可以每天、每周几（多选）或每 N 天，可选起止日期；
    非服药日不进今日列表、不响闹钟，首页会显示下一次是哪天
  - **本地优先**：服药计划与服药记录存在手机本地，断网可看可改；
    联网时把本地改动同步回后端
  - **两个顶层页面**：首页 + 设置。服药记录是首页里独立一组的入口行打开的底部弹层
- **后端** — FastAPI + SQLite（客户端的**远端镜像** / 多端共享的副本）
  - **不做鉴权**：按局域网 / 单机部署设计，所有计划在一个全局池子里。
    多台设备共用一个后端会互相覆盖（冲突策略是 `LOCAL_WINS`）。
    **不要把它暴露到公网。**
- **AI 视觉模块** — 拍照核对药片（`ai/` 是 Python 包）
  - 把本次要吃的药拍下来，识别种类与数量，跟当前服药计划比一遍
  - **只做辅助核对**：不改计划、不写记录、不决定该吃什么药；
    认不出来就交给人工确认，绝不硬判
  - **识别**（建计划时）读药盒上的中文药名，或描述散装药片的外观
  - **核对**（服用前）判定身份**只看「图对图」**：参考照片 vs 本次照片。
    散装药片靠颜色、形状、刻字、大小是否一致来判断，不读药名文字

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
.venv/bin/python -m pip install -r backend/requirements.txt
./start-backend.sh                                       # http://127.0.0.1:8000

# 2) 客户端（模拟器/真机）
cd android
./gradlew :app:assembleDebug -Psma.apiBaseUrl=http://127.0.0.1:8000
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 3) 每次开完模拟器，接上后端
./connect-device.sh
```

> `start-backend.sh` 是**一键拉起**：
> 环境齐了就直接起后端，`.venv` 或依赖缺失时会把该敲的安装命令原样打出来。
> 装完依赖后不必再记 uvicorn 命令，一条 `./start-backend.sh` 就够了。
> AI 没配好时它还会**引导你填**（见下）。

> `backend/requirements.txt` 里的 **`python-multipart` 是硬依赖**——
> `starlette.request.form()` 本身也要它。漏装它，AI 的两个端点会直接 500。

**AI 功能要三个环境变量**（拍照识别与拍照核对用）：

```bash
export SMA_AI_BASE_URL=<模型服务地址>
export SMA_AI_API_KEY=<密钥>
export SMA_AI_MODEL=<模型名>
```

三者**全部必填**，仓库里没有默认值。**缺任何一个**，那两个 AI 端点返回
「AI 识别服务未配置」；计划与记录接口照常可用。详见
[`ai/README.md`](ai/README.md)。

> **启动时会引导你填**：`./start-backend.sh` 发现 AI 没配好，会在终端里
> 逐项问你地址、密钥、模型名（**密钥输入不回显**）。
> 填的值**只对本次运行有效**——不写文件、不进仓库，脚本退出即失效。
> 三个都直接回车则跳过，继续起后端（AI 端点仍会报未配置）。
> 已经在环境里配好、或用管道/CI 跑（非交互）时，不会弹这个引导。

**模拟器/真机怎么连上后端**：后端地址是**构建期**烧进 APK 的，
而 `adb reverse` 隧道**不跨模拟器重启存活**——所以每次重启模拟器后
都要重跑一次 `./connect-device.sh`。装 APK 时用
`-Psma.apiBaseUrl=http://127.0.0.1:8000`，让它指向隧道的另一端。

> ⚠️ 默认的 `http://10.0.2.2:8000` 在**部分机器上 TCP 不通**
> （本机就是：ufw 开着，模拟器直连宿主别名的 TCP 被静默丢弃，
> 表现为 ICMP 正常但连接超时）。这种机器上必须走 `adb reverse`。

详见 [`AGENTS.md`](AGENTS.md) 的「开发命令」与「本机环境注意事项」。

## 文档

| 文档 | 内容 |
|---|---|
| [`docs/README.md`](docs/README.md) | **文档索引**——先看它，知道该读哪份 |
| [`docs/api_design.md`](docs/api_design.md) | 后端接口契约 |
| [`docs/page_design.md`](docs/page_design.md) | 页面设计说明 |
| [`docs/android_client_design.md`](docs/android_client_design.md) | 原生客户端设计（本地优先、数据流、闹钟、权限、视觉） |
| [`android/README.md`](android/README.md) | Android 客户端：构建、测试、后端地址、目录结构 |
| [`backend/README.md`](backend/README.md) | 后端服务：跑起来、跑测试、数据库与迁移 |
| [`ai/README.md`](ai/README.md) | AI 识别模块：三个能力、两种实现、环境变量 |
| [`docs/archive/`](docs/archive/) | 归档的历史文档（第一版需求基线等） |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | 上手指引：环境、测试、提交与分支规范 |
| [`CHANGELOG.md`](CHANGELOG.md) | 更新日志 |
| [`AGENTS.md`](AGENTS.md) | **仓库的"给 agent 的说明书"**：开发命令、**关键陷阱**、本机环境注意事项 |

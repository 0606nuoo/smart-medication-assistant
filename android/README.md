# `android/` — 原生 Android 客户端

[![CI](https://github.com/0606nuoo/smart-medication-assistant/actions/workflows/ci.yml/badge.svg)](https://github.com/0606nuoo/smart-medication-assistant/actions/workflows/ci.yml)

智能服药助手的客户端。**Kotlin + Jetpack Compose**，单 module。

- **本地优先（local-first）**：服药计划与服药记录存在**手机本地**，断网可看可改；
  联网时把本地改动同步回后端。**后端是远端镜像，不是读取路径**——界面永远读本机库。
- 界面是 **Pixel 风格**（浅灰底 + 白色圆角分组卡片 + 圆形彩色图标片），
  顶层只有**首页 + 设置**两屏，没有底部导航栏。
- 面向老人：大字体、按钮最小 64dp、状态色明确。

设计说明（为什么这么做）在 [`../docs/android_client_design.md`](../docs/android_client_design.md)，
页面说明在 [`../docs/page_design.md`](../docs/page_design.md)。

## 环境

- **JDK 17**（`kotlin.jvmToolchain(17)`）
- **Android SDK**：`local.properties` 里要有 `sdk.dir=<你的 SDK 路径>`
  （该文件已 gitignore）
- **Gradle**：**必须用仓库里的 `./gradlew`**（wrapper 钉在 9.3.1）。
  系统 `gradle` 只是用来生成 wrapper 的，别拿它构建。

```bash
cd android
./gradlew :app:assembleDebug          # 出 APK
./gradlew :app:testDebugUnitTest      # JVM 单测（不需要模拟器）
./gradlew :app:connectedDebugAndroidTest   # 仪器测试（需要模拟器）
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`。

> 第一次构建要现下载全部 AGP/Kotlin/AndroidX 依赖，**预留 10–20 分钟**，
> 别误判成卡死。

## 后端地址

默认 `http://10.0.2.2:8000`（模拟器访问宿主回环的别名）。构建期可覆盖：

```bash
./gradlew :app:assembleDebug -Psma.apiBaseUrl=http://127.0.0.1:8000
```

> ⚠️ **改了地址，明文豁免名单也要一起改**。
> `config/ApiConfig.kt` 的 `CLEARTEXT_ALLOWED_HOSTS` 与
> `res/xml/network_security_config.xml` 的 `domain-config` 必须**逐字相等**，
> `AndroidConfigTest` 盯着这件事：豁免名单 = **三个回环地址**
> （`10.0.2.2` / `localhost` / `127.0.0.1`）+ **恰好一个**后端地址，
> 不多不少（换后端是「换」那一个，不是「加」）。
> 换成局域网 IP（如 `192.168.1.5`）时，把那个 IP 换进两处——
> 否则 Android 9+ 会直接拦掉明文请求。

### 发布包烧的是 Tailscale 地址

发布包烧的是 `http://100.73.24.49:8000`（宿主机的 Tailscale 地址）：

```bash
./gradlew :app:assembleRelease -Psma.apiBaseUrl=http://100.73.24.49:8000
```

为什么不用校园网的局域网 IP：校园网给的是 **DHCP 租约**（IP 会变），
而且校园 WLAN 通常开**客户端隔离**——同一 Wi-Fi 下的两台设备互相不可达，
手机直连笔记本根本连不上。Tailscale 的地址属于账号、长期不变，还穿得过去 NAT。

配套条件（缺一同步就不通）：

1. 宿主机 `tailscale up`，且后端**只绑 Tailscale 那个地址**
   （`./start-backend.sh --host 100.73.24.49`）——
   绑 `0.0.0.0` 的话，同一校园网里的任何设备都能摸到这个**没有鉴权**的后端；
2. 防火墙放行隧道口：`sudo ufw allow in on tailscale0 to any port 8000 proto tcp`
   （只对隧道口开放，不对校园网开放）；
3. 手机装 Tailscale 并登录同一个账号。

### 真机联调

本机的模拟器到宿主机的 **TCP 是断的**（`10.0.2.2` 的 ICMP 通、TCP 被丢）。
走 `adb reverse` 隧道绕开模拟器的网络栈：

```bash
~/Android/Sdk/platform-tools/adb reverse tcp:8000 tcp:8000
cd android && ./gradlew :app:assembleDebug -Psma.apiBaseUrl=http://127.0.0.1:8000
```

`127.0.0.1` 在明文豁免名单里，所以这条路径是被护栏测试允许的。

## 目录结构

```
app/src/main/java/com/smartmedication/assistant/
├── MainActivity.kt          Compose 宿主（通知点击 → 跳提醒页）
├── SmaApplication.kt        建容器、建通知渠道、网络恢复时触发同步
├── alarm/                   闹钟调度、通知、开机重建（只读本地库，不碰网络）
├── config/                  ApiConfig（后端地址 + 明文豁免名单）
├── data/
│   ├── local/               本地库（DataStore + JSON）：唯一事实来源
│   ├── media/               照片压缩、参考照片仓库
│   ├── prefs/               SettingsStore（字号、稍后时长、闹钟状态表）
│   ├── remote/              ApiClient（手写 HTTP 客户端）与 DTO
│   ├── repo/                仓库层与 DTO→领域模型映射
│   └── sync/                对账（纯函数）+ 同步引擎（推/拉）
├── domain/                  领域模型、状态枚举、TimeFormat、TodayPlanner、RepeatRule
├── di/                      手工依赖容器 AppContainer + ViewModel 工厂
└── ui/
    ├── components/          共享组件（三态、分组卡片、大按钮、状态标签）
    ├── home/ plans/ records/ reminder/ settings/ verify/   每屏 = Screen + ViewModel
    ├── navigation/          SmaApp（外壳 + NavHost）
    └── theme/               Pixel 色板、状态色、图标片配色
```

**分层规矩**（详见 `AGENTS.md` 的「关键陷阱」）：

| 层 | 位置 | 不做什么 |
|---|---|---|
| 契约 `data/remote/` | HTTP、信封解包、DTO | 不知道界面的存在 |
| 领域 `domain/` | 状态枚举、模型、时间、下一顿、重复规则 | 不知道 HTTP 的存在 |
| 本地库 `data/local/` | 计划与记录的**唯一事实来源** | 不碰网络 |
| 同步 `data/sync/` | 对账（纯函数）+ 推/拉 | 不直接改界面状态 |
| 界面 `ui/` | Screen + ViewModel | 不直接碰 HTTP 与本地文件 |

## 测试

```bash
cd android
./gradlew :app:testDebugUnitTest      # JVM 单测
./gradlew :app:connectedDebugAndroidTest   # 仪器测试（需要模拟器/真机）
```

JVM 单测覆盖：契约的全部失败路径（MockWebServer）、本地库 reducer 与编解码、
对账与增量写回、"下一顿"的挑选规则、闹钟请求码与触发时刻、压缩策略、
**同步引擎整轮跑起来**、对比度护栏、**重复规则**（判定表与后端逐条对齐、
下一个服药日的解析式计算、闹钟按规则排程）。

仪器测试覆盖：每屏的三态与交互（`ui/ScreensTest.kt`）、计划表单（`ui/plans/PlanFormScreenTest.kt`）。

## CI

推上去就跑：[`.github/workflows/ci.yml`](../.github/workflows/ci.yml) 里的
`android` job（JDK 17 + `platforms;android-37.0`）。

**跑什么**：

- `./gradlew :app:testDebugUnitTest` —— JVM 单测
- `./gradlew :app:assembleDebug` —— 出 debug APK（顺带证明这份代码真能编过）

**不跑什么**：

- **仪器测试**（`:app:connectedDebugAndroidTest`）——要模拟器，慢且容易抖。
  它在单独的 [`.github/workflows/instrumented.yml`](../.github/workflows/instrumented.yml)
  里，那个 workflow 只说明本地怎么跑。

## 几个容易踩的地方

- **失败判定的顺序不能改**：先判 HTTP 状态码 → 自己按 UTF-8 严格解字节 →
  再解业务信封 → 最后解析 payload。FastAPI 的 422/404 返回的是 `{"detail":...}`
  而不是信封，先解信封会把 422 误当成业务失败。
- **时间必须补零**：后端挑"下一顿"用的是字符串比较，`"9:00"` 会排在 `"10:00"` 后面。
  所有时间出入客户端一律过 `domain/TimeFormat.kt`。
- **日志里不许出现本地库的内容**：库里是服药计划与服药记录（健康数据）。
- **一个存储一个主人**：`LocalStore` / `SettingsStore` 只在 `AppContainer` 里创建。
- **闹钟是本地计划库的本地投影**：计划变了必须重排，否则"改了时间还按老时间响"。
- **重复规则两端要逐条对齐**：客户端 `domain/model/RepeatRule.kt` 的 `dosesOn`
  与后端 `backend/main.py::doses_on` 是同一套判定——改一边就要改另一边，
  不然界面说的话和响的闹钟对不上。

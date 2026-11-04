# AGENTS.md

智能服药助手：**原生 Android 客户端（Kotlin + Jetpack Compose）+ FastAPI + SQLite**。
后端是唯一事实来源，客户端联网读写；`ai/`（AI 视觉模块）仍是占位 README，无代码。

> 2026-11 起前端已从 Flutter 换成原生 Kotlin。旧的 Flutter 工程完整归档在
> `legacy/flutter-app/`（`git mv` 过去的，历史保留，仍可运行），**不再是主线**。
> 它的测试与设计文档仍是原生端的对照参考。

## 仓库结构

- `android/` — 原生 Android 客户端（Gradle 工程，单 module）
  - `app/src/main/java/com/smartmedication/assistant/`
    - `data/remote/` — `ApiClient`（手写 HTTP 客户端）、DTO
    - `data/repo/` — 仓库层与 DTO→领域模型映射
    - `domain/` — 领域模型、状态枚举、`TimeFormat`
    - `alarm/` — 闹钟调度、通知、开机重建
    - `ui/` — Compose 界面（每屏 = Screen + ViewModel）、主题、导航
    - `di/` — 手工依赖容器 `AppContainer` + ViewModel 工厂
  - `app/src/test/` — JVM 单测（MockWebServer 覆盖契约全部失败路径；护栏测试读 manifest）
  - `app/src/androidTest/` — 仪器测试（需模拟器）
- `backend/` — FastAPI 服务与测试（**一行未改**）
  - `main.py` — API 路由、Pydantic 模型
  - `database.py` — SQLite 连接、DDL、内联迁移
  - `tests/test_api.py` — 唯一测试模块
- `docs/` — `api_design.md`（接口契约）、`page_design.md`、`requirements.md`、
  `android_client_design.md`（原生端设计）、`superpowers/`（设计与实施计划）
- `legacy/flutter-app/` — 归档的 Flutter 客户端（对照参考，非主线）
- `ai/` — AI 视觉模块占位（计划中）

## 开发命令

### 后端

所有命令从仓库根目录执行，安装、启动和测试使用同一个 Python 虚拟环境。
仓库**没有** `requirements.txt` / `pyproject.toml`。安装运行所需依赖：

```bash
python3 -m venv .venv && .venv/bin/python -m pip install fastapi uvicorn pydantic
```

启动后端开发服务器：

```bash
.venv/bin/python -m uvicorn backend.main:app --reload
# 监听 http://127.0.0.1:8000，文档在 /docs
```

运行测试（现有测试使用标准库 `unittest`，继续使用该运行方式，不引入 pytest）：

```bash
.venv/bin/python -m unittest backend.tests.test_api -v
```

Windows PowerShell 下，如果使用已有 `.venv` 但尚未激活，可直接指定解释器，避免误用全局 Python：

```powershell
.\.venv\Scripts\python.exe -m uvicorn backend.main:app --reload
.\.venv\Scripts\python.exe -m unittest backend.tests.test_api -v
```

受限 Windows 沙箱中，如果默认临时目录报 `unable to open database file` 或清理时报权限错误，
可以仅为本次测试把临时目录设为仓库根目录，仍使用自动清理的独立临时数据库：

```powershell
.\.venv\Scripts\python.exe -c "import os, tempfile, runpy; tempfile.tempdir = os.getcwd(); runpy.run_module('unittest', run_name='__main__')" backend.tests.test_api -v
```

如果 API 测试仍在启动阶段失败，检查本地套接字权限；沙箱可能阻塞 Windows asyncio 初始化所需的回环连接。
在获准的执行环境重跑后再判断接口是否失败，不要为绕过环境限制改成连接现有数据库。

### Android 客户端

命令一律在 `android/` 下执行，**必须用仓库内的 `./gradlew`**（系统 `gradle` 只是用来
生成 wrapper 的；wrapper 钉在 9.3.1，与本机已缓存的发行包一致）：

```bash
cd android
./gradlew :app:assembleDebug          # 出 APK
./gradlew :app:testDebugUnitTest      # JVM 单测（不需要模拟器）
./gradlew :app:connectedDebugAndroidTest   # 仪器测试（需要模拟器）
```

`local.properties` 里要有 `sdk.dir=/home/j0shua/Android/Sdk`（本机路径，已 gitignore）。

**后端地址**默认 `http://10.0.2.2:8000`（模拟器访问宿主回环的别名），构建期可覆盖：

```bash
./gradlew :app:assembleDebug -Psma.apiBaseUrl=http://127.0.0.1:8000
```

覆盖值仍受明文豁免名单约束（有护栏测试盯着），详见「本机环境注意事项」。

## 关键陷阱

### 客户端

- **失败判定的顺序不能改**：先判 HTTP 状态码 → 自己按 UTF-8 严格解字节 → 再解业务信封
  → 最后解析 payload。FastAPI 的 422/404 返回的是 `{"detail":...}` 而不是信封，
  先解信封会把 422 误当成业务失败；响应头声明的 charset 不可信（声明错了会静默
  解出乱码而不报错）。详见 `android/.../data/remote/ApiClient.kt` 的类注释。
- **「没取到」≠「确实没有」**：界面状态机是 `加载中 > 加载失败 > 内容`。
  还没加载时显示「今日无服药计划」，那是在替老人断言"今天不用吃药"——假终态比慢一拍
  严重得多。`UiState`（`ui/components/UiState.kt`）就是这个语义的载体。
- **时间必须补零**：后端挑"下一顿"用的是**字符串比较**（`row["time"] >= current_time`），
  `"9:00"` 会排在 `"10:00"` 后面挑错。所有时间出入客户端一律过 `domain/TimeFormat.kt`。
- **闹钟是后端数据的本地投影**：计划变了（新建/修改/删除/开机/进程启动）必须重排，
  否则"改了时间还按老时间响""删了计划还在响"。
- **排闹钟不能只看"现在几点"**，还要知道"这个计划今天响过没有、排到什么时候"——
  这些记在 `SettingsStore` 的 `AlarmState` 里（`scheduledTime` / `nextTriggerAt` /
  `handledDate`）。少了它会出两类要命的错：
  - **当前分钟必须算"今天"**。后端挑"下一顿"用的是 `row["time"] >= current_time`，
    客户端若用"正好到点就排明天"，08:00:30 打开 App 会把今天这一顿跳过去——
    界面显示"下一次服药 08:00"，用户却永远等不到通知。
  - **绝不把已有闹钟往后推**。同一个 PendingIntent 重新 `set` 会改写触发时刻，
    等于主动取消今天还没触发的提醒。
- **本地闹钟状态不是"系统里真有这个闹钟"的证据**——这条最容易踩。
  系统的闹钟表会被独立清空：重启、用户强制停止应用、应用更新、用户在系统设置里
  清掉闹钟；而 DataStore 里的 `AlarmState` 原封不动。所以**每次同步都必须重新
  `set` 一次**，不能因为"状态说已经排好了"就跳过——跳过就等于"重启手机后再也不提醒"。
  重新 `set` 同一时刻是幂等的、无害的。时刻本身由 `resolveTrigger` 决定：
  取"已排时刻"与"新算时刻"里**较早**的那个（已排的还在未来就保持它），
  这样既能把丢失的闹钟补回来，又不会把提醒往后推。
- **系统重启后闹钟表是空的**：不重建就等于"重启手机后再也不提醒"。`BootReceiver` 负责
  开机/改时间/应用更新后重建；重建顺序是**先用本地快照兜底、再去后端刷新**，
  否则重启时没网就一个闹钟都排不出来。`goAsync()` 只有约 10 秒预算，
  后端请求必须用 `withTimeout(8_000)` 兜住。
- **稍后提醒的闹钟用本机时钟算**（`now + delayMinutes`），不要用后端返回的
  `next_reminder_time`：那是服务端本地时间的裸字符串，按本机时区解释会差一个时区
  （后端 UTC + 手机 CST → 差 8 小时）。
- **通知权限没授予就发不出通知**：`NotificationHelper.showReminder` 会静默跳过，
  所以首次进入会申请 `POST_NOTIFICATIONS`，设置页里也能再开。
- **`USE_EXACT_ALARM` 在 API 33+ 自动授予且不可撤销**，所以
  `canScheduleExactAlarms()` 恒为 true，设置页的"精确闹钟/去设置"入口实际走不到。
  保留它是因为服药提醒要准时；代价是**上架 Google Play 时受政策限制**
  （该权限仅限闹钟/日历类应用），自测分发不受影响。
- **material3 1.4.0 稳定版没有公开的 Expressive API**：`MaterialExpressiveTheme`、
  `MotionScheme.expressive()`、expressive 圆角全是 `internal`，编译会直接报
  "it is internal in file"。要用真正的 Expressive 得切 1.5.0-beta02（beta 版）——
  **视觉定稿时决定不切**：服药提醒的价值在"到点必响"，不在观感，而 beta 的 API 还会变。
- **状态色是扩展出来的，不是色板自带的**：M3 基线色板没有 success / warning 角色
  （`primary` 是紫、`tertiary` 是粉褐）。绿/琥珀在 `ui/theme/StatusPalette.kt`，
  **原始值是纯 Kotlin 的 Int**（不引 Compose，好让单测直接算对比度），
  对比度由 `StatusContrastTest` 钉住（浅/深底各 ≥ 4.5:1，WCAG AA）——**改色值前先跑那个测试**。
- **按钮最小高度 64dp 是对老人的承诺**，不是随手定的数（归档的 Flutter 版钉过并有测试断言）。
  用 `ui/components/BigButtons.kt` 的四个包装（`SmaButton` / `SmaOutlinedButton` /
  `SmaTonalButton` / `SmaTextButton`），**别再每处写 `.height(64.dp)`**——写十遍就漏一遍。
  对话框里的按钮不套（64dp 高的弹窗按钮会变成怪物）。
- **字号缩放只作用于文字**：走 `LocalDensity` 的 fontScale，`sp` 会变、**`dp` 不会**。
  所以按钮的 64dp 在任何档位下都是 64dp，缩放不会让触控目标变形。
- **提示条只能有一个**：`SnackbarHost` 挂在最外层 `SmaApp` 的 Scaffold 上。
  页面里再挂一个，同一条提示会因为所在路由不同而出现在不同地方。
- **启动图标不是可有可无的**：原来用的是 Flutter 模板默认的 logo，现在是自适应图标
  （矢量前景 + `mipmap-anydpi-v26`）。`minSdk 26` → 不需要 legacy PNG 兜底。
- **计划时间不合法时不要留白**：后端不校验 `time`，直接调 API 能建出 `time=""` 的计划。
  首页「下一次服药」卡片遇到非法时间要显示「时间未设置」（error 色），
  空白看着像"没加载出来"。闹钟调度那边已经会跳过这类计划（排不了）。
- **AGP 9 的内置 Kotlin 迁移**：当前用的是经典 DSL + 显式 `org.jetbrains.kotlin.android`
  插件（`gradle.properties` 里 `android.newDsl=false`、`android.builtInKotlin=false`），
  与 `legacy/flutter-app/android` 相同的已验证组合。AGP 会提示可以迁移到内置 Kotlin，
  那次迁移会连带改 DSL 风格，别顺手改。

### 后端

- **首次导入或重新加载应用会触发 DB 初始化。** `main.py` 在模块顶层调用 `init_db()`，
  可创建数据库、执行迁移及回填旧记录。测试必须先用
  `unittest.mock.patch.object(database, "DB_PATH", ...)` 指向临时文件，再导入 `backend.main`；
  不要在未 patch 时直接导入应用。
- **数据库文件 `backend/medication.db` 被 `.gitignore`（`*.db`）忽略**，只表示不纳入 Git，
  并不表示可以随意删除或重建。测试只操作临时数据库；清空三张表和 `sqlite_sequence` 的
  操作也只能用于临时测试库。
- **开发服务器的 `--reload` 可能再次执行初始化。** 修改 Python 文件时，运行中的服务
  可能重载并对现有数据库执行迁移。区分"测试连接指向临时库"和"开发服务仍在使用现有库"，
  不要仅凭前者宣称现有数据库未变化。
- **测试时间通过 `patch.object(main, "datetime", FixedDatetime)` 冻结**
  （固定到 2026-10-07 12:00，不随实际日期变化）。`main.py` 内继续使用 `datetime.now()`：
  这里引用的模块全局 `datetime` 正是被 patch 的对象。其他模块独立导入的 `datetime`
  不受该 patch 影响，提取时钟逻辑时需要同步调整测试。
- **测试启动真实 uvicorn 服务器**（端口 0，系统分配），通过 `urllib.request` 发 HTTP 请求。
  **不是** `fastapi.testclient.TestClient`。

### 仓库

- **`ai/` 暂时为空 README**，不要在它下面创建无意义的脚手架，除非任务明确要求。
- **没有 CI 配置、没有 pre-commit、没有 lint/format 工具配置**——不要假设存在这些。
- **没有远程子模块、`.env` 示例、Dockerfile**——本地开发就是直接 `pip install` + `uvicorn`。

## 本机环境注意事项

这些是**机器级**的坑，不在仓库里，但会让第一次构建/启动的人白花几十分钟。按需查看，不必每次都读。

- **模拟器到宿主机的 TCP 在本机是断的。** `10.0.2.2` 的 **ICMP 正常、TCP 被丢弃**
  （表现为 `SocketTimeoutException: failed to connect to /10.0.2.2 (port 8000)`）。
  解法是走 `adb reverse` 隧道，完全绕开模拟器的网络栈：

  ```bash
  ~/Android/Sdk/platform-tools/adb reverse tcp:8000 tcp:8000
  cd android && ./gradlew :app:assembleDebug -Psma.apiBaseUrl=http://127.0.0.1:8000
  ```

  `127.0.0.1` 在明文豁免名单里，所以这条路径是被护栏测试允许的。
- **Android SDK 环境变量是空的**，`sdkmanager`/`adb`/`emulator` 都不在 PATH 上；
  必须用绝对路径（`~/Android/Sdk/platform-tools/adb`），或靠 `local.properties` 的 `sdk.dir`。
  **没有 cmdline-tools**，所以装不了新 SDK 包。已装：platform `android-36`、`android-37.0`
  （正式版，非预览）、build-tools `36.0.0`、system-image `android-37.0`。
- **模拟器**：`~/Android/Sdk/emulator/emulator -avd Medium_Phone_API_37.0 -no-window`
  （KVM 可用，`/dev/kvm` 存在）。真机联调用 `adb reverse` + `127.0.0.1`；
  后端要 `--host 0.0.0.0` 才能被 LAN 直连。
- **`pip install` 在 PEP 668 系统上会被拒**（系统 Python 标记为
  `externally-managed-environment`），必须用虚拟环境（见「开发命令」）。
- **`~/.gradle/caches` 可能是空的**，第一次构建要现下载全部 AGP/Kotlin/AndroidX 依赖，
  预留 10–20 分钟，别误判成卡死。网络已验证可达（google / maven central / plugins portal）。
- **构建卡死（机器 99% 空闲、零下载、永不结束）时，怀疑 Kotlin 编译守护进程的握手。**
  症状：Gradle 的 worker 线程 park 在 `DefaultBuildControllers.awaitCompletion` 的 latch 上，
  Kotlin 守护进程在 `ServerSocket.accept` 等连接，两边碰不上头。解法是让编译在 Gradle
  自己的 JVM 里进行（**机器级配置，不进仓库**）：

  ```bash
  # ~/.gradle/gradle.properties
  kotlin.compiler.execution.strategy=in-process
  ```

  > 与「下载慢」症状相似，区别在栈顶：下载慢时线程栈停在
  > `DownloadAction.execute`，死锁时停在 `DefaultBuildControllers.awaitCompletion`。

- **Gradle 发行包要绕开 GitHub**（如果需要重新下载 wrapper）：`services.gradle.org` 会 307
  跳转到 GitHub，而 GitHub 在部分网络下不可达。解法是**预置**到 wrapper 缓存目录，
  而不是改仓库里的 `gradle-wrapper.properties`——仓库里必须保持官方 URL。

## 测试结构提示

### 后端

- `ApiTests.setUpClass`：临时 DB + 启动 uvicorn + 冻结时钟。
- `ApiTests.setUp`：清空三张表 + `sqlite_sequence`，让 AUTOINCREMENT 从 1 重启。
- 主要接口：`GET /plans/today`、`GET /plans`、`GET /plans/{plan_id}`、`POST /plans`、
  `PUT /plans/{plan_id}`、`DELETE /plans/{plan_id}`、`POST /records/confirm`、
  `POST /records/snooze`、`GET /records`。
- 业务响应使用 `{success, message, data}`，包括计划不存在等失败，目前均返回 HTTP 200
  （见 `docs/api_design.md`）。FastAPI/Pydantic 参数校验失败保留 HTTP 422 和 `detail` 格式。
- `/plans/today` 的 GET 路由必须定义在 `/plans/{plan_id}` 之前，避免 `today` 被当作
  整数计划编号校验。

### 客户端

- `ApiClientTest` / `ApiClientWriteTest`：MockWebServer 覆盖契约的**全部失败路径**
  （422/404/500、charset 欺骗、超时、连不上、畸形 payload、重复 confirm 的幂等语义）。
- `AndroidConfigTest`：护栏——明文豁免名单必须恰好是三个回环地址、`INTERNET` 必须在
  main manifest、baseUrl 的主机必须在豁免名单里。
- `TimeFormatTest`：补零规则（后端按字符串比较挑下一顿，这是最容易踩的坑）。
- 仪器测试（`androidTest/`）需要模拟器，默认不在单元测试里跑。

## 修改前先看

- 接口契约以 `docs/api_design.md` 为准；如果改动与之冲突，**先更新文档**，再改代码与测试。
- **契约以实现为准**：`docs/api_design.md` 与 `backend/main.py` 有两处不一致，客户端按实现建模：
  - `/plans/today` 的 `next_plan.medicines` **不带 `note`**（只有 `GET /plans/{id}` 带）；
  - `/records` 的 `time` 是 `HH:mm`，不是文档里写的完整时间戳。
  改动后端契约时，**客户端 DTO 与契约测试要一起改**。
- 简单新增字段：先检测 `PRAGMA table_info`，字段缺失时再 `ALTER TABLE ... ADD COLUMN`，
  不要为此复制替换整张表。修改外键等不能直接 ALTER 的结构时，才参考
  `migrate_records_for_plan_deletion`，在同一事务内复制数据、替换表、保留自增序号，
  失败时回滚；迁移应可重复执行。
- 状态契约包括 `pending`、`completed`、`delayed`、`unconfirmed`。`pending/unconfirmed`
  都未完成；`delayed` 表示延迟完成，不能用于表达 snooze。`completed/delayed` 的重复
  confirm 返回已有确认结果，不新增完成记录；snooze 则返回已确认的业务错误
  （见 `get_confirmed_record`）。数据库目前没有状态 CHECK 约束，不要擅自收紧既有状态。
- 历史保留：`medicines.plan_id` 使用 `ON DELETE CASCADE`；`records.plan_id` 可空并使用
  `ON DELETE SET NULL`。删除计划保留记录，历史查询不能依赖与 `plans` 的 INNER JOIN。
- `records.plan_title` 是名称快照：confirm 和首次 snooze 新建记录时保存；重复操作、
  修改或删除计划均不覆盖。旧数据仅回填仍关联计划且快照为空的记录；无法恢复的名称
  保留 NULL，不猜测名称。

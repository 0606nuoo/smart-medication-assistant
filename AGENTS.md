# AGENTS.md

智能服药助手：**原生 Android 客户端（Kotlin + Jetpack Compose）+ FastAPI + SQLite**。
客户端**本地优先（local-first）**：服药计划与服药记录存在本机库里，断网可看可改，
联网时把本地改动同步回后端；后端是**远端镜像**，契约一个字没改。
`ai/`（AI 识别模块）是 Python 包，内含 mock 与云端两种识别实现。

> 2026-11 起前端已从 Flutter 换成原生 Kotlin。旧的 Flutter 工程已从仓库移除
> （历史仍留在 git log 里，需要对照时去
> `git log --follow -- legacy/flutter-app/<文件>` 找；
> `git log -- legacy/` 只有 5 条且不跟随重命名，查单个文件的历史会漏掉一大半），
> 它验证过的设计决定都保留在原生端与文档里。
>
> 2026-11-15 起界面换成 **Pixel 风格**（浅灰底 + 白色圆角分组卡片 + 圆形彩色图标片），
> 导航收敛为**首页 + 设置**两屏（**取消底部导航栏**），服药记录降级成首页里
> **独立一组的入口行**打开的**底部弹层**。
>
> 2026-11-30 起首页**取消了顶部标题栏**（「智能服药助手」那行字）：
> 首页不必再报一遍自己的名字，那行字占的是老人的一屏。状态栏留白由
> `SmaApp` 那个**最外层** Scaffold 负责（它把 systemBars 的 padding 应用在
> NavHost 上），**首页自己不要再套 Scaffold**——套一层就多一层 inset。

## 仓库结构

- `android/` — 原生 Android 客户端（Gradle 工程，单 module）
  - `app/src/main/java/com/smartmedication/assistant/`
    - `data/remote/` — `ApiClient`（手写 HTTP 客户端）、DTO
    - `data/local/` — **本地库**（DataStore + JSON）：计划（含重复规则）、记录、同步状态
    - `data/prefs/` — `SettingsStore`（闹钟状态、设置项）
    - `data/media/` — 照片压缩、参考照片仓库
    - `data/repo/` — 仓库层与 DTO→领域模型映射
    - `data/sync/` — **对账**（纯函数）+ **同步引擎**（推/拉）
    - `domain/` — 领域模型（`domain/model/`，含 `RepeatRule` 重复规则）、状态枚举、
      `TimeFormat`、`TodayPlanner`（挑"下一顿"）
    - `alarm/` — 闹钟调度、通知、开机重建（**只读本地库，不碰网络**）
    - `ui/` — Compose 界面（每屏 = Screen + ViewModel）、Pixel 主题、共享组件、导航
    - `config/` — `ApiConfig`（后端地址与明文豁免名单）
    - `di/` — 手工依赖容器 `AppContainer` + ViewModel 工厂
  - `app/src/test/` — JVM 单测（MockWebServer 覆盖契约全部失败路径；护栏测试读 manifest）
  - `app/src/androidTest/` — 仪器测试（需模拟器）
- `backend/` — FastAPI 服务与测试
  - `main.py` — API 路由、Pydantic 模型
  - `database.py` — SQLite 连接、DDL、内联迁移
  - `tests/test_api.py` — 接口契约测试
  - `tests/test_ai.py` — AI 模块的纯函数测试
  - `tests/test_repeat.py` — 重复规则判定表（与客户端那张表镜像）
- `docs/` — `README.md`（**文档索引，先看它**）、`api_design.md`（接口契约）、
  `page_design.md`（页面设计）、`android_client_design.md`（原生端设计）、
  `archive/`（归档的历史文档）
- `ai/` — AI 识别模块（Python 包：mock 与云端两种识别实现）

## 开发命令

### 后端

所有命令从仓库根目录执行，安装、启动和测试使用同一个 Python 虚拟环境。
依赖清单在 `backend/requirements.txt`（仓库没有 `pyproject.toml`）：

```bash
python3 -m venv .venv && .venv/bin/python -m pip install -r backend/requirements.txt
```

其中 `python-multipart` 是 `POST /ai/identify` 与 `POST /verify-image`
（multipart 上传）的**硬依赖**——
starlette 的 `request.form()` 本身也要它，不只是 `UploadFile`。

启动后端开发服务器：

```bash
./start-backend.sh
# 监听 http://127.0.0.1:8000，文档在 /docs
```

仓库根目录的 `start-backend.sh` 是**一键拉起**：
它自己切到仓库根（`backend.main:app` 是包路径导入，cwd 不对就
`ModuleNotFoundError`），找 `.venv` 里的解释器，查依赖（`fastapi` /
`uvicorn` / `python-multipart`，后者是硬依赖），预检端口占用，
然后 `exec` uvicorn。**只启动，不装环境**——venv 或依赖缺失时它把该敲的
安装命令原样打出来再退出。

**AI 未配好时它会引导输入**（地址、密钥、模型名）：只在**交互式**运行
（`[ -t 0 ]`）且**有缺失**时才引导——非交互（管道、CI、`nohup`）时跳过，
否则会卡在等输入上。密钥用 `read -rs` **不回显**。填的值**只 export
进本次进程，不落盘**——脚本退出即失效，**不新建 `.env` 约定**。
引导完只报「配没配」，绝不回显输入的值。

等价的原始命令（脚本内部就是这么调的）：

```bash
.venv/bin/python -m uvicorn backend.main:app --reload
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

**发布包烧的是 Tailscale 地址**（`http://100.73.24.49:8000`）：

```bash
./gradlew :app:assembleRelease -Psma.apiBaseUrl=http://100.73.24.49:8000
```

校园网给的是 DHCP 租约（IP 会变）且通常开客户端隔离，手机直连笔记本连不上；
Tailscale 地址属于账号、长期不变，还穿得过去 NAT。配套条件与命令见
`android/README.md` 的「发布包烧的是 Tailscale 地址」一节。

## 关键陷阱

### 客户端

- **失败判定的顺序不能改**：先判 HTTP 状态码 → 自己按 UTF-8 严格解字节 → 再解业务信封
  → 最后解析 payload。FastAPI 的 422/404 返回的是 `{"detail":...}` 而不是信封，
  先解信封会把 422 误当成业务失败；响应头声明的 charset 不可信（声明错了会静默
  解出乱码而不报错）。详见 `android/.../data/remote/ApiClient.kt` 的类注释。
- **「没取到」≠「确实没有」**：界面状态机是 `加载中 > 加载失败 > 内容`。
  还没加载时显示「今日无服药计划」，那是在替老人断言"今天不用吃药"——假终态比慢一拍
  严重得多。`UiState`（`ui/components/UiState.kt`）就是这个语义的载体。
  **错误态那颗「重试」必须真的重试**——空回调 `onRetry = {}` 是颗点了没反应的按钮，
  比没有还糟。记录弹层与计划列表用 `reload` 触发器重新读本地库
  （`catch` 要放在 `flatMapLatest` **里面**：放外面的话上游一失败整个流就结束了，
  `reload` 再怎么加也传不下去）。
- **时间必须补零**：后端挑"下一顿"用的是**字符串比较**（`row["time"] >= current_time`），
  `"9:00"` 会排在 `"10:00"` 后面挑错。所有时间出入客户端一律过 `domain/TimeFormat.kt`。
- **本地优先（local-first）**：计划与记录存在本机库（`data/local/`，DataStore + JSON），
  界面**永远读本地**；联网时把本地改动同步回后端。后端是**远端镜像**，不是读取路径。
  - **本地是权威，后端是镜像**：待同步项（`PENDING_CREATE` / `PENDING_UPDATE` /
    `PENDING_DELETE` / `PENDING_UPLOAD`）持久化在本地，重启不丢；
    `PENDING_*` 的本地行**永远不被远端覆盖**。冲突策略默认 `LOCAL_WINS`
    （多端同时改时后同步的设备赢）。
  - **记录上传必须等计划的 remoteId**：本地新建的计划没 `POST /plans` 成功前，
    `POST /records/confirm|snooze` **不能发**（后端按 `plan_id` 认计划，会回
    「服药计划不存在」）。同步引擎的顺序是「先推计划、再推记录」。
  - **`POST /plans` 不幂等**：崩溃窗口（服务端成功、remoteId 没写回）由
    `adoptMatchingRemote` 兜住——远端已有内容完全相同的计划就**认领**它，别再建一个。
  - **`repeat` 不能进 `syncComparable()` 投影，但必须进 `sameContent`**：
    投影（`data/repo/Mappers.kt` 的 `syncComparable()`）是给
    「**只有本机有、远端镜像里没有**」的字段用的——比如 `photoPath`
    （参考照片只在本机，远端压根不知道它长什么样）。
    `repeat` 是**远端也有**的字段（后端 `plans` 表那 5 列），
    所以它**不进投影**；但它**必须进 `sameContent`**——
    不比它的话，**改了重复规则不会推 PUT**，远端永远不知道这条计划
    改成每周一三五了，本地与远端从此各说各话。
    投影与内容比对是**两件事**：投影管「哪些字段不参与比对」，
    内容比对管「哪些字段参与漂移判定」。把远端**也有**的字段塞进投影，
    同样会漏掉真实的改动。
  - **认领（`adoptMatchingRemote`）不比 `repeat`，对账（`sameContent`）要比 `repeat`**：
    这两件事语义不同，别混。
    - **认领判的是「身份」**（标题 + 时间 + 药物清单），不是「内容」。
      认领的用途是找回崩溃窗口里"其实已经 `POST` 成功"的那**同一条**计划。
      把 `repeat` 拿去比 → 本地 `PENDING_CREATE` 的是「每周一三五」，
      远端有一条标题/时间/药物完全相同但 repeat 是「每天」的 → 不认领 →
      走 `POST` → **建出第二条同名计划** → **两条都排闹钟** →
      **一天响两次** → 老人以为要吃两次药。
    - **对账判的是「内容」**：内容不同就该推 `PUT` 覆盖远端，
      repeat 变了当然算内容变了。
    一句话：**认领不比 repeat，对账要比 repeat**。
  - **增量拉取后要采纳远端的记录状态**：远端说这条**已完成**、而本地同键记录
    还停在「待完成」→ **采纳远端的状态**（否则界面显示「待完成」，
    老人会以为还没吃，可能再吃一次）。
    ⚠️ **只有已同步的记录才采纳**：本地 `PENDING_UPLOAD` 的那条照旧走
    「其实已上传 → 标记 SYNCED」，**不**采纳远端状态。
    ⚠️ `verified` **只升不降**：远端没带核对信息时不能把本地的 true 抹成 false。
  - **记录是增量拉取的（`since_record_id`）**：记录表**只增不减**，
    每轮全量拉会随着时间越来越慢、越来越费流量。
    游标记在本地库（`LocalDb.recordsCursor`）。
    ⚠️ **游标只在「真的合并进去了」之后才前进**：提前前进 = 那些记录永远拉不回来。
    ⚠️ **老后端没有 `record_id`** → 游标不前进 → 永久全量
    （拿 0 当游标会让记录永远拉不回来）。
    ⚠️ 服务端的 `limit` **必须按 `record_id` 取**：按日期取会跳过中间的记录。
  - **多设备「乒乓」的根因不是 LOCAL_WINS，是「SYNCED 的行也去推 PUT」**（2026-12-01 修）：
    设备 B 用它**落后的**本地副本覆盖设备 A 的新内容 → A 再推回去 → 每轮两次 PUT。
    修法是把「**有本地待推编辑**」与「**只是落后**」分开：
    - 远端**比本机上次看到的更新**（`remote.version > plan.remoteVersion`）
      且本行是 `SYNCED`（没有待推编辑）→ **导入远端镜像，不推 PUT**；
    - 本行是 `PENDING_UPDATE`（本机确实改过）→ **保留本地编辑**，照旧推 PUT。
    ⚠️ **版本号是「不知道就当不知道」**：`remote.version == null`（老后端）
      或 `plan.remoteVersion == 0`（老库）→ **不做版本判断**，行为与修之前完全一样。
      把「不知道」当成「远端更新」会让老库第一次同步就丢掉本机内容——那是新 bug。
  - **版本号只做「乐观并发护栏」，不做服务端 LWW**：
    服务端**不会**拿版本号覆盖内容（那会静默丢掉老人的编辑）。
    `PUT /plans/{id}` 接受可选 `base_version`：对不上 → 业务失败
    （`error_code = "version_conflict"`，`data` 带回服务端当前版本）→ **不覆盖**。
    客户端传的 `base_version` 是「**这一轮看到的**远端版本」，
    冲突了下一轮拉到新版本再推 → 每轮最多一次，不会死循环。
  - **本地要记住「我看到的远端版本」**（`LocalPlanEntity.remoteVersion`）：
    推成功 / 导入远端 / 认领远端时都要更新。
    ⚠️ **漏更新 = 每轮多推一次 PUT**：远端视图里的版本没更新，
    下一轮对账以为远端没更新过 → 又判成漂移 → 又推一次。
    `PendingPlanWrites.markSynced` 要把版本一起落库。
  - **远端 `repeat` 缺失 ≠ 每天**：老后端压根没有这个字段。
    `RemotePlanSnapshot.repeat` 是**可空**的，null 的含义是「**不知道**」，
    不是「每天」。`sameContent` 里 `remote.repeat == null` 时**不比**这一项——
    把未知当成「每天」去比 → 恒判成「远端漂移」→ 转 `PENDING_UPDATE` →
    **每 60 秒推一次 PUT，永远推不完**，「待同步」计数也永远挂着
    （`appearance` 那个坑的同款）。
  - **`syncComparable()` 必须统一 note/appearance 的 null 与空串**：
    ⚠️ 这条是 2026-11-29 **修掉的既有 bug**，不是新加的规矩。
    远端镜像里「没填」是**空串**（后端没有 null，`toCreateDto()` 推过去时
    `appearance.orEmpty()`，回拉时远端就是 `''`），而**本地表单产出的是 null**
    （`appearance.trim().ifBlank { null }`）。不统一的话，
    **每一条没写外观描述的计划**都会判成漂移 → 每 60 秒推一次 PUT，
    永远推不完，「待同步」计数永远挂着。
    这就是 AGENTS.md 里记的「每 60 秒推一次 PUT」症状的**真正根因**——
    上一轮补的是**映射**（远端快照要带上 `appearance`），**漏了比较**。
    凡是把「本地可能是 null」与「远端恒是空串」的字段放在一起比，
    都要在这层统一掉。
  - **表单的重复规则必须与后端契约一样挑得干净**：保存前（`PlanFormViewModel.save()`）
    校验「每 N 天」**必须有开始日期**（相位锚点）、「结束日期不能早于开始日期」。
    漏了会怎样：本地**先存下来**（看着保存成功）→ 后端 422 拒 → 永远「待同步」；
    而「每 N 天」没锚点时 `dosesOn` 的 interval 分支兜底为 true → **本地退化成每天，天天响**；
    结束早于开始则 `nextDoseOnOrAfter` 返回 null → 闹钟被撤掉 → **这条计划永远不响**。
    界面层（`RepeatPicker`）的钳制只是辅助，**校验必须在保存前**。
  - **`RepeatRule.decode()` 的校验要与后端一样，且返回归一化结果**：
    星期只能是 1..7、间隔天数必须 >= 2（后端两条都拒）。解码器宽着收 →
    解出来的规则**永远不命中**（星期越界 → `dosesOn` 恒 false；7 天找不到 → 排不出闹钟），
    却又看不出哪里不对。返回 `normalized()`：归一化前后的形态不同 →
    与远端比对会判成「漂移」→ 每 60 秒推一次 PUT（`appearance` 那个坑的同款）。
  - **本地库 JSON 坏了不许崩**：解析失败返回空库 + 一行日志；清库后第一次联网同步
    会把后端的计划导回来，这是镜像的天然自愈能力。
  - **`schemaVersion` 对不上也当空库**：`LocalStore.decode` 会检查版本，
    读到的不是 `LocalDb.SCHEMA_VERSION` 就按空库处理（只记日志，不记内容）。
    本地库是**权威来源**，读不懂结构时不能猜——猜错了就是给老人显示一份
    "今天不用吃药"的假数据。
    **以后 `SCHEMA_VERSION` 涨上去时，老数据要在这里迁移**（迁移点就在那一行），
    别把老数据当坏数据丢掉，也别把 `checkSchemaVersion` 改成"放行一切"。
  - **日志里不许出现本地库的内容**：库里是**服药计划与服药记录**（健康数据）。
    解码异常的 message 会带出错那段的 JSON 片段——写进 logcat 等于把病情泄给
    任何能读日志的人。只记异常类型，不记消息，也不记请求体。
  - **一个存储一个主人**：`LocalStore` / `SettingsStore` 只在 `AppContainer` 里创建，
    界面**不要**自己 `SettingsStore(context)`，广播接收器也从容器里拿
    （`SmaApplication.container`）。DataStore 的单写者保证是**按文件**的
    （`preferencesDataStore` 委托是进程内单例），多建对象不会写坏文件，
    但"两处各自维护状态"是真 bug。
  - **同步的写回必须是增量的**：一轮同步要拉 N 次网络请求，这期间用户可能又改了计划、
    又点了「已服用」。写回时只动"这一轮算过、且用户没再改过"的那些行——
    整表覆盖会把用户这几秒的操作**抹掉**（新建的计划凭空消失、
    刚点的「已服用」跳回「待完成」）。
  - **一项失败不能拖死整轮同步**：后端对业务失败也是抛异常（HTTP 200 + `success:false`），
    一项失败就中止整轮的话，这条记录会永远卡住，后面的记录再也传不上去。
    逐项兜住，失败项保留 pending；远端说「不存在」就地收敛（本地是权威 → 重建）。
  - **同步引擎靠 `LocalDbGateway` 接口才可测**：`SyncEngine` 只用本地库的两个方法
    （`snapshot` / `mutate`），所以依赖的是 `data/local/LocalDbGateway.kt` 这个窄接口，
    不是具体的 `LocalStore`（它依赖 DataStore 与 Context，JVM 里起不来）。
    改这个接口前先想清楚：**谁需要被替换**才值得抽出去，别顺手加方法。
    `data/sync/SyncEngineTest.kt` 钉着三条顺序与容错语义——纯函数对了、顺序错了，一样是坏的。
- **本地 id 是 `Long`，PendingIntent 请求码是 `Int`**：请求码 = 本地 id（有上限护栏）；
  **每日提醒与稍后提醒同码，靠 intent 的 action 区分**——不要再用 `planId + 100000`
  的偏移（那会造成跨计划的号码撞车，只是靠 action 侥幸没出事）。身份靠 extras
  （带真正的本地 id），请求码只是去重键。
- **闹钟是本地计划库的本地投影**：计划变了（新建/修改/删除/开机/进程启动）必须重排，
  否则"改了时间还按老时间响""删了计划还在响"。
- **排闹钟不能只看"现在几点"**，还要知道"这个计划今天响过没有、排到什么时候"——
  这些记在 `SettingsStore` 的 `AlarmState` 里（`scheduledTime` / `nextTriggerAt` /
  `handledDate`）。少了它会出两类要命的错：
  - **当前分钟必须算"今天"**。后端挑"下一顿"用的是 `row["time"] >= current_time`，
    客户端若用"正好到点就排明天"，08:00:30 打开 App 会把今天这一顿跳过去——
    界面显示"下一次服药 08:00"，用户却永远等不到通知。
  - **绝不把已有闹钟往后推**。同一个 PendingIntent 重新 `set` 会改写触发时刻，
    等于主动取消今天还没触发的提醒。
- ⚠️ **「当前这一分钟」必须排「这一顿自己的时刻」，不是「下一分钟的时刻」**
  （2026-12-01 修掉的既有 bug，**别改回去**）：
  `computeNextTrigger` 在「`now` 落在计划时刻所在那一分钟内」时，
  返回的是**这一顿自己的时刻**（秒/毫秒恒为 0），不是 `now + 1 分钟`。
  原来返回下一分钟的时刻 → 08:00 那一顿被改排到 08:01 → **通知晚一分钟**。
  之所以会踩到：闹钟在 `HH:mm:00` 触发 → 广播唤醒进程 →
  `Application.onCreate` 里的重排与 `ReminderReceiver` 里的收尾**并发**跑 →
  重排读到的 `handledDate` 还是旧的，而 `now` 正好落在这一分钟内。
  ⚠️ 「不能排过去的时刻」那条老规矩**只对「已过整分钟」成立**：
  在当前这一分钟内，过去的时刻（最多 60 秒）正是「立刻提醒」的正确表达。
- **`resolveTrigger` 返回 `TriggerDecision`（`Schedule` / `Keep`）**：
  「**刚响过的那一顿**（已排时刻 == 这一顿的时刻，且 < 60 秒内响过）」
  → **`Keep`**，重排**不再 set 这一顿**。重新 `set` 一个刚过去的时刻 =
  系统立刻再触发一次 = **同一顿响两次**，通知 id 相同 → 后一条覆盖前一条 →
  用户看到「晚了一分钟」。
  超过 60 秒窗口后按新算的排（否则系统闹钟表被清空时今天这一顿永远排不上）。
  「绝不把已有闹钟往后推」这条保护网**仍然完好**：`Keep` 不产生今天这一顿的时刻。
  ⚠️ **`Keep` 的判定排在「规则改了」之前**：规则改了、但按新规则算出来的
  还是**同一顿的时刻**（改相位没改时刻）时，那还是**同一顿**，不该再响一遍；
  要改的是**下一个服药日**。
- ⚠️ **`Keep` 不等于「什么也不排」——下一个服药日必须排上**
  （2026-12-01 修掉的自造 bug，**别改回去**）：
  这一顿的收尾（撤今天这一顿、排下一个服药日、写 `handledDate`）
  原本由响铃那条链路（`markHandledToday`）负责，而那条链路**不一定跑得到**：
  系统闹钟表被清空时（手机在服药时刻后**重启** / 应用被强停 / 应用更新）
  **压根没有广播来唤醒它**。
  只 `Keep` 不排的话：这条计划**系统里一个闹钟都没有** → 明天也不响 →
  「重启手机后再也不提醒」，而本地状态还写着「已排 08:00」，**看上去一切正常**。
  做法：`Keep` 分支照 `markHandledToday` 的算法排**下一个服药日**
  （`computeHandled`），并把 `handledDate` 记成今天。
  ⚠️ 决策过程抽成**纯函数 `planSchedule`**（`rescheduleAll` 的决策核心），
  这样「刚响过之后这条计划还有没有闹钟」这条不变式**能在 JVM 单测里验**
  （`rescheduleAll` 本身要 Context，起不来）。
- **闹钟状态表的两条写路径要互斥，且 `handledDate` 只进不退**：
  `rescheduleAll`（进程启动/计划改动）与 `markHandledToday`（响铃后）
  都是「读整张表 → 改 → 写整张表」，不互斥就会交错：
  重排拿旧快照写回，把响铃后刚写进去的 `handledDate` 覆盖成 null
  → 「今天已处理」丢失。做法：
  - **进程级 `Mutex`**（`ReminderScheduler` 的 `companion object` 里，
    **不能是实例字段**——两条路径是两个实例）；
  - **`mergeHandledDate(stale, fresh)` 只进不退**（纯函数，可单测）：
    `handledDate` 是**只能被推进**的事实，写回前在锁内**再读一次**最新状态。
- **闹钟按重复规则排程，不是「每天 +1 天」**：一条计划可以不是每天都吃
  （每周一三五 / 每 N 天），也可以有起止日期。
  `computeNextTrigger` 排的是「**下一个服药日**」，由
  `RepeatRule.nextDoseOnOrAfter` 算出来——**当前这一分钟仍算今天**那条规矩不变，
  但"今天已处理"之后不再是"明天"，而是规则算出来的下一个服药日。
  规则跟着 PendingIntent 走（`AlarmContracts.EXTRA_REPEAT_KEY`）：
  **闹钟链路里没有网络**，`ReminderReceiver` 只从 intent extras 还原快照。
  **解不出来时不能回退成「每天」**——那会给非服药日排上闹钟，
  老人被无关的提醒吵醒。解不出来就**不重排**（既不按每天排，也不撤掉现有的）。
- **`computeNextTrigger` 必须解析式算「下一个服药日」，不能逐日扫**：
  逐日扫（"从今天起一天一天往后找，最多 N 天"）扫不到就返回 null——
  而 null 在 `rescheduleAll` 里的含义是「**这条计划排不了闹钟**」→
  **撤闹钟 + 删状态**。于是「`start_date` 在 N 天之外」的计划会被误判成过期，
  **而没有任何定时器会再把它排上**（重排只发生在：进程启动、计划改动、
  设置开关、闹钟自己响）→ **这条计划永远不响**。
  `RepeatRule.nextDoseOnOrAfter` 是解析式的：DAILY 取下限本身、
  WEEKLY 往后找最多 7 天、INTERVAL 用 `锚点 + ceil((下限 - 锚点) / N) * N`。
  它返回 null 只在「规则不可能再命中」时（结束日已过 / 每周没选星期 /
  间隔不大于 0 / 结束日早于开始日）——
  **「还没到开始日」不是 null**（那时返回开始日本身）。
  同理，**时刻已过时必须找下一个服药日**，否则会排出一个**过去的时刻**，
  系统收到一个过去的闹钟会立刻触发 → **今天这一顿又响一遍**。
- **闹钟状态要记 `repeatKey`（规则指纹，含 startDate/endDate）**：
  `AlarmStateEntry.repeatKey` 是 `RepeatRule.key()`
  （格式 `type|days|interval|start|end`，五段、`|` 分隔、空段 = null）。
  它回答的是「已排的这个闹钟是按哪条规则排的」——
  **规则改了 → 按新规则排**（与「计划改了时间」同一待遇）。
  不这样的话：老规则排的是明天 08:00，新规则算出的是下周三 →
  「已排的还在未来就保持它」这条保护网保留旧的 → **明天照响，
  而那天根本不是服药日**。
  - **指纹必须含起止日期**：漏了 endDate，用户把结束日期从 12-31 改成 11-30 →
    指纹不变 → **已过期的计划还在响**。漏了 startDate 同理（相位变了却看不出来）。
  - **`rescheduleAll` 与 `markHandledToday` 两处都要写**（都走
    `ReminderScheduler.alarmStateEntry`）：漏了后者，「绝不把已有闹钟往后推」
    这条保护网对**响过铃的计划永久失效**——只要响过一次，
    `repeatKey` 就永远是 `""` → 每次重排都判成「规则变了」→
    直接返回新算的时刻 → 已排好的闹钟被改写。
  - **用 `String`，不要用 enum**：`SettingsStore` 的 Json 没开
    `coerceInputValues`，未知枚举值会让**整张闹钟状态表** decode 失败 →
    空表 → 所有闹钟当作「没排过」全量重排。
- **老数据默认每天，`LocalDb.SCHEMA_VERSION` 不动**：重复规则是**带默认值的
  新字段**（`RepeatRule()` 就是「每天」），老库读出来自然就是「每天」——
  以前没有这个概念，语义本来就是每天。所以**不需要**涨版本号，也不需要迁移逻辑。
  涨版本号会让 `LocalStore.decode` 把老库当坏数据丢掉
  （那正是"读不懂结构时不能猜"那条规矩的代价）。
- **`plan.copy(...)` 每一处都要带 repeat**：漏了就把规则**静默抹回「每天」**——
  用户的「每周一三五」变成天天响，而且界面上看不出来（因为界面读的是同一条被抹过的数据）。
  `RepeatRule` 的默认值是 `DAILY`，所以漏传是**编译期看不出来的静默降级**。
  新增 `copy` 计划的地方（同步的对账、表单保存、导入远端计划、
  `REMOTE_WINS` 的覆盖分支）都要把 repeat 带上。
- **本地闹钟状态不是"系统里真有这个闹钟"的证据**——这条最容易踩。
  系统的闹钟表会被独立清空：重启、用户强制停止应用、应用更新、用户在系统设置里
  清掉闹钟；而 DataStore 里的 `AlarmState` 原封不动。所以**每次同步都必须重新
  `set` 一次**，不能因为"状态说已经排好了"就跳过——跳过就等于"重启手机后再也不提醒"。
  重新 `set` 同一时刻是幂等的、无害的。时刻本身由 `resolveTrigger` 决定：
  取"已排时刻"与"新算时刻"里**较早**的那个（已排的还在未来就保持它），
  这样既能把丢失的闹钟补回来，又不会把提醒往后推。
- **系统重启后闹钟表是空的**：不重建就等于"重启手机后再也不提醒"。`BootReceiver` 负责
  开机/改时间/应用更新后重建；**只读本地库**（本地库就是事实来源，不需要网络，
  也就没有 `goAsync()` 10 秒预算与 `withTimeout(8_000)` 那些麻烦）。
- **闹钟状态表的 id 语义变过**：键从「后端 plan id」变成「本地计划 id」。
  旧数据留着会**排错闹钟**（拿远端 id 去 cancel 本地 id 的闹钟），
  所以 `SettingsStore` 带 `alarm_state_version`：读到版本 < 2 就**清空**旧状态。
  这是必须做的，不是可选的。
- **首页的"下一顿"由客户端自己算**（`domain/TodayPlanner.kt`），必须逐条对齐后端
  `get_today_plans`：`status not in ("completed","delayed")` 的计划按 `(time, plan_id)`
  排序，取第一个 `row["time"] >= current_time`；一个都没有时**回选最早的未完成计划**。
  两边都补零 → 字符串比较等价于时间比较。当前这一分钟仍算今天（08:00:30 时 08:00
  仍是"下一顿"）。
  ⚠️ **唯一的例外：本机有未到期的稍后提醒**。那时客户端按**生效时刻**
  （`domain/DoseTiming.kt`）挑下一顿，而后端镜像里**没有推延这个概念**
  （`records.next_reminder_time` 不参与 `get_today_plans` 的挑选）——
  两边**故意**不一致。**没有推延时两边逐条一致**。
  ⚠️ 别按上面那条把客户端改回去：改回去就是「界面说 08:00、闹钟 08:10 响」。
- **`dosesOn` 两端必须逐条对齐**：客户端 `domain/model/RepeatRule.kt` 的
  `RepeatRule.dosesOn` 与后端 `backend/main.py::doses_on` 是**同一套语义**
  （ISO 星期 1..7、interval 按锚点算相位、过了 end_date 即过期、
  interval_days <= 0 兜底不抛），**改一边就要改另一边**。
  两边算得不一样，老人看到的界面就会和响的闹钟对不上——
  界面说"今天该吃"，闹钟却排在明天；或者反过来，
  **非服药日的早上照样响铃**，老人被无关的提醒吵醒。
  现有的「逐条对齐后端 `get_today_plans`」是同一个道理：
  客户端把"下一顿"算在了自己这边，两边的判定表就必须**逐条对得上**。
  `RepeatRuleTest.kt` 里的那张表与后端 `backend/tests/test_repeat.py`
  **是同一张表**——改一边就去改另一边。
  ⚠️ 2026-11-30 之前后端那份表**缺了 6 行**（周日 ISO 7、只选周四、
  锚点之前、开始日当天、无锚点、interval < 1、非法日期兜底），
  「是同一张表」这句话当时是**假的**；后端那份纯函数测试补上后才真的对齐。
  写路径（API 层）拒掉了那些造不出「无锚点」「间隔 < 1」「非法日期」的规则，
  所以这些兜底分支**只能靠纯函数测试**盖住——别以为 HTTP 用例能覆盖它们。
- **首页不再被网络卡住**：本地库读到即显示，网络失败只表现为「N 项待同步」的提示条，
  **不是**错误页。「没取到」≠「确实没有」的三态仍然成立（首帧是 `Loading`）。
- **首页进提醒页的入口是「今日服药计划」的**行**（2026-12-01）**：
  「下一次服药」卡**只显示、不可点**（以前它里面嵌着一颗「查看提醒」按钮，
  按钮和卡片两层，老人得点对地方；而且那颗按钮指向的是「下一顿」，
  不一定是想看的那一条）。
  - 点计划行有**时间闸门**（`domain/DoseWindow.kt`）：**只挡「太早」这一侧**——
    提前 **10 分钟**才进得去（2026-12-01 从 30 分钟收紧）；
    **到点之后一直进得去**（没有晚侧窗口，2026-12-01 改）。
    提前 10 分钟：够老人把药拿到手里，又不至于早到一半钟进来看一句
    「还没到 08:00 的服药时间」。
    ⚠️ **不挡晚侧**：「晚了」从不构成拒绝服务的理由——
    而且「待确认」（过了 +60 分还没确认）的**唯一解药**就是打开提醒页，
    晚侧闸门恰好在 +60 分整把它挡在门外 → 状态说「待确认」、入口说「不许进」，
    两个语义打架，而且是个**死胡同**。
    `DoseWindowState` 因此只有 `WITHIN` / `TOO_EARLY` / `EXPIRED`，
    **`TOO_LATE` 已删**。
  - ⚠️ **时刻锚定到「这一行所属的那一天」（列表计算日），不是点击时的今天**：
    跨零点时（计划 23:50、现在次日 00:20）用点击日会误判成「晚了 30 分钟」
    而放行一个还没到点的一顿。
  - ⚠️ **「这一顿今天已经响过提醒」→ 无视时刻一律放行**（`alreadyReminded`）：
    闸门要同时看「列表算出来那天」与「点击那一刻的实时时钟」，
    两个时钟一旦不一致（系统时间被拨过、列表是旧的）就会误判成
    「还没到 xx 的服药时间」——而通知**刚刚才发过**。
    「响过了」是**与时钟无关**的事实，比「算准了时间」更硬：
    首页读 `SettingsStore.alarmStateFlow()`，
    `HomeData.remindedPlanIds` = `handledDate == 今天` 的那些 `planLocalId`。
    ⚠️ **但它排在「过去日期」判定之后**：「响过了」不能盖过
    「这一行属于过去的日子」——放行的话，提醒页会把昨天那顿记到今天、
    并把**今天**这一顿标记成已处理 → **今天的药被静默跳过**。
    **判定顺序：先日期 → 再「响过了」→ 最后时刻。**
  - ⚠️ **列表日期在「未来」时放行**（不是判「还没到」）：
    列表日期比今天还晚，只可能是时钟被拨过 / 列表是用旧时钟算的，
    这份列表的「今天」不可信。放行而不是作废：作废只留给「列表停在**过去**」
    （那时点进去会把昨天那顿记到今天，是记错日期）。
  - ⚠️ **列表的「今天」要跟着真实时钟走**：系统时间会被拨动（NTP 校时、
    用户改时间、换时区），首页每 30 秒自己重算一次
    （`HomeViewModel` 的**周期 tick**，只重算不重读本地库）。
    ⚠️ 这个 ticker **必须是注入的**（`HomeViewModel(ticks = …)`）：
    JVM 单测里 `runTest` 推进**虚拟时间**，无限循环的 ticker 会让测试永远跑不完。
  - ⚠️ **闸门只在首页拦**，提醒页里点「已服用」**不拦**——
    老人可能真要补吃一顿（昨天忘了、今天加量），系统不该替他做决定。
- **「今天不是服药日」≠「今天不用吃药」**：有重复规则的计划，
  今天不是服药日时**今日列表里就没有它**——那是「**今天不用吃**」，
  不是「没取到」，也不是「确实没有」。
  所以首页不能只显示「今日无服药计划」，要**同时给出「下一次服药：周三 08:00」**
  （`HomeData.nextDoseDate` / `nextDosePlan`）——
  老人既要知道今天不用吃，也要知道下次是哪天。
  只显示前半句的话，界面就在替老人断言「今天不用吃药」，
  而这在「今天恰好是服药日但计划还没同步过来」时是一句**假事实**。
  漏服判定同理：**今天不是服药日就不判漏服**
  （`TodayPlanner.statusOf` 入口那道护栏 + `isMissed` 里的双保险——
  `statusOf` 入口那道是必须的，提醒页**直接调它**，不经过 `todayEntries` 的过滤，
  只在 `isMissed` 里加护栏的话，老人在提醒页打开一条「今天不用吃」的计划，
  界面会显示「待确认」——那是在替老人断言"今天还没吃药"）。
- **「待确认」（`DoseStatus.UNCONFIRMED`）是客户端本地派生的显示态**：
  过了计划时刻 + `TodayPlanner.MISSED_DOSE_GRACE_MINUTES`（60 分钟）仍没有
  「已完成」的记录 → 这一顿显示「待确认」（`unconfirmed` 在后端**仍然没有产生路径**）。
  **不落库、不上传**。判定必须**锚定到今天的日期**再比——拿裸 `HH:mm` 去比，
  计划 23:50 / 次日 00:50 会误报漏服（跟后端用字符串比较挑「下一顿」同一类坑）；
  时间用 `TimeFormat.normalize` 解析，非法时间不判漏服。
  漏服态的 `isCompleted` 仍是 false → 「下一顿」的挑选规则不变。
  已知限制：**只判「今天」**（跨零点的漏服看不见）、**只在首页今日列表可见**
  （记录弹层只列已存在的记录）。
- **稍后提醒的闹钟用本机时钟算**（`now + delayMinutes`），不要用后端返回的
  `next_reminder_time`：那是服务端本地时间的裸字符串，按本机时区解释会差一个时区
  （后端 UTC + 手机 CST → 差 8 小时）。
- **推延时刻要落盘，界面/闸门/漏服判定统一用「生效时刻」**（2026-12-01）：
  - 落盘位置：本地记录的 `snoozeUntil`（epoch millis，**仅本机**，不进远端镜像）。
    ⚠️ 以前只存了相对量 `delayMinutes`（"推迟 10 分钟"）→ 首页算不出「下一次服药
    是 08:10 还是 08:00」，而且**手机重启后那次稍后提醒就永远丢了**
    （系统闹钟表在重启后是空的，只存相对量重建不出来）。
  - 唯一真源：`domain/DoseTiming.kt` 的 `DoseTiming.of(plan, records, date)`。
    首页卡片、今日列表行、时间闸门、漏服判定**全都问它**，
    别各处自己算一遍（各算一遍 = 界面说 08:00、闹钟 08:10 响、状态 09:00 报待确认）。
  - 认一条推延的条件：该计划的记录 + 状态仍是「待完成」+ **推延时刻落在这一顿
    归属的那一天** + 推延时刻**不早于**计划时刻。
    跨零点的推延（23:50 → 次日 00:05）**不挂到当天的这一顿上**。
  - 漏服宽限期从**生效时刻**起算：推到 08:10 就该 09:10 之后才说漏服——
    08:10 的提醒还没响就说漏服是冤枉人。
  - 「下一次服药」卡与今日列表行显示**推延后的时刻**，并标「原定 08:00 · 已推迟」；
    提醒页顶部**仍显示原定时刻**（那是计划的固定时刻）。
  - 重启重建：`ReminderScheduler.rescheduleAll(plans, pendingSnoozes)` 在**同一把
    进程级锁**里把每日闹钟与**还没到期**的稍后提醒一起排好；
    过期的不排（那次提醒已经响过了，再排一次 = 同一顿药两次通知）。
  - ⚠️ **被顶替的那一顿，每日闹钟不许再落在它身上**：
    重建时若状态表是空的（解码失败 / 被清空 / 进程死在「写记录」与「标记已处理」
    之间），每日闹钟会排到今天 08:00、稍后提醒排到 08:05 → **同一顿药两次通知** →
    老人可能因此吃两次药。所以 `planSchedule` 收到 `pendingSnooze` 时，
    照 `computeHandled` 的算法排**下一个服药日**（见 `ReminderSchedulerTest`
    里「这一顿被稍后提醒顶替时 每日闹钟排到下一个服药日」）。
  - ⚠️ **记录里的 `time` 永远是「原定时刻」**，不是推延后的时刻：
    远端记录的合并键是 `(date, time, title)`，改成推延时刻就对不上 → 多出一行重复记录。
  - ⚠️ **`handledDate` 是按计划记的**：点「10 分钟后提醒」也会写 `handledDate = 今天`
    → 该计划当天**无视时刻一律放行**（用户刚自己操作过这一顿）；
    次日不受影响（`handledDate` 不是今天）。
- **稍后提醒是「顶替」这一顿的每日闹钟，不是「追加」一个**：
  ⚠️ 2026-11-29 **修掉的既有 bug**：此前 07:55 点「10 分钟后提醒」→
  08:00 每日闹钟响 → 08:05 的 snooze 又响 → **同一顿药两次通知** →
  老人可能因此**吃两次药**。
  - `scheduleSnooze` 现在先**撤掉今天这一顿**的每日闹钟，
    **再把下一个服药日的闹钟排回来**——只撤不排的话，这条计划会静默到
    "下一次重排"为止，而下一次重排可能永远不来（用户不再打开 App 的话）。
  - 反过来，**每日闹钟响了要撤掉待发的 snooze**（`markHandledToday` 默认撤）。
  - 两者靠 `markHandledToday(plan, cancelPendingSnooze = false)` 这个参数**显式区分**，
    **不靠调用顺序兜底**——靠顺序的话，`markHandledToday` 里那句 `cancelSnooze`
    排在排 snooze 之后，刚排好的 snooze 就被自己撤掉了。
  - 两个 PendingIntent **同码、不同 action**，所以撤每日闹钟碰不到稍后提醒。
- **通知权限没授予就发不出通知**：`NotificationHelper.showReminder` 会静默跳过，
  所以首页要有显眼的「开启提醒」入口（未授权时才显示），
  设置页里也能再开。
  ⚠️ **2026-12-01 起不再「一进 App 就弹」系统权限框**：那是在老人还没看清
  这个 App 是干什么的时候先拦一道墙。改成**上下文触发**——
  老人点了首页那颗「开启提醒」才问（33 以下跳系统设置）。
  ⚠️ 改回去之前先想清楚：**不弹窗就必须有首页那个入口**，
  否则老人开了 App 也收不到提醒，整个 App 白做。
- **提醒页的主动作只有「已服用」，后续按能不能连上后端分路**：
  ⚠️ 2026-11-30 起的老规矩改掉了：以前提醒页只有「拍照核对并确认服用」，
  「已服用」是个**说给老人听都听不懂**的说法（他不知道"拍照核对"是什么，
  于是不敢点——**功能存在但等于不存在**）。现在按钮就叫「已服用」，
  后续由系统决定：
  - **连得上后端** → 进拍照核对页（照片是防误服最可靠的一道闸，
    走得通就没理由跳过）；
  - **连不上** → **直接确认**（`verified = false`，如实记成「未核对」），
    并提示「已记录；无法连接到服务器，未拍照核对」。
  - 连不上不能把老人卡在"吃不了药"上——本地库是权威，记录先落本地，
    有网了再同步上去。
  - ⚠️ **没核对过的那次 `verified` 必须是 false**：没核对过就如实记，
    记成 true 是给后端记一个"核对过"的假账。
  - ⚠️ **判据只有一条：能不能连上后端**（2026-12-01 改）：
    - `data/net/BackendReachability.kt`：一次 **TCP 连接**探测，
      1500ms 超时，在 IO 线程；只连**构建期定死的后端地址**
      （`ApiConfig.BASE_URL`），不引入第二个地址来源，
      也不绕过后端去连 AI 上游。
    - ⚠️ **不要改回「看系统有没有网络」**：
      走 `adb reverse` 隧道时（模拟器/真机联调的常态），
      **系统可以一个网络都没有**（`dumpsys connectivity` →
      `Active default network: none`，网卡只有回环），
      而 App 通过设备侧回环**照样连得上服务器**——同步正常、记录照常上传。
      只判系统网络就会：把「明明连得上」说成「无网络」，
      并且**跳过拍照核对**，这一顿被记成 `verified = false`——
      防误服那道闸白没了。**这是真踩过的坑**。
    - 探测是**阻塞**的 → `takeDose()` 整段在协程里跑，
      别卡主线程（老人点一下按钮界面就冻住 = 他以为 App 死了）。
- **核对页的失败态不用通用的 `LoadErrorView`**（2026-12-01）：
  那个写死了「加载失败」，而核对页的失败可能是「照片上的药名与计划不一致」——
  **那不是加载失败，是药不对**。说错原因，老人会以为是网络问题在那儿干等。
  核对页有自己的 `VerifyFailedContent`：标题「核对没通过」+ 后端原文 +
  「重新拍照」。⚠️ **「重试」也要给**（有照片时）——
  它是拿**同一张**照片重传，网络抖一下不该让老人重新摆药、重拍一遍
  （只给「重新拍照」会让人白摆一次药；只给「重试」会让拿错药的人
  对着同一张照片重传一万次）。
- **通知要主动撤**：`setAutoCancel(true)` 只在**用户点了通知**时生效——
  从首页进提醒页、或直接确认了服用，通知还挂在通知栏里。
  确认服用（两条路都算）后要 `NotificationHelper.cancelReminder(context, planLocalId)`
  把它撤掉。
  ⚠️ **计划消失时通知也要撤**（通知是计划的本地投影）：
  `rescheduleAll` 的「撤已消失的计划」「提醒总开关关掉」「排不了闹钟」
  三条分支都要调 `NotificationHelper.cancelReminder`。
  否则它长期挂在通知栏里，点进去是「找不到这条服药计划」。
- **错误态那颗「重试」必须真的能重试**（2026-12-01 收口）：
  `UiState.Error` 多了 `retryable`（默认 true）。**`retryable = false` 时界面
  不给「重试」，改给一颗「返回」**——一颗**永远会再失败**的「重试」比没有还糟：
  老人点了它界面毫无反应，于是以为 App 坏了。「找不到这条服药计划」就是不可重试的
  （计划被删了，通知还挂着 → 再读一百次还是找不到）；
  「读盘失败」是可重试的（重试一次可能就好了）。
  ⚠️ **「不可重试」与「没有出路」不能同时成立**：
  两者同时成立 = 一个既不能重试、又一颗按钮都没有的错误页 = **死胡同**
  （老人停在那里，除了杀进程没有别的办法）。
  做法：出路用**类型**钉死——`LoadErrorView(message, exit: ErrorExit, …)`，
  `ErrorExit` 只有 `Retry(onRetry)` 与 `Back(onBack)` 两种，
  **不可能两者都没有**（以前是 `retryable: Boolean` + `onBack: (() -> Unit)?` 两个
  独立参数，「不可重试又没给 `onBack`」就渲染成**一颗按钮都没有**）。
- **核对页/提醒页不许静默 return**（2026-12-01 收口）：
  `VerifyImageViewModel.confirmTaken()` / `confirmWithoutVerify()` 在
  `_plan == null` 时**静默返回** → 老人点了那颗按钮，界面毫无反应，
  他不知道刚才那一下到底算不算（这比明确失败难懂得多）。
  现在给 `VerifyPhase.Failed("还没加载好，请稍后再试")`，不调 `completer`。
- **「确认服用」的四步顺序只写一次**（`data/repo/DoseConfirmation.kt` 的 `confirmDose`）：
  写记录 → 撤通知 → 撤稍后提醒 → 标记今天已处理。
  提醒页（`DoseActions`）与拍照核对页（`MedicationCompleter`）走的是**同一个函数**——
  两边各排各的顺序，早晚有一边会漏一步（少标记已处理 → 闹钟明天再响）。
  顺序由 `DoseConfirmationTest` 钉住；「撤通知」是**必填参数**，忘了传就编译不过。
- **通知 id 与闹钟请求码共用同一个槽位号**（`alarm/ReminderScheduler.kt` 的顶层
  `reminderSlotId`）：换算只有一处，`require(1..MAX_PLAN_LOCAL_ID)` 的越界护栏也只写一次。
  通知侧自己 `planLocalId.toInt()` 的话，越界会静默截断成别的 id → **撤错别的计划的通知**。
  发通知那侧越界要**跳过发送**（不能崩 `ReminderReceiver`）；
  撤通知那侧越界就**跳过撤除并记日志**——撤不掉只是通知还挂着，
  不能连累后面的「标记今天已处理」（那会让这一顿药再响一次）。
- **`USE_EXACT_ALARM` 在 API 33+ 自动授予且不可撤销**，所以
  `canScheduleExactAlarms()` 恒为 true，设置页的"精确闹钟/去设置"入口实际走不到。
  保留它是因为服药提醒要准时；代价是**上架 Google Play 时受政策限制**
  （该权限仅限闹钟/日历类应用），自测分发不受影响。
- **release 构建开了 R8（混淆 + 资源裁剪）**：实测 release 包
  **14.2MB → 2.26MB**（`material-icons-extended` 一个依赖就是 35MB AAR、
  11105 个类，而本项目只用 26 个图标）。
  - `app/build.gradle.kts` 的 release 变体：`isMinifyEnabled = true` +
    `isShrinkResources = true` + `app/proguard-rules.pro`。
  - ⚠️ **keep 规则只补 R8 真的报警的**，别整包 keep（那会把体积优化全抵消）。
    已核实：本项目**没有反射调用**；kotlinx.serialization / Compose / OkHttp
    都有官方 consumer rules。
  - ⚠️ **R8 只在 release 生效，debug 测不出来** → CI 里跑 `:app:assembleRelease`
    （少 keep 一个类，运行时才崩，CI 只能报出来）。
  - ⚠️ **验证手段是「装 release 包实机走查」，不是仪器测试**：
    release 变体的仪器测试跑不起来——测试 runner 也要用 App 里被 R8 裁掉的
    Kotlin 标准库（`NoClassDefFoundError: kotlin/LazyKt`）。
    为此要么 keep 半个标准库（与省体积的目的相反），要么就别走那条路。
  - release 变体用 **debug 签名**（自测用：release 包要能装到机器上走查）；
    对外分发前换成正式签名。
- **material3 1.4.0 稳定版没有公开的 Expressive API**：`MaterialExpressiveTheme`、
  `MotionScheme.expressive()`、expressive 圆角全是 `internal`，编译会直接报
  "it is internal in file"。要用真正的 Expressive 得切 1.5.0-beta02（beta 版）——
  **视觉定稿时决定不切**：服药提醒的价值在"到点必响"，不在观感，而 beta 的 API 还会变。
- **状态色是扩展出来的，不是色板自带的**：M3 基线色板没有 success / warning 角色
  （`primary` 是紫、`tertiary` 是粉褐）。绿/琥珀在 `ui/theme/StatusPalette.kt`，
  **原始值是纯 Kotlin 的 Int**（不引 Compose，好让单测直接算对比度），
  对比度由 `StatusContrastTest` 钉住（浅/深底各 ≥ 4.5:1，WCAG AA）——**改色值前先跑那个测试**。
  （底色已换成 Pixel 卡片底色 `#FFFFFF` / `#2D2F31`，测试跟着换，阈值不变。）
- **Pixel 风格的色板与图标片配色也都是 raw Int**：`ui/theme/PixelPalette.kt`
  （页面底色/卡片底色/主色/标题/副标题/分隔线）与 `ui/theme/IconPalette.kt`
  （每行的圆形图标片底色+前景色）。前景/圆底对比度由 `IconContrastTest` 钉在 ≥ 4.5:1，
  与 `StatusContrastTest` 同一套算法。**改色值前先跑那两个测试。**
- **分组卡片与图标片用现成组件，别每处手搓**：`ui/components/GroupCard.kt`
  （`SmaGroupCard` / `SmaGroupRow` / `SmaIconChip` / `SmaChevron` / `SmaValueText`）、
  `SettingsRow.kt`（`SmaSettingsRow`）。
  分组行最小高度 **72dp**（触控目标），图标 `contentDescription = null`
  （行标题已承载语义），独立的悬浮按钮才给描述。
- **按钮最小高度 64dp 是对老人的承诺**，不是随手定的数（Flutter 时代的客户端钉过并有测试断言）。
  用 `ui/components/BigButtons.kt` 的四个包装（`SmaButton` / `SmaOutlinedButton` /
  `SmaTonalButton` / `SmaTextButton`），**别再每处写 `.height(64.dp)`**——写十遍就漏一遍。
  对话框里的按钮不套（64dp 高的弹窗按钮会变成怪物）——
  但**对话框的「确认」键用 `SmaDialogButton`（56dp）**：M3 默认的 40dp 老人点不准，
  56dp 是「弹窗撑得住」与「点得中」之间的折中（`BigButtonsTest` 钉着这三个数）。
  ⚠️ **取消键仍用默认 `TextButton`**：一颗弹窗里两颗都是 56dp 会显得笨重，
  而「取消」不是老人必须点准的那颗。
- **表单的校验错误要「常驻」，不能只靠 4 秒的提示条**：
  `FormState.Invalid` / `FormState.Failed` 渲染成表单顶部的**常驻**错误区
  （`FormErrorBanner`，在滚动区**外面**——老人滚在下面时也看得见）。
  用户一改字段它就退场（`PlanFormViewModel.clearErrorOnEdit`）。
  ⚠️ **不 `consumeError()`**：消费掉就等于把错误擦掉了。
  ⚠️ 提示条仍然给一条：它出现在老人手边，告诉他"刚才那一下有动静"，
  常驻区负责说清楚是什么事。
  ⚠️ **「加入计划」被拒的错误要在识别弹层里再说一遍**：
  弹层盖着表单，错误只在表单顶上 = 老人根本看不见。
- **表单有未保存改动时，返回要先问一句**（`hasUnsavedChanges`）：
  老人填了一半被系统返回手势弄没了，他会以为 App 坏了。
  判定用**快照比对**（打开时的样子 vs 现在），不是「改过就算脏」——
  老人改回原样不该被平白拦住。顶栏返回箭头与系统返回手势**两条路都要拦**。
- **字号缩放只作用于文字**：走 `LocalDensity` 的 fontScale，`sp` 会变、**`dp` 不会**。
  所以按钮的 64dp 在任何档位下都是 64dp，缩放不会让触控目标变形。
- **提示条只能有一个**：`SnackbarHost` 挂在最外层 `SmaApp` 的 Scaffold 上。
  页面里再挂一个，同一条提示会因为所在路由不同而出现在不同地方。
- **启动图标不是可有可无的**：原来用的是 Flutter 模板默认的 logo，现在是自适应图标
  （矢量前景 + `mipmap-anydpi-v26`）。`minSdk 26` → 不需要 legacy PNG 兜底。
- **计划时间不合法时不要留白**：客户端遇到非法时间要显示「时间未设置」（error 色），
  空白看着像"没加载出来"。闹钟调度那边已经会跳过这类计划（排不了）。
  **后端现在会拒掉新建时的非法 `time`**（`PlanCreate.time` 有 `HH:MM` 正则，不合法回 422），
  但**旧数据**里可能还有不带零的（那是在加校验之前建的）——所以客户端这道防线**不能撤**。
- **`time` 的格式在客户端要补零、在后端要校验**：后端挑"下一顿"用的是**字符串比较**
  （`row["time"] >= current_time`），`"9:00"` 会排在 `"10:00"` 后面挑错。
  客户端写路径一律过 `domain/TimeFormat.kt`；后端用 pydantic 的 `pattern` 兜一道。
  改这个正则要同步改 `docs/api_design.md` 的 2.3 节。
- **AGP 9 的内置 Kotlin 迁移**：当前用的是经典 DSL + 显式 `org.jetbrains.kotlin.android`
  插件（`gradle.properties` 里 `android.newDsl=false`、`android.builtInKotlin=false`），
  这套组合已经验证过。AGP 会提示可以迁移到内置 Kotlin，
  那次迁移会连带改 DSL 风格，别顺手改。

拍照核对（`POST /ai/identify` + `POST /verify-image`）这一条链路，客户端这边还有这些坑：

- **上传走 multipart，`ApiClient` 的 `envelopeData` 加了 `requestBody` 参数**——
  JSON 分支的表达式保持 `requestBody ?: (body ?: JsonNull).toString().toRequestBody(...)`，
  一个字都不能动：动了 `ApiClientWriteTest` 的逐字节断言就全红。
  **失败判定的顺序也没动**（状态码 → 严格 UTF-8 → 信封 → payload）。
- **上传要显式设 `readTimeout`**：默认的 `callTimeout(15s)` 之外，
  **OkHttp 的 `readTimeout` 默认只有 10 秒**，模型还没回完就被判超时，
  用户看到的是「网络连接失败」。`verifyImage` 走 `httpClient.newBuilder()` 派生的客户端
  （共享 dispatcher 与连接池，**不要**对它调 `close()`）。
- **照片必须压到长边 ≤1280px 且 <900KB**：后端的 multipart 上限是 2MB，
  而 Starlette 的默认上限只有 1MB。压不好会拿到 HTTP 400 而不是中文业务失败。
  压缩在 `data/media/ImageCompressor.kt`：先 `inSampleSize` 粗采样
  （12MP 直解会 OOM），再精确缩放，JPEG 质量 85→75→65 逐级降，仍超才缩边，
  **长边不得小于 640**（再小就认不出药片了）。
- **EXIF 旋转必须处理**：相机竖拍的照片靠 EXIF Orientation 标记，
  而 `BitmapFactory` **不认**这个标记——不处理的话传上去的照片是躺着的，
  识别率直接崩，用户还完全看不出为什么。用 `android.media.ExifInterface` 转正。
- **不要声明 `android.permission.CAMERA`**：走 `ACTION_IMAGE_CAPTURE`
  （`ActivityResultContracts.TakePicture()`）**不需要运行时权限弹窗**；
  一旦声明了，系统就要求运行时授权，反而多一个弹窗，而且 CAMERA 是敏感权限，
  上架还要额外说明。拍照的文件放 `cacheDir/verify/`，
  `res/xml/file_paths.xml` **只暴露这个子目录**——别用 `<files-path path=".">`
  把整个应用目录暴露出去。
- **拍照核对页有自己的一套状态机**（`ui/verify/VerifyImageViewModel.kt` 的
  `VerifyPhase`：Idle / Working / Done / Failed），
  **不复用 `UiState`**：「还没拍照」不是 Loading，
  用通用三态会在没识别完的时候显示成「没有结果」——
  那是替老人断言「你没吃药」，假终态比慢一拍严重得多。
  「没有识别到药片」只在服务端**确实返回空结果**时才出现。
- **失败时保留已拍的照片**：`retry()` 用同一张重传，
  别让老人为了网络抖一下就重新摆药、重拍一遍。
- **核对页只写服药记录，绝不改服药计划**：新流程正是要让核对页写记录——
  核对通过才写（`verified=true`），例外入口走完写 `verified=false`（未核对）。
  但 `planRepository.updatePlan` **仍然禁止出现**——核对结果不回写计划，
  更不自动决定该吃什么药。
- **计划药品的「外观描述」（`appearance`）是可选字段，但它的同步有个坑**：
  `Reconciler.sameContent` 比的是 `local.medicines == remote.medicines`（data class 等值，
  **两边都过了 `syncComparable()` 投影**——投影只抹掉设备本地的 `photoPath`，
  `appearance` 是远端也有的字段，**照常参与比对**），
  所以**远端快照的映射必须带上 `appearance`**
  （`SyncEngine.fetchRemotePlans` 里那处 `LocalMedicineEntity(...)`）。
  漏了的话远端恒为 null、本地有值 → 每轮同步都判成「远端漂移」→
  转 `PENDING_UPDATE` → **每 60 秒推一次 PUT，永远推不完**，
  「待同步」计数也永远挂着。`LocalMedicineEntity` 全仓库只有两处构造点，两处都要改。
  ⚠️ **凡是「只有本机有、远端镜像里没有」的字段，都得进 `syncComparable()` 投影**——
  这正是 `photoPath` 的处理方式（见上面「参考照片只在本机」那条）。
- **`plan_json` 里的 `appearance` 没填时传空字符串，绝不传 null**：
  后端把它声明成 `str`，传 null 会让 pydantic 校验失败，
  整个请求被回成「计划信息格式不正确」。
- **参考照片存 `filesDir`（不是 `cacheDir`）**：系统会清 cacheDir，
  参考图丢了就再也核不了——它是核对的基准，不是临时文件。
- **断言「文件被删掉了」不许靠 sleep 也不许靠运气**：删照片是在
  `viewModelScope.launch` 里做的（不阻塞界面），断言紧跟着去读文件时，
  **删和读在两个 IO 线程上赛跑**——本机通常删赢，CI 机器上读赢过。
  ⚠️ 2026-11-30 就这样红过一次 CI（`PlanFormViewModelTest`
  「删除药物时它的照片被删掉」），本地连跑 12 次全过。
  `MedicinePhotoStore` 的调度器**可注入**（生产是 `Dispatchers.IO`，
  单测用 `Dispatchers.Unconfined` 让存/读/删在调用处同步完成）——
  新写类似断言时照这个来，别加 sleep。
- **参考照片只在本机，不进远端镜像**：后端不知道参考照片长什么样，
  同步时也**不要**把它推上去。所以客户端对账时必须用**投影**忽略它，
  否则本地多出来的参考图会被当成「远端漂移」，转成 `PENDING_UPDATE`，
  每轮同步都推一次 PUT，推不完。
- **参考照片绝不 base64 进本地库 JSON**：本地库是单 key JSON，
  每次 mutate 都全量重写——一张照片几百 KB 塞进去，
  而且会把整张照片混进可能被记进日志的健康数据。存路径，读取时现读文件。
- **识别与核对是两个端点、两件事**：识别**读出照片上印着的药名**
  （`POST /ai/identify`，建计划时用），核对比图 + 读本次照片上的药名
  （`POST /verify-image`，服用前用）。
  别把两者混成一个——**必填的是照片，不是「AI 识别成功」**：
  AI 挂了用户手打药名照样能建计划。
- **药名是「用户说了算，AI 负责验」（2026-12-01 起）**：
  **药名一律手输，AI 不再回填药名**。
  - 建计划时：AI 从**参考照片**上读出药名（`IdentifyDraft.readName`），
    与**手输的药名**比 —— **不一致 / 没读出 → 不予通过**。
    校验在**两处**做：加入计划时（`confirmIdentify`）**和**保存计划时（`save`）。
    ⚠️ 只在加入时拦**不够**：主表单的药名框能改，改了不重拍照片就存下去，
    那就成了一条「照片是A、药名是B」的计划。
  - 核对时：AI 从**本次照片**上读出药名（`MedicineVerdict.read_name`），
    **必须与计划一致**，否则**直接返回错误**（business_failure）——
    **不是**转人工确认。药名对不上是「确定不是这味药」，
    滑进「说不准」那一档就绕开了「要求严格」。
  - ⚠️ **提示词里必须写明「不要抄计划里的药名」**：
    提示词本来就把计划里的药名告诉了模型，不禁止抄的话模型直接回抄，
    **校验就成了空转**。这条是这套机制的成败关键。
  - ⚠️ **`read_name` 的三态不能塌成两态**：`None`（模型没说，转人工确认）
    / `""`（读了但照片上没药名，直接失败）/ `"X"`（读到了，与计划比）。
    客户端那边同理：`null`（**没跑识别** → **不比对**，编辑老计划时就是这种）
    / `""`（未识别 → 拦）/ `"X"`（比对）。
    ⚠️ **`save()` 里只在 `readName != null` 时才比对** ——
    本地库里没有 `readName`（它只在表单内存里），
    不加这个判断，编辑**已有**计划会被拦死。
- **multipart 里靠顺序对应参考图与药品是错的**：part 名必须带下标
  `reference_<i>`，与 `plan_json.medicines[i]` 一一对应。
  靠先后顺序一旦错位，就会拿 A 药的参考图去比 B 药——**比对错药**。
  某味药没有参考照片就**不要发那个 part**（后端据此判「无法核对」）。
- **`is_same_drug` 是三态**（true / false / **null**）：null 是「说不准」，
  只提示人工确认，**不下「不一致」的结论**。
  把 null 当成 false 就是硬判——老人会以为药不对，而其实只是 AI 没把握。
  ⚠️ **`read_name` 的三态与 `is_same_drug` 的三态是两件不同的事**，别混：
  一个管「上面写的什么字」，一个管「是不是同一种药」。

### 后端

- **后端现在是客户端的"远端镜像"，不是客户端的读取路径。** 契约一个字没改，
  但客户端不再用 `GET /plans/today` 渲染首页（下一顿由客户端本地算），
  也不再把后端当唯一事实来源。改后端契约前先想清楚同步的对账规则
  （`data/sync/Reconciler.kt`）。
- **2026-11-29 起契约变了**：计划多了 `repeat` 字段
  （`type` / `days_of_week` / `interval_days` / `start_date` / `end_date`）。
  上句「契约一个字没改」指的是**本地优先那次改造**，重复规则是后来加的——
  客户端 DTO、契约文档与契约测试要**一起改**。
  - **`plans` 表加了 5 列**（`repeat_type` / `repeat_days` / `repeat_interval_days` /
    `repeat_start_date` / `repeat_end_date`）。老库靠 `PRAGMA table_info` +
    `ALTER TABLE ADD COLUMN` 迁移：`CREATE TABLE IF NOT EXISTS` **不改已存在的表结构**，
    缺列的话老库 `SELECT repeat_type` 直接 `sqlite3.OperationalError` → 500。
    老行一律补成「每天」——以前没有重复规则，语义就是每天。
  - **`repeat` 必须出现在 `GET /plans` 的每一项里**（不只是 `GET /plans/{id}`）：
    客户端的远端快照是「列表 + 详情」合并出来的，而**详情可能取不到**（404）。
    只有详情上有的话，客户端拿到的就是空的。
  - **`/plans/today` 只返回今天该吃的**：`plans[]` / `unfinished_plans` / `next_plan`
    必须用**同一份过滤后的列表**——否则 `next_plan` 会挑到一个非服药日的计划
    （"今天不用吃药，但界面说下一顿是它"）。
  - **校验放在 pydantic 这一层**（不合法回 422，不让它进库）：
    星期 1..7（ISO，1=周一）、`weekly` 必须选、`interval` 的 N ≥ 2 且
    **必须给 `start_date`**（没锚点算不出相位）、日期要格式对**且是真实存在的日期**
    （2026-02-30 不是日期）、`end >= start`、`interval_days` 不能为 0
    （否则取模抛 `ZeroDivisionError` → 500）。
    星期服务端**去重并按升序**返回。
  - **「唯一形态」必须由服务端也保证**：写路径（`RepeatIn`）要按 `type` 归一化——
    `daily`/`weekly` 的 `interval_days` 恒为 1、`daily`/`interval` 的 `days_of_week`
    恒为空。只靠客户端归一化的话，第三个客户端（或哪天客户端漏了归一化）
    就能把 `daily + interval_days=5` 存进库里，与契约文档「其它类型恒为 1」矛盾。
    客户端另有一份同样的归一化（`RepeatRule.normalized()`），**两边都要有**。
  - **`doses_on` 是后端判定「某天要不要吃」的**唯一**入口，
    必须与客户端 `RepeatRule.dosesOn` 逐条一致（见「客户端」那节）。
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

AI 识别药物与药片核对（`POST /ai/identify` + `POST /verify-image`）还有这些坑：

- **两个端点 `POST /ai/identify` 与 `POST /verify-image` 都用 multipart/form-data**：
  `python-multipart` 是**硬依赖**——
  starlette 的 `request.form()` 本身也要它，不只是 `UploadFile`；
  `starlette` 与 `fastapi` 都要求 `python-multipart>=0.0.18`。
- **Starlette 的 `max_part_size` 默认 1MB，手机照片必超。** FastAPI 的 `File()` / `Form()`
  参数走的就是这个默认值，改不动 → **必须在 handler 里自己
  `await request.form(max_part_size=...)`**，否则超大图片会得到 HTTP 400
  `Part exceeded maximum size of 1024KB`——那不是业务失败，前端拿不到中文提示。
- **multipart 的 handler 必须是 `async def`**（要 await），
  **而 `async def` 里的阻塞调用会卡死整个事件循环**——模型调用（十几秒）会让同进程
  其它请求全排队。所以模型调用与 sqlite 读取都要用 `run_in_threadpool` 包住。
- **AI 服务的配置只从环境变量读**（仓库里没有任何 `.env` 约定，别新建）：
  `SMA_AI_BASE_URL`、`SMA_AI_API_KEY`、`SMA_AI_MODEL`
  **三者全部必填，仓库里不留任何默认地址或默认模型名**——
  **缺任何一个都算未配置**，此时两个 AI 端点返回业务失败
  「AI 识别服务未配置」，**绝不能退化成 mock**。
  另有 `SMA_AI_TIMEOUT_SECONDS`（默认 45）、`SMA_AI_MOCK`
  （`echo`/`different`/`mismatch`/`extra`/`short`/`unknown`，
  **测试专用**，
  非空时强制走假实现）。
  判据只有一处：`AiConfig.configured`（`ai/config.py`）——
  识别器工厂与 `VlmRecognizer` 的护栏都只看它，**别再写第二套**。
  **API key 绝不进仓库**，异常消息里也不许带 key。
- **模型服务地址由部署方给的那个端口决定**：
  客户端只连部署方给的后端端口，**AI 由后端去调部署方给的模型服务**
  （客户端压根不直连模型）。仓库里没有兜底值——
  配了密钥却忘了配地址，**不会**静默打到某个默认地址，
  而是当成未配置。老老实实报「AI 识别服务未配置」。
  本机开发走 **magpie 网关**（**示例，按你自己的部署改**）：
  `SMA_AI_BASE_URL=http://127.0.0.1:3425/v1`、
  `SMA_AI_MODEL=auto/minimax-m3.1-flash`（**路由组**：某个厂商额度用尽时
  magpie 自动切别的 provider，不会整条 AI 链路跟着挂）、
  `SMA_AI_API_KEY=<magpie 客户端令牌>`。
  magpie 讲的也是 **Responses API**（`{base_url}/responses`），线格式与直连一致。
- **调模型用标准库 `urllib.request`**，不引入 httpx/requests——仓库的依赖清单里本来就没有它们。
- **低置信度不许硬判**：置信度低于阈值（0.60）时，
  `matched` 必须为 false、`needs_manual_confirmation` 必须为 true、
  文案必须含「存在无法可靠识别的药片，请人工确认。」，且该项**不进 `differences`**。
  宁可要人工确认，也不能给一个错误的「一致」结论。
- **身份认定只看「图对图」的判定**：`ai/compare.py` 里唯一的身份依据是
  模型对「参考照片与本次照片是不是同一种药」的回答（`is_same_drug`）加足够的置信度。
  **不再比对药名文字**——上一版的「子串包含只用来配对」「散装药片永远不判一致」
  那套规则已随旧路线整体作废：照片才是证据，文字只是描述。
- **`is_same_drug` 是三态**（true / false / **null**）：null 是「说不准」，
  只提示人工确认，**不下「不一致」的结论**，也**不进 `differences`**。
  把 null 当成 false 就是硬判——老人会以为药不对，而其实只是 AI 没把握。
  类型上必须真的区分开，不许用 `0`/`1`/`""` 之类的假值代替。
- **参考照片与药品靠 part 名对应，不靠 multipart 顺序**：
  part 名必须带下标 `reference_<i>`，与 `plan_json.medicines[i]` 一一对应。
  靠先后顺序一旦错位，就会拿 A 药的参考图去比 B 药——**比对错药**。
  某味药没有参考照片就**不要发那个 part**，后端据此判「无法核对」。
- **核对只调一次模型**：当前照片 + 全部参考照片一起发，
  不要每味药调一次——N+1 次调用会让核对页等上一分钟。
- **`records.verified` 默认 0，重复 confirm 不覆盖已有的 `verified`**：
  `verified` 记「本次服药是否经过拍照核对」，没核对过就是没核对过——不猜。
  重复 confirm 走的是幂等分支（直接返回已有记录），**不覆盖**它原来的 `verified`；
  snooze 新建的待完成记录 `verified = 0`（还没确认服用，谈不上核对过）。
- **日志里不许出现计划内容、识别结果、图片字节**——那些是健康数据。
- **后端日志只记「发生了什么」，不记「里面有什么」**：
  请求记**方法 + 路由模板 + 状态码 + 耗时**（记模板 `/plans/{plan_id}` 而不是实际路径，
  模板里没有计划编号）；AI 调用记**成败 + 耗时 + 异常类型**。
  **异常只记 `type(e).__name__`，不记 `str(e)`**——模型返回的内容可能就在消息里。
  日志级别用 `SMA_LOG_LEVEL` 调（默认 INFO）。
  `backend/main.py` 里的 `log_request` 中间件是唯一的请求日志出口，别在路由里另写一遍。
- **Starlette 抛的 `HTTPException` 不是 FastAPI 那个**：
  `fastapi.HTTPException` 是 `starlette.exceptions.HTTPException` 的**子类**，
  捕获子类**接不住**父类。`request.form()` 解析失败时 Starlette 抛的是**父类**，
  只 catch `fastapi.HTTPException` 会漏——漏了就变成 HTTP 400 + `{"detail":...}`，
  客户端拿到的不是中文提示，而是一句老人看不懂的英文。
  `backend/main.py` 的两个 multipart 端点里两个都捕获了，别把 `StarletteHTTPException` 删掉。
- **数据库失败也走信封**：所有路由的 `sqlite3.Error` 都兜成
  HTTP 200 + `{"success": false, ...}`，不是 500。客户端因此只需要处理一种失败形状。
  新加路由时记得 `try/finally` 关连接——`GET /plans` 与 `POST /plans` 曾经漏过，
  异常时连接不关。

### 仓库

- **`ai/` 是 AI 识别模块的 Python 包**，内含 mock 与云端两种识别实现：
  mock 供测试用（`SMA_AI_MOCK`），云端实现走环境变量里的配置。
它有**三个**能力：`identify()`（建计划时识别药名与外观）、
`judge()`（核对时判定参考照片与本次照片是不是同一种药）与
`compare()`（**纯函数**：把判定结果与服药计划比对，得出核对结论）。
- **有 GitHub Actions CI**（`.github/workflows/ci.yml`）：推到 `main`/`dev` 或开 PR 时
  跑后端单测 + 客户端 JVM 单测与构建（后端那个 job **在仓库根目录跑**，
  靠 cwd 进 `sys.path`）。仪器测试单独一个说明性 workflow
  （`.github/workflows/instrumented.yml`），**不进主 CI**。
  **没有 pre-commit、没有 lint/format 工具配置**——别假设存在这些。
- **CI 的 action 全部钉到 commit SHA**（`actions/checkout` / `setup-python` /
  `setup-java` / `gradle/actions`），顶层 `permissions: contents: read`，
  checkout 带 `persist-credentials: false`。
  **改 workflow 时新加的 action 也要钉 SHA**——标签（`v7`/`v6`）是可移动的，
  指向该大版本的最新发布，供应链意义上的固定必须用 SHA（SHA 后跟注释标版本号）。
  挑版本时确认 `runs.using` 是 **node24**：node20 的大版本会被 GitHub 警告
  （"Node.js 20 is deprecated"），将来会彻底不能用。
- **CI 的 Android SDK 是 runner 自带的，**不装任何东西**：
  `ubuntu-latest` 镜像里已有 cmdline-tools 12.0、`platforms;android-37.0`、
  build-tools 36.0.0/37.0.0、platform-tools，`ANDROID_HOME=/usr/local/lib/android/sdk`，
  许可也已接受。**别在 workflow 里调 `sdkmanager`**——它**不在 PATH 上**
  （exit 127, command not found）；也**别用 `android-actions/setup-android@v3`**
  （它默认装已下架的 `tools` 包）。workflow 里那步只是把 `ANDROID_HOME` 与
  `local.properties` 的 `sdk.dir` 指过去，再留一条「镜像若少了平台才补装」的兜底。
- **`backend/requirements.txt` 不钉版本是**有意的取舍**，不是漏了**：
  CI 装到的就是当下最新的 fastapi / pydantic，跟开发者新装一份虚拟环境一致，
  上游一坏 CI 就红。改钉版本的代价是 CI 与本地装到**不同版本**
  （等于 CI 测的不是开发者跑的东西），或手工维护一份升级清单。
  真正的供应链风险在 action（那些代码会拿到令牌），已经用 SHA 钉死了。
- **没有远程子模块、`.env` 示例、Dockerfile**——本地开发就是直接 `pip install` + `uvicorn`。

## 本机环境注意事项

这些是**机器级**的坑，不在仓库里，但会让第一次构建/启动的人白花几十分钟。按需查看，不必每次都读。

- **模拟器到宿主机的 TCP 在本机是断的。** `10.0.2.2` 的 **ICMP 正常、TCP 被丢弃**
  （表现为 `SocketTimeoutException: failed to connect to /10.0.2.2 (port 8000)`）。
  **模拟器直连也一样断**——不只是真机。根因是本机 **ufw 是 active 的**，
  模拟器直连宿主别名的 TCP 被静默丢弃（ufw 默认 DROP 而非 REJECT，
  所以表现为超时而不是「连接被拒绝」）。
  ⚠️ **这跟后端绑在哪个地址无关**：实测后端改绑 `0.0.0.0` 后，
  模拟器连 `10.0.2.2:8000` 依然完全不通（连 SYN 都没建起来）。
  解法是走 `adb reverse` 隧道——它走 adbd 通道，不受 ufw 的 INPUT 规则影响：

  ```bash
  ~/Android/Sdk/platform-tools/adb reverse tcp:8000 tcp:8000
  cd android && ./gradlew :app:assembleDebug -Psma.apiBaseUrl=http://127.0.0.1:8000
  ```

  `127.0.0.1` 在明文豁免名单里，所以这条路径是被护栏测试允许的。
  仓库根目录的 `./connect-device.sh` 把「建隧道 + 报告 APK 里烧的地址」打包了。
- ⚠️ **`adb reverse` 隧道不跨模拟器重启存活**——每次重启模拟器后
  `adb reverse --list` 就是空的，必须重跑 `adb reverse`（或 `./connect-device.sh`）。
  调试时最容易踩的坑是「隧道建好了但忘了重装 APK」：
  **后端地址是构建期烧进 APK 的**（`BuildConfig.API_BASE_URL`），
  隧道只开在设备的 `127.0.0.1` 上，**救不了烧着 `10.0.2.2` 的旧包**。
  排查顺序：先看 `adb reverse --list` 有没有隧道 → 再看
  `dumpsys package com.smartmedication.assistant | grep lastUpdateTime`
  与本地 APK 的构建时间对不对得上 → 最后才看 logcat。
- **Android SDK 环境变量是空的**，`sdkmanager`/`adb`/`emulator` 都不在 PATH 上；
  必须用绝对路径（`~/Android/Sdk/platform-tools/adb`），或靠 `local.properties` 的 `sdk.dir`。
  **没有 cmdline-tools**，所以装不了新 SDK 包。已装：platform `android-36`、`android-37.0`
  （正式版，非预览）、build-tools `36.0.0`、system-image `android-37.0`。
- **模拟器**：`~/Android/Sdk/emulator/emulator -avd Medium_Phone_API_37.0 -no-window`
  （KVM 可用，`/dev/kvm` 存在）。模拟器联调用 `adb reverse` + `127.0.0.1`；
  **真机联调**用 Tailscale 地址：`./start-backend.sh --host 100.73.24.49`
  （后端**只听隧道口**——绑 `0.0.0.0` 会让同一校园网里的任何设备都够得着这个
  没有鉴权的后端，里面是服药数据）。
  ⚠️ **模拟器进程会被后台任务回收**：用 `setsid nohup ... &` 拉起才能活过
  会话结束，否则 `adb devices` 会突然变成空。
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
- `AndroidConfigTest`：护栏——明文豁免名单 = 三个回环地址 + **恰好一个**后端地址
  （且与 `ApiConfig.CLEARTEXT_ALLOWED_HOSTS` 逐字相等）、`INTERNET` 必须在
  main manifest、baseUrl 的主机必须在豁免名单里。
- `TimeFormatTest`：补零规则（后端按字符串比较挑下一顿，这是最容易踩的坑）。
- 本地优先之后新增的 JVM 单测：
  - `LocalDbOpsTest` — 本地库 reducer（id 分配、墓碑、记录 upsert、时间规范化）。
  - `LocalDbCodecTest` — JSON 往返；**坏 JSON → 空库不崩**。
  - `ReconcilerTest` — 对账表驱动用例（create/update/delete/导入/冲突策略/记录等待 remoteId）。
  - `TodayPlannerTest` — 客户端挑"下一顿"的规则（逐条对齐后端 `get_today_plans`）。
  - `IconContrastTest` — 图标片前景/圆底对比度 ≥ 4.5:1。
  - `AlarmRequestCodeTest` — 请求码映射与"每日/稍后同码但 action 不同"。
- 收口这一轮（2026-11-27）新增的测试：
  - 后端 `backend/tests/test_api.py` — 补上此前的盲区：`AiRequestError` 路径、
    **multipart 解析失败**（这条真找出了一个 bug：Starlette 抛的 `HTTPException`
    是 FastAPI 那个的**父类**，只 catch 子类接不住）、content-length 前置守卫
    （identify 2MB / verify 32MB）、参考照片超限、`plan_json` 为空与 `plan_id` 非法、
    `time` 格式校验的 422。
  - 后端 `backend/tests/test_ai.py` — 补上**真实传输层**的错误路径
    （`urllib_transport` 的 HTTPError / URLError）、断言 `SMA_AI_TIMEOUT_SECONDS`
    真的传到了 urlopen、断言异常消息里没有 key。
  - 客户端 `SyncEngineTest` — **同步引擎整轮跑起来**：先推计划再推记录、
    计划没同步上去时记录不许发、一项失败不拖死整轮、远端已删就地收敛、
    导入远端计划后会重排闹钟。
  - 客户端 `LocalDbCodecTest` — 补上 `schemaVersion` 对不上时按空库处理。
- 漏服判定与健壮性收尾（2026-11-28）新增的测试：
  - 客户端 `HomeViewModelTest` — 首页的「加载失败 + 重试」：**读不到时是 Error
    而不是 Ready(空计划)**（假终态比慢一拍严重得多）、重试后能从失败回到内容、
    `refresh` 只重算不重读而 `retry` 才重读。
  - 客户端 `StatusVisualsTest` — 状态 → 图标/颜色的映射：待确认用**警告色**（不是红）、
    待完成/待确认/延迟完成的图标**两两不同**。
    ⚠️ 这条测试钉住的是**从 composable 里抽出来的纯函数**
    （`ui/components/StatusLabel.kt` 的 `tintRole` / `statusTint` / `iconVector`）——
    别把它们收回成 composable 里的私有属性，否则这条测试就没东西可测了。
- 拍照核对之后新增的测试：
  - 后端 `backend/tests/test_ai.py` — AI 模块的**纯函数**用例（比对算法、提示词、
    配置读取、识别器切换、VLM 线格式与容错解析）。不碰网络不碰数据库。
    `backend/tests/test_api.py` 里另有 `/ai/identify` 与 `/verify-image` 的接口用例，
    其中依赖 multipart 解析的那些带 `skipUnless` 护栏——**没装 `python-multipart`
    时会跳过而不是失败**（装上就全绿）。
  - 客户端 `ApiClientVerifyTest` — multipart 请求形状与全部失败路径
    （含 **`reference_<i>` 的 part 名与下标对应**）。
  - 客户端 `VerifyRepositoryTest` — 计划快照 JSON（`appearance` 空值传 `""` 不传 null）。
  - 客户端 `ImageCompressorTest` — 压缩策略的**纯函数**部分（质量降级、缩边下限）。
  - 客户端 `MedicinePhotoStoreTest` — 参考照片仓库的**纯逻辑**部分
    （相对路径拼接、**路径穿越防护**）。
  - 客户端 `PlanFormViewModelTest` — 建计划表单的校验与识别流程
    （**照片必填**、**AI 识别成功不是必填**、识别失败时**照片不丢**）。
  - 客户端 `VerifyImageViewModelTest` — `confirmTaken()` 在**核对没通过时拒绝执行**。
  - 客户端 `RecordsFoldTest` — 折叠同日同刻记录时**未核对优先**。
  - `ReconcilerTest` 里有三条用例专门钉住「`appearance` 必须跟着远端快照一起回来」
    ——漏了映射就是每轮同步推一次 PUT 的无限循环；
    另有几条钉住「**本地有 `photoPath`、远端没有时不得判成内容不同**」
    （`syncComparable()` 投影的钉子）。
- 重复规则这一轮（2026-11-29）新增的测试：
  - 客户端 `domain/RepeatRuleTest.kt` — **重复规则的判定表**：
    `dosesOn` 逐条对齐后端 `doses_on`（三种类型、起止日期、过期、
    `interval_days <= 0` 兜底不抛）、`normalized()` 归一化、
    `nextDoseOnOrAfter` 解析式求下一个服药日（**不逐日扫**）、
    `key()` / `decode()` 的往返（**含起止日期**）与非法输入返回 null。
    ⚠️ 这张表与后端 `backend/tests/test_repeat.py` 的判定表
    **是同一张表**——改一边就去改另一边。
  - 后端 `backend/tests/test_repeat.py` — 后端那张**镜像**判定表：
    `doses_on` 的纯函数用例（三种类型、起止日期、ISO 星期 7=周日、
    锚点之前、开始日当天、**无锚点 / interval < 1 / 非法日期三条兜底**），
    以及 `RepeatIn` 的**归一化**（daily/weekly 的 interval_days 恒 1、
    daily/interval 的 days_of_week 恒空、星期去重升序）。
    纯函数，不启服务器、不连库；**要 patch `database.DB_PATH` 再 import
    `backend.main`**（模块顶层会 `init_db()`）。
    ⚠️ 它在 CI 的后端 job 里也要跑——`.github/workflows/ci.yml` 的
    `python -m unittest` 那行**列了三个模块**，新增测试文件要一并加进去。
  - 客户端 `alarm/ReminderSchedulerTest.kt` — 闹钟按重复规则排程：
    下一个服药日的计算、时刻已过时找下一个服药日（**不排过去的时刻**）、
    `repeatKey` 变了按新规则排、`resolveTrigger` 的三条提前返回、
    `computeHandled` 响完之后挪到下一个服药日并记住规则指纹、
    **稍后提醒与每日闹钟不撞车**（`scheduleSnooze` 撤每日、
    `markHandledToday` 撤 snooze）。
  - 客户端 `data/prefs/AlarmStateCodecTest.kt` — 闹钟状态表的编解码：
    **`repeatKey` 的往返**、老状态（`repeatKey` 为空）读出来不崩、
    整张表的 decode 失败不牵连别的字段。
  - 客户端 `ui/home/HomeViewModelTest.kt` — 补上**非服药日**的用例：
    今天没有服药日时给出 `nextDoseDate` / `nextDosePlan`（下一次是哪天），
    而不是只给一个空的今日列表。
  - 客户端 `ui/plans/PlanFormViewModelTest.kt` — 补上重复规则的**校验**：
    每周没选星期不让保存、间隔不在 2..365 不让保存、
    保存时带上规则、回填已有规则。
  - 后端 `backend/tests/test_api.py` — 重复规则的往返（三种类型）、
    `/plans/today` 的过滤、`next_plan` 与 `plans[]` 同源、相位、过期、
    422 各条、向后兼容（老客户端不带 `repeat`）、迁移幂等。
- 仪器测试（`androidTest/`）需要模拟器，默认不在单元测试里跑。

## 修改前先看

- 接口契约以 `docs/api_design.md` 为准；如果改动与之冲突，**先更新文档**，再改代码与测试。
- **契约以实现为准**：`docs/api_design.md` 与 `backend/main.py` 现在是**对齐的**
  （2026-11-27 订正过一轮：422 的形状、`/records` 的分组结构、图片上限、
  `delayed`/`unconfirmed` 的产生路径、鉴权与部署边界，都写进文档了；
  2026-11-29 又加了重复规则 `repeat`）。
  客户端一律按实现建模。改动后端契约时，**客户端 DTO、契约文档与契约测试要一起改**。
  三处结构性差异仍然存在，是**有意为之**，不是待修的错：
  - `/plans/today` 的 `next_plan.medicines` **不带 `note`**（只有 `GET /plans/{id}` 带）；
  - `/records` **不带 `plan_id`**（客户端按名称快照反查本地计划）。
  - `/plans/today` 的 `plans[]` **不带 `repeat`**（那里面列的全是今天该吃的，
    重复规则对它们没有意义）；`repeat` 在 `GET /plans`、`GET /plans/{id}`
    与 `/plans/today` 的 `next_plan` 上。
- **改重复规则的语义时，记得两端一起改**：客户端 `RepeatRule.dosesOn` 与
  后端 `doses_on` 是同一套判定（见「关键陷阱 → 客户端」那条）。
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

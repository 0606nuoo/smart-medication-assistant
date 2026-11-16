# 原生 Android 客户端设计

> 记录**已经发生**的事。客户端已从 Flutter 换成原生 Kotlin + Jetpack Compose。
> 旧版设计见 `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` 与
> `2026-10-14-flutter-backend-wiring-design.md`；Flutter 工程归档在 `legacy/flutter-app/`。
>
> 编写日期：2026-11
>
> **2026-11-15 修订**：客户端改为**本地优先**（local-first）。服药计划与服药记录
> 以**本机库**为准，断网可看可改；联网时把本地改动同步回后端。
> 后端契约一个字没改，只是从「唯一事实来源」降级为「远端镜像」。
> 同期把界面换成 Pixel 风格的分组列表，导航收敛为「首页 + 设置」两屏。

## 1. 意图与 why

Flutter 版把"按时提醒"这个产品核心能力整个漏掉了：写路径全是 mock，**没有任何
通知或闹钟代码**。重构的首要目标不是"换个 UI 框架"，而是把一个真正能用的服药助手
做出来——到点必须响、能点、能确认。

同时保留 Flutter 版里那些**已经被验证过的设计决定**，不重新踩一遍坑：

- 失败判定的顺序（先判状态码，再解信封）；
- 三态语义（加载中 > 加载失败 > 内容，"没取到"≠"确实没有"）；
- 时间补零（后端按字符串比较挑下一顿）。

## 2. 架构

```
Compose 界面 ─ ViewModel ─ Repository ─┬─ LocalStore（DataStore）  ← 事实来源
   (ui/)          (每屏一个)  (data/repo/)│
                                         └─ SyncEngine ─ ApiClient ─HTTP── FastAPI
                                             (data/sync/)  (data/remote/)   (backend/)
                                                          └── 后端是远端镜像
```

**本地优先**：界面永远读本机库；写入永远先落本地、联网时再推给后端。
后端契约不变，只是从「唯一事实来源」降级为「远端镜像」。

- **单 module + 按功能分包**。规模不值得多 module，也不想放大 Gradle 配置面。
- **手工 DI**（`di/AppContainer`）。依赖注入点就三四个，手写更少构建期魔法，
  这个容器本身就是"谁依赖谁"的一张完整地图。
- **状态管理**：`ViewModel` + `StateFlow`，界面只读 `UiState`。
- **一个存储一个主人**：`LocalStore` / `SettingsStore` 只在 `AppContainer` 里创建，
  界面不自己 new（DataStore 的单写者保证是按文件的，但"两处各自维护状态"是真 bug）。

### 2.1 分层职责

| 层 | 位置 | 职责 | 不做什么 |
|---|---|---|---|
| 契约 | `data/remote/` | HTTP、信封解包、DTO、失败文案 | 不知道界面的存在 |
| 领域 | `domain/` | 状态枚举、计划/记录模型、时间格式、下一顿的计算 | 不知道 HTTP 的存在 |
| 本地库 | `data/local/` | 计划的唯一事实来源、记录、同步状态 | 不碰网络 |
| 同步 | `data/sync/` | 对账（纯函数）+ 推送/拉取的执行 | 不直接改界面状态 |
| 仓库 | `data/repo/` | 本地读写 + DTO→领域模型的映射 | 不决定谁是事实来源 |
| 界面 | `ui/<feature>/` | Screen + ViewModel | 不直接碰 HTTP 与本地文件 |

### 2.2 契约的坑在哪儿被吸收

契约以**实现**为准（`docs/api_design.md` 与 `backend/main.py` 有出入）：

| 坑 | 表现 | 吸收位置 |
|---|---|---|
| `/plans/today` 的 `medicines` 不带 `note` | 只有 `GET /plans/{id}` 带 | `MedicineDto.note` 可空 |
| `/plans/today` 的 `plans[]` 不带 `title` | 首页列表只能显示时间 | `TodayStatusEntryDto` 只有三个字段 |
| `/records` 的 `time` 是 `HH:mm` | 文档写的是完整时间戳 | `MedicationRecordDto.time` 文档注释标注 |
| `/records` 的 `title` 可为 null | 计划已删、快照取不回 | `MedicationRecordDto.title` 可空 |
| 状态是字符串且无 CHECK 约束 | 未知值会漏进界面 | 映射层统一转 `DoseStatus`，未知兜底 `pending` |

## 3. 三态语义

> **加载中 > 加载失败 > 内容**。「没取到」≠「确实没有」。

界面状态机是 `UiState`（sealed）：

- `Loading` — 首帧就转圈，**绝不**显示"今日无服药计划"；
- `Error(message)` — 失败标题 + 原因原样透出 + 重试按钮，三块缺一不可；
- `Ready(data)` — 只有到这里，"确实为空"才有资格显示。

**本地优先之后，这套状态机用在哪儿变了**：首页与记录读的是本地库，
本地库永远有数据，所以「加载失败」不再是首页的错误页——网络出问题只表现为
「N 项待同步」的提示条。三态本身没删：首帧读本地库时仍然是 `Loading`，
「没取到 ≠ 确实没有」这条一点没松。

> 以前还有个 `ui/state/LoadController` 封装"状态同步切换 / 连点不叠请求 /
> 旧响应不覆盖新数据"三条不变量。本地优先之后**没有任何一屏再直接发请求**，
> 它没有调用方了，已经连同它的测试一起删掉——留着就是没人用的脚手架。
> 三条不变量的精神还在：同步引擎的"上一轮没跑完就不开新一轮"、
> "失败保留已成功的部分"就是它们的本地版。

## 4. 闹钟与通知

**闹钟是本地计划库的本地投影**。计划在什么时候、提醒什么，由本机库说了算，
所以计划一变就得重排，否则"改了时间还按老时间响""删了计划还在响"。

闹钟链路里**没有网络**：本地库就是快照，重启时没网也能把闹钟排出来。

### 4.1 调度

| 场景 | 机制 |
|---|---|
| 每日提醒 | `AlarmManager.setExactAndAllowWhileIdle`，请求码 = 本地计划 id |
| 稍后提醒 | 同上，**同码**，靠 intent 的 action 区分（每日 / 稍后各一个 action） |
| 没有精确闹钟权限 | 降级 `setWindow`（15 分钟窗口），设置页明示"提醒可能会延迟一会儿" |
| 响完之后 | 续排明天的同一时刻（计划每天重复） |

请求码 = 本地 id（`Long` → `Int`，有上限护栏）。**不再用 `planId + 100000` 的偏移**：
那个偏移本来就是冗余的（PendingIntent 的身份里已经含 action），
而且 `plan 1` 的稍后提醒码 `100001` 会撞上 `plan 100001` 的每日提醒码——
只是靠 action 侥幸没出事。身份靠 intent 的 **extras**（带真正的本地 id），
请求码只是去重键。

调度时机：进程启动、计划新建/修改/删除、**同步导入计划之后**、系统重启。

> 回前台**不**重排：本地库是事实来源，计划只在 App 里改，而每次改都会当场重排，
> 回前台再排一遍是多余的。（回到前台会做的是**同步**与重算"下一顿"。）

### 4.2 闹钟状态机

排闹钟不能只看"现在几点"，还得知道"**这个计划今天响过没有、排到什么时候**"。
这些记在本地（`SettingsStore` 的 `AlarmState`）：

```
localPlanId → {
    scheduledTime: String,   // 排闹钟时用的计划时间（发现"计划改了时间"）
    nextTriggerAt: Long,     // 我们排到的时刻
    handledDate: String?,    // "yyyy-MM-dd"：今天已响过或已确认
}
```

排程规则：

| 情形 | 排到 |
|---|---|
| `handledDate == 今天` | 明天该时刻（今天已处理，不再打扰） |
| 计划时刻还没到 | 今天该时刻 |
| 计划时刻落在**当前这一分钟内** | 本分钟内 |
| 计划时刻已过去 | 明天该时刻 |

外加两条：

- **当前这一分钟仍算"今天"**——后端挑"下一顿"用的是 `row["time"] >= current_time`，
  客户端必须对齐。否则 08:00:30 打开 App 会把今天这一顿跳过去：界面显示
  "下一次服药 08:00"，用户却永远等不到通知。
- **绝不把已有闹钟往后推**——同一个 PendingIntent 重新 `set` 会改写触发时刻，
  等于主动取消今天还没触发的提醒。

**闹钟状态的 id 语义变了**：键从「后端 plan id」变成「本地计划 id」。
旧数据留着会**排错闹钟**（用远端 id 去 cancel 一个本地 id 的闹钟），
所以 `SettingsStore` 带一个 `alarm_state_version`：读到版本 < 2 就**清空**旧状态。
这是必须做的，不是可选的。

### 4.2.1 本地状态 ≠ 系统闹钟

最容易踩的一条：**本地 `AlarmState` 只是"我们上次想排到什么时候"的记录，
不是"系统里真的有这个闹钟"的证据。**

系统的闹钟表会被独立清空，而且**不会**通知客户端：

| 触发 | 系统的闹钟表 | 本地 `AlarmState` |
|---|---|---|
| 系统重启 | 清空 | 原封不动 |
| 用户强制停止应用 | 清空 | 原封不动 |
| 应用更新 | 清空 | 原封不动 |
| 用户在系统设置里清闹钟 | 清空 | 原封不动 |

所以如果重排时因为"状态说已经排好了"就跳过 `set`，这些场景下就一个闹钟都不会有——
这正是"重启手机后再也不提醒"的那个坑，而且是**静默**发生的：界面照常显示
"下一次服药 20:00"，但永远等不到通知。

正确做法是两条约束同时成立：

1. **每次同步都重新 `set` 一次**——重新 `set` 同一个时刻是幂等的、无害的，
   而且能把丢失的闹钟补回来。
2. **时刻取"已排时刻"与"新算时刻"里较早的那个**（`resolveTrigger`）——
   已排的还在未来就保持它，绝不往后推；但新算的更早时可以往前挪。

三个状态变更点：

| 时机 | 动作 |
|---|---|
| 闹钟响了 | `handledDate = 今天` + 重排明天 |
| 用户确认服药 | `handledDate = 今天` + 取消稍后提醒的闹钟 + 重排明天 |
| 同步计划 | 取消**消失的**计划的闹钟，再按规则排其余的 |

### 4.2 通知

- 渠道 `medication_reminders`，`IMPORTANCE_HIGH` + 声音 + 振动（应用启动时创建）。
- 内容用**排闹钟时带上的快照**（跟着 PendingIntent 走），不到点那一刻去问任何人：
  到点时网络可能正好不通，而"没收到提醒"是最不能接受的失败。
- 点击通知 → `MainActivity`（`singleTop`）→ 收到 `EXTRA_OPEN_PLAN_LOCAL_ID` → 跳对应提醒页。

### 4.3 开机重建

系统重启后闹钟表是空的。不重建就等于"重启手机后再也不提醒"。
`BootReceiver` 监听 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `TIME_SET` /
`TIMEZONE_CHANGED`，用 `goAsync()` + 协程**只读本地库**重排。

本地优先之后这里**不再碰网络**：本地库就是事实来源，重启时没网也能排上闹钟。
连带消失的还有那段 `withTimeout(8_000)`（`goAsync()` 的 10 秒预算）与临时
`ApiClient`（用完必须 close，否则每次开机都漏一套线程池）。

排程的**两条铁律一个字不改**（`computeNextTrigger` / `resolveTrigger` 的实现、
"每次都重新 `set`"、"绝不往后推"）：它们本来就不看 id，改的只是状态表的键类型。

### 4.4 权限

| 权限 | 何时要 | 拿不到怎么办 |
|---|---|---|
| `POST_NOTIFICATIONS`（API 33+） | 首次进入 App 时申请 | 设置页可再开；未授权时通知静默跳过 |
| `SCHEDULE_EXACT_ALARM`（API 31+） | 排精确闹钟 | 降级 `setWindow`，设置页引导去系统设置授权 |

## 5. 本地存储

**本地优先**：服药计划与服药记录存在本机库里，**断网可看可改**；
联网时把本地改动同步回后端。后端是远端镜像，不是客户端的读取路径。

### 5.1 存什么

| 内容 | 位置 | 说明 |
|---|---|---|
| 服药计划 | `data/local/`（`sma_local`） | 事实来源。含本地 id、可空的远端 id、药物明细、同步状态 |
| 服药记录 | 同上 | 一条计划一天一条（snooze → confirm 合成一条） |
| 设置与闹钟状态 | `data/prefs/`（`sma_settings`） | 字号、稍后提醒时长、提醒开关、闹钟状态表 |

两个 DataStore 文件分开：设置是"偏好"，业务数据是"事实"，混在一起会让
"清设置"和"清数据"分不开。

**不用 Room**：计划只有几十条、查询全在内存里做；Room 要引入 KSP 并与 AGP 9 的
Kotlin 迁移耦合，而本仓库明确不碰那次迁移。DataStore 一次 `edit{}` = 一次原子
文件替换，配合**单 key 存整份文档**（`local_db`），一次写就覆盖全部状态，
对账时计划与记录能原子落库，不会出现"计划推了记录没推"的半截状态。

### 5.2 id 策略

- **本地 id = `Long`**，单调分配。界面 key、导航参数、闹钟 extras、通知 id、
  记录→计划引用全用它。
- **远端 id（后端 `plan_id`）只存在于同步层**。界面永远不碰它。
- 请求码是 `Int`：本地 id 转 `Int`（有上限护栏），**每日提醒与稍后提醒同码**，
  靠 intent 的 action 区分。

### 5.3 同步：本地是权威，远端是镜像

对账算法在 `data/sync/Reconciler.kt`，**全部是纯函数**（不碰网络），表驱动可单测：

| 情况 | 判据 | 动作 |
|---|---|---|
| 新建 | 本地 `remoteId == null` | `POST /plans` → 成功立刻回写 remoteId |
| 改过 | 本地 `PENDING_UPDATE` | `PUT /plans/{remoteId}` |
| 远端漂移 | 本地 `SYNCED` 但内容不同 | 本地赢（默认）：本地转 `PENDING_UPDATE` 覆盖远端 |
| 删除 | 本地 `PENDING_DELETE`（墓碑，**保留 remoteId**） | `DELETE /plans/{remoteId}` |
| 远端独有 | 远端 id 没被任何本地行匹配 | **导入**（别的设备加的） |
| 记录上传 | 记录 `PENDING_UPLOAD` | 计划**有** remoteId 才发，否则**等着** |

两条容易踩的：

- **记录上传必须等计划的 remoteId**：后端按 `plan_id` 认计划，本地新建的计划
  还没 `POST /plans` 成功就发 `POST /records/confirm`，后端会回「服药计划不存在」。
  同步引擎的顺序是「先推计划、再推记录」。
- **`POST /plans` 不幂等**：崩溃窗口（服务端成功、remoteId 没写回）由
  `adoptMatchingRemote` 兜住——远端已有内容完全相同的计划就**认领**它，不再新建。

药物明细怎么比对：`GET /plans` 只返回 id/title/time，看不到药物改动，
所以拉取阶段对每个远端计划并行 `GET /plans/{id}` 拿全量（和原来拉快照同样的成本）。

冲突策略默认 `LOCAL_WINS`（本地优先）。多端同时改同一个计划时**后同步的设备赢**；
但 `PENDING_*` 的本地行在任何策略下都**不会被远端覆盖**。

### 5.4 什么时候同步

| 触发 | 行为 |
|---|---|
| 进程启动 | 先按本地库排闹钟（离线也有效），再请求同步 |
| 本地任何改动 | 重排闹钟 + 请求同步（去抖 800ms） |
| 网络恢复 | `ConnectivityManager` 回调，安静地后台同步 |
| 回到前台 | 节流：距上次自动同步不足 60 秒就跳过（`requestSyncThrottled`） |
| 手动 | 设置页「立即同步」 |

不引 WorkManager：上面这些触发点对这个 App 的流量足够。重试是**隐式**的
——没同步上的项保持 pending，下一轮自动重试。任何 `ApiException` 中止本轮，
**已成功的操作不回退**。

### 5.5 坏数据怎么办

本地库的 JSON 损坏 → 解析失败返回**空库 + 一行日志**，不崩。
清库之后第一次联网同步会把后端的计划导回来——这是本地优先 + 镜像的天然自愈能力。

## 6. 视觉

视觉基线：**Pixel 风格的系统设置页**（2026-11-15 改版）——
浅灰页面底色、白色圆角分组卡片、圆形彩色图标片、双行文字。
**不启用动态取色（Monet）**，深浅两套配色由应用固定给出。

> material3 **1.4.0**（Compose BOM 2026.09.00 锁定的稳定版）里
> `MaterialExpressiveTheme` / `MotionScheme.expressive()` / expressive 圆角
> **全是 `internal`**，公开可用的只有经典的 `MaterialTheme(colorScheme, shapes, typography)`。
> 真正的 Expressive 公开 API 在 material3 **1.5.0-beta02**（beta 版）。
> **定稿决定：不切**（2026-11-04）——服药提醒的核心价值是"到点必响"，不在观感；
> 而 beta 版的 API 还会变，为观感引入构建风险不划算。
> Pixel 风格靠**自绘的分组卡片 + 图标片**实现，不需要 Expressive。

### 6.1 视觉定稿结论（2026-11-15 改版）

| 项 | 决定 | 实现 |
|---|---|---|
| 配色 | **Pixel 蓝为主色**（不再是 M3 基线紫），不启用 Monet | `ui/theme/PixelPalette.kt` → `lightColorScheme`/`darkColorScheme` |
| 版式 | **白色圆角分组卡片** + 圆形彩色图标片 + 双行文字 | `ui/components/GroupCard.kt` / `IconChip.kt` / `SettingsRow.kt` |
| 圆角 | 卡片 28dp / 行 16dp / 小圆角 12dp | `Theme.kt` 补上 `Shapes`（原来压根没定义） |
| 字号 | **M3 默认字阶** + 设置里三档缩放（1.0 / 1.15 / 1.3） | `Typography()` 不覆盖；`LocalDensity` 覆盖 fontScale |
| 材质 | **material3 1.4.0 稳定版** | 不切 beta |
| 状态呈现 | **文字 + 颜色 + 图标** | `ui/components/StatusLabel.kt` |
| 按钮最小高度 | **64dp**（页面级） | `ui/components/BigButtons.kt` |
| 分组行最小高度 | **72dp** | `SmaGroupRow` |
| 间距 | 4 / 8 / 16 / 24 / 32 一条刻度 | `ui/theme/Dimens.kt` |

### 6.1.1 Pixel 色板

原始值在 `ui/theme/PixelPalette.kt`（纯 Kotlin，不引 Compose，好让单测直接算对比度）：

| 角色 | 浅色 | 深色 |
|---|---|---|
| 页面底色 | `#F1F3F4` | `#202124` |
| 卡片底色 | `#FFFFFF` | `#2D2F31` |
| 主色 | `#1A73E8` | `#8AB4F8` |
| 标题 | `#1F1F1F` | `#E3E3E3` |
| 副标题 | `#5F6368` | `#9AA0A6` |
| 分隔线 | `#E0E0E0` | `#3C4043` |

### 6.2 状态色与图标片配色

M3 基线色板**没有** success / warning 角色（`primary` 是紫、`tertiary` 是粉褐），
所以扩展了两个（`ui/theme/ExtensionColors.kt`）：

| 状态 | 图标 | 颜色 |
|---|---|---|
| 已完成 | 实心对勾 | 绿（扩展色 `success`） |
| 待完成 | 空心圆 | `onSurfaceVariant`（色板自带） |
| 延迟完成 | 时钟 | 琥珀（扩展色 `warning`） |
| 未确认 | 同「待完成」 | 同「待完成」 |

`pending` 与 `unconfirmed` **必须长得一样**——状态契约里两者都显示「待完成」，
同样文字配两个不同图标反而更让人困惑。

状态的原始值在 `ui/theme/StatusPalette.kt`（纯 Kotlin，不引 Compose），
**对比度由 `StatusContrastTest` 钉住**：作为正文颜色压在**卡片底色**上时
必须 ≥ 4.5:1（WCAG AA），浅色底与深色底各测一遍。
这条是归档的 Flutter 版有、原生版丢掉的承诺（Flutter 版在 `contrast_test.dart` 里）。

设置页每行的**圆形图标片**也有一份配色（`ui/theme/IconPalette.kt`），
前景/圆底的对比度由 `IconContrastTest` 同样钉在 ≥ 4.5:1。
图标片的底色只是装饰（上面没有文字），真正要保证的是**图标本身看得清**。

### 6.3 按钮的 64dp 承诺

**64×64dp 是本项目对老年用户的承诺**，不是随手定的数：归档的 Flutter 版把
`FilledButton` / `OutlinedButton` / `TextButton` 的 `minimumSize` 全部钉在 64×64，
还写了测试断言。

迁移到 Compose 后这条规则丢了一半——只有提醒页那几个按钮是 64dp，
首页「查看提醒」、加载失败的「重试」、表单的「选择时间」「添加药物」
都还是 M3 默认的 40dp。其中**「重试」是老人唯一的补救入口**，最不该小。

现在由 `ui/components/BigButtons.kt` 的四个包装统一（`SmaButton` /
`SmaOutlinedButton` / `SmaTonalButton` / `SmaTextButton`），
不用再每处自己写 `.height(64.dp)`——写十遍就漏一遍。

**对话框里的按钮不套**：64dp 高的弹窗按钮会变成怪物，而且弹窗本来就短，撑不开。

### 6.4 字号缩放只作用于文字

面向老人的设计原则（`docs/page_design.md`：大字体、大按钮、少层级、状态明显、
结果有反馈）是**产品要求**。字号用 M3 默认字阶，靠**设置里的三档缩放**实现，
而不是改写字阶：

- 档位定义在 `ui/settings/SettingsScreen.kt`（标准 1.0 / 大 1.15 / 特大 1.3）；
- 档位值存在 DataStore（`font_scale`）；
- 应用时在 `ui/navigation/SmaApp.kt` 用 `CompositionLocalProvider` 覆盖
  `LocalDensity` 的 **fontScale**（`Density(density, fontScale)`）。

为什么覆盖 `LocalDensity` 而不是逐个改 `Typography`：`Typography` 里每个尺寸都是
**sp**，覆盖 fontScale 会让**所有** sp 一起缩放，不会漏掉某个样式；
逐个改 `Typography` 的话，加了新样式就忘了改，早晚出现"按钮里比正文还小"的怪事。

缩放只作用于 **sp（文字）**，**dp（控件尺寸）不变**——
所以按钮的 64dp 最小高度在任何档位下都是 64dp，缩放不会让触控目标变形。

### 6.5 信息架构：只有首页和设置

2026-11-15 起**取消底部导航栏**，顶层只有两屏：

```
首页 ─┬─ 设置 ─┬─ 服药计划 ─┬─ 计划表单（新建/编辑）
      │        └─ 服药计划
      ├─ 服药提醒页（通知点进来 / 首页「查看提醒」）
      ├─ 拍照核对（占位）
      └─ 服药记录（**底部弹层**，首页右上角悬浮按钮打开，不是路由）
```

- 首页本身就是 Pixel 风格的分组列表：下一次服药卡 → 今日服药计划 → 服药计划 / 设置 两个入口行。
- **每个 push 页面都要有返回箭头**（`ui/components/BackButton.kt`）——以前 push 页面
  藏掉底栏才需要返回键，现在没有底栏了，返回键是唯一的出口。
- 提示条**只有一个**：`SnackbarHost` 挂在最外层 `SmaApp` 的 Scaffold 上。

## 7. 验收

- `./gradlew :app:testDebugUnitTest` 全绿（MockWebServer 覆盖契约全部失败路径 + 护栏测试
  + 本地库/对账/下一顿/对比度的新单测）。
- `./gradlew :app:assembleDebug` 出 APK，装到模拟器后逐条走：
  - **断网**：建计划 / 改计划 / 删计划 / 确认服药 —— 全部立刻生效，不报错；
  - **联网**：设置页「立即同步」→ 后端 `GET /plans`、`GET /records` 出现同样的数据；
  - 首页 / 记录弹层 / 设置页是 Pixel 风格，**没有底部导航栏**；
  - 通知点击能进提醒页；**重启手机后闹钟仍在**（`BootReceiver` 只读本地库）。
- 升级后**首次启动**在第一次同步完成前首页是空的（同步会从后端导入计划）——已知行为。
- `python -m unittest backend.tests.test_api -v` 仍全绿，`backend/` 零改动。

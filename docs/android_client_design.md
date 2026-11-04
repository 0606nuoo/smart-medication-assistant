# 原生 Android 客户端设计

> 记录**已经发生**的事。客户端已从 Flutter 换成原生 Kotlin + Jetpack Compose。
> 旧版设计见 `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` 与
> `2026-10-14-flutter-backend-wiring-design.md`；Flutter 工程归档在 `legacy/flutter-app/`。
>
> 编写日期：2026-11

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
Compose 界面  ──  ViewModel  ──  Repository  ──  ApiClient  ──HTTP──  FastAPI
   (ui/)        (每屏一个)      (data/repo/)   (data/remote/)         (backend/)
                                    │
                                    └── 后端是唯一事实来源，本地不缓存业务数据
```

- **单 module + 按功能分包**。规模不值得多 module，也不想放大 Gradle 配置面。
- **手工 DI**（`di/AppContainer`）。依赖注入点就三四个，手写更少构建期魔法，
  这个容器本身就是"谁依赖谁"的一张完整地图。
- **状态管理**：`ViewModel` + `StateFlow`，界面只读 `UiState`。

### 2.1 分层职责

| 层 | 位置 | 职责 | 不做什么 |
|---|---|---|---|
| 契约 | `data/remote/` | HTTP、信封解包、DTO、失败文案 | 不知道界面的存在 |
| 领域 | `domain/` | 状态枚举、计划/记录模型、时间格式 | 不知道 HTTP 的存在 |
| 仓库 | `data/repo/` | DTO→领域模型的映射 | 不做缓存（后端是唯一事实来源） |
| 状态 | `ui/state/LoadController` | 加载状态机 | 不知道具体是哪个接口 |
| 界面 | `ui/<feature>/` | Screen + ViewModel | 不直接碰 HTTP |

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

`LoadController` 封装三条不变量：

1. **状态同步切换**：`load()` 在发起请求之前就把状态置成 `Loading`，首帧就能转圈。
2. **连点不叠请求**：上一次加载还在飞时，再点重试直接返回。
3. **旧响应不覆盖新数据**：递增的请求序号作令牌，晚返回的旧请求被丢弃。

另有一条**静默刷新**（`reloadSilently`）：页面回到前台时用——不闪加载态，
失败时保留旧内容。正在看的数据比一次网络抖动重要。

## 4. 闹钟与通知

**闹钟是后端数据的本地投影**。计划在什么时候、提醒什么，都由后端说了算，
所以计划一变就得重排，否则"改了时间还按老时间响""删了计划还在响"。

### 4.1 调度

| 场景 | 机制 |
|---|---|
| 每日提醒 | `AlarmManager.setExactAndAllowWhileIdle`，请求码 = planId |
| 稍后提醒 | 同上，请求码 = planId + 100000（与每日提醒错开，两者可共存） |
| 没有精确闹钟权限 | 降级 `setWindow`（15 分钟窗口），设置页明示"提醒可能会延迟一会儿" |
| 响完之后 | 续排明天的同一时刻（计划每天重复） |

调度时机：进程启动、计划新建/修改/删除、页面回到前台、系统重启。

### 4.2 闹钟状态机

排闹钟不能只看"现在几点"，还得知道"**这个计划今天响过没有、排到什么时候**"。
这些记在本地（`SettingsStore` 的 `AlarmState`）：

```
planId → {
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
- 内容用**排闹钟时带上的快照**（跟着 PendingIntent 走），不到点那一刻去问后端：
  到点时网络可能正好不通，而"没收到提醒"是最不能接受的失败。
- 点击通知 → `MainActivity`（`singleTop`）→ 收到 `EXTRA_OPEN_PLAN_ID` → 跳对应提醒页。

### 4.3 开机重建

系统重启后闹钟表是空的。不重建就等于"重启手机后再也不提醒"。
`BootReceiver` 监听 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `TIME_SET` /
`TIMEZONE_CHANGED`，用 `goAsync()` + 协程从后端拉计划重排；拉不到就先不排
（下次打开 App 会再排一次），宁可晚提醒也不要排一堆错闹钟。

### 4.4 权限

| 权限 | 何时要 | 拿不到怎么办 |
|---|---|---|
| `POST_NOTIFICATIONS`（API 33+） | 首次进入 App 时申请 | 设置页可再开；未授权时通知静默跳过 |
| `SCHEDULE_EXACT_ALARM`（API 31+） | 排精确闹钟 | 降级 `setWindow`，设置页引导去系统设置授权 |

## 5. 本地存储

**只存设置**，业务数据一律在后端：

- DataStore（Preferences）：主题模式、稍后提醒分钟数、提醒开关——真正属于设备/用户的偏好。

不做本地业务数据缓存：后端是唯一事实来源，缓存会带来"看到的是旧数据"的问题，
而这个 App 的用户没有能力判断数据新旧。

## 6. 视觉

视觉基线：**完全贴合 Android 17 原生 Material 3**，**不启用动态取色（Monet）**，
深浅两套配色由应用固定给出。

> material3 **1.4.0**（Compose BOM 2026.09.00 锁定的稳定版）里
> `MaterialExpressiveTheme` / `MotionScheme.expressive()` / expressive 圆角
> **全是 `internal`**，公开可用的只有经典的 `MaterialTheme(colorScheme, shapes, typography)`。
> 真正的 Expressive 公开 API 在 material3 **1.5.0-beta02**（beta 版）。
> **定稿决定：不切**（2026-11-04）——服药提醒的核心价值是"到点必响"，不在观感；
> 而 beta 版的 API 还会变，为观感引入构建风险不划算。

### 6.1 视觉定稿结论（2026-11-04，Phase 6）

| 项 | 决定 | 实现 |
|---|---|---|
| 配色 | **M3 基线紫**，不启用 Monet | `lightColorScheme()` / `darkColorScheme()`（无参） |
| 字号 | **M3 默认字阶** + 设置里三档缩放（1.0 / 1.15 / 1.3） | `Typography()` 不覆盖；`LocalDensity` 覆盖 fontScale |
| 材质 | **material3 1.4.0 稳定版** | 不切 beta |
| 状态呈现 | **文字 + 颜色 + 图标** | `ui/components/StatusLabel.kt` |
| 按钮最小高度 | **64dp**（页面级） | `ui/components/BigButtons.kt` |
| 间距 | 4 / 8 / 16 / 24 / 32 一条刻度 | `ui/theme/Dimens.kt` |

### 6.2 状态色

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

颜色的原始值在 `ui/theme/StatusPalette.kt`（纯 Kotlin，不引 Compose），
**对比度由 `StatusContrastTest` 钉住**：作为正文颜色压在 M3 基线的 surface 上时
必须 ≥ 4.5:1（WCAG AA），浅色底与深色底各测一遍。
这条是归档的 Flutter 版有、原生版丢掉的承诺（Flutter 版在 `contrast_test.dart` 里）。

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

## 7. 验收

- `./gradlew :app:testDebugUnitTest` 全绿（MockWebServer 覆盖契约全部失败路径 + 护栏测试）。
- `./gradlew :app:assembleDebug` 出 APK，装到模拟器后对着真实后端逐条走：
  首页 / 记录 / 计划管理 / 确认 / 稍后提醒 / 通知点击 / 重启后闹钟仍在。
- `python -m unittest backend.tests.test_api -v` 仍全绿，`backend/` 零改动。

# Flutter 前端基础脚手架——设计文档

日期：2026-10-11
阶段：环境配置（不涉及业务实现）
作者：brainstorming 流程产出（已经过 builder check）

---

## 1. 意图与 why

`smart-medication-assistant` 项目现有一个 FastAPI + SQLite 后端，但没有移动端。本设计的目的是：

> **在 `app/` 下从零搭一个 Flutter 工程的可联调脚手架，覆盖到 `fvm flutter run` 起来后能看到完整的底部导航、五个页面的占位渲染、Material 3 老年人友好的主题、以及与后端契约一致的数据模型占位数据。**

下一个写业务代码的人打开工程就能直接往 5 个页面里填东西，不再碰任何基础设施。

非目标（**这一轮绝不做**）：

- 不写真实业务逻辑（不调 `POST /records/confirm`、不打 snooze、不拍照、不读通知）
- 不写 Provider 之外的全局 store、不引入 Bloc / Riverpod
- 不写 iOS 目录（`docs/` 通篇针对安卓+老年人，iOS 无需求）
- 不引入代码生成（freezed、retrofit、json_serializable）——直接手写 fromJson，避免首次工程就拖一整套 build_runner
- 不写超出 `flutter test` 默认示例以外的测试用例
- 不写自动调度提醒（`flutter_local_notifications` 等）——提醒页是手动 push 进去的占位，不接系统通知

---

## 2. 目标 / 非目标 / 反目标

### 目标

- ✅ `fvm flutter pub get && fvm flutter run -d <android>` 在 30 秒内进到首页
- ✅ `fvm flutter build apk --debug` 通过
- ✅ `fvm flutter test` 通过（默认 `test/widget_test.dart` 一条 smoke 测试即可）
- ✅ 底部三 tab 切换流畅，每个 tab 渲染出明显的人话占位内容（不是空白 Container）
- ✅ 字号、按钮尺寸、对比度对老年人友好
- ✅ 数据模型与 `docs/api_design.md` 字段一一对应（即便这一轮用 mock）
- ✅ `fvm flutter pub run build_runner build` 不必要——不依赖代码生成

### 非目标（这一轮）

- ❌ 任何与 FastAPI 的真实网络请求（HTTP 客户端层只搭好，不调用）
- ❌ 推送通知 / 本地通知调度
- ❌ 摄像头 / 相册 / 图片选择
- ❌ 路由的 deep link / URL scheme
- ❌ 国际化（默认只走 `Locale('zh', 'CN')`）
- ❌ 暗色主题手写——只配 `ThemeMode.system`，让系统决定
- ❌ Provider 里的 `confirm` / `snooze` 等业务方法（下一轮以 TDD 形式补，**不要**本轮预先放空壳）

### 反目标（绝对不能出现，做出来就算失败）

- ❌ **不能用 Bloc、Riverpod、GetX 等**（与用户已经敲定的"Provider"冲突）
- ❌ **不能在 `lib/main.dart` 顶层直接做 `WidgetsFlutterBinding.ensureInitialized()` 然后跑假业务**——这一轮 `main.dart` 只该有"启动 App"一件事
- ❌ **不能在 `app/` 下同时存在两套项目结构**（旧的 README 占位 + `flutter create` 生成的内容并存但语义不清）
- ❌ **不能加任何 Android 平台专属配置**（不写 `build.gradle.kts` 的 hack、不改 `minSdkVersion` 之外的东西、不自定义签名）
- ❌ **不能跳过 `fvm` 直接调 `flutter`**——所有 shell 命令必须以 `fvm flutter` 开头（用户全局已配 `fvm global stable`）
- ❌ **不能引入需要 build_runner 的包**（freezed、json_serializable、retrofit、build_runner）——本轮手写 fromJson/toJson，构造函数要看得见
- ❌ **不能在 Provider 里为不会被调用的方法预留空壳**（上面非目标已经明示）

---

## 3. 约束

### 来自项目自身

- 仓库已有 `backend/`、`docs/`、`app/`、`ai/` 四个目录，**前端只往 `app/` 下加内容**，不动其它目录
- `app/README.md` 当前只有一行占位文字（"Flutter App 移动端目录，计划使用 Dart 开发。"）——保留这行原文不动，下面追加新内容
- 后端契约以 `docs/api_design.md` 为准；任何字段命名不一致都要回头改前端
- 后端当前开发地址 `http://127.0.0.1:8000`，但**模拟器/真机访问宿主机必须用 `http://10.0.2.2:8000`**——这是 Android emulator 的特殊地址
- 时区：API 所有时间字段格式 `YYYY-MM-DD HH:MM:SS`，东八区
- 用户已全局 `fvm global stable` = Flutter 3.47.6 / Dart 3.13.5

### 来自 AGENTS.md 的关键约束

- 当前仓库**没有** `requirements.txt` / `pyproject.toml`（不影响前端，但记一下心里有数）
- 任何 `import backend.main` 会触发 DB 初始化——这一轮前端工程不会触发，但相关防御意识保留
- 不要在 `app/` 下做无意义的脚手架（按字面意思：除非本设计文档明确说要建，否则不要建空文件）
- **`AGENTS.md` 第 96 行明确"`records.status ∈ {pending, completed, delayed}`"是项目业务事实**。即使 `docs/api_design.md` §3.2 文字里出现 `unconfirmed` 这个名字，Dart 端的 `enum` 与业务判断一律按三态——见 §5.5 的 `MedicationRecordStatus`

### 来自 Flutter / Android 生态

- `flutter create` 默认使用 Android API 21 / targetSdk 34（取决于 Flutter 3.47.6 当前默认），本设计固定**保持默认**，不写 `build.gradle.kts` 里的版本覆盖
- `material_color_utilities`、`intl` 等 Dart 官方包会被 Material 3 自动传入，不需要手动声明
- `dynamic_color`（Material You 取色）需要 Android 12+ (API 31+)，本轮**不引入**，下一轮写业务时再评估

---

## 4. 设计决定（用户已经做出的）

这些是 brainstorming 阶段已经跟用户确认过、写进文档就不再问的事：

### 4.1 包名与项目名

| 项 | 值 | 说明 |
|---|---|---|
| Android 应用名 | `智能服药助手` | 用户在桌面看到的名字 |
| Android 包名（`applicationId`） | `com.smartmedication.assistant` | 用户已选，**避开 `com.example.*`**；通过 `flutter create --project-name assistant --org com.smartmedication` 拼出 |
| Dart 项目名（`pubspec.yaml` 的 `name` + `import` 命名空间） | `smart_medication_assistant` | `flutter create` 之后 `sed` 改 `pubspec.yaml` 的 name 字段；这样 `import 'package:smart_medication_assistant/...'` 与 Android 包名各取所需 |
| org 域（`flutter create --org`） | `com.smartmedication` | 配合上面的包名 |
| `flutter create --project-name` 入参 | `assistant` | **必须用 `assistant`**——见 §5.1 的"包名修正"段；如果误用 `smart_medication_assistant` 会拼出 `applicationId = com.smartmedication.smart_medication_assistant`，与用户敲定的 `com.smartmedication.assistant` 不一致 |

### 4.2 FVM 范围

- 仓库**提交** `.fvmrc`（内容 `"flutter": "3.47.6"`，下面 §5.4 详述）
- 仓库**提交** `.fvm/` 缓存目录——按 `fvm use --force` 生成的 `.fvm/.gitignore` 规则自动取舍
- 所有 shell 命令前 `fvm flutter ...`，**绝不允许裸 `flutter`**

### 4.3 Android 配置

- `minSdkVersion` = **24**（Flutter 3.47 的默认值，由 `flutter.minSdkVersion` 带入）
- `targetSdkVersion` = Flutter 默认
- 不引入 `dynamic_color` 等需要新 API 的包

### 4.4 状态管理

- **Provider**（`provider: ^6.x`）
- 不引入 Bloc / Riverpod / GetX
- `ChangeNotifier` 直接手写，不引入 freezed
- Provider 这一轮**只暴露 `Future<void> load()`** 方法；不写 `confirm` / `snooze` 占位

### 4.5 主题

- Material 3 全程（`useMaterial3: true`）
- 单一种子色 `#006A6A`（沉稳青绿，医疗感）
- 全局各档字号 × 1.5（作用在 `Typography` 的三套几何主题上，**不要**作用在 `Typography.black` 上，详见 §5.2 的注解）
- 所有 `FilledButton` / `OutlinedButton` 的最小尺寸约束到 64×64 dp
- `themeMode: ThemeMode.system`，浅色和深色各自走 `fromSeed` 同种子但 `brightness` 不同

### 4.6 数据源

- 本轮 **mock**
- mock 数据写在 `lib/data/mock/`
- mock 数据**严格遵循 `docs/api_design.md`** 字段命名（含 `plan_id`、`medicine_id`、snake_case 时间戳）
- 下一轮写业务时，把 mock 替换成 `ApiClient` 调用，**页面 widget 不应该大改**——这是分层的目的

### 4.7 导航

- `MaterialApp` + `Navigator 1.0`（`push` / `pop`），**不引入** go_router / auto_route
- 底部 `NavigationBar` 三 tab：`HomePage` / `RecordsPage` / `SettingsPage`
- 两个全屏"任务页"：
  - `ReminderPage(planId)` — 从首页"下一次服药"卡片 push 进去
  - `VerifyImagePage(planId)` — 从提醒页"拍照核对"按钮 push 进去
- 计划设置页（CRUD）放进 `SettingsPage` 里的一个 ListTile 入口，**还不是顶级 tab 的常驻页**

---

## 5. 如何实现的关键点（留给 builder 的）

### 5.1 工程初始化

从仓库根目录：

```bash
# 用 --project-name=assistant 让 --org + project_name 拼出 applicationId = com.smartmedication.assistant
# （如果这里写 --project-name=smart_medication_assistant,会拼出 com.smartmedication.smart_medication_assistant,与 §4.1 不一致）
fvm flutter create \
  --project-name assistant \
  --org com.smartmedication \
  --platforms=android \
  --description "智能服药助手 - Flutter App 前端" \
  app
```

参数解释：

- `--project-name=assistant`：与 `--org` 拼出 `applicationId = com.smartmedication.assistant`
- `--platforms=android`：跳过 iOS / macOS / windows / linux / web 目录（按 §2 反目标）

接下来把 `pubspec.yaml` 的 `name` 重命名为 `smart_medication_assistant`，这样 Dart 端 import 命名空间是 `package:smart_medication_assistant/...`，与 Android 端的 `com.smartmedication.assistant` 各取所需：

```bash
cd app && sed -i 's/^name: assistant$/name: smart_medication_assistant/' pubspec.yaml
```

> flutter create 的硬规则：Dart package 名必须是合法的 Dart identifier（一个词，snake_case），工程目录名可以是带连字符的路径。所以最终结果是——`app/` 目录保持 `smart-medication-assistant`（与仓库根一致），`pubspec.yaml` 里的 Dart 项目名是 `smart_medication_assistant`。

> ⚠️ `flutter create` 在 `app/` 非空时会问"是否继续"——必须回答 `y`。验证：`app/README.md` 第一行仍是原始占位文字（"Flutter App 移动端目录，计划使用 Dart 开发。"）。如果被覆盖就 `git checkout HEAD -- app/README.md` 恢复。

### 5.2 主题

```dart
// lib/theme/app_theme.dart
import 'package:flutter/material.dart';

class AppTheme {
  static const Color seedColor = Color(0xFF006A6A); // 沉稳的青绿,医疗感

  static ThemeData light() {
    final base = ColorScheme.fromSeed(
      seedColor: seedColor,
      brightness: Brightness.light,
    );
    return _build(base);
  }

  static ThemeData dark() {
    final base = ColorScheme.fromSeed(
      seedColor: seedColor,
      brightness: Brightness.dark,
    );
    return _build(base);
  }

  static ThemeData _build(ColorScheme scheme) {
    // 老年友好:全局字号 ×1.5。字号在 Typography 的三套几何主题上,颜色在
    // black/white 上——两者必须分开处理,详见下方注解。
    // 注意: FilledButtonThemeData 里的 textStyle 会**覆盖** textTheme,
    //       所以这里也把 textStyle.fontSize 设为 18,确保按钮文字也变大。
    final typography = Typography.material2021(colorScheme: scheme);
    final scaled = typography.copyWith(
      englishLike: typography.englishLike.apply(fontSizeFactor: 1.5),
      dense: typography.dense.apply(fontSizeFactor: 1.5),
      tall: typography.tall.apply(fontSizeFactor: 1.5),
    );
    return ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      typography: scaled,
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size(64, 64), // 大按钮
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
          textStyle: const TextStyle(fontSize: 18, fontWeight: FontWeight.w600),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          minimumSize: const Size(64, 64),
          textStyle: const TextStyle(fontSize: 18, fontWeight: FontWeight.w600),
        ),
      ),
    );
  }
}
```

> **builder 注解（2026-10-13 修正）**：本节原先写的 `Typography.material2021().black.apply(fontSizeFactor: 1.5)` **跑不起来，也不要照抄**。
>
> 1. **`.black` 上没有字号。** `Typography.black` 取的是 `blackMountainView`（`material/typography.dart:376`），它按设计只带颜色与字体名，每个 `TextStyle` 的 `fontSize` 都是 `null`。而 `TextStyle.apply` 开头就断言 `fontSize != null || (fontSizeFactor == 1.0 && fontSizeDelta == 0.0)`（`painting/text_style.dart:996`），所以对它调 `fontSizeFactor: 1.5` 必定抛断言。
> 2. **字号在三套几何主题上。** `englishLike` / `dense` / `tall` 才有 `fontSize`。三套都要缩放：`geometryThemeFor(ScriptCategory)` 会按 locale 挑一套，中文的 `MaterialLocalizations.scriptCategory` 是 **`dense`**（`flutter_localizations/lib/src/l10n/material_zh.arb`），只缩 `englishLike` 的话中文界面字号不变。
> 3. **绝不要把缩放后的几何写回 `ThemeData.textTheme`。** M3 几何样式是 `inherit: false` 且 `color: null`（`typography.dart:2095` `_M3Typography`）。`ThemeData` 构造时做 `textTheme = defaultTextTheme.merge(textTheme)`，而 `TextStyle.merge` 开头就是 `if (!other.inherit) return other;`（`painting/text_style.dart:1079`）——整份带颜色的样式被直接丢弃，浅色模式下正文渲染成白字白底（对比度约 1.02:1），而这种失效**不会让任何现有测试变红**。所以只传 `typography:`，颜色留在 `typography.black/white` 里。
> 4. **localize 的 merge 不会覆盖已缩放的 textTheme。** `ThemeData.localize` 做的是 `localTextGeometry.merge(baseTheme.textTheme)`（`material/theme_data.dart:1762`），而 `TextTheme.merge` 是逐字段的 `a?.merge(b) ?? b`——base 在每个非空字段上胜出，merge 只填 null。因此只传 `typography: scaled` 时，渲染用的 `Theme.of(context).textTheme` 会逐字段拿到「`typography.black` 的颜色 + 已缩放几何的字号」，两全。
> 5. 副作用：只传 `typography:` 时，裸 `ThemeData.textTheme.<某档>.fontSize` 是 `null`（几何要等 localize 才进来）。**断言字号要么打在 `theme.typography.englishLike.titleLarge!.fontSize` 上，要么穿过真实 `MaterialApp` 断言 `Theme.of(context)`**，后者更可靠。
> 6. 配套在 `FilledButtonThemeData` 显式设大文字，是因为 button 默认从 `textTheme.labelLarge` 继承，而 buttonTheme 自身的 textStyle 优先——所以必须显式写。

### 5.3 目录结构

```
app/
├── .fvm/                              # fvm 版本缓存（提交策略见 §5.4）
├── .fvmrc                             # fvm 锁定（提交，内容见 §5.4）
├── README.md                          # 保留原占位文字 + 下方追加本设计要点
├── pubspec.yaml                       # name: smart_medication_assistant（见 §5.1 修正）
├── android/                           # flutter create 生成
├── lib/
│   ├── main.dart                      # 入口，runApp(SmartMedicationApp())
│   ├── app.dart                       # App shell（MaterialApp + MultiProvider + _RootShell）
│   ├── config/
│   │   └── api_config.dart            # baseUrl 常量（10.0.2.2:8000）
│   ├── theme/
│   │   └── app_theme.dart             # M3 主题（见 §5.2）
│   ├── models/
│   │   ├── medicine.dart              # Medicine + fromJson/toJson（单类，note 可空，见 §5.5.1）
│   │   ├── medication_plan.dart       # MedicationPlan,三档 JSON 都用这一个类,字段全 optional 化（见 §5.5.2）
│   │   ├── medication_record.dart     # MedicationRecord 单类,只含显示字段（见 §5.5.3）+ status 枚举
│   │   ├── today_plan.dart            # GET /plans/today 的 data(见 §5.5.4)
│   │   └── records_group.dart         # GET /records 的 data(见 §5.5.5)
│   ├── data/
│   │   ├── api_client.dart            # 本轮空壳,只有 fetchTodayPlan/fetchRecords 抛 UnimplementedError
│   │   └── mock/
│   │       ├── mock_today_plan.dart   # 静态 const Map<String, dynamic> **剥掉 {success,message,data} 外壳**,只放 data 部分
│   │       └── mock_records.dart      # 同上
│   ├── state/
│   │   ├── today_plan_provider.dart   # ChangeNotifier,只暴露 load()
│   │   └── records_provider.dart      # ChangeNotifier,只暴露 load()
│   └── pages/
│       ├── home_page.dart             # tab 1 - 首页
│       ├── records_page.dart          # tab 2 - 记录
│       ├── settings_page.dart         # tab 3 - 设置
│       ├── reminder_page.dart         # push - 服药提醒
│       ├── verify_image_page.dart     # push - 拍照核对
│       └── plan_form_page.dart        # push - 计划新建/编辑
├── test/
│   └── widget_test.dart               # 默认测试,改成 smoke 测试
```

**`_RootShell` 用 `IndexedStack` 而不是 `Scaffold.body` 直接索引**——这样三个 tab 的 widget 树都常驻，切换 tab 时 state 不丢失，与 docs/page_design.md "页面层级尽量少" 仍然兼容。详见 §5.8。

### 5.4 FVM 配置文件

在 `app/` 下生成后：

```bash
cd app && fvm use 3.47.6 --force
```

会生成 `app/.fvmrc`（内容 `{"flutter": "3.47.6"}`）和 `app/.fvm/` 目录。

`.fvm/flutter_sdk` **不入库**。它是指向本机绝对路径（如 `/home/<user>/fvm/versions/3.47.6`）的 symlink，提交后其他人的 clone 得到的是一个悬空链接；fvm 的默认推荐里包含它，前提是每台机器都装在同一路径，那不是可移植的条件。真正入库的是 `.fvmrc`（`{"flutter": "3.47.6"}`），`fvm use` 会在本机重新生成 symlink。`.fvm/version` 与 `.fvm/release` 保留入库；`versions/` 缓存和 `fvm_config.json` 本机私有状态忽略。规则写在 `app/.gitignore`（**仓库根的 `.gitignore` 不加 fvm 规则**——根目录那个文件同时管着后端 Python 侧，混进 Flutter 专属规则只会让两边都更难读）。

### 5.5 数据模型（与 `docs/api_design.md` 字段一一对应）

**通用约定**：

- 字段命名严格 snake_case→camelCase 翻译（`medicine_id` → `medicineId`、`next_plan` → `nextPlan`）
- `fromJson` 全部用 `as Type` 强转 + `String?` / `int?` 容错；这一轮所有字段都按 `docs/api_design.md` 的样例字段填，**没有的字段就传 null**，Parser 不会因为缺字段崩溃
- `toJson` 跳过 null（`if (field != null) 'field': field`），避免发出无意义的 `null`

#### 5.5.1 Medicine（单类）

```dart
// lib/models/medicine.dart
class Medicine {
  final int medicineId;
  final String name;
  final int count;
  final String? note;  // §3.2 完整 Medicine 有 note;§4.1 next_plan.medicines[] 样例无 note;
                       // 这一轮不拆双类,note 用 String? 容纳两种 JSON。

  const Medicine({
    required this.medicineId,
    required this.name,
    required this.count,
    this.note,
  });

  factory Medicine.fromJson(Map<String, dynamic> json) => Medicine(
        medicineId: json['medicine_id'] as int,
        name: json['name'] as String,
        count: json['count'] as int,
        note: json['note'] as String?,
      );

  Map<String, dynamic> toJson() => {
        'medicine_id': medicineId,
        'name': name,
        'count': count,
        if (note != null) 'note': note,
      };
}
```

#### 5.5.2 MedicationPlan（单类，三档 JSON 兼容）

`GET /plans` 返回 `[{plan_id, title, time}]`；
`GET /plans/{id}` 返回 `{plan_id, title, time, medicines[]}`；
`GET /plans/today.next_plan` 返回 `{plan_id, title, time, medicines[] no note, status}`。

> builder 决定：**只用一个 `MedicationPlan` 类，所有字段 `optional`**；三个接口在 parser 时各填各有的字段，未填字段保持 null。这一轮 HomePage 渲染 `nextPlan` 时如果 `medicines == null` 就退化显示"暂无药物"。

```dart
// lib/models/medication_plan.dart
import 'medicine.dart';

class MedicationPlan {
  final int planId;
  final String title;
  final String time;          // API: "20:00",HH:mm
  final List<Medicine>? medicines;  // null if /plans 接口返回的精简版
  final MedicationPlanStatus? status; // null if /plans/{id} 接口(无 status 字段)
  // 下一轮写业务,如果 POST 请求体需要,可补回 Medicine 列表。

  const MedicationPlan({
    required this.planId,
    required this.title,
    required this.time,
    this.medicines,
    this.status,
  });

  factory MedicationPlan.fromJson(Map<String, dynamic> json) => MedicationPlan(
        planId: json['plan_id'] as int,
        title: json['title'] as String,
        time: json['time'] as String,
        medicines: (json['medicines'] as List<dynamic>?)
            ?.map((e) => Medicine.fromJson(e as Map<String, dynamic>))
            .toList(),
        status: json['status'] == null
            ? null"
            : MedicationPlanStatus.fromString(json['status'] as String),
      );

  Map<String, dynamic> toJson() => {
        'plan_id': planId,
        'title': title,
        'time': time,
        if (medicines != null) 'medicines': medicines!.map((m) => m.toJson()).toList(),
        if (status != null) 'status': status!.name,
      };
}

enum MedicationPlanStatus {
  pending,
  completed,
  delayed,
  unconfirmed; // 文档出现但业务三态不出现,parser 容错用,UI 不展示

  static MedicationPlanStatus fromString(String s) =>
      MedicationPlanStatus.values.firstWhere(
        (e) => e.name == s,
        orElse: () => MedicationPlanStatus.pending,
      );
}
```

> **状态枚举说明**：AGENTS.md 把 "三态" 列为业务事实。本 enum **包含 4 个 case 是为了 `fromString` 不会因后端返回 `unconfirmed` 而崩**；但 `HomePage`、`RecordsPage`、`ReminderPage` 的所有判断、匹配、过滤**只看三态**——`unconfirmed` 显示成 `pending` 的样子（含 "未确认" 文案）。等业务轮真遇到 `unconfirmed` 再决定是否拆。

#### 5.5.3 MedicationRecord（单类，只含显示字段）

`GET /records` 返回 `[{time, title, status}]`（无 `record_id` / `plan_id` / `scheduled_time` / `confirm_time`）。本轮只做显示版。下一轮写业务需要按 `record_id` 确认/查询时再扩字段。

```dart
// lib/models/medication_record.dart
import 'medication_plan.dart' show MedicationPlanStatus;

class MedicationRecord {
  final String time;          // "20:00"
  final String? title;        // 快照,删除 plan 后可能为 null
  final MedicationRecordStatus status;

  const MedicationRecord({
    required this.time,
    required this.status,
    this.title,
  });

  factory MedicationRecord.fromJson(Map<String, dynamic> json) => MedicationRecord(
        time: json['time'] as String,
        title: json['title'] as String?,
        status: MedicationRecordStatus.fromString(json['status'] as String),
      );

  Map<String, dynamic> toJson() => {
        'time': time,
        if (title != null) 'title': title,
        'status': status.name,
      };
}

enum MedicationRecordStatus {
  pending,
  completed,
  delayed;
  // 不含 unconfirmed —— 见 §3 与 §5.5.2 说明;UI 只接受这三个值。
  // 如果 parser 拿到 'unconfirmed' 字符串(后端错误或老数据),fallback 到 pending。

  static MedicationRecordStatus fromString(String s) {
    for (final v in values) {
      if (v.name == s) return v;
    }
    return MedicationRecordStatus.pending; // 兜底:unknown/unconfirmed → pending
  }
}
```

> **三态枚举说明**：与 §5.5.2 不同，本 enum 严格三态（不含 `unconfirmed`）。`fromString` 对未知字符串兜底到 `pending`。这是 AGENTS.md 三态业务事实的直接体现。

#### 5.5.4 TodayPlan

```dart
// lib/models/today_plan.dart
import 'medication_plan.dart';

class TodayPlan {
  final String date;          // "2026-09-28"
  final MedicationPlan? nextPlan;  // 可能是 null(今天没计划)
  final List<TodayStatusEntry> plans;  // 今日所有计划的精简状态

  const TodayPlan({
    required this.date,
    required this.nextPlan,
    required this.plans,
  });

  factory TodayPlan.fromJson(Map<String, dynamic> json) => TodayPlan(
        date: json['date'] as String,
        nextPlan: json['next_plan'] == null
            ? null
            : MedicationPlan.fromJson(json['next_plan'] as Map<String, dynamic>),
        plans: (json['plans'] as List<dynamic>)
            .map((e) => TodayStatusEntry.fromJson(e as Map<String, dynamic>))
            .toList(),
      );
}

class TodayStatusEntry {
  final int planId;
  final String time;          // "08:00"
  final MedicationPlanStatus status; // completed / pending / delayed

  const TodayStatusEntry({
    required this.planId,
    required this.time,
    required this.status,
  });

  factory TodayStatusEntry.fromJson(Map<String, dynamic> json) => TodayStatusEntry(
        planId: json['plan_id'] as int,
        time: json['time'] as String,
        status: MedicationPlanStatus.fromString(json['status'] as String),
      );
}
```

#### 5.5.5 RecordsGroup

```dart
// lib/models/records_group.dart
import 'medication_record.dart';

class RecordsGroup {
  final String date;          // "2026-09-28"
  final List<MedicationRecord> records;

  const RecordsGroup({required this.date, required this.records});

  factory RecordsGroup.fromJson(Map<String, dynamic> json) => RecordsGroup(
        date: json['date'] as String,
        records: (json['records'] as List<dynamic>)
            .map((e) => MedicationRecord.fromJson(e as Map<String, dynamic>))
            .toList(),
      );
}
```

> Provider 层喂给模型的是**只剥掉 `{success, message, data}` 外壳后的 `data` 字段**。所以 mock 阶段 Provider 手里直接持有 `TodayPlan` / `List<RecordsGroup>`，模型层看不到外层包装。下一轮接入真实 HTTP 时，Presenter/Provider 解析外层、抛异常、剥 `data` 都是同一处改动。

### 5.6 Page 占位的最小要求

每个页面**必须**渲染出看得出语义的占位内容（不是空 Container）：

- **`HomePage`** —— 顶部 "智能服药助手" title（大字号）；中部"下一次服药"卡片（`TodayPlan.nextPlan` 非空时显示标题/时间/药物列表，否则"今日无服药计划"提示）；底部"今日状态"列表（按 `TodayPlan.plans` 渲染，每行：左侧时间 + 右侧状态文字 + icon）
- **`RecordsPage`** —— `RecordsProvider` 持有 `List<RecordsGroup>`，按日期分组渲染；每组先大标题"YYYY-MM-DD"，下面渲染该组 records（每行：时间 + 标题 + 状态）
- **`SettingsPage`** —— `ListView` 三个 ListTile：
  - 服药计划（点击 push `PlanFormPage`，这一轮只显示一个 SnackBar「功能下一轮接入」也行；放个空 Form）
  - 主题（subtitle: "跟随系统" `disabled` 状态）
  - 关于（subtitle: "v0.1.0"）
- **`ReminderPage(planId)`** —— 顶部"现在是 20:00"（用 provider 里的 today plan nextPlan?.time，否则回退 mock 兜底）；中部"请准备药物" + medicines 列表；底部三个 `FilledButton`：**已服用**（SnackBar "已记录" 后 pop）、**10 分钟后提醒**（SnackBar + pop）、**拍照核对**（push `VerifyImagePage`）
- **`VerifyImagePage(planId)`** —— 大字 "药片核对" 标题 + 灰色文字 "相机预览区域（功能后续接入）" + "拍照" 按钮（disabled）、"返回" `TextButton`
- **`PlanFormPage(planId?)`** —— 单 `Form` 内 TextField: 标题 / 时间 / 药物列表（用 `+` 按钮加 row、每行: 名称 / 数量 / 备注）；底部"保存"按钮弹 SnackBar "已保存（mock）"

**所有 `FilledButton` / `OutlinedButton`** 走主题默认 64×64 —— 不用在 page 里覆盖。

### 5.7 依赖（`pubspec.yaml`）

```yaml
dependencies:
  flutter:
    sdk: flutter
  cupertino_icons: ^1.0.8
  http: ^1.2.0
  provider: ^6.1.2
  intl: ^0.19.0

dev_dependencies:
  flutter_test:
    sdk: flutter
  flutter_lints: ^4.0.0
```

**本轮 `intl` 仅用于 mock 字符串 `"20:00"` 的格式化显示（比如在 `HomePage` 把 `nextPlan.time` 配 `DateFormat('HH:mm').format(...)`）；后端时间戳字符串解析（`"2026-09-28 20:00:00"` → `DateTime`）等真正用 `DateFormat.parseStrict` 的功能下一轮写业务再写**。

**`intl` 的中文 locale**：本轮不使用（不调 `DateFormat.yMd('zh')`），所以 `initializeDateFormatting` 这一轮**不需要**。

不要的依赖（**绝不能加**）：freezed、json_serializable、retrofit、bloc、riverpod、get、go_router、dynamic_color、flutter_local_notifications、image_picker、camera、build_runner。

### 5.8 main.dart / app.dart 模板

```dart
// lib/main.dart
import 'package:flutter/material.dart';
import 'app.dart';

void main() {
  runApp(const SmartMedicationApp());
}
```

```dart
// lib/app.dart
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import 'theme/app_theme.dart';
import 'pages/home_page.dart';
import 'pages/records_page.dart';
import 'pages/settings_page.dart';
import 'state/today_plan_provider.dart';
import 'state/records_provider.dart';

class SmartMedicationApp extends StatelessWidget {
  const SmartMedicationApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MultiProvider(
      providers: [
        ChangeNotifierProvider(create: (_) => TodayPlanProvider()..load()),
        ChangeNotifierProvider(create: (_) => RecordsProvider()..load()),
      ],
      child: MaterialApp(
        title: '智能服药助手',
        debugShowCheckedModeBanner: false,
        theme: AppTheme.light(),
        darkTheme: AppTheme.dark(),
        themeMode: ThemeMode.system,
        locale: const Locale('zh', 'CN'),
        supportedLocales: const [Locale('zh', 'CN')],
        home: const _RootShell(),
      ),
    );
  }
}

class _RootShell extends StatefulWidget {
  const _RootShell();
  @override
  State<_RootShell> createState() => _RootShellState();
}

class _RootShellState extends State<_RootShell> {
  int _index = 0;
  static const _pages = <Widget>[HomePage(), RecordsPage(), SettingsPage()];

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      // IndexedStack 保持三个 tab 的 state,避免切换 tab 把子树重建
      body: IndexedStack(index: _index, children: _pages),
      bottomNavigationBar: NavigationBar(
        selectedIndex: _index,
        onDestinationSelected: (i) => setState(() => _index = i),
        destinations: const [
          NavigationDestination(
            icon: Icon(Icons.home_outlined),
            selectedIcon: Icon(Icons.home),
            label: '首页',
          ),
          NavigationDestination(
            icon: Icon(Icons.history_outlined),
            selectedIcon: Icon(Icons.history),
            label: '记录',
          ),
          NavigationDestination(
            icon: Icon(Icons.settings_outlined),
            selectedIcon: Icon(Icons.settings),
            label: '设置',
          ),
        ],
      ),
    );
  }
}
```

**push 全屏页的规范**：

```dart
// 在 HomePage / ReminderPage / SettingsPage 内:
Navigator.of(context).push(
  MaterialPageRoute(builder: (_) => const ReminderPage(planId: 3)),
);
```

不用命名路由（dynamic link 是后续轮的事）。

### 5.9 Provider（只 load）

```dart
// lib/state/today_plan_provider.dart
import 'package:flutter/foundation.dart';
import '../data/mock/mock_today_plan.dart';
import '../models/today_plan.dart';

class TodayPlanProvider extends ChangeNotifier {
  TodayPlan? _today;
  bool _loading = false;
  Object? _error;

  TodayPlan? get today => _today;
  bool get loading => _loading;
  Object? get error => _error;

  Future<void> load() async {
    _loading = true;
    _error = null;
    notifyListeners();
    try {
      // mock 阶段没有真正的 await;留 Future<void> 接口是为下一轮真实 IO 做铺垫。
      await Future<void>.delayed(const Duration(milliseconds: 100));
      _today = TodayPlan.fromJson(mockTodayPlanJson);
    } catch (e) {
      _error = e;
    } finally {
      _loading = false;
      notifyListeners();
    }
  }
}
```

`mock` 是 const Map（**剥掉 `{success,message,data}` 外壳，只放 `data` 部分**）：

```dart
// lib/data/mock/mock_today_plan.dart
const Map<String, dynamic> mockTodayPlanJson = {
  'date': '2026-10-11',
  'next_plan': {
    'plan_id': 3,
    'title': '晚间服药',
    'time': '20:00',
    'status': 'pending',
    'medicines': [
      {'medicine_id': 1, 'name': 'A类药物', 'count': 1},
      {'medicine_id': 2, 'name': 'B类药物', 'count': 2},
    ],
  },
  'plans': [
    {'plan_id': 1, 'time': '08:00', 'status': 'completed'},
    {'plan_id': 2, 'time': '13:00', 'status': 'completed'},
    {'plan_id': 3, 'time': '20:00', 'status': 'pending'},
  ],
};
```

`RecordsProvider` / `mock_records.dart` 同结构，不重复列。

### 5.10 API 客户端（本轮空壳）

```dart
// lib/data/api_client.dart
import '../config/api_config.dart';
import '../models/today_plan.dart';
import '../models/records_group.dart';

class ApiClient {
  Future<TodayPlan> fetchTodayPlan() async {
    throw UnimplementedError('本轮先走 mock,真实 HTTP 留给写业务时接入');
  }

  Future<List<RecordsGroup>> fetchRecords() async {
    throw UnimplementedError('同上');
  }
}
```

**禁止**这一轮添加 `createPlan` / `confirmRecord` / `snoozeRecord` 等占位方法——理由是非目标 §2 已经写明。下轮以 TDD 方式补。

### 5.11 `app/README.md` 更新策略

**保留**第一行占位文字"Flutter App 移动端目录，计划使用 Dart 开发。"原样不动；**在文件末尾追加**：

```markdown

## 第一版基础脚手架（2026-10-11）

详见仓库根 `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` 的副本。

- Flutter 版本：3.47.6（fvm 锁定，提交在 `.fvmrc`）
- 目标平台：仅 Android（minSdk 24）
- 包名：`com.smartmedication.assistant`
- 状态管理：Provider
- 主题：Material 3，老年人优化（系统字号 ×1.5，按钮 64×64 dp）

### 开发命令
所有命令以 `fvm flutter` 开头：

\`\`\`bash
# 安装依赖
fvm flutter pub get

# 运行（需连接 Android 设备/模拟器）
fvm flutter run

# 构建 debug apk
fvm flutter build apk --debug

# 测试
fvm flutter test
\`\`\`

### 当前状态
本轮只交付脚手架。5 个页面都有占位实现，**未对接真实后端**。下一轮以 TDD 方式接入业务。
```

---

## 6. 留给 builder 的开放点（自己定）

下列决定**不需要打扰用户**，builder 自行做出并在 PR 描述里说明：

1. **种子色具体值**：§4.5 / §5.2 给了 `0xFF006A6A`，builder 可微调 ±10 个色阶
2. **mock 计划数量**：建议 3 个：早间 / 午间 / 晚间；日期用相对今天
3. **`pubspec.yaml` 中版本约束**：上界卡到下一个 major（已在 §5.7 给出）
4. **`test/widget_test.dart` smoke 测试**：验证 `SmartMedicationApp` 能 `pumpWidget` 起来不报错。**实现细节**：因为顶层有 `MultiProvider`，测试要么 `pumpWidget(const SmartMedicationApp())` 直接跑（mock 阶段 Provider 不抛），要么用 `MaterialApp` 直接包一个简单 Widget
5. **是否给 `_RootShell` 之外的 page 共用 `BottomBar` 抽象**：本轮三个 tab 已经够用，没必要抽象；评审时被问就解释"等下次有新结构再说"
6. **`SettingsPage` 主题/关于 ListTile 是否放 disabled 状态**：可以放，靠 `onTap: null`

---

## 7. 验收清单

(builder 完成后人工勾选)

- [ ] `cd app && fvm flutter pub get` 无 warning
- [ ] `cd app && fvm flutter analyze` 0 error（warning 可留）
- [ ] `cd app && fvm flutter test` 全绿
- [x] `cd app && fvm flutter build apk --debug` 产出 APK —— 2026-10-14 实测跑通，`aapt2 dump badging` 核验 `applicationId=com.smartmedication.assistant`、`application-label=智能服药助手`、`minSdkVersion=24`、`targetSdkVersion=36`。`--release` 亦跑通（AOT + 图标 tree-shaking 生效）。
- [ ] `app/.fvmrc` 内容是 `{"flutter": "3.47.6"}`
- [ ] `app/.fvmrc` 与 `app/.fvm/version`、`app/.fvm/release` 已入库，`flutter_sdk` symlink **未**入库（见 §5.4）
- [ ] `app/pubspec.yaml` 包含 `http`、`provider`、`intl`，**不含** §5.7 黑名单中的任何包
- [ ] `app/lib/` 下的目录结构与 §5.3 一致
- [ ] `app/pubspec.yaml` 的 `name` 字段是 `smart_medication_assistant`（不是 `assistant`）
- [ ] `app/README.md` 顶部原占位文字未被改动（"Flutter App 移动端目录，计划使用 Dart 开发。"）
- [ ] 5 个页面（HomePage / RecordsPage / SettingsPage / ReminderPage / VerifyImagePage）都有"看得出语义"的占位渲染
- [ ] PlanFormPage 在 SettingsPage 入口可见（ListTile "服药计划"）
- [ ] 不存在 `bloc` / `riverpod` / `freezed` / `json_serializable` 等本轮不应引入的依赖或代码
- [ ] `android/app/build.gradle.kts`（或 `.gradle`）的 `applicationId` 为 `com.smartmedication.assistant`
- [ ] 主题里所有 `FilledButton` / `OutlinedButton` 的 minimumSize 是 64×64
- [ ] 主题里 textTheme 应用了 `apply(fontSizeFactor: 1.5)`
- [ ] `TodayPlanProvider` / `RecordsProvider` 都只暴露 `Future<void> load()`，没有 `confirm` / `snooze` / 其他业务方法
- [ ] `MedicationRecordStatus` enum 严格三态（pending / completed / delayed）
- [ ] `MedicationPlanStatus` enum 包含 4 个 case（pending / completed / delayed / unconfirmed），后端返回 unknown 兜底到 pending；UI 不渲染 unconfirmed 作为单独标签
- [ ] mock 数据剥掉 `{success, message, data}` 外壳，Provider 直接 parse `data` 字段

---

## 8. 与已有文档的关系

- `docs/api_design.md`：字段命名不一致以该文档为准；mock 数据严格 follow 它。**注意**：本文档中 `MedicationPlanStatus` enum 包含 4 case 是为了 parser 兼容，业务按三态——这是处理 `AGENTS.md` 与 `api_design.md` 文字差异的方式；如果后端实际上从不返回 `unconfirmed`，未来可去掉该 case
- `docs/page_design.md`：第 7 节的"底部三 tab 首页/记录/设置"已在 §4.7 落地；首页草图（图 2.2）的"下一次服药 + 今日状态"两块卡片在 `HomePage` 占位里出现
- `docs/requirements.md` 第 6 节三大主页面：HomePage、ReminderPage、RecordsPage 都对应到位
- `AGENTS.md`：本轮不会触发 "import 时初始化 DB" 等后端坑；命令前缀 `fvm flutter` 是新约束；三态业务规则写进 `MedicationRecordStatus` enum，**不动 AGENTS.md 文字**

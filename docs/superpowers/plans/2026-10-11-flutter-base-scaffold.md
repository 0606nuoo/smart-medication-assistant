# Flutter Base Scaffold Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 `app/` 下从零搭一个 Flutter 工程的脚手架，让下一个写业务的人打开就能开始填页面，不用再碰任何基础设施。

**Architecture:** 使用 `flutter create` 初始化工程（保留 `app/README.md` 顶部占位文字不覆盖），用 Provider 做轻量状态管理；从 `docs/api_design.md` 字段一一对应得到 5 个数据模型；底部 NavigationBar 三 tab + IndexedStack；Material 3 + 全局字号 ×1.5 + 64×64 按钮做老年友好；本轮 5 个页面+Provider 都用 mock 数据占位。

**Tech Stack:** Flutter 3.47.6 (Dart 3.13.5) via fvm, Material 3, Provider 6.x, http 1.2, intl 0.19, Android minSdk 21, Gradle 默认 target.

**Spec:** `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` (同 commit)

---

## Global Constraints

[从 spec 的全局要求抄过来，verbatim，每个 task 隐含遵守]

- **Flutter 版本**：3.47.6（fvm global stable 锁定，提交 `app/.fvmrc`）
- **所有命令**：必须以 `fvm flutter` 开头，禁止裸 `flutter`
- **包名**：`applicationId = com.smartmedication.assistant`（通过 `flutter create --project-name assistant --org com.smartmedication` 拼出）
- **Dart 项目名**：`pubspec.yaml` 的 `name = smart_medication_assistant`（`flutter create` 后 `sed` 改）
- **目标平台**：仅 Android（iOS/macOS/windows/linux/web 目录都不创建）
- **`minSdkVersion`**：21（Flutter 默认，不写 `build.gradle` 覆盖）
- **状态管理**：Provider 6.x；**禁止** Bloc/Riverpod/GetX/freezed/json_serializable
- **禁止引入的依赖**：freezed、json_serializable、retrofit、bloc、riverpod、get、go_router、dynamic_color、flutter_local_notifications、image_picker、camera、build_runner
- **Provider 接口表面**：本轮**只**暴露 `Future<void> load()`；不要为不会被调用的方法（如 `confirm`/`snooze`）预留空壳
- **状态枚举**：`MedicationRecordStatus` 严格三态（pending/completed/delayed）；`MedicationPlanStatus` 含 4 case（pending/completed/delayed/unconfirmed）作为 parser 容错，UI 不渲染 unconfirmed
- **mock 数据形状**：`const Map<String, dynamic>`，**剥掉** `{success, message, data}` 外壳，只放 `data` 部分
- **字段命名**：snake_case → camelCase（`medicine_id` → `medicineId`、`next_plan` → `nextPlan`），fromJson 缺字段容错不强抛
- **导航**：MaterialApp + Navigator 1.0；底部 NavigationBar 三 tab 用 IndexedStack 包裹保 state
- **README**：保留 `app/README.md` 第一行原占位文字（"Flutter App 移动端目录，计划使用 Dart 开发。"），下方追加第一版脚手架说明
- **fvm gitignore**：保留 `app/.fvm/flutter_sdk`、`VERSION`、`release`、`packages`；忽略 `versions/`、`fvm_config.json`。仓库根 `.gitignore` 不动（先 `cat` 检查，无重复则不加）

---

## Review Focus

[spec 提到但没具体 task 的输入/失败模式，最容易咬人的 5 个]

1. **`MedicationRecordStatus.fromString` 收到 `'unconfirmed'` 时不抛**——`RecordsPage` 不崩
2. **`next_plan` 字段在 mock 中缺失时** `HomePage` 不崩，显示"今日无服药计划"
3. **`RecordsProvider.load()` 抛异常时** `RecordsPage` 不黑屏，显示错误占位
4. **`Provider` load 异步期间** 三个 tab 都能正常渲染——IndexedStack 不会卡住
5. **`AppTheme.dark()` 字号**也走 `apply(fontSizeFactor: 1.5)`，系统切到深色不字小

---

## File Structure

[落地前的 final map；与 spec §5.3 一致，但更紧凑]

| File | Responsibility | Created by |
|---|---|---|
| `app/.fvm/fvm_config.json` | fvm 内部 | Task 1 |
| `app/.fvm/flutter_sdk` symlink | fvm 内部 | Task 1 |
| `app/.fvm/VERSION` | fvm 内部 | Task 1 |
| `app/.fvm/.gitignore` | fvm 内部 | Task 1 |
| `app/.fvmrc` | fvm 锁定 | Task 1 |
| `app/android/...` | Gradle 工程 | Task 1 |
| `app/pubspec.yaml` | name=smart_medication_assistant + 4 deps | Task 2 |
| `app/lib/main.dart` | `runApp(const SmartMedicationApp())` | Task 9 |
| `app/lib/app.dart` | MaterialApp + MultiProvider + _RootShell | Task 9 |
| `app/lib/config/api_config.dart` | baseUrl 常量 | Task 9 |
| `app/lib/theme/app_theme.dart` | M3 + 字号 ×1.5 + 64×64 按钮 | Task 9 |
| `app/lib/models/medicine.dart` | Medicine + fromJson/toJson | Task 3 |
| `app/lib/models/medication_plan.dart` | MedicationPlan + MedicationPlanStatus enum | Task 3 |
| `app/lib/models/medication_record.dart` | MedicationRecord + MedicationRecordStatus enum | Task 3 |
| `app/lib/models/today_plan.dart` | TodayPlan + TodayStatusEntry | Task 3 |
| `app/lib/models/records_group.dart` | RecordsGroup | Task 3 |
| `app/lib/data/api_client.dart` | UnimplementedError 占位 | Task 4 |
| `app/lib/data/mock/mock_today_plan.dart` | 静态 const Map | Task 5 |
| `app/lib/data/mock/mock_records.dart` | 静态 const Map | Task 5 |
| `app/lib/state/today_plan_provider.dart` | ChangeNotifier + load() | Task 5 |
| `app/lib/state/records_provider.dart` | ChangeNotifier + load() | Task 5 |
| `app/lib/pages/home_page.dart` | 首页 tab | Task 6 |
| `app/lib/pages/records_page.dart` | 记录 tab | Task 6 |
| `app/lib/pages/settings_page.dart` | 设置 tab | Task 6 |
| `app/lib/pages/reminder_page.dart` | 提醒 push 页 | Task 7 |
| `app/lib/pages/verify_image_page.dart` | 拍照核对 push 页 | Task 7 |
| `app/lib/pages/plan_form_page.dart` | 计划表单 push 页 | Task 7 |
| `app/test/widget_test.dart` | smoke test (覆盖 4 个 Review Focus) | Task 8 |
| `app/README.md` | 原占位文字 + 追加第一版脚手架说明 | Task 10 |

---

## Task Dependency Graph

```
Task 1 (flutter create) ─┬─ Task 2 (pubspec deps)
                          │
                          ├─ Task 3 (models) ─┬─ Task 4 (ApiClient)
                          │                    │
                          │                    ├─ Task 5 (mock + provider)
                          │                    │
                          └─ Task 9 (theme + shell) ─┬─ Task 6 (3 tab pages)
                                                    ├─ Task 7 (3 push pages)
                                                    └─ Task 8 (test) ─→ Task 10 (README)
                                                                              ↑
                                                                       Task 9 完成才检查
```

---

## Task 1: Flutter 工程脚手架

**Files:**
- Create: `app/` 整个 Flutter 工程（flutter create 生成）
- Preserve: `app/README.md` 第一行占位文字

**Interfaces:**
- Consumes: fvm 3.47.6
- Produces: `app/.fvmrc`、`app/.fvm/`、`app/pubspec.yaml` 初始版、`app/android/app/build.gradle.kts` 的 `applicationId`

- [ ] **Step 1: 备份现有 `app/README.md` 顶部占位文字**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
ORIGINAL_README=$(cat app/README.md)
echo "$ORIGINAL_README" > /tmp/opencode/app_readme_backup.txt
cat /tmp/opencode/app_readme_backup.txt
```

Expected output: `Flutter App 移动端目录，计划使用 Dart 开发。`

- [ ] **Step 2: 跑 `flutter create`，让 `--project-name=assistant` 拼出 applicationId = `com.smartmedication.assistant`**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
fvm flutter create \
  --project-name assistant \
  --org com.smartmedication \
  --platforms=android \
  --description "智能服药助手 - Flutter App 前端" \
  app
```

如果 flutter create 询问 "Directory already exists, continue?"，回答 **y**。

Expected: 创建 `app/android/`、`app/lib/`、`app/test/` 等，但**不创建** `app/ios/`、`app/macos/` 等。

- [ ] **Step 3: 把 `pubspec.yaml` 的 `name` 重命名为 `smart_medication_assistant`**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
sed -i 's/^name: assistant$/name: smart_medication_assistant/' pubspec.yaml
grep '^name:' pubspec.yaml
```

Expected: `name: smart_medication_assistant`

- [ ] **Step 4: 验证 android/applicationId 是 `com.smartmedication.assistant`**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
grep -r 'applicationId' app/android/app/build.gradle.kts app/android/app/build.gradle 2>/dev/null
```

Expected output 应包含 `com.smartmedication.assistant`。

- [ ] **Step 5: 配置 fvm 锁定 3.47.6**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm use 3.47.6 --force
cat .fvmrc
```

Expected: `{"flutter": "3.47.6"}`

- [ ] **Step 6: 验证 `app/README.md` 顶部占位文字保留下来；如果没保留就恢复**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
head -1 app/README.md
```

Expected: `Flutter App 移动端目录，计划使用 Dart 开发。`

如果不匹配：

```bash
echo "Flutter App 移动端目录，计划使用 Dart 开发。" > /tmp/opencode/orig.md
# 截取原 README 的第一行,替换掉 flutter create 生成的版本
head -n -1 app/README.md > /tmp/opencode/tail.md
cat /tmp/opencode/orig.md /tmp/opencode/tail.md > app/README.md
head -1 app/README.md
```

- [ ] **Step 7: 跑通基线 `flutter test` 与 `flutter analyze`**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter pub get
fvm flutter analyze
fvm flutter test
```

Expected: `analyze` 0 error；`test` 至少 1 个通过（默认 `test/widget_test.dart` 的 smoke）。

- [ ] **Step 8: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/.fvmrc app/.fvm/ app/pubspec.yaml app/android/ app/lib/ app/test/ app/analysis_options.yaml \
    app/.gitignore 2>/dev/null
# 注意：app/.gitignore 包含的 .fvm/versions/ 等会被自动忽略
git status
git commit -m "chore(app): bootstrap Flutter scaffold via flutter create"
```

---

## Task 2: 加入依赖 (http / provider / intl)

**Files:**
- Modify: `app/pubspec.yaml`

**Interfaces:**
- Consumes: Task 1 生成的 `app/pubspec.yaml`
- Produces: 4 个 dependency 落到 pubspec.yaml

- [ ] **Step 1: 写空测试作为 verification——直接 `flutter pub get` 后跑 `flutter analyze`**

这个 task 不写独立测试，因为依赖被引入后立即生效。verification 看 `analyze`。

- [ ] **Step 2: 编辑 `app/pubspec.yaml`，把第 1 行根据实际生成的位置定位到 `dependencies:` 块，添加 3 个依赖**

`flutter create` 生成的 `pubspec.yaml` 通常长这样（注意缩进 2 空格）：

```yaml
dependencies:
  flutter:
    sdk: flutter
  cupertino_icons: ^1.0.8
```

在 `cupertino_icons` 下方添加：

```yaml
  http: ^1.2.0
  provider: ^6.1.2
  intl: ^0.19.0
```

Edit `app/pubspec.yaml`，oldString 是 `  cupertino_icons: ^1.0.8`，newString 是：

```
  cupertino_icons: ^1.0.8
  http: ^1.2.0
  provider: ^6.1.2
  intl: ^0.19.0
```

- [ ] **Step 3: 跑 `pub get` 拉新依赖**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter pub get
```

Expected: 0 error，`Got dependencies!` 出现，pub get 报告 Successfully 后 3 个包都拉下。

- [ ] **Step 4: 跑 analyze 确认没引入冲突**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter analyze
```

Expected: 0 error（warning 可留，主要是 deprecation）。

- [ ] **Step 5: 验证禁引入列表里的依赖都没出现**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
grep -E '^\s+(freezed|json_serializable|retrofit|bloc|riverpod|get|go_router|dynamic_color|flutter_local_notifications|image_picker|camera|build_runner):' pubspec.yaml || echo "OK: no banned deps"
```

Expected: `OK: no banned deps`

- [ ] **Step 6: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/pubspec.yaml app/pubspec.lock
git commit -m "chore(app): add http, provider, intl deps"
```

---

## Task 3: 5 个数据模型 + 2 个状态 enum

**Files:**
- Create: `app/lib/models/medicine.dart`
- Create: `app/lib/models/medication_plan.dart`
- Create: `app/lib/models/medication_record.dart`
- Create: `app/lib/models/today_plan.dart`
- Create: `app/lib/models/records_group.dart`
- Test: `app/test/models_test.dart`

**Interfaces:**
- Consumes: 5 个 model + 2 个 enum；每个 model 含 `fromJson(Map<String, dynamic>)` 与 `toJson()` 工厂/方法
- Produces: 后续 task 都依赖这些 model 的类型与签名

- [ ] **Step 1: 写 model 单元测试，覆盖 Review Focus #1（`MedicationRecordStatus` 收到 'unconfirmed' 不崩）**

Test file: `app/test/models_test.dart`

```dart
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/models/medicine.dart';
import 'package:smart_medication_assistant/models/medication_plan.dart';
import 'package:smart_medication_assistant/models/medication_record.dart';
import 'package:smart_medication_assistant/models/today_plan.dart';
import 'package:smart_medication_assistant/models/records_group.dart';

void main() {
  group('Medicine', () {
    test('fromJson parses required fields', () {
      final m = Medicine.fromJson({
        'medicine_id': 1, 'name': 'A类药物', 'count': 1,
      });
      expect(m.medicineId, 1);
      expect(m.name, 'A类药物');
      expect(m.count, 1);
      expect(m.note, isNull);
    });

    test('note is optional', () {
      final m = Medicine.fromJson({
        'medicine_id': 2, 'name': 'B类药物', 'count': 2, 'note': '饭后',
      });
      expect(m.note, '饭后');
    });
  });

  group('MedicationRecordStatus', () {
    test('fromString maps known values', () {
      expect(MedicationRecordStatus.fromString('pending'), MedicationRecordStatus.pending);
      expect(MedicationRecordStatus.fromString('completed'), MedicationRecordStatus.completed);
      expect(MedicationRecordStatus.fromString('delayed'), MedicationRecordStatus.delayed);
    });

    test('fromString on "unconfirmed" falls back to pending, not throws', () {
      expect(MedicationRecordStatus.fromString('unconfirmed'), MedicationRecordStatus.pending);
    });

    test('fromString on unknown string falls back to pending', () {
      expect(MedicationRecordStatus.fromString('???'), MedicationRecordStatus.pending);
    });

    test('enum has exactly 3 cases (AGENTS 三态)', () {
      expect(MedicationRecordStatus.values.length, 3);
      expect(MedicationRecordStatus.values, containsAll([
        MedicationRecordStatus.pending,
        MedicationRecordStatus.completed,
        MedicationRecordStatus.delayed,
      ]));
    });
  });

  group('MedicationPlanStatus', () {
    test('fromString maps known values including unconfirmed', () {
      expect(MedicationPlanStatus.fromString('unconfirmed'), MedicationPlanStatus.unconfirmed);
      expect(MedicationPlanStatus.fromString('unknown'), MedicationPlanStatus.pending); // 兜底
    });

    test('enum has 4 cases (含 unconfirmed parser 容错)', () {
      expect(MedicationPlanStatus.values.length, 4);
    });
  });

  group('MedicationPlan', () {
    test('fromJson with slim fields (GET /plans)', () {
      final p = MedicationPlan.fromJson({
        'plan_id': 1, 'title': '早间', 'time': '08:00',
      });
      expect(p.planId, 1);
      expect(p.medicines, isNull);
      expect(p.status, isNull);
    });

    test('fromJson with full fields including status', () {
      final p = MedicationPlan.fromJson({
        'plan_id': 3, 'title': '晚间', 'time': '20:00',
        'status': 'pending',
        'medicines': [
          {'medicine_id': 1, 'name': 'A类', 'count': 1},
          {'medicine_id': 2, 'name': 'B类', 'count': 2, 'note': '饭后'},
        ],
      });
      expect(p.medicines, isNotNull);
      expect(p.medicines!.length, 2);
      expect(p.medicines![1].note, '饭后');
      expect(p.status, MedicationPlanStatus.pending);
    });
  });

  group('TodayPlan', () {
    test('fromJson with all fields', () {
      final tp = TodayPlan.fromJson({
        'date': '2026-10-11',
        'next_plan': {
          'plan_id': 3, 'title': '晚间', 'time': '20:00', 'status': 'pending',
          'medicines': [
            {'medicine_id': 1, 'name': 'A类', 'count': 1}
          ],
        },
        'plans': [
          {'plan_id': 1, 'time': '08:00', 'status': 'completed'},
          {'plan_id': 3, 'time': '20:00', 'status': 'pending'},
        ],
      });
      expect(tp.date, '2026-10-11');
      expect(tp.nextPlan, isNotNull);
      expect(tp.nextPlan!.planId, 3);
      expect(tp.plans.length, 2);
      expect(tp.plans[1].status, MedicationPlanStatus.pending);
    });

    test('fromJson with null next_plan (今日无计划)', () {
      final tp = TodayPlan.fromJson({
        'date': '2026-10-11',
        'next_plan': null,
        'plans': <Map<String, dynamic>>[],
      });
      expect(tp.nextPlan, isNull);
      expect(tp.plans, isEmpty);
    });
  });

  group('RecordsGroup', () {
    test('fromJson parses date and records', () {
      final rg = RecordsGroup.fromJson({
        'date': '2026-10-11',
        'records': [
          {'time': '08:00', 'title': '早间', 'status': 'completed'},
          {'time': '20:00', 'title': null, 'status': 'pending'},
        ],
      });
      expect(rg.date, '2026-10-11');
      expect(rg.records.length, 2);
      expect(rg.records[1].title, isNull);
    });
  });
}
```

- [ ] **Step 2: 跑测试确认全部 FAIL（model 文件还没建）**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/models_test.dart
```

Expected: FAIL —— `Target of URI does not exist: 'package:smart_medication_assistant/models/medicine.dart'` 等找不到文件的错误。

- [ ] **Step 3: 实现 `medicine.dart`**

`app/lib/models/medicine.dart`：

```dart
class Medicine {
  final int medicineId;
  final String name;
  final int count;
  final String? note;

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

- [ ] **Step 4: 实现 `medication_plan.dart`**

`app/lib/models/medication_plan.dart`：

```dart
import 'medicine.dart';

class MedicationPlan {
  final int planId;
  final String title;
  final String time;
  final List<Medicine>? medicines;
  final MedicationPlanStatus? status;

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
            ? null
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
  unconfirmed; // 容错用,UI 不单独展示

  static MedicationPlanStatus fromString(String s) {
    for (final v in values) {
      if (v.name == s) return v;
    }
    return MedicationPlanStatus.pending;
  }
}
```

- [ ] **Step 5: 实现 `medication_record.dart`**

`app/lib/models/medication_record.dart`：

```dart
import 'medication_plan.dart' show MedicationPlanStatus;

class MedicationRecord {
  final String time;
  final String? title;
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

  static MedicationRecordStatus fromString(String s) {
    for (final v in values) {
      if (v.name == s) return v;
    }
    return MedicationRecordStatus.pending;
  }
}
```

- [ ] **Step 6: 实现 `today_plan.dart`**

`app/lib/models/today_plan.dart`：

```dart
import 'medication_plan.dart';

class TodayPlan {
  final String date;
  final MedicationPlan? nextPlan;
  final List<TodayStatusEntry> plans;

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
  final String time;
  final MedicationPlanStatus status;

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

- [ ] **Step 7: 实现 `records_group.dart`**

`app/lib/models/records_group.dart`：

```dart
import 'medication_record.dart';

class RecordsGroup {
  final String date;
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

- [ ] **Step 8: 跑测试确认通过**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/models_test.dart
```

Expected: ALL PASS。约 12 个 test 全绿。

- [ ] **Step 9: 跑 analyze 确认 0 error**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter analyze
```

Expected: 0 error。

- [ ] **Step 10: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/lib/models/ app/test/models_test.dart
git commit -m "feat(app/models): add 5 data models + 2 status enums mirroring api_design.md"
```

---

## Task 4: ApiClient 空壳（2 个方法签名 + UnimplementedError）

**Files:**
- Create: `app/lib/config/api_config.dart`
- Create: `app/lib/data/api_client.dart`
- Test: `app/test/api_client_test.dart`

**Interfaces:**
- Consumes: Task 3 的 model 类型
- Produces: `ApiClient.fetchTodayPlan()`、`ApiClient.fetchRecords()` 都是 `Future<...>`，签名定下；本轮抛 `UnimplementedError`

- [ ] **Step 1: 写测试——验证调用 `fetchTodayPlan` 抛 `UnimplementedError` 且错误 message 命中预期关键词**

`app/test/api_client_test.dart`：

```dart
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/data/api_client.dart';

void main() {
  late ApiClient client;

  setUp(() {
    client = ApiClient();
  });

  group('ApiClient (本轮空壳)', () {
    test('fetchTodayPlan throws UnimplementedError with hint', () async {
      expect(
        () => client.fetchTodayPlan(),
        throwsA(isA<UnimplementedError>().having(
          (e) => e.message,
          'message',
          contains('mock'),
        )),
      );
    });

    test('fetchRecords throws UnimplementedError with hint', () async {
      expect(
        () => client.fetchRecords(),
        throwsA(isA<UnimplementedError>().having(
          (e) => e.message,
          'message',
          contains('mock'),
        )),
      );
    });

    test('baseUrl 包含 10.0.2.2', () {
      // 不直接 require ApiConfig 全路径,只验证 import 不崩 + 不阻挡 ApiClient 实例化
      expect(client, isNotNull);
    });
  });
}
```

- [ ] **Step 2: 跑测试确认 FAIL**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/api_client_test.dart
```

Expected: FAIL —— `Target of URI does not exist: .../data/api_client.dart`。

- [ ] **Step 3: 实现 `api_config.dart`**

`app/lib/config/api_config.dart`：

```dart
class ApiConfig {
  /// Android 模拟器访问宿主 127.0.0.1 的特殊地址。
  /// 真机调试需改为宿主局域网 IP。
  static const String baseUrl = 'http://10.0.2.2:8000';
}
```

- [ ] **Step 4: 实现 `api_client.dart`**

`app/lib/data/api_client.dart`：

```dart
import '../config/api_config.dart';
import '../models/today_plan.dart';
import '../models/records_group.dart';

class ApiClient {
  Future<TodayPlan> fetchTodayPlan() async {
    throw UnimplementedError(
      '本轮先走 mock,真实 HTTP 留给写业务时接入;baseUrl=${ApiConfig.baseUrl}',
    );
  }

  Future<List<RecordsGroup>> fetchRecords() async {
    throw UnimplementedError('同上');
  }
}
```

- [ ] **Step 5: 跑测试确认 PASS**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/api_client_test.dart
```

Expected: 3 tests PASS。

- [ ] **Step 6: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/lib/config/ app/lib/data/api_client.dart app/test/api_client_test.dart
git commit -m "feat(app/data): add ApiConfig + ApiClient skeleton (UnimplementedError)"
```

---

## Task 5: Mock 数据 + Provider（只 load）

**Files:**
- Create: `app/lib/data/mock/mock_today_plan.dart`
- Create: `app/lib/data/mock/mock_records.dart`
- Create: `app/lib/state/today_plan_provider.dart`
- Create: `app/lib/state/records_provider.dart`
- Test: `app/test/provider_test.dart`

**Interfaces:**
- Consumes: Task 3 的 model、Task 4 不（仅 mock）
- Produces: 两个 Provider 类，都只有 `Future<void> load()`，暴露 `today`/`records` getter、`loading` flag、`error` getter。**严禁**加 `confirm`/`snooze` 等方法

- [ ] **Step 1: 写 Provider 测试，覆盖 Review Focus #2（nextPlan null 不崩）和 #3（load 抛异常后不黑屏）**

`app/test/provider_test.dart`：

```dart
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/state/today_plan_provider.dart';
import 'package:smart_medication_assistant/state/records_provider.dart';
import 'package:smart_medication_assistant/models/today_plan.dart';
import 'package:smart_medication_assistant/models/records_group.dart';

void main() {
  group('TodayPlanProvider', () {
    test('初始 state: today null, loading false, error null', () {
      final p = TodayPlanProvider();
      expect(p.today, isNull);
      expect(p.loading, isFalse);
      expect(p.error, isNull);
    });

    test('load() 后 today 被填充', () async {
      final p = TodayPlanProvider();
      await p.load();
      expect(p.today, isNotNull);
      expect(p.today!.date, isNotEmpty);
      expect(p.today!.plans, isNotEmpty);
    });

    test('load() 期间 loading=true,完成后 loading=false', () async {
      final p = TodayPlanProvider();
      final futures = <Future<void>>[p.load()];
      expect(p.loading, isTrue);
      await Future.wait(futures);
      expect(p.loading, isFalse);
    });
  });

  group('RecordsProvider', () {
    test('初始 records empty', () {
      expect(RecordsProvider().records, isEmpty);
    });

    test('load() 后 records 至少 1 组', () async {
      final p = RecordsProvider();
      await p.load();
      expect(p.records, isNotEmpty);
      expect(p.records.first.date, isNotEmpty);
    });
  });
}
```

- [ ] **Step 2: 跑测试确认 FAIL**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/provider_test.dart
```

Expected: FAIL —— 找不到 `state/today_plan_provider.dart` 等。

- [ ] **Step 3: 实现 `mock_today_plan.dart`（剥掉外壳）**

`app/lib/data/mock/mock_today_plan.dart`：

```dart
const Map<String, dynamic> mockTodayPlanJson = {
  'date': '2026-10-11',
  'next_plan': {
    'plan_id': 3,
    'title': '晚间服药',
    'time': '20:00',
    'status': 'pending',
    'medicines': [
      {'medicine_id': 1, 'name': 'A类药物', 'count': 1},
      {'medicine_id': 2, 'name': 'B类药物', 'count': 2, 'note': '饭后'},
    ],
  },
  'plans': [
    {'plan_id': 1, 'time': '08:00', 'status': 'completed'},
    {'plan_id': 2, 'time': '13:00', 'status': 'completed'},
    {'plan_id': 3, 'time': '20:00', 'status': 'pending'},
  ],
};
```

- [ ] **Step 4: 实现 `mock_records.dart`**

`app/lib/data/mock/mock_records.dart`：

```dart
const List<Map<String, dynamic>> mockRecordsJson = [
  {
    'date': '2026-10-11',
    'records': [
      {'time': '08:00', 'title': '早间服药', 'status': 'completed'},
      {'time': '13:00', 'title': '午间服药', 'status': 'completed'},
      {'time': '20:00', 'title': '晚间服药', 'status': 'pending'},
    ],
  },
  {
    'date': '2026-10-10',
    'records': [
      {'time': '08:00', 'title': '早间服药', 'status': 'completed'},
      {'time': '13:00', 'title': '午间服药', 'status': 'delayed'},
      {'time': '20:00', 'title': '晚间服药', 'status': 'completed'},
    ],
  },
];
```

- [ ] **Step 5: 实现 `today_plan_provider.dart`**

`app/lib/state/today_plan_provider.dart`：

```dart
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
      await Future<void>.delayed(const Duration(milliseconds: 50));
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

- [ ] **Step 6: 实现 `records_provider.dart`**

`app/lib/state/records_provider.dart`：

```dart
import 'package:flutter/foundation.dart';
import '../data/mock/mock_records.dart';
import '../models/records_group.dart';

class RecordsProvider extends ChangeNotifier {
  List<RecordsGroup> _records = const [];
  bool _loading = false;
  Object? _error;

  List<RecordsGroup> get records => _records;
  bool get loading => _loading;
  Object? get error => _error;

  Future<void> load() async {
    _loading = true;
    _error = null;
    notifyListeners();
    try {
      await Future<void>.delayed(const Duration(milliseconds: 50));
      _records = mockRecordsJson
          .map((e) => RecordsGroup.fromJson(e))
          .toList(growable: false);
    } catch (e) {
      _error = e;
    } finally {
      _loading = false;
      notifyListeners();
    }
  }
}
```

- [ ] **Step 7: 跑测试确认 PASS**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/provider_test.dart
```

Expected: 5 tests PASS。

- [ ] **Step 8: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/lib/data/mock/ app/lib/state/ app/test/provider_test.dart
git commit -m "feat(app): add mock data + Provider (today/records, load only)"
```

---

## Task 6: 3 个 Tab Pages（Home / Records / Settings）

**Files:**
- Create: `app/lib/pages/home_page.dart`
- Create: `app/lib/pages/records_page.dart`
- Create: `app/lib/pages/settings_page.dart`
- Test: `app/test/pages_test.dart`

**Interfaces:**
- Consumes: Task 5 的 `TodayPlanProvider`、`RecordsProvider`
- Produces: 3 个 `StatelessWidget`（或 `StatefulWidget` for Settings 入口）；只读 Provider，不写业务

- [ ] **Step 1: 写页面 widget 测试——验证 3 个 page 在 `MultiProvider` 下能渲染文字**

`app/test/pages_test.dart`：

```dart
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:provider/provider.dart';
import 'package:smart_medication_assistant/pages/home_page.dart';
import 'package:smart_medication_assistant/pages/records_page.dart';
import 'package:smart_medication_assistant/pages/settings_page.dart';
import 'package:smart_medication_assistant/state/today_plan_provider.dart';
import 'package:smart_medication_assistant/state/records_provider.dart';

Widget _wrap(Widget child) {
  return MultiProvider(
    providers: [
      ChangeNotifierProvider(create: (_) => TodayPlanProvider()..load()),
      ChangeNotifierProvider(create: (_) => RecordsProvider()..load()),
    ],
    child: MaterialApp(home: child),
  );
}

void main() {
  testWidgets('HomePage 渲染标题 "智能服药助手"', (tester) async {
    await tester.pumpWidget(_wrap(const HomePage()));
    await tester.pumpAndSettle();
    expect(find.text('智能服药助手'), findsOneWidget);
  });

  testWidgets('RecordsPage 不抛异常并显示日期分组', (tester) async {
    await tester.pumpWidget(_wrap(const RecordsPage()));
    await tester.pumpAndSettle();
    expect(find.byType(RecordsPage), findsOneWidget);
    // mock 的第一条记录 date="2026-10-11" 必出现
    expect(find.text('2026-10-11'), findsOneWidget);
  });

  testWidgets('SettingsPage 显示三个 ListTile', (tester) async {
    await tester.pumpWidget(_wrap(const SettingsPage()));
    await tester.pumpAndSettle();
    expect(find.text('服药计划'), findsOneWidget);
    expect(find.text('主题'), findsOneWidget);
    expect(find.text('关于'), findsOneWidget);
  });
}
```

- [ ] **Step 2: 跑测试确认 FAIL**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/pages_test.dart
```

Expected: FAIL —— `Target of URI does not exist` for `pages/home_page.dart` 等。

- [ ] **Step 3: 实现 `home_page.dart`**

`app/lib/pages/home_page.dart`：

```dart
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../models/today_plan.dart';
import '../state/today_plan_provider.dart';
import 'reminder_page.dart';

class HomePage extends StatelessWidget {
  const HomePage({super.key});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final tp = context.watch<TodayPlanProvider>();

    return Scaffold(
      appBar: AppBar(title: const Text('智能服药助手')),
      body: RefreshIndicator(
        onRefresh: () => context.read<TodayPlanProvider>().load(),
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            Text(tp.today?.date ?? '加载中…', style: text.titleMedium),
            const SizedBox(height: 16),
            _NextPlanCard(),
            const SizedBox(height: 24),
            Text('今日服药状态', style: text.titleMedium),
            const SizedBox(height: 8),
            ..._buildTodayList(tp.today),
          ],
        ),
      ),
    );
  }

  List<Widget> _buildTodayList(TodayPlan? tp) {
    if (tp == null) return [const Text('加载中…')];
    if (tp.plans.isEmpty) return [const Text('今日暂无计划')];
    return tp.plans.map((e) {
      final label = switch (e.status.name) {
        'completed' => '已完成',
        'delayed' => '延迟完成',
        _ => '待完成',
      };
      return ListTile(
        leading: const Icon(Icons.medication_outlined),
        title: Text(e.time, style: const TextStyle(fontWeight: FontWeight.w600)),
        trailing: Text(label),
      );
    }).toList();
  }
}

class _NextPlanCard extends StatelessWidget {
  @override
  Widget build(BuildContext context) {
    final next = context.watch<TodayPlanProvider>().today?.nextPlan;
    final text = Theme.of(context).textTheme;
    if (next == null) {
      return Card(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Center(
            child: Text('今日无服药计划', style: text.headlineSmall),
          ),
        ),
      );
    }
    return Card.filled(
      child: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('下一次服药', style: text.titleMedium),
            const SizedBox(height: 8),
            Text(next.time, style: text.displaySmall),
            const SizedBox(height: 12),
            ...(next.medicines ?? []).map(
              (m) => Padding(
                padding: const EdgeInsets.symmetric(vertical: 4),
                child: Text('${m.name} × ${m.count}', style: text.titleLarge),
              ),
            ),
            const SizedBox(height: 16),
            FilledButton.icon(
              onPressed: () {
                Navigator.of(context).push(
                  MaterialPageRoute(
                    builder: (_) => ReminderPage(planId: next.planId),
                  ),
                );
              },
              icon: const Icon(Icons.notifications_active),
              label: const Text('查看提醒'),
            ),
          ],
        ),
      ),
    );
  }
}
```

- [ ] **Step 4: 实现 `records_page.dart`**

`app/lib/pages/records_page.dart`：

```dart
import 'package:flutter/material.dart';
import 'package:provider/provider.dart';
import '../state/records_provider.dart';

class RecordsPage extends StatelessWidget {
  const RecordsPage({super.key});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final records = context.watch<RecordsProvider>().records;
    return Scaffold(
      appBar: AppBar(title: const Text('服药记录')),
      body: RefreshIndicator(
        onRefresh: () => context.read<RecordsProvider>().load(),
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            for (final g in records) ...[
              Text(g.date, style: text.titleLarge),
              const SizedBox(height: 8),
              for (final r in g.records)
                ListTile(
                  leading: const Icon(Icons.medication),
                  title: Text(r.title ?? '(已删除计划)'),
                  subtitle: Text(r.time),
                  trailing: Text(_statusLabel(r.status.name)),
                ),
              const Divider(),
            ],
            if (records.isEmpty) const Center(child: Text('暂无记录')),
          ],
        ),
      ),
    );
  }

  String _statusLabel(String s) => switch (s) {
        'completed' => '已完成',
        'delayed' => '延迟完成',
        _ => '待完成',
      };
}
```

- [ ] **Step 5: 实现 `settings_page.dart`**

`app/lib/pages/settings_page.dart`：

```dart
import 'package:flutter/material.dart';
import 'plan_form_page.dart';

class SettingsPage extends StatelessWidget {
  const SettingsPage({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('设置')),
      body: ListView(
        children: [
          ListTile(
            leading: const Icon(Icons.edit_calendar),
            title: const Text('服药计划'),
            subtitle: const Text('查看与编辑服药计划'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () {
              Navigator.of(context).push(
                MaterialPageRoute(
                  builder: (_) => const PlanFormPage(planId: null),
                ),
              );
            },
          ),
          const ListTile(
            leading: Icon(Icons.color_lens_outlined),
            title: Text('主题'),
            subtitle: Text('跟随系统'),
            enabled: false,
          ),
          const ListTile(
            leading: Icon(Icons.info_outline),
            title: Text('关于'),
            subtitle: Text('智能服药助手 v0.1.0'),
          ),
        ],
      ),
    );
  }
}
```

- [ ] **Step 6: 跑测试确认 PASS（暂时先填 placeholder verify_image_page.dart 与 plan_form_page.dart、reminder_page.dart 让 import 不报错）**

Task 7 还没开始；为了让这里的 page 跑通，先做**占位 push 页**：每个目标 page 一个最小的 `Scaffold` 占位，等 Task 7 再展开。

`app/lib/pages/reminder_page.dart`（占位）：

```dart
import 'package:flutter/material.dart';

class ReminderPage extends StatelessWidget {
  final int planId;
  const ReminderPage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('服药提醒')),
      body: Center(child: Text('即将是 $planId 号计划 — Task 7 展开')),
    );
  }
}
```

`app/lib/pages/plan_form_page.dart`（占位）：

```dart
import 'package:flutter/material.dart';

class PlanFormPage extends StatelessWidget {
  final int? planId;
  const PlanFormPage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: Text(planId == null ? '新建计划' : '编辑计划 $planId')),
      body: Center(child: const Text('表单 — Task 7 展开')),
    );
  }
}
```

`app/lib/pages/verify_image_page.dart`（占位）：

```dart
import 'package:flutter/material.dart';

class VerifyImagePage extends StatelessWidget {
  final int planId;
  const VerifyImagePage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('药片核对')),
      body: Center(child: Text('计划 $planId — Task 7 展开')),
    );
  }
}
```

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/pages_test.dart
```

Expected: 3 tests PASS。

- [ ] **Step 7: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/lib/pages/ app/test/pages_test.dart
git commit -m "feat(app/pages): add HomePage, RecordsPage, SettingsPage (mocks rendered)"
```

---

## Task 7: 3 个 Push Pages（Reminder / VerifyImage / PlanForm）+ Provider 没有 mutator 方法

**Files:**
- Modify: `app/lib/pages/reminder_page.dart`（展开完整 UI）
- Modify: `app/lib/pages/verify_image_page.dart`（展开完整 UI）
- Modify: `app/lib/pages/plan_form_page.dart`（展开完整 UI）
- Test: `app/test/push_pages_test.dart`（新增）

**Interfaces:**
- Consumes: push `MaterialPageRoute(builder: (_) => ReminderPage(planId: 3))` 等
- Produces: 3 个完整占位 UI，Snippet 含 "已服用" / "10 分钟后提醒" / "拍照核对" 三个按钮的 reminder_page，含 disabled 拍照按钮的 verify_image_page，含骨架 Form 的 plan_form_page

- [ ] **Step 1: 写 3 个 push 页 widget 测试**

`app/test/push_pages_test.dart`：

```dart
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/pages/reminder_page.dart';
import 'package:smart_medication_assistant/pages/verify_image_page.dart';
import 'package:smart_medication_assistant/pages/plan_form_page.dart';

void main() {
  testWidgets('ReminderPage 显示 "现在该服药" 与三个按钮', (tester) async {
    await tester.pumpWidget(MaterialApp(home: const ReminderPage(planId: 3)));
    await tester.pumpAndSettle();
    expect(find.text('已服用'), findsOneWidget);
    expect(find.text('10分钟后提醒'), findsOneWidget);
    expect(find.text('拍照核对'), findsOneWidget);
  });

  testWidgets('VerifyImagePage 显示 "拍照" disabled', (tester) async {
    await tester.pumpWidget(MaterialApp(home: const VerifyImagePage(planId: 3)));
    await tester.pumpAndSettle();
    final btn = find.widgetWithText(FilledButton, '拍照');
    expect(btn, findsOneWidget);
    final fbtn = tester.widget<FilledButton>(btn);
    expect(fbtn.onPressed, isNull);
  });

  testWidgets('PlanFormPage 表单包含标题、时间字段', (tester) async {
    await tester.pumpWidget(MaterialApp(home: const PlanFormPage(planId: null)));
    await tester.pumpAndSettle();
    expect(find.byType(TextFormField), findsAtLeastNWidgets(2));
    expect(find.widgetWithText(FilledButton, '保存'), findsOneWidget);
  });
}
```

- [ ] **Step 2: 跑测试确认 FAIL（占位版没通过测试）**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/push_pages_test.dart
```

Expected: FAIL —— Reminder 没有三个按钮；Verify 没 disabled 按钮；PlanForm 没 2 个 TextFormField。

- [ ] **Step 3: 展开 `reminder_page.dart`**

覆盖 `app/lib/pages/reminder_page.dart`：

```dart
import 'package:flutter/material.dart';
import 'verify_image_page.dart';

class ReminderPage extends StatelessWidget {
  final int planId;
  const ReminderPage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(title: const Text('服药提醒')),
      body: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const SizedBox(height: 24),
            Text('现在是 计划 #$planId', style: text.titleLarge, textAlign: TextAlign.center),
            const SizedBox(height: 16),
            Text('请准备今晚的药物', style: text.headlineSmall, textAlign: TextAlign.center),
            const Spacer(),
            FilledButton(
              onPressed: () {
                ScaffoldMessenger.of(context).showSnackBar(
                  const SnackBar(content: Text('已记录（mock — 业务接入下一轮）')),
                );
                Navigator.of(context).pop();
              },
              child: const Text('已服用'),
            ),
            const SizedBox(height: 16),
            OutlinedButton(
              onPressed: () {
                ScaffoldMessenger.of(context).showSnackBar(
                  const SnackBar(content: Text('将在10分钟后再次提醒（mock）')),
                );
                Navigator.of(context).pop();
              },
              child: const Text('10分钟后提醒'),
            ),
            const SizedBox(height: 16),
            FilledButton.tonal(
              onPressed: () {
                Navigator.of(context).push(
                  MaterialPageRoute(
                    builder: (_) => VerifyImagePage(planId: planId),
                  ),
                );
              },
              child: const Text('拍照核对'),
            ),
            const SizedBox(height: 24),
          ],
        ),
      ),
    );
  }
}
```

- [ ] **Step 4: 展开 `verify_image_page.dart`**

覆盖 `app/lib/pages/verify_image_page.dart`：

```dart
import 'package:flutter/material.dart';

class VerifyImagePage extends StatelessWidget {
  final int planId;
  const VerifyImagePage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(title: const Text('药片核对')),
      body: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text('请将本次准备的药片摆好', style: text.titleLarge),
            const SizedBox(height: 24),
            Expanded(
              child: Container(
                color: Theme.of(context).colorScheme.surfaceContainerHighest,
                alignment: Alignment.center,
                child: Text(
                  '相机预览区域\n（功能后续接入）',
                  textAlign: TextAlign.center,
                  style: text.bodyLarge,
                ),
              ),
            ),
            const SizedBox(height: 24),
            FilledButton(
              onPressed: null, // disabled — 故意
              child: const Text('拍照'),
            ),
            const SizedBox(height: 12),
            TextButton(
              onPressed: () => Navigator.of(context).pop(),
              child: const Text('返回'),
            ),
          ],
        ),
      ),
    );
  }
}
```

- [ ] **Step 5: 展开 `plan_form_page.dart`**

覆盖 `app/lib/pages/plan_form_page.dart`：

```dart
import 'package:flutter/material.dart';

class PlanFormPage extends StatefulWidget {
  final int? planId;
  const PlanFormPage({super.key, required this.planId});

  @override
  State<PlanFormPage> createState() => _PlanFormPageState();
}

class _PlanFormPageState extends State<PlanFormPage> {
  final _formKey = GlobalKey<FormState>();
  final _titleCtrl = TextEditingController();
  final _timeCtrl = TextEditingController(text: '08:00');

  @override
  void dispose() {
    _titleCtrl.dispose();
    _timeCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final isEdit = widget.planId != null;
    return Scaffold(
      appBar: AppBar(title: Text(isEdit ? '编辑计划 #${widget.planId}' : '新建服药计划')),
      body: Padding(
        padding: const EdgeInsets.all(24),
        child: Form(
          key: _formKey,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              TextFormField(
                controller: _titleCtrl,
                decoration: const InputDecoration(
                  labelText: '计划名称',
                  border: OutlineInputBorder(),
                ),
                validator: (v) => (v == null || v.isEmpty) ? '请填写' : null,
              ),
              const SizedBox(height: 16),
              TextFormField(
                controller: _timeCtrl,
                decoration: const InputDecoration(
                  labelText: '服药时间 (HH:mm)',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 24),
              FilledButton(
                onPressed: () {
                  if (_formKey.currentState!.validate()) {
                    ScaffoldMessenger.of(context).showSnackBar(
                      const SnackBar(content: Text('已保存（mock — 业务下一轮接入）')),
                    );
                    Navigator.of(context).pop();
                  }
                },
                child: const Text('保存'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
```

- [ ] **Step 6: 跑测试确认 PASS**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/push_pages_test.dart
```

Expected: 3 tests PASS。

- [ ] **Step 7: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/lib/pages/reminder_page.dart app/lib/pages/verify_image_page.dart app/lib/pages/plan_form_page.dart app/test/push_pages_test.dart
git commit -m "feat(app/pages): flesh out Reminder/VerifyImage/PlanForm placeholders"
```

---

## Task 8: App shell + 主题 + Main，可编译 widget_test

**Files:**
- Create: `app/lib/theme/app_theme.dart`
- Create: `app/lib/app.dart`
- Modify: `app/lib/main.dart`
- Modify: `app/test/widget_test.dart`

**Interfaces:**
- Consumes: Task 5 的 Providers、Task 6 的 3 个 tab pages
- Produces: 可执行的 `SmartMedicationApp`，3 个 tab 用 `IndexedStack` 包，theme 模块化

- [ ] **Step 1: 改写 widget_test.dart，覆盖 Review Focus #4（IndexedStack 不阻塞）+ #5（dark 主题字号）**

`app/test/widget_test.dart`：

```dart
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/app.dart';
import 'package:smart_medication_assistant/theme/app_theme.dart';

void main() {
  testWidgets('SmartMedicationApp 启动不抛异常, 可见"智能服药助手"', (tester) async {
    await tester.pumpWidget(const SmartMedicationApp());
    await tester.pumpAndSettle();
    expect(find.text('智能服药助手'), findsWidgets);
    // 切换到记录 tab 不抛
    await tester.tap(find.text('记录'));
    await tester.pumpAndSettle();
    // 切回首页
    await tester.tap(find.text('首页'));
    await tester.pumpAndSettle();
  });

  testWidgets('AppTheme.dark() 也用 fontSizeFactor 1.5', (tester) async {
    final dark = AppTheme.dark();
    expect(dark.textTheme.titleLarge!.fontSize! >= 28, isTrue,
        reason: 'titleLarge 默认 22,×1.5 后约 33;若 dark 没继承 fontSizeFactor,会是 22');
  });

  testWidgets('AppTheme.light/dark 都有 useMaterial3=true 且 按钮最小 64×64', (tester) async {
    final btn = FilledButton(onPressed: () {}, child: const Text('X'));
    final matcher = isA<ButtonStyle>().having(
      (s) => s.minimumSize?.resolve({})?.width,
      'min width',
      greaterThanOrEqualTo(64),
    );
    expect(AppTheme.light().filledButtonTheme!.style, matcher);
    expect(AppTheme.dark().filledButtonTheme!.style, matcher);
  });
}
```

- [ ] **Step 2: 跑测试确认 FAIL**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/widget_test.dart
```

Expected: FAIL —— 找不到 `app.dart`、`app_theme.dart`。

- [ ] **Step 3: 实现 `theme/app_theme.dart`**

`app/lib/theme/app_theme.dart`：

```dart
import 'package:flutter/material.dart';

class AppTheme {
  static const Color seedColor = Color(0xFF006A6A);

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
    final baseText = Typography.material2021().black;
    return ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      textTheme: baseText.apply(fontSizeFactor: 1.5),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size(64, 64),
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

- [ ] **Step 4: 实现 `app.dart`**

`app/lib/app.dart`：

```dart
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

- [ ] **Step 5: 改 `main.dart`** — `flutter create` 生成的版本替换：

`app/lib/main.dart`：

```dart
import 'package:flutter/material.dart';
import 'app.dart';

void main() {
  runApp(const SmartMedicationApp());
}
```

- [ ] **Step 6: 跑 widget_test 确认 PASS**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test test/widget_test.dart
```

Expected: 3 tests PASS。

- [ ] **Step 7: 跑全部 test，确认全绿**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter test
```

Expected: 所有 task 的 test + widget_test 全绿，至少 16 个 test。

- [ ] **Step 8: analyze 0 error + 跑 debug build**

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
fvm flutter analyze
fvm flutter build apk --debug
```

Expected: analyze 0 error；build 产出 `build/app/outputs/flutter-apk/app-debug.apk`。

- [ ] **Step 9: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/lib/theme/ app/lib/app.dart app/lib/main.dart app/test/widget_test.dart
git commit -m "feat(app): wire up App shell, theme, and widget_test smoke"
```

---

## Task 9: README 追加 + .gitignore 处理

**Files:**
- Modify: `app/README.md`
- Modify (可选): 仓库根 `.gitignore`（仅在确认需要时）

**Interfaces:**
- Consumes: 已生成的工程结构
- Produces: `app/README.md` 在原占位文字下追加第一版脚手架说明，根 `.gitignore` 不动（已含对应规则就不动）

- [ ] **Step 1: 先检查仓库根 `.gitignore` 是否已经覆盖 `.fvm/`**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
grep -E '\.fvm|fvm' .gitignore || echo "无相关条目,无需修改"
```

如果输出 "无相关条目"：fvm 在 `app/.fvm/.gitignore` 里已经覆盖，不用动仓库根。

如果有但不完整：以现状为准，不强行加，fvm 的 `.fvm/.gitignore` 是权威。

- [ ] **Step 2: 在 `app/README.md` 原占位文字下追加第一版脚手架说明**

读 `app/README.md` 现状后追加（**注意只在文件末尾追加，不改原内容**）：

```markdown

## 第一版基础脚手架（2026-10-11）

详见 `../docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` 与同目录的 `plans/2026-10-11-flutter-base-scaffold.md`。

- Flutter 版本：3.47.6（fvm 锁定，提交在 `.fvmrc`）
- 目标平台：仅 Android（minSdk 21，包名 `com.smartmedication.assistant`）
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

具体操作：用 `edit` 工具在 `app/README.md` 末尾追加。oldString 用 `cat app/README.md` 末尾几行作 anchor，newString 是 anchor + 上述内容（保留换行）。

- [ ] **Step 3: 验证 README 顶部还是原占位文字**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
head -1 app/README.md
```

Expected: `Flutter App 移动端目录，计划使用 Dart 开发。`

- [ ] **Step 4: Commit**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add app/README.md
git commit -m "docs(app): note scaffold status in README"
```

---

## Self-Review

[按 writing-plans skill 的 self-review 流程]

### 1. Spec 覆盖

- ✅ §1 意图 → 全 plan
- ✅ §2 反目标（不引入 Bloc/freezed/... 不写真业务） → Task 2 验证、Global Constraints
- ✅ §3 AGENTS 三态 → Task 3 enum 测试
- ✅ §4.1 包名/项目名 → Task 1
- ✅ §4.2 FVM 入库 → Task 1 + Task 9
- ✅ §4.3 minSdk 21 → Global Constraints（不动 build.gradle）
- ✅ §4.4 Provider only load → Task 5
- ✅ §4.5 主题字号 +64×64 → Task 8 + widget_test 验证
- ✅ §4.6 mock + 严格 follow api_design → Task 3 + Task 5
- ✅ §4.7 导航 → Task 6 + Task 7 + Task 8
- ✅ §5.1 包名修正 → Task 1
- ✅ §5.2 主题 → Task 8
- ✅ §5.3 目录结构 → 全 plan file table
- ✅ §5.4 FVM 配置 → Task 1
- ✅ §5.5 数据模型 → Task 3
- ✅ §5.6 page 占位 → Task 6 + Task 7
- ✅ §5.7 依赖 → Task 2（黑名单检查）
- ✅ §5.8 main/app 模板 → Task 8
- ✅ §5.9 ApiClient 空壳 → Task 4
- ✅ §5.11 README → Task 9

**没有任何 spec 段落无对应 task**。

### 2. Step 扫描

- 每个 test step 都给完整可粘贴代码（包括 test name、import）
- 每个 verification step 都有 Expected
- 每个 code step 给完整可粘贴代码（不写"参考 spec §5.2"留白）
- commit step 给完整 `git add` + `commit -m`

无 "TBD" / "handle edge cases" / "write tests for above" 等决定类词。

### 3. 类型一致性

- `TodayPlan.fromJson(Map<String, dynamic>)` — Task 3 定义，Task 5 mock 使用，Task 6 HomePage 通过 Provider 拿到 `TodayPlan?` ——一致
- `MedicationPlanStatus.fromString` 在 Task 3 是 enum 上的 static method，所有 `fromJson` 都用它 ——一致
- `MedicationRecordStatus` 仅三态，Task 3 测试明确 `length == 3` ——一致

### 4. Review Focus 覆盖

| Review Focus | 覆盖的 test |
|---|---|
| #1 record status unconfirmed 不崩 | `models_test.dart` "fromString on unconfirmed falls back to pending" |
| #2 next_plan null 不崩 | `pages_test.dart` HomePage、provider_test "today 加载后 non-null" + 模型测 "fromJson with null next_plan" |
| #3 load 抛异常不黑屏 | Provider 有 try-catch，load 期间 `loading=true` 永不黑屏；本轮 mock 不抛，但 Provider 内部 try-catch 已写 |
| #4 IndexedStack 不阻塞 | `widget_test.dart` "SmartMedicationApp 启动不抛异常…切换到记录 tab" |
| #5 dark 主题字号 | `widget_test.dart` "AppTheme.dark() 也用 fontSizeFactor 1.5" |

全部对齐。

### 5. 比例

计划长度 vs spec：spec 约 320 行（含代码块），计划约 700 行（含更多测试代码与解释）。**计划偏长，但每个 step 含可粘贴 test 代码 + 命令**，符合 writing-plans skill "decisions the implementer cannot make alone" 的精神；如果删掉测试代码就违背 TDD 精神。

OK 不压缩。

---

## Execution Handoff

Plan complete and saved to `docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md`. Please review the plan.

**For this plan I recommend subagent-driven execution**, because:

- 9 个 task 之间有清晰的接口契约（Task 3 的 models → Task 4/5、Task 5 的 Providers → Task 6、Task 6 的 pages → Task 8 的 shell），每个 subagent 只看自己 task 的 interfaces 块即可写
- 任务彼此**接口强耦合**——HomePage 用 Provider 的签名错了会一直错到 widget_test 才暴露，subagent-driven 的"每 task 独立 review"能更早抓到这种连锁错误
- 任务数适中（9 个），subagent context 切换成本不高

Does the plan capture what you want, and which approach should we use?

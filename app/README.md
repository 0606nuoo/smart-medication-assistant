Flutter App 移动端目录，计划使用 Dart 开发。

## 第一版基础脚手架（2026-10-11）

设计与实施计划见 `../docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` 与
`../docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md`。

- Flutter 版本：3.47.6（fvm 锁定，提交在 `.fvmrc`）
- 目标平台：仅 Android（minSdk 21，包名 `com.smartmedication.assistant`）
- 状态管理：Provider
- 主题：Material 3，老年人优化（全局字号 ×1.5，按钮 64×64 dp）

### 开发命令

所有命令以 `fvm flutter` 开头：

```bash
# 安装依赖
fvm flutter pub get

# 运行（需连接 Android 设备/模拟器）
fvm flutter run

# 构建 debug apk
fvm flutter build apk --debug

# 测试
fvm flutter test
```

### 目录约定

- `lib/models/` — 5 个数据模型 + 2 个状态枚举，字段与 `docs/api_design.md` 一一对应
- `lib/data/` — `ApiClient`（本轮为空壳）与 `data/mock/` 下的 const mock 数据
- `lib/state/` — `TodayPlanProvider` / `RecordsProvider`，**只暴露 `load()`**
- `lib/pages/` — 3 个底部 tab 页 + 3 个 push 页
- `lib/theme/` — 主题（字号缩放走 `Typography.copyWith`，注意不要额外传 `textTheme:`，见 spec §5.2）

### 当前状态

本轮只交付脚手架。6 个页面都是占位实现，**未对接真实后端**：`ApiClient` 的方法抛
`UnimplementedError`，页面读的是 `lib/data/mock/` 里的假数据。下一轮以 TDD 方式接入业务。

已知待办：

- `ApiConfig.baseUrl = 'http://10.0.2.2:8000'` 仅 Android 模拟器可用，真机需改成宿主机局域网 IP
- 界面文案已全部硬编码中文；`MaterialApp` 未声明 zh locale（缺 `flutter_localizations`），
  所以系统自带文案（日期选择器、粘贴提示等）在中文系统下仍显示英文
- `intl` 依赖目前无人引用
- `flutter build apk --debug` 尚未在本机验证通过（Gradle 发行包下载受阻），需在有网环境补跑

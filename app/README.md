Flutter App 移动端目录，计划使用 Dart 开发。

## 第一版基础脚手架（2026-10-11）

设计与实施计划见 `../docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` 与
`../docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md`。

- Flutter 版本：3.47.6（fvm 锁定，提交在 `.fvmrc`）
- 目标平台：仅 Android（minSdk 24，包名 `com.smartmedication.assistant`）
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

- `ApiConfig.baseUrl = 'http://10.0.2.2:8000'` 有**三个**独立问题，只解决地址一个都不解决：
  1. 该地址仅 Android 模拟器可达，真机需改成宿主机局域网 IP；
  2. **release 构建压根没有网络权限**：`android/app/src/main/AndroidManifest.xml` 里
     没有 `<uses-permission android:name="android.permission.INTERNET"/>`，只有
     `src/debug/` 和 `src/profile/` 那两份声明了它。**已用真实产物确认**：
     `aapt2 dump badging` 读 release APK 只有 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`，
     而 debug APK 有 INTERNET。接真实后端前必须先把这条加进 main manifest。
  3. 协议是**明文 HTTP**，而 main manifest 既没有 `usesCleartextTraffic`，
     也没有 `network_security_config.xml`。Android 9（API 28）起默认禁止明文流量，
     即使有了权限，`ApiClient` 也会抛 cleartext-blocked 的 `SocketException`。
     必须同时决定走明文（加 `network_security_config.xml` 放行调试域名）还是直接上 HTTPS。
- 界面文案已全部硬编码中文；`MaterialApp` 未声明 zh locale（缺 `flutter_localizations`），
  所以 **Material 自带的文案**（日期/时间选择器、粘贴提示、超出文本菜单等）在中文系统下
  仍显示英文。补本地化需先解决 `flutter_localizations` 把 `intl` 钉在 `^0.20.3`、
  而本项目声明 `^0.19.0` 的版本冲突（`app.dart` 顶部有完整说明）。
  注意依赖不止 `RefreshIndicator`：`SnackBar` 与 `TextFormField` 同样依赖
  `MaterialLocalizations`，将来加 locale 时三个都要覆盖到。
- `intl` 依赖目前无人引用（接入真实数据时需要）
- release 签名未配置：`build.gradle.kts` 的 `release` 块借用 debug 密钥。
  **已用真实产物确认**：`apksigner verify` 读 release APK 得到
  `CN=Android Debug`——debug 密钥是公开的，任何人都能签出同包名的更新覆盖安装，
  Play 也会拒收。见该文件内注释。

### 构建产物（2026-10-14 验证）

`fvm flutter build apk --debug` 与 `--release` 均已在本机跑通并用工具核验：

| 项 | 实测值 |
|---|---|
| `applicationId` | `com.smartmedication.assistant` |
| `application-label` | `智能服药助手`（所有 locale 均已解析） |
| `minSdkVersion` | `24` |
| `targetSdkVersion` | `36`（`compileSdkVersion` 同为 36） |
| debug APK | 143.6 MB，带 INTERNET 权限 |
| release APK | 46.6 MB，图标 tree-shaking 生效（99.8%），AOT 正常 |

注：本机 Gradle 发行包需从镜像获取（GitHub 直连被阻断），这是**环境问题**，
仓库里的 `gradle-wrapper.properties` 未做任何改动。

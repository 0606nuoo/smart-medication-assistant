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

`test/live_backend_test.dart` 是唯一对着**真后端**跑的测试，默认 `skip`
（依赖外部进程的套件不是套件）。开启方式见该文件头部。

想在本机把 App 跑起来看看（模拟器 + 临时库后端 + `fvm flutter run`），流程见
仓库根的 `.claude/skills/run-app/SKILL.md`。

### 目录约定

- `lib/models/` — 5 个数据模型 + 2 个状态枚举，字段与 `docs/api_design.md` 一一对应
- `lib/data/` — `ApiClient`（真 HTTP）与 `data/mock/` 下的 const mock 数据
- `lib/state/` — `TodayPlanProvider` / `RecordsProvider`，**只暴露 `load()`**
- `lib/pages/` — 3 个底部 tab 页 + 3 个 push 页
- `lib/theme/` — 主题（字号缩放走 `Typography.copyWith`，注意不要额外传 `textTheme:`，见 spec §5.2）

## 接入真实后端（只读路径，2026-10-14）

设计与实施记录见 `../docs/superpowers/specs/2026-10-14-flutter-backend-wiring-design.md` 与
`../docs/superpowers/plans/2026-10-14-flutter-backend-wiring.md`。

### 当前状态

**只读路径已接通真实后端**：`ApiClient` 真的发 HTTP 请求，接了
`GET /plans/today` 与 `GET /records` 两个接口；两个 Provider 走 `ApiClient`，
页面渲染的是真实数据，不再读 `lib/data/mock/` 里的假数据。

- 所有失败路径（网络不通、超时、HTTP 非 2xx、`success:false`、JSON 解不开、
  payload 畸形）都收敛成 `ApiException`，页面只 catch 这一种类型
- 页面区分三态：**加载中 > 加载失败 > 内容**。加载失败时显示失败原因 + 「重试」
  按钮，**不会**把"没取到"说成「今日无服药计划」/「暂无记录」
- `lib/data/mock/` 下的 mock 数据**仍然保留**，作为纯函数的测试夹具（模型解析、
  页面渲染），不再作为运行时数据源

**写路径仍未接**：`POST /plans`、`PUT /plans/{id}`、`DELETE /plans/{id}`、
`POST /records/confirm`、`POST /records/snooze` 都没有对应的客户端方法与 UI。
「确认服药」「延后提醒」按钮目前不产生任何后端写入。

已知待办：

- ~~`ApiConfig.baseUrl` 的三个独立问题~~ **已解决前两个**：
  1. 该地址仅 Android 模拟器可达，真机需改成宿主机局域网 IP；
  2. ~~release 构建没有网络权限~~ **已修**：`<uses-permission
     android:name="android.permission.INTERNET"/>` 已加进
     `android/app/src/main/AndroidManifest.xml`，并用 `aapt2 dump badging` 实测
     确认 release APK 带上了该权限；
  3. ~~明文 HTTP 被 Android 9+ 拦截~~ **已修**：新增
     `android/app/src/main/res/xml/network_security_config.xml`，`base-config`
     **默认拒绝**明文，只对 `10.0.2.2` / `localhost` / `127.0.0.1` 开
     `domain-config`。**没有**用全局 `usesCleartextTraffic="true"`——那个属性
     会跟着发布包出厂。
     真机调试改用局域网 IP 时，明文豁免名单要同步加上该 IP。
- 界面文案已全部硬编码中文；`MaterialApp` 未声明 zh locale（缺 `flutter_localizations`），
  所以 **Material 自带的文案**（日期/时间选择器、粘贴提示、超出文本菜单等）在中文系统下
  仍显示英文。补本地化需先解决 `flutter_localizations` 把 `intl` 钉在 `^0.20.3`、
  而本项目声明 `^0.19.0` 的版本冲突（`app.dart` 顶部有完整说明）。
  注意依赖不止 `RefreshIndicator`：`SnackBar` 与 `TextFormField` 同样依赖
  `MaterialLocalizations`，将来加 locale 时三个都要覆盖到。
- `intl` 依赖目前仍无人引用（接真实数据后依然没用到——后端返回的日期/时间已是
  `YYYY-MM-DD` / `HH:MM` 字符串，解析层不需要 `DateFormat`）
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

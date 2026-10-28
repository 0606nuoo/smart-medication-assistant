# Flutter 客户端接入真实后端（只读路径）实施记录

> **性质：** 这是**已执行**的记录，不是待办计划。每个 task 末尾写的是实际落地的
> commit 与它解决的问题。设计见
> `docs/superpowers/specs/2026-10-14-flutter-backend-wiring-design.md`。
>
> 第一轮（脚手架）的 spec + plan：
> `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` /
> `docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md`

**Goal：** 让 Flutter 客户端从「读 mock 的占位应用」变成「读真实后端的应用」，先接
只读路径（`GET /plans/today`、`GET /records`），并把"取不到数据"这件事**如实告诉
用户**，而不是伪装成"今天没药"。

**Architecture：** `ApiClient` 是唯一的网络出口，所有失败路径收敛成
`ApiException`；两个 Provider 各自包一层，公开表面冻结在 `load()` + 四个
getter；页面按「加载中 > 加载失败 > 内容」三态渲染。

**Tech Stack：** Flutter 3.47.6 (Dart 3.13.5) via fvm, Provider 6.x, http 1.6.0,
FastAPI + SQLite（既有后端）

---

## 范围

**做：**

- `ApiClient` 真发 HTTP，失败全部收敛成 `ApiException`
- 两个 Provider 走 `ApiClient`，带 `loading` / `error` 状态
- 页面三态：加载中、加载失败（含原因与重试按钮）、内容
- Android 侧补 INTERNET 权限 + 按域放行的明文策略
- 一个默认跳过的真后端集成测试（逐字段精确核对契约）

**不做：**

- 写路径（`POST /plans`、`PUT`、`DELETE`、`POST /records/confirm`、`/snooze`）
- 中文本地化（`intl` 版本冲突未解）
- release 签名配置
- `GET /records` 的分页与日期范围

---

## Task A — Android 侧：让 release 也能联网

**问题：** 第一轮实测 `aapt2 dump badging` 发现 release APK **没有 INTERNET
权限**——权限只写在 `src/debug/` 与 `src/profile/`，不会进 release 包。且
`ApiConfig.baseUrl` 是明文 HTTP，Android 9+ 默认禁止明文。

**做法：**

- `android/app/src/main/AndroidManifest.xml` 补 `<uses-permission
  android:name="android.permission.INTERNET"/>`
- 新增 `android/app/src/main/res/xml/network_security_config.xml`：
  `base-config` **默认拒绝**明文，只对 `10.0.2.2` / `localhost` / `127.0.0.1`
  三个开发期回环地址开 `domain-config`
- manifest 里 `android:networkSecurityConfig` 指向它
- **没有**用全局 `usesCleartextTraffic="true"`——那个属性会跟着发布包出厂

**验证：** `app/test/android_config_test.dart` 两条护栏（去注释后按行锚定匹配）：

- main manifest 里有 INTERNET 权限
- 明文豁免名单恰好是那三个域、`base-config` 不放行明文、没有
  `usesCleartextTraffic`、没有 `includeSubdomains="true"`

外加一条**跨文件的护栏**：断言 `ApiConfig.baseUrl` 的主机落在豁免名单里——
这是防止"改了 baseUrl 却忘了改明文策略"的那道闸。

**Commit：** `492731e` + `1f1ceba`（护栏从"存在即通过"改成"真的守得住"）

---

## Task B — `ApiClient`：真发 HTTP，失败收敛成 `ApiException`

**做法：**

- 新增 `app/lib/data/api_exception.dart`：`message`（可直接展示给老人的中文）
  + `statusCode`（网络层失败时为 null）
- `ApiClient` 支持注入 `http.Client`（测试用 `MockClient`）与 `timeout`
- `ApiClient` 支持注入 `baseUrl`（默认仍是 `ApiConfig.baseUrl`）——给集成测试
  用，**不改** `ApiConfig` 本身，否则 Task A 那条跨文件护栏会失效
- 失败路径按固定顺序处理：

  ```
  传输层异常 / 超时 → HTTP 状态非 2xx → jsonDecode → 信封 success → 解析 payload
  ```

- **先判 HTTP 状态，再解信封**：422 与 404 不是 `{success,message,data}` 格式
- **按 UTF-8 解响应体**：`jsonDecode(utf8.decode(response.bodyBytes))`。
  `response.body` 用的是响应**声明**的 charset，对中文会静默乱码
- 15 秒超时住在 `ApiClient` 里（见 spec §4.2）

**契约坑（读 `backend/main.py` 读出来的，`docs/api_design.md` 没写）：**

- 422 → `{"detail":[...]}`；404 → `{"detail":"Not Found"}`；业务失败 → 200 +
  `{"success":false,...}`
- `status` 实际只产出 `pending` / `completed` 两个值
- `time` 是无校验的自由字符串，`/plans/today` 用**字符串比较**挑 `next_plan`

**Commit：** `b019567`、`c4ea6e9`（解析失败与超时也收敛成 `ApiException`）

---

## Task C — Provider：走 `ApiClient`，带 `loading` / `error`

**做法：**

- `TodayPlanProvider` / `RecordsProvider` 的 `load()` 调 `ApiClient`
- **`load()` 必须在第一个 `await` 之前同步把 `loading` 置 true**——
  `app.dart` 用 `ChangeNotifierProvider(create: (_) => P()..load())`，首帧能出
  转圈正是因为这一点
- `error` 的类型是 `ApiException?`，赋值路径只有两处（`= null` 与
  `on ApiException` 分支）
- `dispose()` 之后不再 `notifyListeners()`；Provider 自己创建的 `ApiClient`
  由它负责 `close()`
- Provider 公开表面仍是 `load()` + 四个 getter，**没有**新增方法

**Commit：** `2d0b1f5`、`15967a3`（挡住 dispose 之后的 load、`_error` 收紧成
`ApiException`、按 UTF-8 解响应体）

---

## Task D — 页面三态：加载中 > 加载失败 > 内容

**问题（最要紧的一条）：** 此前首页把"还没加载"渲染成「今日无服药计划」、记录页
把"还没加载"渲染成「暂无记录」。**那是在替老人断言"今天不用吃药"。** 假终态比
慢一拍严重得多。

**做法：**

- 新增 `app/lib/pages/load_state_views.dart`：`LoadingView` + `LoadErrorView`
  （图标 + 「加载失败」+ `ApiException.message` 原样透出 + 「重试」按钮）
- `HomePage` / `RecordsPage` 的 `_buildBody` 按三态优先级分支
- `_NextPlanCard` 改成接收 `next` 参数、**不再自己 watch Provider**——这样
  「今日无服药计划」这句话从此**只可能**表示"后端说今天没有下一顿"
- `_retry()` 挡住连点（`Future.timeout` 只放弃等待、**不取消**底层请求，坏网络上
  每多点一下就多挂一条没人管的请求）

**测试（`app/test/pages_test.dart`，本轮新写 5 条 + 5 个假 Provider）：**

1. 错误态渲染 `ApiException` 的 message，且**不**出现「今日无服药计划」
2. 记录页错误态渲染，且**不**出现「暂无记录」
3. 点「重试」确实触发 `load()`——断言**可观察效果**（`loadCount` 递增），不是
   "按钮存在"
4. `loading` 为 true 时**不**渲染错误态（用 `pump()` 而非 `pumpAndSettle()`——
   转圈动画永不停止，后者会让套件挂死）
5. "还没加载"时**不**显示「加载中…」字样——这条是旧写法
   `tp.today?.date ?? '加载中…'` 的真回归测试（旧写法在 `today == null` 时就渲染，
   与 `loading` 无关，所以旧测试没有鉴别力）

**每条都用变异验证过真的会红**，且红的原因是**断言**不是编译错误
（`if (false)` 会破坏 Dart 的空值提升，产生编译错误冒充断言失败——本项目已被
这个坑绊过两次，变异用 `if (error != null && false)`）。

**Commit：** `a04962c`

---

## Task E — 真后端集成测试

**做法：** `app/test/live_backend_test.dart`，默认 `skip`（依赖外部进程的套件不是
套件），用 `SMA_LIVE_BACKEND=1` 开启，可选 `SMA_LIVE_BACKEND_BASE_URL`。

**要点：** 逐字段核对，字段集合**精确相等**——后端多一个或少一个字段都要让测试
变红。这比"关键字段存在"强得多。

**实测结论（对着真 FastAPI + 临时 SQLite 库）：**

- 422 的响应体是 `{"detail":[{"type":"missing","loc":["body","medicines"],...}]}`，
  **没有** `success` 键
- 业务失败是 `200 OK` + `{"success":false,"message":"服药计划不存在","data":null}`
- `/plans/today` 的 `medicines` **不带** `note`（只有 `GET /plans/{id}` 带）

**Commit：** `904772c`

---

## Task F — 终审与收尾

- 对第二轮完整 diff（`e191c0d..HEAD`）做 whole-branch review，聚焦**跨 task
  一致性**：`ApiException` ↔ Provider 的 catch ↔ 页面 UI、mock fixture ↔ 真后端
  形状、可注入的 `baseUrl` 有没有削弱明文护栏
- 从**干净的 HEAD** 重建 APK 并在模拟器上复验：真数据 → 停后端出「加载失败」+
  重试 → 起后端点重试恢复
- `fvm flutter analyze` 0 error；`fvm flutter test` 全绿

### 终审查出的问题（都已修）

reviewer 跑了 98 次工具调用、对着**真后端**跑了 live 集成套件（4/4 过）、并
在 `/tmp` 的副本上做了变异测试。结论：**没有阻断性缺陷**，但有 3 个
should-fix 和若干 nit。

| # | 问题 | 修法 |
|---|---|---|
| ① | 明文护栏只认**第一个** `domain-config cleartextTrafficPermitted="true"` 块。加一个明文块（最自然的升级路径）整套测试照样全绿 | 改成收集**所有**明文块的域名并集；补一条用**合成 XML**（不动真 manifest）钉住"第二个块里的主机也会被抓出来"的用例 |
| ② | `_retry` 里 `if (provider.loading) return;` 这道闸**没有任何测试钉住**，删掉整套测试仍全绿 | 新增「连点两下"重试"不会叠出第二个请求」：真实 Provider + 计数 MockClient，两次点击之间不 pump |
| ③ | `MedicationRecordStatus` 只有三态，把 `unconfirmed` 兜底成 `pending`；而后端**真的**会写出 `unconfirmed` 的记录（`backend/tests/test_api.py` 里有 `add_record(plan, "unconfirmed")`），新的 live 集成测试又把 `unconfirmed` 列进了记录的已知状态集——两个产物自相矛盾 | 枚举改成四态（与 AGENTS.md 的状态契约一致），界面仍把 `pending`/`unconfirmed` 都显示成「待完成」（两者都未完成） |
| ④ | 重叠的 `load()` 会互相覆盖：旧的那次晚返回会用过期数据盖掉新数据，它的 `finally` 还会提前把 `_loading` 置回 `false` | 两个 Provider 加请求序号，只有最新一次请求能改状态；新增「旧请求晚返回时不得覆盖新请求的数据」 |
| ⑤ | 提醒页把数据库行号摆给老人：「现在是 计划 #3」 | 改成「现在是 晚间服药 21:30」（计划名 + 时点），拿不到名字时才退回编号 |
| ⑥ | 若干事实性错误与过时注释 | 逐条改正，见 commit `7512f93` 的正文 |

**三条新测试都做过变异验证**（删掉对应实现 → 真的红，且红的原因是断言而不是
编译错误）：

- 删掉 `if (provider.loading) return;` → 「连点两下"重试"」红
- 去掉请求序号判断 → 「旧请求晚返回时不得覆盖新请求的数据」红
- 明文护栏的"第二个块"用例是**合成 XML**，不去改真的 manifest

### 模拟器复验（对 git 版本，不是对工作树）

从干净的 HEAD（`git status --short app/` 为空）重建 debug APK，装到模拟器，
对着**临时库**后端（`10.0.2.2:8000`）逐条验：

1. 首页显示的是真后端数据：2026-10-28、下一次服药 21:30 / C类药物 × 1、
   08:00 已完成、13:00 已完成、21:30 待完成
2. 记录页显示两条已确认剂量（早间服药 08:00、午间服药 13:00）
3. **杀掉后端 + 冷启动** → 显示「加载失败」+「网络连接失败，请检查网络后重试」
   +「重试」按钮，**没有**出现「今日无服药计划」
4. 重起后端 + 点「重试」→ 数据回来了
5. 提醒页显示「现在是 晚间服药 21:30」

> 第 3 条必须**冷启动**：已经加载成功之后没有任何办法重新拉数据（页面在
> `IndexedStack` 里，切 tab 不会重新请求；下拉刷新在列表不够一屏时
> `maxScrollExtent == 0`，也点不动）。这是已知待办。

---

## 最终状态

| 项 | 结果 |
|---|---|
| `fvm flutter analyze` | No issues found! |
| `fvm flutter test` | 101 passed / 5 skipped / 0 failed |
| 真后端集成测试 | 4/4 通过（`SMA_LIVE_BACKEND=1`） |
| 接通的接口 | `GET /plans/today`、`GET /records` |
| 写路径 | 未接 |
| release APK INTERNET | 已用 `aapt2 dump badging` 实测确认 |

**遗留待办：**

- 写路径与其 UI（建计划 / 确认服药 / 延后提醒）
- **已加载成功之后没有重新拉数据的入口**（无轮询、切实 tab 不刷新、下拉刷新
  在短列表上点不动）——目前只有失败态有重试按钮
- 中文本地化（`flutter_localizations` 把 `intl` 钉在 `^0.20.3`，本项目声明
  `^0.19.0`，冲突未解；注意依赖不止 `RefreshIndicator`，`SnackBar` 与
  `TextFormField` 同样依赖 `MaterialLocalizations`）
- release 签名仍借用 debug 密钥
- 真机调试需把 `ApiConfig.baseUrl` 改成宿主机局域网 IP（明文豁免名单也要跟着加）
- 后端没有 `DELETE /records`：live 集成测试确认的那条记录会留在 `GET /records`
  里（删计划只会把 `records.plan_id` 置空）。所以那个测试**只能对临时库跑**

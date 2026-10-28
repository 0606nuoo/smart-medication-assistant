# Flutter 客户端接入真实后端（只读路径）——设计文档

> 本文记录**已经发生**的事，不是前瞻性计划。实施过程见同目录的
> `2026-10-14-flutter-backend-wiring.md`；第一轮脚手架的设计见
> `2026-10-11-flutter-base-scaffold-design.md`。
>
> 编写日期：2026-10-14

## 1. 意图与 why

第一轮交付了 Flutter 脚手架：`ApiClient` 的两个方法都 `throw UnimplementedError`，
页面读的是 `lib/data/mock/` 下的 `const` 假数据。整套东西在 `flutter test` 下是绿的，
但它从来没有碰过一次网络——**契约是否对得上，无人验证过**。

这一轮把**只读路径**接上真实后端：`GET /plans/today` 与 `GET /records`。
写路径（建计划 / 确认服药 / 延后提醒）留到下一轮。

## 2. 范围

**做：**

- `ApiClient` 变成真 HTTP 客户端，所有失败路径收敛成一种异常
- 两个 Provider 改为调用 `ApiClient`，不再读 mock fixture
- 页面区分「加载中 / 加载失败 / 内容」三态
- Android 侧补齐联网所需的网络权限与明文策略
- 一个默认跳过的真后端集成测试

**不做：**

- 写路径与其 UI
- 中文本地化（`MaterialApp` 仍不声明 locale，Material 自带文案在中文系统下显示英文）
- release 签名配置
- `GET /records` 的分页 / 日期范围

## 3. 契约的三个坑（读 `backend/main.py` 读出来的，文档里没写）

### 3.1 422 / 404 不是信封格式

业务失败一律 HTTP 200 + `{success:false, message, data}`，但：

- **HTTP 422**（Pydantic 参数校验失败）返回 FastAPI 原生的 `{"detail":[...]}`
- **HTTP 404** 返回 `{"detail":"Not Found"}`

**客户端必须先判 HTTP 状态，再解信封。** 反过来（先解再判）会让一次参数
校验失败被当成正常响应解析，产出垃圾数据而不报错。

实测（2026-10-14）：

```
HTTP/1.1 422 Unprocessable Content
{"detail":[{"type":"missing","loc":["body","medicines"],...}]}
```

业务失败则是：

```
HTTP/1.1 200 OK
{"success":false,"message":"服药计划不存在","data":null}
```

### 3.2 `status` 实际只有两个值

`docs/api_design.md` §3.2 列了四个值，§6.1 说迟确认会记 `delayed`；但
`backend/main.py` 只写 `"completed"` 与 `"pending"`。实测临时库的
`DISTINCT status` = `['completed','pending']`。

`delayed` / `unconfirmed` 在代码里只出现在**查询与过滤**中，是只读防御。
Dart 侧保留四态枚举（状态契约里有它、数据库也没有 CHECK 约束），但**不要写
依赖收到它们的 UI 分支**。

### 3.3 `time` 是无校验的自由字符串

`/plans/today` 用**字符串比较**挑 `next_plan`（`row["time"] >= current_time`）。
`POST /plans` 不校验 `HH:MM`，所以 `"9:00"` 会排在 `"10:00"` 后面而挑错下一顿。
**发计划时必须补零**。

## 4. 设计决定

### 4.1 `ApiException`：所有失败收敛成一种异常

`app/lib/data/api_exception.dart`。页面层只 catch 这一种类型——网络不通、
超时、HTTP 非 2xx、`success:false`、JSON 解不开、**以及后端返回的畸形
payload**（`data` 是 `{}`、字段类型漂移等导致 `fromJson` 的硬 cast 抛
`_TypeError`）全部走它。

`lib/` 里不 import `dart:io`，也不 import `package:http`。页面不需要知道
`SocketException` 长什么样。

失败路径按**顺序**处理，这个顺序是本任务的核心：

```
传输层异常 / 超时 → HTTP 状态非 2xx → jsonDecode → 信封 success → 解析 payload
```

每一层都有专门的失败消息，且都能给用户看。

### 4.2 超时是传输层策略，住在 `ApiClient` 里

`http.Client` 没有默认超时。挂起的连接会让页面永远转圈——对一个老年用户，
无限转圈比报错更糟（连不上网的 WiFi、电梯、弱 rural 信号都不罕见）。

超时放在 `ApiClient` 而不是 Provider，因为：放在 Provider 意味着第四个接口
就会忘记；放在 Provider 还意味着页面层要去处理 `dart:async` 的
`TimeoutException`，恰好破坏 §4.1 的分层。

> `Future.timeout` **不会取消底层请求**——挂起的 socket 仍占着 client 直到
> 它自己结束。页面的重试按钮因此挡掉了连点：Provider 的 `loading` 已被同步
> 置 true，坏网络上每多点一下就多挂一条没人管的请求。

### 4.3 Provider 的公开表面冻结在 `load()` + 四个 getter

`TodayPlanProvider` / `RecordsProvider` 只有 `load()`、`today`/`records`、
`loading`、`error`。`load()` **必须在第一个 `await` 之前同步把 `loading`
置 true**——`app.dart` 用的是 `ChangeNotifierProvider(create: (_) => P()..load())`，
首帧能出转圈**正是因为**这一点。两条测试钉住这个不变量。

`error` 的类型是 `ApiException?` 而非 `Object?`：赋值路径只有 `= null` 与
`on ApiException` 分支里的 `= e` 两处，`Object?` 严格比现实更宽却换不来任何
东西，却给 UI 留了"写出一个运行时会崩的 cast"的口子。

### 4.4 页面的三态优先级：加载中 > 加载失败 > 内容

`app/lib/pages/load_state_views.dart` 提供 `LoadingView` 与 `LoadErrorView`，
两个页面共用。

这条顺序是有语义负担的，不只是样式问题：

- **加载中**时绝不出现「今日无服药计划」；
- **加载失败**时把 `ApiException.message` 原样透出（它已经是能直接给老人
  看的中文），再给一颗「重试」按钮；
- 只有**真的拿到数据**之后，「今日无服药计划」才表示"后端说今天没有下一顿"。

在此之前，首页把"还没加载"渲染成「今日无服药计划」、记录页把"还没加载"
渲染成「暂无记录」——**那是在替老人断言"今天不用吃药"**。假终态比慢一拍
严重得多。

`_NextPlanCard` 因此改成接收 `next` 参数、不再自己 watch Provider：
「今日无服药计划」这句话从此只有一种含义。

### 4.5 Android 侧：按域放行明文，不全局放行

`ApiConfig.baseUrl` 是 `http://10.0.2.2:8000`（模拟器访问宿主回环的别名），
是明文 HTTP。Android 9+ 默认禁止明文。

`network_security_config.xml` 用 `base-config` **默认拒绝**明文，只对三个
开发期回环地址（`10.0.2.2` / `localhost` / `127.0.0.1`）开
`domain-config`。这是服药类应用该有的默认值——**不是**全局
`usesCleartextTraffic="true"`，那个属性会跟着发布包出厂。

主 manifest 还必须自己声明 `INTERNET`：只写在 `src/debug/` 与
`src/profile/` 里的权限**不会**进入 release 包。第一轮用 `aapt2 dump badging`
实测过 release APK——它当时确实没有 INTERNET。

### 4.6 `ApiConfig` 不改成环境变量

`ApiConfig.baseUrl` 保持编译期 `const`。集成测试需要指向 `127.0.0.1`，
做法是给 `ApiClient` 加一个可选的 `baseUrl` 构造参数（默认仍是
`ApiConfig.baseUrl`），**不动** `ApiConfig` 本身。

因为 `android_config_test.dart` 有一条护栏：断言 `ApiConfig.baseUrl` 的主机
在明文豁免名单里。把它改成 `String.fromEnvironment` 会让这条护栏在集成测试
运行时按测试参数判定，而不是按生产值判定——护栏就废了。

## 5. 被推翻的旧结论

**`mock_today_plan.dart` 里 `note` 字段的注释曾说是错的。** 它写「真实接口是
有的(见 POST /plans)」——但 `POST /plans` 是**请求体**，不构成"响应里有什么"
的证据。实测 `/plans/today` 的 `medicines` **不带** `note`（只有
`GET /plans/{id}` 带）。

**字段保留**（它刻意跑 `Medicine.note` 的可选分支，且有断言钉着），**注释改正**。

## 6. 验收

- `fvm flutter analyze` 0 error
- `fvm flutter test` 全绿（真后端集成测试默认 skip）
- `fvm flutter build apk --debug` 与 `--release` 均产出 APK，且 release APK
  的 `aapt2 dump badging` 里能看到 `android.permission.INTERNET`
- 集成测试打开后，对着真后端逐字段核对：字段集合**精确相等**，后端多一个或少
  一个字段都要让测试变红

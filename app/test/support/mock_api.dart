import 'dart:async';
import 'dart:convert';

import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_medication_assistant/data/api_client.dart';
import 'package:smart_medication_assistant/data/mock/mock_records.dart';
import 'package:smart_medication_assistant/data/mock/mock_today_plan.dart';
import 'package:smart_medication_assistant/state/records_provider.dart';
import 'package:smart_medication_assistant/state/today_plan_provider.dart';

/// MockClient 的模拟响应延迟。
///
/// 不是为了"更像真的网络"，而是为了保住 `pages_test.dart` 里两条冷启动用例：
/// 它们只 `pump()` 一帧就断言"加载中…"。`MockClient` 的 handler 一旦是纯
/// `async` 函数（只靠 microtask 返回），响应就会在**同一次 `pump()` 的
/// microtask 刷新里**完成，`load()` 在第一帧之内就跑完，"加载中…" 立刻被
/// 换成真实内容 —— 那两条用例会从"钉住加载态"退化成"断言一个恰好为真的
/// 东西"，实现里的加载态从此再没被测到。真实 HTTP 请求要跨事件循环。
///
/// 靠的是"挂着一个 Timer"这件事本身，而不是 20 这个数：把值改成
/// `Duration.zero` 两条用例照样过，彻底删掉 `await Future.delayed(...)`
/// 两条立刻红。20ms 只保证它远小于 `pumpAndSettle()` 单次推进的 100ms，
/// 所以 settle 仍然等得到它。
const Duration mockApiLatency = Duration(milliseconds: 20);

/// 造一个只会回固定 body 的 MockClient。
http.Client mockClientReturning(Object body, {int statusCode = 200}) {
  return MockClient((request) async {
    await Future<void>.delayed(mockApiLatency);
    return jsonResponse(body, statusCode);
  });
}

/// 把 body 编码成 JSON 响应。
///
/// `content-type` **不能省**：`http.Response(String body, ...)` 按响应头里的
/// charset 选编码器，没有 `content-type` 时它退回 latin1，而 latin1 编不了
/// "早间服药"这种汉字，会在构造 Response 时抛
/// `Invalid argument (string): Contains invalid characters`。
/// 那个异常发生在 MockClient 的 handler 里，ApiClient 会把 handler 抛出的
/// 任何东西都当成传输失败收敛成"网络连接失败，请检查网络后重试" —— 症状
/// 离病因十万八千里，非常难查。所以所有 MockClient 的响应都走这一个出口。
http.Response jsonResponse(Object body, int statusCode) => http.Response(
      jsonEncode(body),
      statusCode,
      headers: {'content-type': 'application/json'},
    );

/// 今日计划用的 MockClient：响应体就是 `lib/data/mock/mock_today_plan.dart`。
///
/// fixture 本身没被改过一个字，它只是从"Provider 直接读的常量"变成了
/// "MockClient 回的 JSON"，解析链依旧是 `ApiClient` → `fromJson`。
http.Client mockTodayPlanClient() => mockClientReturning({
      'success': true,
      'message': '获取成功',
      'data': mockTodayPlanJson,
    });

/// 服药记录用的 MockClient：响应体就是 `lib/data/mock/mock_records.dart`。
http.Client mockRecordsClient() => mockClientReturning({
      'success': true,
      'message': '获取成功',
      'data': mockRecordsJson,
    });

/// 注入 [mockTodayPlanClient] 的 TodayPlanProvider。
TodayPlanProvider mockTodayPlanProvider() =>
    TodayPlanProvider(api: ApiClient(client: mockTodayPlanClient()));

/// 注入 [mockRecordsClient] 的 RecordsProvider。
RecordsProvider mockRecordsProvider() =>
    RecordsProvider(api: ApiClient(client: mockRecordsClient()));

/// 业务失败（HTTP 200 + `success:false`）的 MockClient，`message` 会原样出现在
/// `ApiException.message` 里，用来钉住 Provider 确实把后端文案带了出来。
http.Client mockBusinessFailureClient(String message) => mockClientReturning(
      {'success': false, 'message': message, 'data': null},
    );

/// 非 2xx 的 MockClient，body 用 FastAPI 的 `{"detail": ...}` 形状。
http.Client mockErrorStatusClient(int statusCode) =>
    mockClientReturning({'detail': 'Not Found'}, statusCode: statusCode);

/// 第一次调用业务失败、第二次起返回 [data] 的 MockClient，专门用来驱动重试。
http.Client mockFlakyClient(Object data, {required String failureMessage}) {
  var calls = 0;
  return MockClient((request) async {
    calls++;
    await Future<void>.delayed(mockApiLatency);
    return jsonResponse(
      calls == 1
          ? {'success': false, 'message': failureMessage, 'data': null}
          : {'success': true, 'message': '获取成功', 'data': data},
      200,
    );
  });
}

/// [mockFlakyClient] 的今日计划版：先失败一次，之后回 [mockTodayPlanJson]。
http.Client mockFlakyTodayPlanClient({String failureMessage = '查询失败'}) =>
    mockFlakyClient(mockTodayPlanJson, failureMessage: failureMessage);

/// 响应要等 [gate] 被 complete 之后才回来的 MockClient，用来把
/// "load() 还在路上" 这个中间态钉住 —— 比如"请求还没回来 Provider 就被
/// dispose 了"这种场景，没有闸门是造不出来的。
///
/// gate complete 之后回的是 [mockTodayPlanJson]。
({http.Client client, Completer<void> gate}) mockGatedTodayPlanClient() {
  final gate = Completer<void>();
  final client = MockClient((request) async {
    await gate.future;
    return jsonResponse(
      {'success': true, 'message': '获取成功', 'data': mockTodayPlanJson},
      200,
    );
  });
  return (client: client, gate: gate);
}

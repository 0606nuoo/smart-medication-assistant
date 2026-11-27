import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_medication_assistant/config/api_config.dart';
import 'package:smart_medication_assistant/data/api_client.dart';
import 'package:smart_medication_assistant/data/api_exception.dart';
import 'package:smart_medication_assistant/data/mock/mock_records.dart';
import 'package:smart_medication_assistant/data/mock/mock_today_plan.dart';
import 'package:smart_medication_assistant/models/medication_plan.dart';
import 'package:smart_medication_assistant/models/medication_record.dart';

/// 造一个只会回固定 body 的 MockClient，并顺手记下它收到的请求。
({http.Client client, List<http.Request> requests}) mockReturning(
  Object body,
  int statusCode,
) {
  final requests = <http.Request>[];
  final client = MockClient((request) async {
    requests.add(request);
    return http.Response(jsonEncode(body), statusCode,
        headers: {'content-type': 'application/json'});
  });
  return (client: client, requests: requests);
}

void main() {
  group('ApiClient 成功路径', () {
    test('fetchTodayPlan 解析 200 + success:true 的业务信封', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': mockTodayPlanJson},
        200,
      );

      final plan =
          await ApiClient(client: mock.client).fetchTodayPlan();

      expect(plan.date, '2026-10-11');
      expect(plan.plans, hasLength(3));
      expect(plan.plans.first.planId, 1);
      expect(plan.plans.first.time, '08:00');
      expect(plan.plans.first.status, MedicationPlanStatus.completed);
      expect(plan.plans.last.status, MedicationPlanStatus.pending);
      expect(plan.nextPlan, isNotNull);
      expect(plan.nextPlan!.title, '晚间服药');
      expect(plan.nextPlan!.medicines, hasLength(2));
      expect(plan.nextPlan!.medicines!.last.note, '饭后');
    });

    test('fetchTodayPlan 请求的是 baseUrl 下的 /plans/today', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': mockTodayPlanJson},
        200,
      );

      await ApiClient(client: mock.client).fetchTodayPlan();

      expect(mock.requests, hasLength(1));
      expect(mock.requests.single.method, 'GET');
      expect(mock.requests.single.url.toString(),
          '${ApiConfig.baseUrl}/plans/today');
    });

    test('fetchRecords 把 data 里的每个分组映射成 RecordsGroup', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': mockRecordsJson},
        200,
      );

      final groups = await ApiClient(client: mock.client).fetchRecords();

      expect(groups, hasLength(2));
      expect(groups.first.date, '2026-10-11');
      expect(groups.first.records, hasLength(3));
      expect(groups.first.records.first.time, '08:00');
      expect(groups.first.records.first.title, '早间服药');
      expect(groups.first.records.first.status, MedicationRecordStatus.completed);
      // 计划已删除的记录:title 为 null,不能被解析崩。
      expect(groups.last.records[1].title, isNull);
      expect(groups.last.records[1].status, MedicationRecordStatus.delayed);
    });

    test('fetchRecords 请求的是 baseUrl 下的 /records', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': mockRecordsJson},
        200,
      );

      await ApiClient(client: mock.client).fetchRecords();

      expect(mock.requests.single.method, 'GET');
      expect(mock.requests.single.url.toString(), '${ApiConfig.baseUrl}/records');
    });

    test('data 为空列表时返回空列表,不是 null', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': <Map<String, dynamic>>[]},
        200,
      );

      expect(await ApiClient(client: mock.client).fetchRecords(), isEmpty);
    });
  });

  group('ApiClient 业务失败（HTTP 200 + success:false）', () {
    test('fetchTodayPlan 抛出带后端 message 的 ApiException', () async {
      final mock = mockReturning(
        {'success': false, 'message': '查询失败', 'data': null},
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()
            .having((e) => e.message, 'message', contains('查询失败'))
            .having((e) => e.statusCode, 'statusCode', 200)),
      );
    });

    test('fetchRecords 抛出带后端 message 的 ApiException', () async {
      final mock = mockReturning(
        {'success': false, 'message': '记录查询失败', 'data': null},
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchRecords(),
        throwsA(isA<ApiException>()
            .having((e) => e.message, 'message', contains('记录查询失败'))),
      );
    });

    test('200 但信封形状不对（不是 Map）也抛 ApiException，不漏原生异常',
        () async {
      final mock = mockReturning(<dynamic>['不是信封'], 200);

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()),
      );
    });

    test('200 但 data 不是对象时抛 ApiException', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': '不是对象'},
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>().having((e) => e.statusCode, 'statusCode', 200)),
      );
    });
  });

  // 外层形状对了不代表内容能解析：TodayPlan.fromJson / RecordsGroup.fromJson
  // 里面是一串硬 cast（as String / as List<dynamic>），字段缺失或类型漂移会
  // 抛 _TypeError 而不是 ApiException。Task C 的 Provider 只 catch
  // `on ApiException`，漏出去就是未处理异步异常 + 老人看到红屏。
  group('ApiClient 解析失败也收敛成 ApiException（不漏 _TypeError）', () {
    test('today 的 data 缺 date 时抛 ApiException，不是 _TypeError', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': <String, dynamic>{}},
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', 200)
            .having((e) => e.message, 'message', isNotEmpty)),
      );
    });

    test('today 的 plans 不是列表时抛 ApiException', () async {
      final mock = mockReturning(
        {
          'success': true,
          'message': '获取成功',
          'data': {'date': '2026-10-11', 'plans': 'nope'},
        },
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()),
      );
    });

    test('today 的 next_plan 缺字段时抛 ApiException', () async {
      final mock = mockReturning(
        {
          'success': true,
          'message': '获取成功',
          'data': {
            'date': '2026-10-11',
            'next_plan': {'plan_id': 3},
            'plans': <Map<String, dynamic>>[],
          },
        },
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()),
      );
    });

    test('records 的 data 为 null 时抛 ApiException', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': null},
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchRecords(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', 200)),
      );
    });

    test('records 的某个元素不是 Map 时抛 ApiException', () async {
      final mock = mockReturning(
        {'success': true, 'message': '获取成功', 'data': ['oops']},
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchRecords(),
        throwsA(isA<ApiException>()),
      );
    });

    test('records 的某个元素缺 records 字段时抛 ApiException', () async {
      final mock = mockReturning(
        {
          'success': true,
          'message': '获取成功',
          'data': [
            {'date': '2026-10-11'},
          ],
        },
        200,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchRecords(),
        throwsA(isA<ApiException>()),
      );
    });
  });

  group('ApiClient 非 2xx（必须先判状态码再解业务信封）', () {
    // 这一组是整个任务存在的理由：FastAPI 的 422/404 返回的是
    // {"detail": ...}，不是 {success, message, data}。如果实现先解信封再判
    // 状态，422 会被当成一个"success 字段缺失"的普通业务失败。

    test('422 的 detail 列表不会被当成业务信封解析', () async {
      final mock = mockReturning(
        {
          'detail': [
            {
              'loc': ['query', 'date'],
              'msg': 'field required',
              'type': 'value_error.missing',
            }
          ],
        },
        422,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', 422)
            .having((e) => e.message, 'message', contains('422'))),
      );
    });

    // 反向钉死：即使 422 的 body 里恰好带了一个能解析成功的合法信封，
    // 也必须按状态码判定失败。少了"先判状态码"这一步的实现会在这个用例
    // 里**成功返回**并让测试变红，而不是"以断言失败的样子"蒙混过关。
    test('422 的 body 即使带着合法信封也仍然判失败', () async {
      final mock = mockReturning(
        {
          'detail': [
            {'loc': ['query'], 'msg': 'field required', 'type': 'missing'},
          ],
          'success': true,
          'message': '获取成功',
          'data': mockTodayPlanJson,
        },
        422,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', 422)),
      );
    });

    test('fetchRecords 的 422 同样抛 ApiException', () async {
      final mock = mockReturning(
        {
          'detail': [
            {'loc': ['query'], 'msg': 'field required', 'type': 'missing'},
          ],
        },
        422,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchRecords(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', 422)),
      );
    });

    test('404 的 {"detail":"Not Found"} 抛 ApiException', () async {
      final mock = mockReturning({'detail': 'Not Found'}, 404);

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', 404)
            // 钉住"这是状态码分支的文案"：少了先判状态码这一步时，detail 里
            // 没有 message，实现会退回到通用的"请求失败"文案。
            .having((e) => e.message, 'message', contains('404'))),
      );
    });

    test('404 的 body 即使带着合法信封也仍然判失败', () async {
      final mock = mockReturning(
        {
          'detail': 'Not Found',
          'success': true,
          'message': '获取成功',
          'data': mockTodayPlanJson,
        },
        404,
      );

      await expectLater(
        ApiClient(client: mock.client).fetchTodayPlan(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', 404)),
      );
    });

    // 这条同时钉住"状态码分支在 jsonDecode 之前"：body 根本不是 JSON，
    // 如果实现先解 jsonDecode，就会得到"无法解析"的文案而不是状态码文案。
    test('500 且 body 不是 JSON 也抛 ApiException', () async {
      final client = MockClient((request) async => http.Response('<html>500</html>', 500));

      await expectLater(
        ApiClient(client: client).fetchTodayPlan(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', 500)
            .having((e) => e.message, 'message', contains('服务器暂时不可用'))),
      );
    });

    test('200 但 body 不是 JSON 也抛 ApiException', () async {
      final client = MockClient((request) async => http.Response('not json', 200));

      await expectLater(
        ApiClient(client: client).fetchRecords(),
        throwsA(isA<ApiException>()),
      );
    });
  });

  group('ApiClient 传输层失败（页面不该看到 dart:io / http 的原生异常）', () {
    test('SocketException 被包装成 ApiException', () async {
      final client = MockClient((request) async =>
          throw const SocketException('Connection refused'));

      await expectLater(
        ApiClient(client: client).fetchTodayPlan(),
        throwsA(isA<ApiException>()),
      );
    });

    test('ClientException 被包装成 ApiException', () async {
      final client = MockClient((request) async =>
          throw http.ClientException('Connection closed', request.url));

      await expectLater(
        ApiClient(client: client).fetchRecords(),
        throwsA(isA<ApiException>()),
      );
    });

    test('TimeoutException 被包装成 ApiException', () async {
      final client = MockClient((request) async =>
          throw TimeoutException('timeout', const Duration(seconds: 5)));

      await expectLater(
        ApiClient(client: client).fetchTodayPlan(),
        throwsA(isA<ApiException>()),
      );
    });

    test('传输失败不携带状态码（statusCode 为 null）', () async {
      final client = MockClient((request) async => throw http.ClientException('boom'));

      await expectLater(
        ApiClient(client: client).fetchTodayPlan(),
        throwsA(isA<ApiException>()
            .having((e) => e.statusCode, 'statusCode', isNull)
            .having((e) => e.message, 'message', isNotEmpty)),
      );
    });

    // 真实世界里最该防的传输失败：连接既不报错也不返回（弱 rural 信号、
    // 电梯、门户 WiFi）。`http.Client` 自己没有超时，handler 永远不完成时
    // future 就永远挂着，页面会一直转圈。这里钉住 ApiClient 自己带 .timeout。
    //
    // 为了让这条测试不必真等 15 秒，注入一个很短的 timeout。注意外层还挂了一个
    // 5 秒的 .timeout：ApiClient 万一忘了自己的 .timeout，这个 future 永远不
    // 完成，靠外层兜底在 5 秒处炸掉，而不是让整个测试跑到 flutter_test 的
    // 默认 30 秒上限才红。
    test('永不返回的请求会被超时打断，收敛成 statusCode 为 null 的 ApiException',
        () async {
      final never = Completer<http.Response>();
      final client = MockClient((request) => never.future);

      final Object? caught = await ApiClient(
        client: client,
        timeout: const Duration(milliseconds: 50),
      )
          .fetchTodayPlan()
          .timeout(const Duration(seconds: 5))
          .then<Object?>((_) => null, onError: (Object e) => e);

      expect(caught, isA<ApiException>());
      expect((caught as ApiException).statusCode, isNull);
      expect(caught.message, isNotEmpty);
    });
  });

  // 响应头里**声明**的 charset 是可以撒谎的，而 `response.body` 恰恰是按
  // 声明解码的 —— 声明成 iso-8859-1 时，一个 UTF-8 的中文 JSON 会**成功**
  // 解析，只是每个字都变成乱码，全程不报任何错。老人看到的是
  // "æéæè¯"，没有任何提示说明数据坏了。JSON 按规范就是 UTF-8，所以
  // 实现必须绕开响应头、自己解字节。
  group('ApiClient 不轻信响应头里声明的 charset', () {
    test('声明成 iso-8859-1 的中文 JSON 仍按 UTF-8 解出原文', () async {
      final client = MockClient((request) async => http.Response.bytes(
            utf8.encode(jsonEncode({
              'success': true,
              'message': '获取成功',
              'data': mockTodayPlanJson,
            })),
            200,
            headers: {
              'content-type': 'application/json; charset=iso-8859-1',
            },
          ));

      final plan = await ApiClient(client: client).fetchTodayPlan();

      expect(plan.nextPlan!.title, '晚间服药');
      expect(plan.nextPlan!.medicines!.first.name, 'A类药物');
      expect(plan.nextPlan!.medicines!.last.note, '饭后');
    });

    test('records 侧同样不受错误 charset 影响', () async {
      final client = MockClient((request) async => http.Response.bytes(
            utf8.encode(jsonEncode({
              'success': true,
              'message': '获取成功',
              'data': mockRecordsJson,
            })),
            200,
            headers: {'content-type': 'application/json; charset=gbk'},
          ));

      final groups = await ApiClient(client: client).fetchRecords();

      expect(groups.first.records.first.title, '早间服药');
      expect(groups.last.records.first.title, '早间服药');
    });
  });

  // 刻意不钉 10.0.2.2 这个字面量:它是模拟器专用的,真机要换局域网 IP,
  // 把测试钉在这里等于给下一个改真机的人留一颗地雷。改为只断言"是一个
  // 格式合法的绝对 http(s) URL"——空串或写坏的值照样会红。
  test('baseUrl 是一个格式合法的绝对 http(s) URL', () {
    expect(ApiConfig.baseUrl, isNotEmpty);
    expect(ApiConfig.baseUrl,
        anyOf(startsWith('http://'), startsWith('https://')));
  });
}

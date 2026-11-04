import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:smart_medication_assistant/data/api_client.dart';
import 'package:smart_medication_assistant/data/api_exception.dart';
import 'package:smart_medication_assistant/data/mock/mock_today_plan.dart';
import 'package:smart_medication_assistant/models/medication_plan.dart';
import 'package:smart_medication_assistant/models/medication_record.dart';
import 'package:smart_medication_assistant/state/records_provider.dart';
import 'package:smart_medication_assistant/state/today_plan_provider.dart';

import 'support/mock_api.dart';

/// 一份合法但日期不同的今日计划。
///
/// 复用真 fixture，只换 `date`——这样"哪一次请求的数据留下来了"可以直接
/// 从 `today.date` 上读出来，不用去比对整棵 JSON。
Map<String, dynamic> _planOn(String date) => {
      ...mockTodayPlanJson,
      'date': date,
    };

void main() {
  group('TodayPlanProvider', () {
    test('初始 state: today null, loading false, error null', () {
      final p = mockTodayPlanProvider();
      expect(p.today, isNull);
      expect(p.loading, isFalse);
      expect(p.error, isNull);
    });

    test('load() 后 today 被填充,且 next_plan 嵌套结构解析正确', () async {
      final p = mockTodayPlanProvider();
      await p.load();
      expect(p.today, isNotNull);
      expect(p.today!.date, isNotEmpty);
      expect(p.today!.plans, isNotEmpty);

      // 断言值全部取自 lib/data/mock/mock_today_plan.dart 的实际内容,
      // 覆盖 TodayPlan -> MedicationPlan -> Medicine 这条唯一的嵌套解析链。
      final next = p.today!.nextPlan;
      expect(next, isNotNull);
      expect(next!.planId, 3);
      expect(next.title, '晚间服药');
      expect(next.time, '20:00');
      expect(next.status, MedicationPlanStatus.pending);
      expect(next.medicines, hasLength(2));

      final first = next.medicines![0];
      expect(first.medicineId, 1);
      expect(first.name, 'A类药物');
      expect(first.count, 1);
      expect(first.note, isNull); // fixture 里没有 note,走可选字段的 null 分支

      final second = next.medicines![1];
      expect(second.medicineId, 2);
      expect(second.name, 'B类药物');
      expect(second.count, 2);
      expect(second.note, '饭后'); // fixture 里显式给了 note

      // plans 同样做值钉死:数量固定为 3,防止漏掉一条也能蒙混过关。
      // status 必须钉成 completed 而不是 pending —— fromString 对无法识别的
      // 字符串一律回退 pending,钉 pending 的话 fixture 里状态写错也测不出来。
      final plans = p.today!.plans;
      expect(plans, hasLength(3));

      expect(plans.first.planId, 1);
      expect(plans.first.time, '08:00');
      expect(plans.first.status, MedicationPlanStatus.completed);

      expect(plans[1].planId, 2);
      expect(plans[1].time, '13:00');
      expect(plans[1].status, MedicationPlanStatus.completed);

      final last = plans.last;
      expect(last.planId, 3);
      expect(last.time, '20:00');
      expect(last.status, MedicationPlanStatus.pending);
    });

    test('load() 期间 loading=true,完成后 loading=false', () async {
      final p = mockTodayPlanProvider();
      final futures = <Future<void>>[p.load()];
      expect(p.loading, isTrue);
      await Future.wait(futures);
      expect(p.loading, isFalse);
    });
  });

  group('RecordsProvider', () {
    test('初始 records empty', () {
      expect(mockRecordsProvider().records, isEmpty);
    });

    test('load() 后 records 分组与每条记录都按 fixture 钉死', () async {
      final p = mockRecordsProvider();
      await p.load();

      // 断言值全部取自 lib/data/mock/mock_records.dart 的实际内容。
      expect(p.records, hasLength(2));
      expect(p.records.first.date, '2026-10-11');
      expect(p.records.last.date, '2026-10-10');

      final today = p.records.first.records;
      expect(today, hasLength(3));
      expect(today[0].time, '08:00');
      expect(today[0].title, '早间服药');
      expect(today[0].status, MedicationRecordStatus.completed);
      expect(today[1].time, '13:00');
      expect(today[1].title, '午间服药');
      expect(today[1].status, MedicationRecordStatus.completed);
      expect(today[2].time, '20:00');
      expect(today[2].title, '晚间服药');
      expect(today[2].status, MedicationRecordStatus.pending);

      // status 钉 completed/delayed 而非 pending:fromString 对无法识别的字符串
      // 一律回退 pending,钉 pending 的话 fixture 里状态写错也测不出来。
      final yesterday = p.records.last.records;
      expect(yesterday, hasLength(3));
      expect(yesterday[0].time, '08:00');
      expect(yesterday[0].title, '早间服药');
      expect(yesterday[0].status, MedicationRecordStatus.completed);
      expect(yesterday[1].time, '13:00');
      expect(yesterday[1].title, isNull); // 计划已删除,名称快照取不回来
      expect(yesterday[1].status, MedicationRecordStatus.delayed);
      expect(yesterday[2].time, '20:00');
      expect(yesterday[2].title, '晚间服药');
      expect(yesterday[2].status, MedicationRecordStatus.completed);
    });

    test('load() 期间 loading=true,完成后 loading=false 且 error null', () async {
      final p = mockRecordsProvider();
      final futures = <Future<void>>[p.load()];
      expect(p.loading, isTrue);
      await Future.wait(futures);
      expect(p.loading, isFalse);
      expect(p.error, isNull);
    });
  });

  // error 分支到这里才第一次真正可达：Provider 之前解析的是已知的 const mock
  // 字面量，永远不会抛。接上 ApiClient 之后返回体真的可能失败，这组用例就是
  // 当初两个 Provider 头部注释里承诺要补的那批。
  //
  // 对老人来说"转圈永远不停"比"报错"更糟：所以每条用例除了钉住 error 非空，
  // 还要钉住 loading 一定回到 false（finally 复位），否则页面会一直假装在加载。
  group('Provider 的 error 分支（真实网络之后第一次可达）', () {
    test('TodayPlan 业务失败 success:false 时 error 非 null、loading 回 false',
        () async {
      final p = TodayPlanProvider(
        api: ApiClient(client: mockBusinessFailureClient('查询失败')),
      );

      final futures = <Future<void>>[p.load()];
      await Future.wait(futures);

      // `error` 的类型已经是 ApiException?，直接取 .message 即可，
      // 不需要 `(p.error! as ApiException)` 那种运行时强转。
      expect(p.error, isNotNull);
      expect(p.error!.message, contains('查询失败'));
      expect(p.loading, isFalse);
      expect(p.today, isNull);
    });

    test('TodayPlan 非 2xx 时 error 非 null、loading 回 false', () async {
      final p = TodayPlanProvider(
        api: ApiClient(client: mockErrorStatusClient(503)),
      );

      await p.load();

      expect(p.error, isA<ApiException>()
          .having((e) => e.statusCode, 'statusCode', 503));
      expect(p.loading, isFalse);
      expect(p.today, isNull);
    });

    test('Records 业务失败 success:false 时 error 非 null、loading 回 false',
        () async {
      final p = RecordsProvider(
        api: ApiClient(client: mockBusinessFailureClient('记录查询失败')),
      );

      final futures = <Future<void>>[p.load()];
      await Future.wait(futures);

      expect(p.error, isNotNull);
      expect(p.error!.message, contains('记录查询失败'));
      expect(p.loading, isFalse);
      expect(p.records, isEmpty);
    });

    test('Records 非 2xx 时 error 非 null、loading 回 false', () async {
      final p = RecordsProvider(
        api: ApiClient(client: mockErrorStatusClient(500)),
      );

      await p.load();

      expect(p.error, isA<ApiException>()
          .having((e) => e.statusCode, 'statusCode', 500));
      expect(p.loading, isFalse);
    });

    // 重试（Task D 会加按钮）必须能清掉上一次的错误，否则老人重试成功后
    // 页面还挂着上一轮的报错文案。
    test('失败后重试成功：新一轮 load() 先清空 error，成功后 error 回到 null',
        () async {
      final p = TodayPlanProvider(
        api: ApiClient(client: mockFlakyTodayPlanClient()),
      );

      await p.load();
      expect(p.error, isNotNull);

      final futures = <Future<void>>[p.load()];
      expect(p.error, isNull, reason: '新一轮 load 开头必须把 error 清空');
      await Future.wait(futures);
      expect(p.error, isNull);
      expect(p.today, isNotNull);
    });
  });

  group('Provider.dispose() 的 http.Client 所有权', () {
    test('注入的 client 不属于 Provider：dispose() 不得关掉它', () {
      final client = _CloseRecordingClient();
      final p = TodayPlanProvider(api: ApiClient(client: client));

      p.dispose();

      expect(client.isClosed, isFalse,
          reason: 'client 是注入进来的，归调用方所有；从别人手里关掉它，'
              '会让复用同一个 client 的别的调用方在半路上炸掉');
    });

    test('RecordsProvider 同样不关掉注入的 client', () {
      final client = _CloseRecordingClient();
      final p = RecordsProvider(api: ApiClient(client: client));

      p.dispose();

      expect(client.isClosed, isFalse);
    });

    // 自建的 client（`TodayPlanProvider()` 零参）必须被关掉，否则每开一次页面
    // 就漏一个连接池。这一半只能间接验证：`http.Client` 没有可观测的关闭状态，
    // 而 Provider 也没有暴露 `_api`，能钉住的就是"dispose 不抛"。
    test('零参构造的 Provider dispose() 不抛异常（自建 client 被关掉）', () {
      expect(() => TodayPlanProvider().dispose(), returnsNormally);
      expect(() => RecordsProvider().dispose(), returnsNormally);
    });
  });

  // 两次 load() 重叠时，旧的那次完全可能比新的那次更晚返回。
  //
  // 没有请求序号的话，旧请求会用自己那份**过期**的数据覆盖新请求的数据，
  // 而它的 `finally` 还会把 `_loading` 提前置回 false（此时新请求还在飞）——
  // 页面于是提前退出加载态，掉进"既没在加载、也没报错、却仍然没有数据"。
  //
  // 这条路径今天够不着（重试按钮挡连点、下拉刷新点不动），但它和那条闸门是
  // 同一类问题，所以把规则写死并钉住。
  group('重叠的 load()：只有最新一次能改状态', () {
    test('旧请求晚返回时不得覆盖新请求的数据', () async {
      final firstGate = Completer<void>();
      final secondGate = Completer<void>();
      var call = 0;
      final client = MockClient((request) async {
        call++;
        if (call == 1) {
          await firstGate.future;
          return jsonResponse(
            {'success': true, 'message': '获取成功', 'data': _planOn('旧日期')},
            200,
          );
        }
        await secondGate.future;
        return jsonResponse(
          {'success': true, 'message': '获取成功', 'data': _planOn('新日期')},
          200,
        );
      });
      final p = TodayPlanProvider(api: ApiClient(client: client));

      // 两次 load 叠在一起：先发的那条被 gate 住，后发的先回来。
      final Future<void> first = p.load();
      final Future<void> second = p.load();
      expect(p.loading, isTrue);

      secondGate.complete();
      await second;
      expect(p.today!.date, '新日期');
      expect(p.loading, isFalse);

      // 现在让**旧**的那条回来。它已经没有资格改状态了。
      firstGate.complete();
      await first;

      expect(p.today!.date, '新日期',
          reason: '过期请求的结果不得覆盖最新一次请求的数据');
      expect(p.loading, isFalse);
    });
  });

  // `load()` 开头的 notifyListeners() 写在 try 外面，而 `on ApiException`
  // 抓不到 FlutterError —— dispose() 之后再 load() 就会把
  // "A TodayPlanProvider was used after being disposed" 当成未处理的异步
  // 异常甩出去。今天还够不着（MultiProvider 在 MaterialApp 之上，Provider
  // 只在整棵树拆除时才死），但 Task D 要加重试按钮，而 home_page.dart 已经
  // 有 `onRefresh: () => context.read<TodayPlanProvider>().load()`：
  // 用户在页面离开的一瞬间点一下，就正好撞上这条路。
  group('dispose() 之后再 load() 不甩 FlutterError（Task D 重试按钮的前置条件）', () {
    test('TodayPlan：dispose 之后 load 安静返回，不抛', () async {
      final p = mockTodayPlanProvider();
      await p.load();
      p.dispose();

      Object? caught;
      try {
        await p.load();
      } catch (e) {
        caught = e;
      }
      expect(caught, isNull,
          reason: 'notifyListeners() 在 dispose 之后会抛 FlutterError，'
              '而 load() 的 on ApiException 抓不到它');
    });

    test('Records：dispose 之后 load 安静返回，不抛', () async {
      final p = mockRecordsProvider();
      await p.load();
      p.dispose();

      Object? caught;
      try {
        await p.load();
      } catch (e) {
        caught = e;
      }
      expect(caught, isNull);
    });

    // 更隐蔽的一个：dispose() 发生在 load() 的 await **还在飞**的时候
    // （点完重试立刻退出页面）。响应回来后 finally 里那次 notifyListeners()
    // 照样会抛，所以光守住开头那一行不够。
    test('load() 还在路上就 dispose，响应回来时也不抛', () async {
      final mock = mockGatedTodayPlanClient();
      final p = TodayPlanProvider(api: ApiClient(client: mock.client));

      final futures = <Future<void>>[p.load()];
      p.dispose();
      mock.gate.complete();

      Object? caught;
      try {
        await Future.wait(futures);
      } catch (e) {
        caught = e;
      }
      expect(caught, isNull);
    });
  });
}

/// 记录自己有没有被 close 过的 MockClient。
///
/// `MockClient` 继承的 `BaseClient.close()` 是个空实现、不留痕迹，所以这里
/// 覆写它把调用记下来，否则"Provider 有没有关掉 client"根本测不了。
class _CloseRecordingClient extends http.BaseClient {
  bool isClosed = false;

  @override
  Future<http.StreamedResponse> send(http.BaseRequest request) async {
    if (isClosed) {
      throw StateError('client 已经被 Provider 关掉了');
    }
    return http.StreamedResponse(
      const Stream<List<int>>.empty(),
      200,
      request: request,
    );
  }

  @override
  void close() => isClosed = true;
}

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:smart_medication_assistant/data/api_client.dart';
import 'package:smart_medication_assistant/data/api_exception.dart';
import 'package:smart_medication_assistant/data/mock/mock_today_plan.dart';
import 'package:smart_medication_assistant/models/records_group.dart';
import 'package:smart_medication_assistant/models/today_plan.dart';
import 'package:smart_medication_assistant/pages/home_page.dart';
import 'package:smart_medication_assistant/pages/records_page.dart';
import 'package:smart_medication_assistant/pages/settings_page.dart';
import 'package:smart_medication_assistant/state/records_provider.dart';
import 'package:smart_medication_assistant/state/today_plan_provider.dart';

import 'support/mock_api.dart';

// Provider 现在走真实 HTTP，widget 测试里必须注入 MockClient ——
// TestWidgetsFlutterBinding 的 HttpOverrides 会把真实请求打成 400。
// 下面所有断言的值都没动：MockClient 回的 body 就是原来那两个 fixture。
Widget _wrap(Widget child) {
  return MultiProvider(
    providers: [
      ChangeNotifierProvider(create: (_) => mockTodayPlanProvider()..load()),
      ChangeNotifierProvider(create: (_) => mockRecordsProvider()..load()),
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

  // Task 5 遗留:mock 里所有记录都带 title,导致 RecordsPage 的
  // `r.title ?? '(已删除计划)'` 回退分支在开发期永远走不到。
  // fixture 已把 2026-10-10 13:00 那条改成无 title,这里钉住回退文案确实渲染。
  testWidgets('RecordsPage 对已删除的计划显示 "(已删除计划)"', (tester) async {
    await tester.pumpWidget(_wrap(const RecordsPage()));
    await tester.pumpAndSettle();

    // 先在"不滚动"的前提下钉住"午间服药":10-11 那条仍有 title,10-10 那条没有,
    // 所以全页恰好一处。断言必须排在任何滚动之前 —— 一旦 mock 长到把第一组
    // 顶出视口,先滚动再数就会因为第一组被回收而误报。
    expect(find.text('午间服药'), findsOneWidget);
    // 当前 fixture 下 maxScrollExtent(24px)远小于视口(544px),这条本就可见,
    // 不需要滚动。若日后 fixture 变长到 ListView 把它回收了,需要在这里补
    // tester.ensureVisible。
    expect(find.text('(已删除计划)'), findsOneWidget);
  });

  // 状态 → 文案的映射此前完全没被覆盖:把 _buildTodayList 整个删掉、
  // 或把 '已完成' 改成 '完成',旧的 4 条断言都不会红。
  // 计数取自 mock_today_plan.json:08:00 completed、13:00 completed、20:00 pending。
  testWidgets('HomePage 把 plan status 映射成中文标签', (tester) async {
    await tester.pumpWidget(_wrap(const HomePage()));
    await tester.pumpAndSettle();
    expect(find.text('已完成'), findsNWidgets(2));
    expect(find.text('待完成'), findsOneWidget);
    // 反向断言:mock 里没有 delayed,所以这条断言保证 `_ => '待完成'` 的
    // 兜底分支没有把任何一条错映射成"延迟完成"。fixture 将来新增 delayed 时
    // 它会红,那时该改成 findsOneWidget 而不是删掉。
    expect(find.text('延迟完成'), findsNothing);
  });

  // 计数取自 mock_records.json:
  //   2026-10-11 → completed / completed / pending
  //   2026-10-10 → completed / delayed  / completed   (中间那条无 title)
  // 合计 已完成 ×4、待完成 ×1、延迟完成 ×1。第二组那条 delayed 同时覆盖
  // 「delayed 分支」和「无 title 回退」在同一条记录上的组合。
  testWidgets('RecordsPage 把 record status 映射成中文标签', (tester) async {
    await tester.pumpWidget(_wrap(const RecordsPage()));
    await tester.pumpAndSettle();
    expect(find.text('已完成'), findsNWidgets(4));
    expect(find.text('待完成'), findsOneWidget);
    expect(find.text('延迟完成'), findsOneWidget);
  });

  // 下面两个分支此前完全没被覆盖,而"冷启动显示假终态"的 bug 正是从缺测试的
  // 空隙里漏过去的:_NextPlanCard 的 next == null 与 RecordsPage 的 records.isEmpty。
  // mock 数据永远非空,所以"空"分支只能用 getter 覆写的测试替身来驱动。
  //
  // 冷启动那一帧用真实的 `..load()` 驱动:`load()` 同步把 loading 置 true、
  // 再 await mockApiLatency(20ms)才填数据,所以只 pump 不 settle 就能稳定停在
  // "正在加载"那一帧,不需要造假 provider,也不会依赖计时。
  testWidgets('HomePage 冷启动那一帧显示"加载中…"而不是"今日无服药计划"', (tester) async {
    await tester.pumpWidget(_wrap(const HomePage()));
    await tester.pump(); // 不 settle:停在 loading == true / today == null
    expect(find.text('加载中…'), findsWidgets);
    expect(find.text('今日无服药计划'), findsNothing,
        reason: '还没加载不等于没有计划;对着老年用户说"今日无服药计划"是假终态');
    // 加载完成后同一处必须换成真实内容
    await tester.pumpAndSettle();
    expect(find.text('今日无服药计划'), findsNothing);
  });

  testWidgets('HomePage 已加载但 nextPlan 为空时显示"今日无服药计划"', (tester) async {
    await tester.pumpWidget(MultiProvider(
      providers: [
        ChangeNotifierProvider<TodayPlanProvider>.value(value: _EmptyTodayPlanProvider()),
        ChangeNotifierProvider(create: (_) => mockRecordsProvider()..load()),
      ],
      child: const MaterialApp(home: HomePage()),
    ));
    await tester.pumpAndSettle();
    expect(find.text('今日无服药计划'), findsOneWidget);
    // 上一条测的"加载中"和这一条测的"无计划"必须互斥,否则又退回假终态
    expect(find.text('加载中…'), findsNothing);
  });

  testWidgets('RecordsPage 冷启动那一帧显示"加载中…"而不是"暂无记录"', (tester) async {
    await tester.pumpWidget(_wrap(const RecordsPage()));
    await tester.pump(); // 不 settle:停在 loading == true / records 为空
    expect(find.text('加载中…'), findsWidgets);
    expect(find.text('暂无记录'), findsNothing);
    await tester.pumpAndSettle();
    expect(find.text('暂无记录'), findsNothing);
  });

  testWidgets('RecordsPage 已加载但无记录时显示"暂无记录"', (tester) async {
    await tester.pumpWidget(MultiProvider(
      providers: [
        ChangeNotifierProvider(create: (_) => mockTodayPlanProvider()..load()),
        ChangeNotifierProvider<RecordsProvider>.value(value: _EmptyRecordsProvider()),
      ],
      child: const MaterialApp(home: RecordsPage()),
    ));
    await tester.pumpAndSettle();
    expect(find.text('暂无记录'), findsOneWidget);
    expect(find.text('加载中…'), findsNothing);
  });

  // ---------------------------------------------------------------------------
  // 加载失败态。
  //
  // 这一整组是为了钉死一件事：**没拿到**和**确实没有**必须是两句话。
  // 之前两个页面都不读 `provider.error`,网络一失败就渲染「今日无服药计划」
  // /「暂无记录」——那是在替老人断言"今天不用吃药"。假终态比慢一拍严重得多。
  // ---------------------------------------------------------------------------

  testWidgets('HomePage 加载失败时显示失败原因与重试按钮', (tester) async {
    await tester.pumpWidget(MultiProvider(
      providers: [
        ChangeNotifierProvider<TodayPlanProvider>.value(
          value: _FailedTodayPlanProvider(),
        ),
        ChangeNotifierProvider(create: (_) => mockRecordsProvider()..load()),
      ],
      child: const MaterialApp(home: HomePage()),
    ));
    await tester.pumpAndSettle();

    // 失败原因原样透出 —— ApiException.message 已经是能直接给老人看的中文。
    expect(find.text('网络连接失败，请检查网络后重试'), findsOneWidget);
    expect(find.text('加载失败'), findsOneWidget);
    expect(find.text('重试'), findsOneWidget);

    // 最关键的一条：失败时**绝不能**出现「今日无服药计划」。
    expect(find.text('今日无服药计划'), findsNothing,
        reason: '没取到数据不等于今天没有计划;对老年用户说这句话是假终态');
    expect(find.text('加载中…'), findsNothing);
  });

  testWidgets('RecordsPage 加载失败时显示失败原因,不显示"暂无记录"', (tester) async {
    await tester.pumpWidget(MultiProvider(
      providers: [
        ChangeNotifierProvider(create: (_) => mockTodayPlanProvider()..load()),
        ChangeNotifierProvider<RecordsProvider>.value(
          value: _FailedRecordsProvider(),
        ),
      ],
      child: const MaterialApp(home: RecordsPage()),
    ));
    await tester.pumpAndSettle();

    expect(find.text('服药记录加载失败'), findsOneWidget);
    expect(find.text('重试'), findsOneWidget);
    expect(find.text('暂无记录'), findsNothing,
        reason: '没取到记录不等于没有记录;「暂无记录」同样是关于用药情况的断言');
  });

  testWidgets('点"重试"确实重新发起一次加载', (tester) async {
    final provider = _FailedTodayPlanProvider();
    await tester.pumpWidget(MultiProvider(
      providers: [
        ChangeNotifierProvider<TodayPlanProvider>.value(value: provider),
        ChangeNotifierProvider(create: (_) => mockRecordsProvider()..load()),
      ],
      child: const MaterialApp(home: HomePage()),
    ));
    await tester.pumpAndSettle();

    expect(provider.loadCount, 0);
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    // 断言的是**可观察效果**(真的又拉了一次),不是"按钮存在"。
    expect(provider.loadCount, 1);
  });

  // 连点两下"重试"必须只发出一条请求。
  //
  // 页面上的 `_retry` 有一道 `if (provider.loading) return;` 的闸。删掉它，
  // 整套测试依然全绿——这道闸当时没有任何测试钉住。闸本身是有必要的:
  // `ApiClient` 的 `.timeout()` 只放弃等待、**不取消**底层请求,坏网络上
  // 每多点一下,客户端里就多挂一条没人管的请求。
  //
  // 这里用**真实的 Provider**(不是覆写 `load()` 的假 Provider),这样
  // `loading` 的同步置位、请求计数、闸门全都走的是生产代码路径。
  testWidgets('连点两下"重试"不会叠出第二个请求', (tester) async {
    final paths = <String>[];
    // 第二条请求挂住不返回,模拟坏网络:请求发出去了,但迟迟没回。
    final gate = Completer<void>();
    final client = MockClient((request) async {
      paths.add(request.url.path);
      if (paths.length == 1) {
        // 第一次返回业务失败,让页面进入错误态、「重试」按钮出现。
        await Future<void>.delayed(mockApiLatency);
        return jsonResponse(
          {
            'success': false,
            'message': '网络连接失败，请检查网络后重试',
            'data': null,
          },
          200,
        );
      }
      await gate.future;
      return jsonResponse(
        {'success': true, 'message': '获取成功', 'data': mockTodayPlanJson},
        200,
      );
    });
    final provider = TodayPlanProvider(api: ApiClient(client: client));

    await tester.pumpWidget(MultiProvider(
      providers: [
        ChangeNotifierProvider<TodayPlanProvider>.value(value: provider),
        ChangeNotifierProvider(create: (_) => mockRecordsProvider()..load()),
      ],
      child: const MaterialApp(home: HomePage()),
    ));

    // 不 await:widget 测试的假时钟不会自己走,await 会直接死锁。
    provider.load();
    await tester.pumpAndSettle();
    expect(find.text('重试'), findsOneWidget);
    expect(paths.length, 1);

    // 两次点击之间**不 pump**:按钮还在树上,onPressed 会被调两次。
    // 这正是真人手抖时发生的事——两下点得太快,界面还没来得及重建。
    await tester.tap(find.text('重试'));
    await tester.tap(find.text('重试'));
    // 只能 pump,不能 settle:请求挂着不回来,加载态的转圈动画永不停止。
    await tester.pump();

    expect(paths.length, 2,
        reason: '连点两下"重试"只能发出一条请求;'
            'ApiClient 的 .timeout() 不取消底层请求,多发一条就多挂一条。');

    // 收尾:把挂着的请求放行。否则 ApiClient 里 `.timeout()` 建的那个 15 秒
    // 定时器会一直挂着,测试框架会以"还有定时器没跑完"判失败。
    gate.complete();
    await tester.pumpAndSettle();
  });

  testWidgets('加载中时即使上一次失败过,也不显示错误态', (tester) async {
    await tester.pumpWidget(MultiProvider(
      providers: [
        ChangeNotifierProvider<TodayPlanProvider>.value(
          value: _StaleErrorTodayPlanProvider(),
        ),
        ChangeNotifierProvider(create: (_) => mockRecordsProvider()..load()),
      ],
      child: const MaterialApp(home: HomePage()),
    ));
    // 只 pump 不 settle：加载态里的 CircularProgressIndicator 会一直转，
    // pumpAndSettle() 永远等不到"没有待处理动画"，会挂死。
    await tester.pump();

    // loading 优先于 error:重试正在进行时,上一轮的失败原因不该还杵在屏幕上。
    expect(find.text('加载中…'), findsOneWidget);
    expect(find.text('加载失败'), findsNothing);
    expect(find.text('上一次请求失败'), findsNothing);
  });

  testWidgets('既没在加载也没报错、却仍无数据时,不显示"加载中…"', (tester) async {
    await tester.pumpWidget(MultiProvider(
      providers: [
        ChangeNotifierProvider<TodayPlanProvider>.value(
          value: _NoDataYetTodayPlanProvider(),
        ),
        ChangeNotifierProvider(create: (_) => mockRecordsProvider()..load()),
      ],
      child: const MaterialApp(home: HomePage()),
    ));
    await tester.pumpAndSettle();

    // 这一条是"旧代码那个 bug"的真正回归测试：旧写法是
    // `tp.today?.date ?? '加载中…'`，只要 today 为 null 就渲染「加载中…」，
    // **跟 loading 无关**——于是"没在加载"和"没取到"被混成一句话。
    // 现在这三个状态必须互不相同。
    expect(find.text('还没有取到今日计划数据'), findsOneWidget);
    expect(find.text('加载中…'), findsNothing,
        reason: '没在加载就不该说"加载中";这句话会把"没取到"和"在等"混为一谈');
    expect(find.text('今日无服药计划'), findsNothing);
  });
}

/// "已加载、确实为空"的 RecordsProvider。
/// Provider 不允许加方法、字段私有,所以只能覆写 getter;不改 mock fixture,
/// `provider_test.dart` / `pages_test.dart` 的其余断言不受影响。
class _EmptyRecordsProvider extends RecordsProvider {
  @override
  List<RecordsGroup> get records => const [];
  @override
  bool get loading => false;
}

/// "已加载、今天确实没有下一次服药"的 TodayPlanProvider。
class _EmptyTodayPlanProvider extends TodayPlanProvider {
  @override
  TodayPlan? get today => const TodayPlan(date: '2026-10-11', nextPlan: null, plans: []);
  @override
  bool get loading => false;
}

/// "请求失败"的 TodayPlanProvider。
///
/// `load()` 被覆写成只计数：页面的重试按钮会调它，测试要观察的就是
/// "又发起了一次加载"这个**效果**，而不是"按钮存在"。真的去发请求会让
/// 套件依赖网络，所以这里不发。
class _FailedTodayPlanProvider extends TodayPlanProvider {
  /// 页面重试按钮触发 `load()` 的次数。
  int loadCount = 0;

  @override
  TodayPlan? get today => null;
  @override
  bool get loading => false;
  @override
  ApiException? get error =>
      const ApiException('网络连接失败，请检查网络后重试');
  @override
  Future<void> load() async {
    loadCount++;
  }
}

/// "请求失败"的 RecordsProvider。
class _FailedRecordsProvider extends RecordsProvider {
  @override
  List<RecordsGroup> get records => const [];
  @override
  bool get loading => false;
  @override
  ApiException? get error => const ApiException('服药记录加载失败');
}

/// "正在重试、而上一轮失败过"的 TodayPlanProvider。
///
/// 这是一个真实存在的中间态：重试时 `loading` 为 true，但上一次失败的
/// `error` 还没被清掉。它用来钉死"loading 优先于 error"。
class _StaleErrorTodayPlanProvider extends TodayPlanProvider {
  @override
  TodayPlan? get today => null;
  @override
  bool get loading => true;
  @override
  ApiException? get error => const ApiException('上一次请求失败');
}

/// "既没在加载、也没报错、却仍然没有数据"的 TodayPlanProvider。
///
/// 现实中到不了（Provider 一构造就 load()），但这个组合正是旧 bug 的
/// 藏身处：`today == null` 时旧代码渲染「加载中…」，与 `loading` 无关。
class _NoDataYetTodayPlanProvider extends TodayPlanProvider {
  @override
  TodayPlan? get today => null;
  @override
  bool get loading => false;
  @override
  ApiException? get error => null;
}

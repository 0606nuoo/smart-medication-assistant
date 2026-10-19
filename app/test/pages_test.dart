import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:provider/provider.dart';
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
  // 再 await 50ms 才填数据,所以只 pump 不 settle 就能稳定停在"正在加载"那一帧,
  // 不需要造假 provider,也不会依赖计时。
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

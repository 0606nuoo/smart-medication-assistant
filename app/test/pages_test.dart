import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:provider/provider.dart';
import 'package:smart_medication_assistant/pages/home_page.dart';
import 'package:smart_medication_assistant/pages/records_page.dart';
import 'package:smart_medication_assistant/pages/settings_page.dart';
import 'package:smart_medication_assistant/state/records_provider.dart';
import 'package:smart_medication_assistant/state/today_plan_provider.dart';

Widget _wrap(Widget child) {
  return MultiProvider(
    providers: [
      ChangeNotifierProvider(create: (_) => TodayPlanProvider()..load()),
      ChangeNotifierProvider(create: (_) => RecordsProvider()..load()),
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
    // mock 里没有 delayed,不单独断言,免得有人删掉整条分支也测不出来。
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
}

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
    final fallback = find.text('(已删除计划)');
    // 第二组可能落在首屏之外;先往下滚到底,再断言。
    await tester.drag(find.byType(ListView), const Offset(0, -800));
    await tester.pumpAndSettle();
    expect(fallback, findsOneWidget);
    // 10-11 那条"午间服药"仍在,10-10 那条已无 title —— 全页只剩一处"午间服药"。
    expect(find.text('午间服药'), findsOneWidget);
  });
}

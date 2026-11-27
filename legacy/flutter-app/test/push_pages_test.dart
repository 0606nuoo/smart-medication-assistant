import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/pages/plan_form_page.dart';
import 'package:smart_medication_assistant/pages/reminder_page.dart';
import 'package:smart_medication_assistant/pages/verify_image_page.dart';
import 'package:smart_medication_assistant/theme/app_theme.dart';

void main() {
  // 老机型(320×568)上这一页原本是固定 Column + Spacer + 三个 64 按钮,
  // 实测底部溢出 4px;更矮的 320×480 溢出 92px。release 模式不报错、按钮直接
  // 看不见,而"拍照核对"是本页唯一的核药入口。下面按真实小屏尺寸钉住"不溢出"。
  testWidgets('ReminderPage 在 320×568 小屏上不溢出', (tester) async {
    tester.view.physicalSize = const Size(320, 568);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    // 必须挂 AppTheme:溢出是本分支自己的 ×1.5 字号撑出来的,
    // 用默认 MaterialApp 的 14px 正文量不到那个溢出口。
    await tester.pumpWidget(MaterialApp(
      theme: AppTheme.light(),
      home: const ReminderPage(planId: 3),
    ));
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    // 三个按钮都得能滚到并按得动
    for (final label in ['已服用', '10分钟后提醒', '拍照核对']) {
      await tester.scrollUntilVisible(find.text(label), 100,
          scrollable: find.byType(Scrollable).first);
      expect(find.text(label), findsOneWidget);
    }
  });

  // 顶部那行标题:有计划名就显示"名字 + 时点"。
  //
  // 之前这里显示的是「现在是 计划 #3」——接上真实后端之后 planId 变成数据库
  // 里的真实行号,把它摆给老年用户毫无意义(测试也顺带钉住"拿不到名字时
  // 退回编号"这条兜底)。
  testWidgets('ReminderPage 显示计划名称与时点,而不是数据库行号', (tester) async {
    await tester.pumpWidget(const MaterialApp(
      home: ReminderPage(planId: 3, planTitle: '晚间服药', planTime: '20:00'),
    ));
    await tester.pumpAndSettle();
    expect(find.text('现在是 晚间服药 20:00'), findsOneWidget);
    expect(find.text('现在是 计划 #3'), findsNothing);
    expect(find.text('已服用'), findsOneWidget);
    expect(find.text('10分钟后提醒'), findsOneWidget);
    expect(find.text('拍照核对'), findsOneWidget);
  });

  testWidgets('ReminderPage 拿不到计划名时退回显示计划编号', (tester) async {
    await tester.pumpWidget(const MaterialApp(home: ReminderPage(planId: 3)));
    await tester.pumpAndSettle();
    expect(find.text('现在是 计划 #3'), findsOneWidget);
  });

  testWidgets('ReminderPage "拍照核对" 打开同一 planId 的 VerifyImagePage', (tester) async {
    await _pumpPushed(tester, const ReminderPage(planId: 3));
    await tester.tap(find.text('拍照核对'));
    await tester.pumpAndSettle();
    final pushed = find.byType(VerifyImagePage);
    expect(pushed, findsOneWidget);
    expect(tester.widget<VerifyImagePage>(pushed).planId, 3);
    expect(find.text('药片核对'), findsOneWidget);
  });

  testWidgets('ReminderPage "已服用" 显示 SnackBar 并返回上一页', (tester) async {
    await _pumpPushed(tester, const ReminderPage(planId: 3));
    await tester.tap(find.text('已服用'));
    await tester.pumpAndSettle();
    expect(find.text('已记录（mock — 业务接入下一轮）'), findsOneWidget);
    expect(find.byType(ReminderPage), findsNothing);
    expect(find.text('打开'), findsOneWidget);
  });

  testWidgets('ReminderPage "10分钟后提醒" 显示 SnackBar 并返回上一页', (tester) async {
    await _pumpPushed(tester, const ReminderPage(planId: 3));
    await tester.tap(find.text('10分钟后提醒'));
    await tester.pumpAndSettle();
    expect(find.text('将在10分钟后再次提醒（mock）'), findsOneWidget);
    expect(find.byType(ReminderPage), findsNothing);
    expect(find.text('打开'), findsOneWidget);
  });

  testWidgets('VerifyImagePage 显示 "拍照" disabled', (tester) async {
    await tester.pumpWidget(const MaterialApp(home: VerifyImagePage(planId: 3)));
    await tester.pumpAndSettle();
    final btn = find.widgetWithText(FilledButton, '拍照');
    expect(btn, findsOneWidget);
    final fbtn = tester.widget<FilledButton>(btn);
    expect(fbtn.onPressed, isNull);
  });

  testWidgets('PlanFormPage 表单包含标题、时间字段', (tester) async {
    await tester.pumpWidget(const MaterialApp(home: PlanFormPage(planId: null)));
    await tester.pumpAndSettle();
    expect(find.byType(TextFormField), findsAtLeastNWidgets(2));
    expect(find.widgetWithText(FilledButton, '保存'), findsOneWidget);
  });

  testWidgets('PlanFormPage 标题为空时保存被拦截、不弹页、不提示已保存', (tester) async {
    await _pumpPushed(tester, const PlanFormPage(planId: null));
    await tester.tap(find.widgetWithText(FilledButton, '保存'));
    await tester.pumpAndSettle();
    expect(find.text('请填写'), findsOneWidget);
    expect(find.text('已保存（mock — 业务下一轮接入）'), findsNothing);
    expect(find.byType(PlanFormPage), findsOneWidget);
    expect(find.text('打开'), findsNothing);
  });

  testWidgets('PlanFormPage 填了标题后保存提示已保存并返回上一页', (tester) async {
    await _pumpPushed(tester, const PlanFormPage(planId: null));
    await tester.enterText(find.byType(TextFormField).first, '晚间用药');
    await tester.tap(find.widgetWithText(FilledButton, '保存'));
    await tester.pumpAndSettle();
    expect(find.text('已保存（mock — 业务下一轮接入）'), findsOneWidget);
    expect(find.byType(PlanFormPage), findsNothing);
    expect(find.text('打开'), findsOneWidget);
  });
}

/// 把 [page] push 到一个占位首页上，使页面里的 `Navigator.pop()` 有可弹的路由。
Future<void> _pumpPushed(WidgetTester tester, Widget page) async {
  await tester.pumpWidget(
    MaterialApp(
      home: Builder(
        builder: (context) => Scaffold(
          body: TextButton(
            onPressed: () => Navigator.of(context).push(
              MaterialPageRoute<void>(builder: (_) => page),
            ),
            child: const Text('打开'),
          ),
        ),
      ),
    ),
  );
  await tester.tap(find.text('打开'));
  await tester.pumpAndSettle();
}
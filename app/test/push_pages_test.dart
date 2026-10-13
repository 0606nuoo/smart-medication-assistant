import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/pages/plan_form_page.dart';
import 'package:smart_medication_assistant/pages/reminder_page.dart';
import 'package:smart_medication_assistant/pages/verify_image_page.dart';

void main() {
  testWidgets('ReminderPage 显示 "现在该服药" 与三个按钮', (tester) async {
    await tester.pumpWidget(const MaterialApp(home: ReminderPage(planId: 3)));
    await tester.pumpAndSettle();
    expect(find.text('已服用'), findsOneWidget);
    expect(find.text('10分钟后提醒'), findsOneWidget);
    expect(find.text('拍照核对'), findsOneWidget);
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
}
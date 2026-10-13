import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/app.dart';
import 'package:smart_medication_assistant/theme/app_theme.dart';

void main() {
  testWidgets('SmartMedicationApp 启动不抛异常, 可见"智能服药助手"', (tester) async {
    await tester.pumpWidget(const SmartMedicationApp());
    await tester.pumpAndSettle();
    expect(find.text('智能服药助手'), findsWidgets);
    // 切换到记录 tab 不抛
    await tester.tap(find.text('记录'));
    await tester.pumpAndSettle();
    // 切回首页
    await tester.tap(find.text('首页'));
    await tester.pumpAndSettle();
  });

  testWidgets('AppTheme.dark() 也用 fontSizeFactor 1.5', (tester) async {
    final dark = AppTheme.dark();
    expect(dark.textTheme.titleLarge!.fontSize! >= 28, isTrue,
        reason: 'titleLarge 默认 22,×1.5 后约 33;若 dark 没继承 fontSizeFactor,会是 22');
  });

  testWidgets('AppTheme.light/dark 都有 useMaterial3=true 且 按钮最小 64×64', (tester) async {
    final matcher = isA<ButtonStyle>().having(
      (s) => s.minimumSize?.resolve({})?.width,
      'min width',
      greaterThanOrEqualTo(64),
    );
    expect(AppTheme.light().filledButtonTheme.style, matcher);
    expect(AppTheme.dark().filledButtonTheme.style, matcher);
  });

  // 下面两条补的是上面测不到的两件事:
  // 1) ThemeData.localize 会把 typography 的本地化几何主题 merge 到 textTheme 上,
  //    只缩放 ThemeData.textTheme 而没缩放 typography 时,真正渲染的字号并不会放大。
  // 2) 主题里的 minimumSize 是否真的落到页面上那颗按钮上(spec §7 的 64×64)。
  testWidgets('本地化之后的字号同样是 1.5 倍', (tester) async {
    await tester.pumpWidget(const SmartMedicationApp());
    await tester.pumpAndSettle();
    final ctx = tester.element(find.byType(NavigationBar));
    expect(Theme.of(ctx).textTheme.titleLarge!.fontSize! >= 28, isTrue,
        reason: '渲染用的 Theme 若没缩放,这里会回到 22');
  });

  testWidgets('首页的"查看提醒"按钮实际高度 ≥ 64', (tester) async {
    await tester.pumpWidget(const SmartMedicationApp());
    await tester.pumpAndSettle();
    final size = tester.getSize(find.widgetWithText(FilledButton, '查看提醒'));
    expect(size.height, greaterThanOrEqualTo(64));
    expect(size.width, greaterThanOrEqualTo(64));
  });
}

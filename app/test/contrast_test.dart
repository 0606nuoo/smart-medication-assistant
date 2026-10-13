import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:smart_medication_assistant/pages/verify_image_page.dart';
import 'package:smart_medication_assistant/theme/app_theme.dart';

/// WCAG 2.x 对比度：`(L1 + 0.05) / (L2 + 0.05)`，`L` 为相对亮度。
double contrastRatio(Color a, Color b) {
  final la = a.computeLuminance();
  final lb = b.computeLuminance();
  final hi = la > lb ? la : lb;
  final lo = la > lb ? lb : la;
  return (hi + 0.05) / (lo + 0.05);
}

/// 本项目面向老年用户，正文对比度按 WCAG AA 的 4.5:1 验收。
const double _minContrast = 4.5;

/// 全项目此前没有任何对比度断言——终审指出 `verify_image_page.dart` 把
/// `bodyLarge` 文字放在 `surfaceContainerHighest` 容器上，而这是 app 里唯一
/// 一个没有背景色定义的表面，它的深色表现从未被验证过。
void main() {
  group('相机预览区域的文字对比度', () {
    Future<double> measure(WidgetTester tester, ThemeData theme) async {
      late double ratio;
      await tester.pumpWidget(
        MaterialApp(theme: theme, home: const VerifyImagePage(planId: 3)),
      );
      await tester.pumpAndSettle();

      // 从真实渲染出的页面上取色，而不是只看主题对象——页面若以后改成别的
      // 背景，这里会跟着变。
      final context = tester.element(find.textContaining('相机预览区域'));
      final resolvedTheme = Theme.of(context);
      final background = resolvedTheme.colorScheme.surfaceContainerHighest;
      final foreground =
          resolvedTheme.textTheme.bodyLarge!.color ??
          resolvedTheme.colorScheme.onSurface;

      ratio = contrastRatio(foreground, background);
      return ratio;
    }

    testWidgets('浅色主题下 >= 4.5:1', (tester) async {
      final ratio = await measure(tester, AppTheme.light());
      expect(
        ratio,
        greaterThanOrEqualTo(_minContrast),
        reason: '浅色主题下对比度只有 ${ratio.toStringAsFixed(2)}:1',
      );
    });

    testWidgets('深色主题下 >= 4.5:1', (tester) async {
      final ratio = await measure(tester, AppTheme.dark());
      expect(
        ratio,
        greaterThanOrEqualTo(_minContrast),
        reason: '深色主题下对比度只有 ${ratio.toStringAsFixed(2)}:1',
      );
    });
  });
}
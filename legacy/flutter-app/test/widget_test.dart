import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/app.dart';
import 'package:smart_medication_assistant/theme/app_theme.dart';

import 'support/mock_api.dart';

/// 被测的应用壳，Provider 由 `mock_api.dart` 的 MockClient 供给。
///
/// 不用 `const SmartMedicationApp()`：那条路是生产路径，`..load()` 会发真实
/// HTTP 请求，而 `flutter test` 里没有网络，`nextPlan` 永远是 null。
/// 每次调用都新建 Provider —— ChangeNotifierProvider 在测试拆卸时会 dispose
/// 它，复用同一个实例会让第二个用例拿到一个已释放的 Provider。
Widget appUnderTest() => SmartMedicationApp(
      todayPlanProvider: mockTodayPlanProvider(),
      recordsProvider: mockRecordsProvider(),
    );

void main() {
  testWidgets('SmartMedicationApp 启动不抛异常, 可见"智能服药助手"', (tester) async {
    await tester.pumpWidget(appUnderTest());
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
    // 断言落在 typography 的几何主题上,而不是 ThemeData.textTheme:
    // 颜色必须留在 typography.black/white 里,几何则由 ThemeData.localize 逐字段
    // merge 进 textTheme。若把几何直接写进 ThemeData.textTheme,M3 样式的
    // inherit:false 会经 TextStyle.merge 的短路顶掉整份颜色(浅色模式正文变白)。
    // 渲染后的字号另由下面「本地化之后的字号仍然是 1.5 倍」覆盖。
    expect(dark.typography.englishLike.titleLarge!.fontSize, closeTo(33.0, 0.01),
        reason: 'titleLarge 默认 22,×1.5 后为 33;若 dark 没继承 fontSizeFactor,会是 22');
    expect(dark.typography.dense.titleLarge!.fontSize, closeTo(33.0, 0.01),
        reason: '中文的 scriptCategory 是 dense,这一套几何同样必须放大');
  });

  testWidgets('AppTheme.light/dark 都有 useMaterial3=true 且 按钮最小 64×64', (tester) async {
    final matcher = isA<ButtonStyle>().having(
      (s) => s.minimumSize?.resolve({})?.width,
      'min width',
      greaterThanOrEqualTo(64),
    );
    expect(AppTheme.light().useMaterial3, isTrue);
    expect(AppTheme.dark().useMaterial3, isTrue);
    expect(AppTheme.light().filledButtonTheme.style, matcher);
    expect(AppTheme.dark().filledButtonTheme.style, matcher);
  });

  // 下面这些补的是前面测不到的几件事:
  // 1) 字号缩放要能活过 ThemeData.localize——它会把本地化几何逐字段 merge 到
  //    textTheme 上,所以必须穿过真实的 MaterialApp/Theme.of 来断言。
  // 2) 缩放几何不能把文字颜色吃掉:M3 几何样式是 inherit: false,若把它写回
  //    ThemeData.textTheme,TextStyle.merge 的 !other.inherit 短路会顶掉
  //    typography 带来的颜色,浅色模式下正文变白字白底(对比度约 1.02:1)。
  // 3) 主题里的 minimumSize 是否真的落到页面上那颗按钮上(spec §7 的 64×64)。
  testWidgets('本地化之后的字号仍然是 1.5 倍', (tester) async {
    await tester.pumpWidget(appUnderTest());
    await tester.pumpAndSettle();
    final ctx = tester.element(find.byType(NavigationBar));
    expect(Theme.of(ctx).textTheme.titleLarge!.fontSize, closeTo(33.0, 0.01));
  });

  testWidgets('light/dark 的正文颜色都等于 onSurface', (tester) async {
    final light = AppTheme.light();
    final dark = AppTheme.dark();
    expect(light.textTheme.bodyMedium!.color, light.colorScheme.onSurface,
        reason: '颜色必须由 typography 提供;inherit:false 的几何会顶掉它');
    expect(light.textTheme.bodyMedium!.inherit, isTrue,
        reason: 'inherit:false 会让 TextStyle.merge 直接丢弃带颜色的样式');
    expect(dark.textTheme.bodyMedium!.color, dark.colorScheme.onSurface);
    expect(dark.textTheme.bodyMedium!.inherit, isTrue);

    await tester.pumpWidget(appUnderTest());
    await tester.pumpAndSettle();
    final ctx = tester.element(find.byType(NavigationBar));
    expect(Theme.of(ctx).textTheme.bodyMedium!.color,
        Theme.of(ctx).colorScheme.onSurface);
    // 页面正文自己就是取 Theme.of(context).textTheme,渲染出来的必须带颜色。
    final rendered = tester.widget<Text>(find.text('下一次服药'));
    expect(rendered.style?.color, isNotNull);
  });

  testWidgets('首页的"查看提醒"按钮实际高度 ≥ 64', (tester) async {
    await tester.pumpWidget(appUnderTest());
    await tester.pumpAndSettle();
    final size = tester.getSize(find.widgetWithText(FilledButton, '查看提醒'));
    expect(size.height, greaterThanOrEqualTo(64));
    expect(size.width, greaterThanOrEqualTo(64));
  });

  // TextButton 此前完全不在 64×64 的承诺里:M3 默认 minimumSize 是 Size(64,40)
  // 加 tap target,verify_image_page 的「返回」实测只有 42.2×30.0 —— 比 Material
  // 自己的 48 下限还矮,而它是那一页唯一能按的动作。
  testWidgets('TextButton 也满足 64×64(spec §5.2 的老年友好承诺)', (tester) async {
    await tester.pumpWidget(MaterialApp(
      theme: AppTheme.light(),
      home: Scaffold(
        body: TextButton(onPressed: () {}, child: const Text('返回')),
      ),
    ));
    await tester.pumpAndSettle();
    final size = tester.getSize(find.byType(TextButton));
    expect(size.width, greaterThanOrEqualTo(64));
    expect(size.height, greaterThanOrEqualTo(64));
  });

  // 按钮标签此前写死 18,比正文的 21 还小 —— 同样的汉字在按钮里更小,方向反了。
  // 断言的是真正绘制出来的 RenderParagraph 的 fontSize,不是主题里那份声明值:
  // 声明值改成 21 但被下游 merge 吃掉的话,这条不会红。
  testWidgets('按钮标签与正文同为 21(= 14 × 1.5),不小于正文', (tester) async {
    await tester.pumpWidget(MaterialApp(
      theme: AppTheme.light(),
      home: Scaffold(
        body: Column(
          children: [
            FilledButton(onPressed: () {}, child: const Text('已服用')),
            OutlinedButton(onPressed: () {}, child: const Text('10分钟后提醒')),
            const Text('正文参考'),
          ],
        ),
      ),
    ));
    await tester.pumpAndSettle();

    double renderedSize(String label) => tester
        .renderObject<RenderParagraph>(find.text(label))
        .text
        .style!
        .fontSize!;

    final body = renderedSize('正文参考');
    expect(body, closeTo(21.0, 0.01));
    for (final label in ['已服用', '10分钟后提醒']) {
      expect(renderedSize(label), closeTo(body, 0.01),
          reason: '$label 的字号不应与正文不一致');
      expect(renderedSize(label), greaterThan(18.0),
          reason: '按钮标签曾被写死成 18,比正文还小');
    }
  });
}

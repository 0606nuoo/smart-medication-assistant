import 'package:flutter/material.dart';

class AppTheme {
  static const Color seedColor = Color(0xFF006A6A);

  /// 老年友好:全局字号统一放大倍数,light/dark 必须一致。
  static const double fontSizeScale = 1.5;

  static ThemeData light() {
    final base = ColorScheme.fromSeed(
      seedColor: seedColor,
      brightness: Brightness.light,
    );
    return _build(base);
  }

  static ThemeData dark() {
    final base = ColorScheme.fromSeed(
      seedColor: seedColor,
      brightness: Brightness.dark,
    );
    return _build(base);
  }

  static ThemeData _build(ColorScheme scheme) {
    final typography = Typography.material2021(colorScheme: scheme);
    // Typography 的 black/white 只带颜色、不带 fontSize,直接对它 apply(fontSizeFactor)
    // 会触发 TextStyle.apply 的断言;字号在 englishLike/dense/tall 三套几何主题上,
    // 三套都要缩放——中文的 MaterialLocalizations.scriptCategory 是 dense,只缩
    // englishLike 的话中文界面拿到的仍是未放大的字号。
    // 不要把缩放后的几何再写回 ThemeData.textTheme:M3 几何样式是 inherit: false,
    // 经 TextStyle.merge 的 `if (!other.inherit) return other;` 短路会整体顶掉
    // typography.black/white 带来的文字颜色,正文变成白字白底。颜色必须留在
    // typography 里,让它随 localize 的逐字段 merge 填进 textTheme。
    final scaled = typography.copyWith(
      englishLike: typography.englishLike.apply(fontSizeFactor: fontSizeScale),
      dense: typography.dense.apply(fontSizeFactor: fontSizeScale),
      tall: typography.tall.apply(fontSizeFactor: fontSizeScale),
    );
    // 按钮标签的字号是**刻意显式给出**的,这是一个确定性选择,不是"继承会坏掉"
    // 的绕行方案(早先的注释误称继承会掉回未缩放的 14,实测不成立:继承同样是 21)。
    //
    // 为什么仍然写死:一是确定性 —— ThemeData.textTheme.labelLarge.fontSize 本身
    // 是 null(它派生自只带颜色的 typography.black/white),真正把字号填进去的是
    // MaterialApp 构建时跑的 ThemeData.localize(),那一层要把 localize 的逐字段
    // merge 和几何选择一起算进去才看得见结果;显式取值让"按钮多大"不依赖这层
    // 隐式行为。二是 fontWeight.w600:spec §5.2 当初就要求按钮标签加粗,继承拿不到。
    //
    // 取 scaled.dense 而不是 englishLike:SDK typography.dart:41-42 定义
    // ScriptCategory.dense 为"需要额外行高的字形,含中文、日文、韩文",
    // 而本应用的界面语言正是中文。dense 与 englishLike 的 labelLarge 今天同为 21,
    // 但两者并非永远相等。
    //
    // 从已缩放好的几何取值而不是硬编码数字,保证以后调 fontSizeScale 不会漏掉按钮。
    final buttonLabelSize = scaled.dense.labelLarge?.fontSize ??
        scaled.englishLike.labelLarge?.fontSize ??
        14 * fontSizeScale;
    final buttonLabel = TextStyle(
      fontSize: buttonLabelSize,
      fontWeight: FontWeight.w600,
    );
    return ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      typography: scaled,
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size(64, 64),
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
          textStyle: buttonLabel,
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          minimumSize: const Size(64, 64),
          textStyle: buttonLabel,
        ),
      ),
      // TextButton 的 Material 默认 minimumSize 是 Size(64, 40) + tap target,
      // 实测 verify_image_page 的「返回」只有 42.2×30.0 —— 低于 Material 自己的
      // 48 下限,更是远低于本项目对老年用户的 64×64 承诺。
      textButtonTheme: TextButtonThemeData(
        style: TextButton.styleFrom(
          minimumSize: const Size(64, 64),
        ),
      ),
    );
  }
}

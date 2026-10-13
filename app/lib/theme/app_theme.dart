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
    return ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      typography: scaled,
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size(64, 64),
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
          textStyle: const TextStyle(fontSize: 18, fontWeight: FontWeight.w600),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          minimumSize: const Size(64, 64),
          textStyle: const TextStyle(fontSize: 18, fontWeight: FontWeight.w600),
        ),
      ),
    );
  }
}

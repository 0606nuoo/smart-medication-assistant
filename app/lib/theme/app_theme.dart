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
    // 会触发 TextStyle.apply 的断言;真正带字号的是 englishLike/dense/tall 三套几何主题。
    // 三套都要缩放,否则中文(zh 走 tall 几何)拿到的仍是未放大的字号。
    final scaled = typography.copyWith(
      englishLike: typography.englishLike.apply(fontSizeFactor: fontSizeScale),
      dense: typography.dense.apply(fontSizeFactor: fontSizeScale),
      tall: typography.tall.apply(fontSizeFactor: fontSizeScale),
    );
    return ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      typography: scaled,
      // textTheme 也要自带放大后的字号:ThemeData.localize 会把 typography 的
      // 几何主题 merge 到 textTheme 上,不写这一句 Theme.of(context) 读到的
      // 仍是未放大的 theme 字号。颜色由 ThemeData 从 typography.black/white 补齐。
      textTheme: scaled.englishLike,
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
